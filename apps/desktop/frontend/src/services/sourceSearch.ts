import type { Episode, InstalledPlugin, MediaItem, SourcePrefs, StreamSource } from '../types/models';
import { fetchStremioStreams } from './stremio';
import { activeJsPlugins, jsPluginRunner, type JsFetchResult, type JsPluginFailure } from './jsPlugins';
import { autoPickReady, isDirectSource, rankSources } from './sourceRanker';
import { isCapablePc } from './deviceProfile';
import {
  classifyTitle,
  planPluginWaves,
  recordQueryOutcome,
  refreshRemoteSourceHealth,
  type ContentCategory,
} from './sourceIntelligence';

type RawSource = Partial<StreamSource> & Pick<StreamSource, 'id' | 'addonId' | 'addonName'>;

export type SearchMode = 'autoplay' | 'full' | 'torrents' | 'direct';

export interface SourceSearchState {
  raw: RawSource[];
  stremioDone: boolean;
  jsDone: boolean;
  /** Names of JS plugins still running, in wave order. */
  pendingJs: string[];
  failures: JsPluginFailure[];
  startedAt: number;
  /** When the first source arrived (0 = none yet). */
  firstResultAt: number;
  /** When the Stremio plugins answered (0 = still running). */
  stremioDoneAt: number;
  /** True when waves were stopped early (Kill on Play) and more sources can still be searched on demand. */
  hasMoreWaves: boolean;
}

export interface SourceFetchers {
  stremio: (
    item: MediaItem,
    ep: Episode | null,
    plugins: InstalledPlugin[],
    onPluginResult?: (plugin: InstalledPlugin, streams: RawSource[]) => void,
  ) => Promise<RawSource[]>;
  js: (
    item: MediaItem,
    ep: Episode | null,
    plugins: InstalledPlugin[],
    opts: {
      onPluginDone: (plugin: { id: string; name: string }, streams: RawSource[], failure?: JsPluginFailure) => void;
    },
  ) => Promise<JsFetchResult>;
  jsNames: (plugins: InstalledPlugin[]) => string[];
  now: () => number;
}

const defaultFetchers: SourceFetchers = {
  stremio: fetchStremioStreams,
  js: (item, ep, plugins, opts) => jsPluginRunner.fetchStreamsDetailed(item, ep, plugins, opts),
  jsNames: (plugins) => activeJsPlugins(plugins).map((p) => p.name),
  now: () => Date.now(),
};

const STREMIO_TIMEOUT_MS = 12_000;
const JS_WAVE_TIMEOUT_MS = 22_000;
const JS_TOTAL_TIMEOUT_MS = 45_000;
/** Direct links expire relatively quickly; torrents (infoHash) stay valid much longer. */
const DIRECT_CACHE_TTL_MS = 25 * 60_000;
const TORRENT_CACHE_TTL_MS = 12 * 60 * 60_000;

function withTimeout<T>(p: Promise<T>, ms: number, fallback: T): Promise<T> {
  return Promise.race([p.catch(() => fallback), new Promise<T>((r) => setTimeout(() => r(fallback), ms))]);
}

/**
 * Progressive, adaptive source search for a title/episode:
 * - Runs lightweight Stremio HTTP sources (torrents/JSON) in parallel with Wave 1 of the
 *   highest-priority JS plugins (chosen by SourceIntelligence).
 * - Supports Kill on Play (`cancel()`), stopping remaining waves as soon as playback starts.
 * - Supports on-demand expansion (`expandSearch()`) when the user opens "Buscar fuentes" or
 *   changes interactive filters (e.g., Torrents-only, Direct-only, or a specific provider).
 */
export class SourceSearch {
  private listeners = new Set<(s: SourceSearchState) => void>();
  state: SourceSearchState;
  finishedAt = 0;
  readonly category: ContentCategory;

  private cancelled = false;
  private queriedStremioIds = new Set<string>();
  private queriedJsIds = new Set<string>();
  private seenSourceIds = new Set<string>();
  private stremioRunning = false;
  private jsRunning = false;

  constructor(
    private item: MediaItem,
    private episode: Episode | null,
    private plugins: InstalledPlugin[],
    private fetchers: SourceFetchers = defaultFetchers,
    mode: SearchMode = 'autoplay',
  ) {
    refreshRemoteSourceHealth(fetchers.now());
    this.category = classifyTitle(item);
    const now = fetchers.now();
    this.state = {
      raw: [],
      stremioDone: mode === 'direct',
      jsDone: mode === 'torrents',
      pendingJs: [],
      failures: [],
      startedAt: now,
      firstResultAt: 0,
      stremioDoneAt: 0,
      hasMoreWaves: false,
    };

    this.startMode(mode, { ignoreCooldown: mode !== 'autoplay' });
  }

  get done(): boolean {
    return this.state.stremioDone && this.state.jsDone;
  }

  /**
   * Kill on Play: stops launching any further JS waves and marks the search finished so the
   * player stops competing with background scraping while decoding video.
   */
  cancel(): void {
    if (this.cancelled) return;
    this.cancelled = true;
    const allJs = activeJsPlugins(this.plugins);
    const remaining = allJs.some((p) => !this.queriedJsIds.has(p.id));
    this.update((s) => ({
      ...s,
      stremioDone: true,
      jsDone: true,
      pendingJs: [],
      hasMoreWaves: s.hasMoreWaves || remaining,
    }));
  }

  /**
   * Expands or directs the search on demand (used when the user opens "Buscar fuentes" or
   * picks a specific Type / Provider filter).
   */
  expandSearch(opts: { mode?: SearchMode; providerId?: string } = {}): void {
    this.cancelled = false;
    const mode = opts.mode ?? 'full';
    if (opts.providerId) {
      const target = this.plugins.find((p) => !p.disabled && p.id === opts.providerId);
      if (!target) return;
      if (target.kind === 'kino-js') {
        void this.runJsPlugins([target], true);
      } else if (target.hasStream) {
        void this.runStremioPlugins([target]);
      }
      return;
    }
    this.startMode(mode, { ignoreCooldown: true });
  }

  private startMode(mode: SearchMode, opts: { ignoreCooldown: boolean }): void {
    const customFetchers = this.fetchers !== defaultFetchers;

    if (mode !== 'direct') {
      const stremioTargets = this.plugins.filter(
        (p) => !p.disabled && p.hasStream && p.kind !== 'kino-js' && !this.queriedStremioIds.has(p.id),
      );
      if (stremioTargets.length > 0 || (customFetchers && !this.stremioRunning && this.queriedStremioIds.size === 0)) {
        void this.runStremioPlugins(stremioTargets);
      } else if (!this.stremioRunning) {
        this.update((s) => ({ ...s, stremioDone: true, stremioDoneAt: s.stremioDoneAt || this.fetchers.now() }));
      }
    }

    if (mode !== 'torrents') {
      let allJs = activeJsPlugins(this.plugins).filter((p) => !this.queriedJsIds.has(p.id));
      if (allJs.length === 0 && customFetchers) {
        const names = this.fetchers.jsNames(this.plugins).filter((n) => !this.queriedJsIds.has(n));
        allJs = names.map((n) => ({
          id: n,
          name: n,
          kind: 'kino-js',
          hasStream: true,
          disabled: false,
        }) as unknown as InstalledPlugin);
      }
      if (allJs.length > 0) {
        void this.runJsWaves(allJs, mode, opts.ignoreCooldown);
      } else if (!this.jsRunning) {
        this.update((s) => ({ ...s, jsDone: true, pendingJs: [], hasMoreWaves: false }));
      }
    }
  }

  private appendRaw(streams: RawSource[]): void {
    if (streams.length === 0) return;
    const fresh: RawSource[] = [];
    for (const s of streams) {
      const dedupeKey = s.url || s.infoHash || s.id;
      if (!dedupeKey || !this.seenSourceIds.has(dedupeKey)) {
        if (dedupeKey) this.seenSourceIds.add(dedupeKey);
        fresh.push(s);
      }
    }
    if (fresh.length === 0) return;
    this.update((s) => ({ ...s, raw: [...s.raw, ...fresh] }));
  }

  private async runStremioPlugins(targets: InstalledPlugin[]): Promise<void> {
    this.stremioRunning = true;
    const started = this.fetchers.now();
    for (const p of targets) this.queriedStremioIds.add(p.id);
    this.update((s) => ({ ...s, stremioDone: false }));

    let streamed = false;
    const receivedByAddon = new Map<string, number>();

    const list = await withTimeout(
      this.fetchers.stremio(this.item, this.episode, targets, (plugin, streams) => {
        if (this.cancelled) return;
        const latency = Math.max(1, this.fetchers.now() - started);
        receivedByAddon.set(plugin.id, (receivedByAddon.get(plugin.id) ?? 0) + streams.length);
        recordQueryOutcome(plugin.id, this.category, {
          foundCount: streams.length,
          latencyMs: latency,
          failed: false,
          now: this.fetchers.now(),
        });
        if (streams.length > 0) {
          streamed = true;
          this.appendRaw(streams);
        }
      }),
      STREMIO_TIMEOUT_MS,
      [] as RawSource[],
    );

    if (!this.cancelled && !streamed && list.length > 0) {
      this.appendRaw(list);
    }

    // Record silent/empty addons that didn't hit the callback.
    const elapsed = Math.max(1, this.fetchers.now() - started);
    for (const p of targets) {
      if (!receivedByAddon.has(p.id)) {
        recordQueryOutcome(p.id, this.category, {
          foundCount: 0,
          latencyMs: elapsed,
          failed: elapsed >= STREMIO_TIMEOUT_MS - 100,
          now: this.fetchers.now(),
        });
      }
    }

    this.stremioRunning = false;
    this.update((s) => ({
      ...s,
      stremioDone: true,
      stremioDoneAt: this.fetchers.now(),
    }));
  }

  private async runJsWaves(
    jsPlugins: InstalledPlugin[],
    mode: SearchMode,
    ignoreCooldown: boolean,
  ): Promise<void> {
    const waves = planPluginWaves(jsPlugins, this.category, {
      ignoreCooldown,
      wave1Size: 2,
      wave2Size: 2,
      now: this.fetchers.now(),
    });
    const orderedWaves = [waves.wave1, waves.wave2, waves.wave3].filter((w) => w.length > 0);
    if (orderedWaves.length === 0) {
      this.update((s) => ({ ...s, jsDone: true, pendingJs: [], hasMoreWaves: waves.skipped.length > 0 }));
      return;
    }

    this.jsRunning = true;
    const totalStart = this.fetchers.now();
    this.update((s) => ({
      ...s,
      jsDone: false,
      hasMoreWaves: orderedWaves.length > 1 || waves.skipped.length > 0,
    }));

    for (let i = 0; i < orderedWaves.length; i++) {
      if (this.cancelled) break;
      if (this.fetchers.now() - totalStart >= JS_TOTAL_TIMEOUT_MS) break;

      const wave = orderedWaves[i];
      await this.runJsPlugins(wave, false);

      // In autoplay mode, stop launching heavier waves once we already have good direct streams.
      if (mode === 'autoplay' && !this.cancelled) {
        const directCount = this.state.raw.filter((r) => Boolean(r.url || r.isJsPlugin)).length;
        if (directCount >= 2 && i < orderedWaves.length - 1) {
          this.update((s) => ({ ...s, hasMoreWaves: true }));
          break;
        }
      }
    }

    this.jsRunning = false;
    const allJs = activeJsPlugins(this.plugins);
    const hasMore = allJs.some((p) => !this.queriedJsIds.has(p.id));
    this.update((s) => ({
      ...s,
      jsDone: true,
      pendingJs: [],
      hasMoreWaves: hasMore,
    }));
  }

  private async runJsPlugins(targets: InstalledPlugin[], manageRunningFlag: boolean): Promise<void> {
    if (targets.length === 0) return;
    if (manageRunningFlag) this.jsRunning = true;

    const started = this.fetchers.now();
    for (const p of targets) this.queriedJsIds.add(p.id);
    const names = targets.map((p) => p.name);
    this.update((s) => ({
      ...s,
      jsDone: false,
      pendingJs: Array.from(new Set([...s.pendingJs, ...names])),
    }));

    const doneIds = new Set<string>();
    const jsRun = this.fetchers.js(this.item, this.episode, targets, {
      onPluginDone: (plugin, streams, failure) => {
        doneIds.add(plugin.id);
        const latency = Math.max(1, this.fetchers.now() - started);
        recordQueryOutcome(plugin.id, this.category, {
          foundCount: streams.length,
          latencyMs: latency,
          failed: Boolean(failure),
          now: this.fetchers.now(),
        });
        if (this.cancelled) return;
        if (streams.length > 0) this.appendRaw(streams);
        this.update((s) => ({
          ...s,
          pendingJs: s.pendingJs.filter((n) => n !== plugin.name),
          failures: failure ? [...s.failures, failure] : s.failures,
        }));
      },
    });

    await withTimeout(jsRun, JS_WAVE_TIMEOUT_MS, null);

    // Record timeouts for any plugin in this wave that never replied.
    const elapsed = Math.max(1, this.fetchers.now() - started);
    for (const p of targets) {
      if (!doneIds.has(p.id)) {
        recordQueryOutcome(p.id, this.category, {
          foundCount: 0,
          latencyMs: elapsed,
          failed: true,
          now: this.fetchers.now(),
        });
      }
    }

    if (manageRunningFlag) {
      this.jsRunning = false;
      this.update((s) => ({
        ...s,
        jsDone: true,
        pendingJs: s.pendingJs.filter((n) => !names.includes(n)),
      }));
    } else {
      this.update((s) => ({
        ...s,
        pendingJs: s.pendingJs.filter((n) => !names.includes(n)),
      }));
    }
  }

  private update(fn: (s: SourceSearchState) => SourceSearchState): void {
    const next = fn(this.state);
    if (next.firstResultAt === 0 && next.raw.length > 0) next.firstResultAt = this.fetchers.now();
    this.state = next;
    if (this.done && !this.finishedAt) this.finishedAt = this.fetchers.now();
    for (const fn2 of this.listeners) fn2(this.state);
  }

  /** Calls `fn` now and on every change. Returns the unsubscribe function. */
  subscribe(fn: (s: SourceSearchState) => void): () => void {
    this.listeners.add(fn);
    fn(this.state);
    return () => {
      this.listeners.delete(fn);
    };
  }
}

const registry = new Map<string, SourceSearch>();

export function sourceSearchKey(item: MediaItem, episode: Episode | null, plugins?: InstalledPlugin[]): string {
  const activeSig = plugins
    ? plugins
        .filter((p) => !p.disabled && (p.hasStream || p.kind === 'kino-js'))
        .map((p) => p.id)
        .sort()
        .join(',')
    : '';
  return `${item.id}_${episode?.id || 'movie'}_${activeSig}`;
}

function usable(search: SourceSearch | undefined, now: number): search is SourceSearch {
  if (!search) return false;
  if (!search.done) return true;
  if (search.state.raw.length === 0) return false;
  const hasDirect = search.state.raw.some((r) => Boolean(r.url || r.isJsPlugin));
  const ttl = hasDirect ? DIRECT_CACHE_TTL_MS : TORRENT_CACHE_TTL_MS;
  return now - search.finishedAt < ttl;
}

/** Cancels and drops all cached searches (called when the user disables, removes, or adds a source). */
export function clearSourceSearchCache(): void {
  for (const s of registry.values()) s.cancel();
  registry.clear();
}

/** The running (or recently finished, non-empty) search for this title, if any. */
export function peekSourceSearch(item: MediaItem, episode: Episode | null, plugins?: InstalledPlugin[]): SourceSearch | null {
  const found = registry.get(sourceSearchKey(item, episode, plugins));
  return usable(found, Date.now()) ? found : null;
}

/** Reuses a running/recent search for this title or starts a new one. */
export function getSourceSearch(
  item: MediaItem,
  episode: Episode | null,
  plugins: InstalledPlugin[],
  fetchers: SourceFetchers = defaultFetchers,
  mode: SearchMode = 'autoplay',
): SourceSearch {
  const key = sourceSearchKey(item, episode, plugins);
  const found = registry.get(key);
  if (usable(found, fetchers.now())) {
    if (mode !== 'autoplay' && found.state.hasMoreWaves) {
      found.expandSearch({ mode });
    }
    return found;
  }
  const search = new SourceSearch(item, episode, plugins, fetchers, mode);
  registry.set(key, search);
  if (registry.size > 24) {
    const oldest = registry.keys().next().value;
    if (oldest !== undefined && oldest !== key) registry.delete(oldest);
  }
  return search;
}

export interface SearchProgress {
  ranked: StreamSource[];
  directs: number;
  torrents: number;
  /** Ready to auto-pick `ranked[0]` (see `autoPickReady`). */
  ready: boolean;
  /** Main status line ("Buscando la mejor fuente…"). */
  status: string;
  /** Secondary line ("0 directas · 499 torrents · esperando a Pelispedia, Cuevana Pro"). */
  detail: string;
}

/** Ranks the current state and describes it for the player loading screen. */
export function describeSearch(
  state: SourceSearchState,
  prefs: SourcePrefs,
  isEpisode: boolean,
  now: number,
  capable: boolean = isCapablePc(),
  /** Already ranked `state.raw` (skips re-ranking on timer ticks). */
  preRanked?: StreamSource[],
  category?: ContentCategory,
): SearchProgress {
  const ranked = preRanked ?? rankSources(state.raw, prefs, isEpisode, undefined, 0, category);
  const directs = ranked.filter(isDirectSource).length;
  const torrents = ranked.length - directs;
  const allDone = state.stremioDone && state.jsDone;
  // The grace window for slow sites starts once Stremio answered and something is in.
  const graceFrom = state.firstResultAt > 0 && state.stremioDone ? Math.max(state.firstResultAt, state.stremioDoneAt) : 0;
  const waitForXuper = !state.jsDone && state.pendingJs.some((n) => n.toLowerCase().includes('xuper'));
  const ready = autoPickReady({
    ranked,
    allDone,
    prefs,
    msSinceFirstResult: graceFrom > 0 ? now - graceFrom : 0,
    msTotal: now - state.startedAt,
    capable,
    waitForXuper,
  });
  const waiting = state.pendingJs;
  const parts: string[] = [];
  if (ranked.length > 0 || state.stremioDone) parts.push(`${directs} directas · ${torrents} torrents`);
  if (waiting.length > 0) parts.push(`esperando a ${waiting.join(', ')}`);
  // Viewers don't need plugin or server names while waiting.
  const status = 'Buscando la mejor fuente…';
  return { ranked, directs, torrents, ready, status, detail: parts.join(' · ') };
}
