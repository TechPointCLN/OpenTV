import type {
  CatalogRow,
  Episode,
  ExternalSubtitle,
  HomeTabId,
  InstalledPlugin,
  MediaItem,
  PluginCatalogDef,
  StreamSource,
  TitleDetail,
} from '../types/models';
import { JS_PLUGIN_HOST_MAP, isBuiltinUrl, stremioBaseFromUrl } from './catalogs';
import { applySpanish, imdbIdOf, localizeEpisodes, spanishInfo } from './localize';
import { desktopApi } from './tauri';
import { coreListItems, dailyHeroOrder, kidsTmdbItem, localDayKey, sectionRowSpecs, type SectionRowSpec } from './sectionContent';
import { CATALOG_FRESH_MS, PersistentJsonCache, isPersistableCatalogUrl, swrState } from './catalogStore';
import { mapTmdbDetail, mapTmdbEpisodes, type TmdbDetailAnswer } from './tmdbDetail';
import { isLatamSpanish, orderSubtitles } from './subtitles';
import { settleInOrder } from './progressive';
import { orderSearchResults } from './searchRank';
import { sanitizeEpisode } from './episodeDisplay';

interface CacheEntry {
  data: Record<string, unknown>;
  expiresAt: number;
}

const MAX_CACHE_ENTRIES = 200;
const cache = new Map<string, CacheEntry>();
const inflight = new Map<string, Promise<Record<string, unknown> | null>>();

// Last browse-catalog answers persisted across restarts (stale-while-revalidate).
const persisted = new PersistentJsonCache('opentv_catalog_cache_v2', 90);

/** "Borrar caché": drops cached catalog/meta/stream JSON; rows on screen stay until the next load. */
export function clearCatalogCache(): void {
  cache.clear();
  inflight.clear();
  persisted.clear();
  clearCoreListCache();
}

async function getJson(
  url: string,
  ttlMs = 10 * 60_000,
  timeoutMs = 14_000,
): Promise<Record<string, unknown> | null> {
  const now = Date.now();
  const hit = cache.get(url);
  if (hit && hit.expiresAt > now) {
    // Refresh LRU position
    cache.delete(url);
    cache.set(url, hit);
    return hit.data;
  }

  const pending = inflight.get(url);
  if (pending) return pending;

  // Persisted catalog: fresh -> no network; stale -> answer now and refresh in the background.
  const persist = ttlMs > 0 && isPersistableCatalogUrl(url);
  if (persist) {
    const stored = persisted.get(url);
    const state = stored ? swrState(now - stored.at) : 'expired';
    if (stored && state !== 'expired') {
      cache.set(url, { data: stored.d, expiresAt: state === 'fresh' ? stored.at + CATALOG_FRESH_MS : now + ttlMs });
      if (state === 'stale') void fetchJson(url, ttlMs, true, timeoutMs);
      return stored.d;
    }
  }

  return fetchJson(url, ttlMs, persist, timeoutMs);
}

function fetchJson(
  url: string,
  ttlMs: number,
  persist: boolean,
  timeoutMs: number,
): Promise<Record<string, unknown> | null> {
  const pending = inflight.get(url);
  if (pending) return pending;

  const req = (async () => {
    try {
      let data: Record<string, unknown> | null = null;
      try {
        const ctrl = new AbortController();
        const timer = setTimeout(() => ctrl.abort(), timeoutMs);
        const resp = await fetch(url, { signal: ctrl.signal, headers: { Accept: 'application/json' } });
        clearTimeout(timer);
        if (resp.ok) {
          data = (await resp.json()) as Record<string, unknown>;
        }
      } catch {
        data = null;
      }

      // Fallback through Rust `pluginFetch` (NetGuard, no browser CORS / Origin restrictions).
      // Matches Android's OkHttp client so Stremio sources without CORS headers (e.g. DeepFlix)
      // work identically on PC.
      if (!data) {
        try {
          const res = await desktopApi.service<{ ok?: boolean; text?: string }>('pluginFetch', {
            url,
            method: 'GET',
            headers: { Accept: 'application/json' },
            timeoutMs,
          });
          if (res?.ok && typeof res.text === 'string' && res.text.trim()) {
            const parsed = JSON.parse(res.text) as unknown;
            if (parsed && typeof parsed === 'object' && !Array.isArray(parsed)) {
              data = parsed as Record<string, unknown>;
            }
          }
        } catch {
          data = null;
        }
      }

      if (!data) return null;
      if (persist && Array.isArray(data.metas) && data.metas.length > 0) persisted.set(url, data);
      if (ttlMs > 0) {
        cache.delete(url);
        cache.set(url, { data, expiresAt: Date.now() + ttlMs });
        if (cache.size > MAX_CACHE_ENTRIES) {
          const t = Date.now();
          for (const [k, v] of cache) {
            if (v.expiresAt < t) cache.delete(k);
          }
          while (cache.size > MAX_CACHE_ENTRIES) {
            const oldest = cache.keys().next().value;
            if (!oldest) break;
            cache.delete(oldest);
          }
        }
      }
      return data;
    } catch {
      return null;
    } finally {
      inflight.delete(url);
    }
  })();

  inflight.set(url, req);
  return req;
}

export function normalizeManifestUrl(input: string): string {
  const clean = input.trim().replace(/^stremio:\/\//i, 'https://');
  if (/\/(manifest|kino-plugin)\.json(\?.*)?$/i.test(clean)) return clean;
  return `${clean.replace(/\/$/, '')}/manifest.json`;
}

export type AddonInputPlan =
  | { kind: 'kino'; base: string; source: 'manifest' | 'repo' | 'host' }
  | { kind: 'manifest'; url: string }
  | { kind: 'site'; url: string }
  | { kind: 'none' };

function withScheme(input: string): string {
  const clean = input.trim().replace(/^stremio:\/\//i, 'https://');
  return /^https?:\/\//i.test(clean) ? clean : `https://${clean.replace(/^\/+/, '')}`;
}

function hostOf(input: string): string {
  try {
    return new URL(withScheme(input)).hostname.replace(/^www\./i, '').toLowerCase();
  } catch {
    return '';
  }
}

/** The host map is only a shortcut for a bare domain, never for a page/path on that domain. */
function isBareHostUrl(input: string): boolean {
  try {
    const u = new URL(withScheme(input));
    return (u.pathname === '' || u.pathname === '/') && !u.search && !u.hash;
  } catch {
    return false;
  }
}

/**
 * Decides how an addon input must be resolved. The order is the contract: an explicit
 * manifest URL always wins over host heuristics, so a domain that serves both a kino repo
 * and a Stremio addon (e.g. pigamer37.alwaysdata.net) can never be hijacked again.
 */
export function classifyAddonInput(rawInput: string): AddonInputPlan {
  const input = rawInput.trim().replace(/^stremio:\/\//i, 'https://');
  if (!input) return { kind: 'none' };

  // 1. The user named the contract: an explicit manifest is a Stremio addon, full stop.
  if (/\/manifest\.json(\?.*)?$/i.test(input)) {
    return { kind: 'manifest', url: withScheme(input) };
  }

  // 2. Kino plugin manifest: its own directory is the plugin base (raw GitHub or a static host).
  if (/\/kino-plugin\.json(\?.*)?$/i.test(input)) {
    return {
      kind: 'kino',
      base: input.replace(/\/kino-plugin\.json(\?.*)?$/i, '').replace(/\/$/, ''),
      source: 'manifest',
    };
  }

  // 3. GitHub repo shorthand or URL is always a kino source.
  if (/^[A-Za-z0-9_.-]+\/[A-Za-z0-9_.-]+$/.test(input)) {
    return { kind: 'kino', base: `https://raw.githubusercontent.com/${input}/HEAD`, source: 'repo' };
  }
  const gh = /^https?:\/\/(?:www\.)?github\.com\/([A-Za-z0-9_.-]+\/[A-Za-z0-9_.-]+)/i.exec(input);
  if (gh) {
    return {
      kind: 'kino',
      base: `https://raw.githubusercontent.com/${gh[1].replace(/\.git$/i, '')}/HEAD`,
      source: 'repo',
    };
  }

  // 4. A bare host known to ship a kino plugin (the map is a fallback, never a hijack).
  const host = hostOf(input);
  const mapped = host ? JS_PLUGIN_HOST_MAP[host] : '';
  if (mapped && isBareHostUrl(input)) {
    return { kind: 'kino', base: `https://raw.githubusercontent.com/${mapped}/HEAD`, source: 'host' };
  }

  // 5. Any other URL is probed as a Stremio manifest; a plain site can still become live-web.
  if (/^https?:\/\//i.test(input) || /^[a-z0-9.-]+\.[a-z]{2,}(?::\d+)?(?:[/?#]|$)/i.test(input)) {
    return { kind: 'site', url: normalizeManifestUrl(withScheme(input)) };
  }
  return { kind: 'none' };
}

function resolveLogoUrl(raw: unknown, base: string): string {
  const s = String(raw || '').trim();
  if (!s) return '';
  if (/^https:\/\//i.test(s)) return s;
  if (/^http:\/\//i.test(s)) return s.replace(/^http:\/\//i, 'https://');
  if (s.startsWith('//')) return `https:${s}`;
  return `${base.replace(/\/$/, '')}/${s.replace(/^\//, '')}`;
}

export type PluginInspectResult =
  | { kind: 'plugin'; plugin: InstalledPlugin }
  | { kind: 'collection'; name: string; addons: Array<{ name: string; url: string; description: string; logo?: string }> };

/**
 * A plain site URL becomes a `live-web` source: the core fetches the page and
 * turns any HLS manifest found there (or in one of its embeds) into channels.
 * Manifest URLs and direct media keep their existing plugin paths.
 */
export function liveWebPluginFromUrl(input: string): InstalledPlugin | null {
  const clean = input.trim();
  if (!/^https?:\/\//i.test(clean)) return null;
  if (/\/(?:manifest|kino-plugin)\.json(\?|$)/i.test(clean)) return null;
  if (/\.(?:m3u8?|mp4|mkv|webm|avi|mov|m4v|ts)(?:\?|#|$)/i.test(clean)) return null;
  try {
    const u = new URL(clean);
    const host = u.hostname.replace(/^www\./i, '');
    return {
      id: `liveweb_${host.replace(/[^a-z0-9]/gi, '').toLowerCase()}_${u.pathname.replace(/[^a-z0-9]/gi, '').slice(0, 24)}`,
      name: host,
      url: clean,
      baseUrl: clean,
      kind: 'live-web',
      description: 'Página en vivo · transmisiones detectadas automáticamente',
      logo: '',
      version: '',
      builtin: false,
      disabled: false,
      allowLan: false,
      hasCatalog: false,
      hasStream: false,
      hasSubtitles: false,
      hasMeta: false,
      hasLive: true,
      types: ['tv'],
      catalogs: [],
    };
  } catch {
    return null;
  }
}

async function fetchStremioAddonCollection(
  baseUrl: string,
  addonCatalogs: Array<Record<string, unknown>>,
): Promise<Array<{ name: string; url: string; description: string; logo?: string }>> {
  const out: Array<{ name: string; url: string; description: string; logo?: string }> = [];
  const seen = new Set<string>();
  for (const cat of addonCatalogs.slice(0, 4)) {
    const type = String(cat.type || 'all');
    const id = String(cat.id || '').trim();
    if (!id) continue;
    const data = await getJson(`${baseUrl}/addon_catalog/${encodeURIComponent(type)}/${encodeURIComponent(id)}.json`, 0);
    const addons = Array.isArray(data?.addons) ? (data.addons as Array<Record<string, unknown>>) : [];
    for (const ad of addons) {
      const transportUrl = String(ad.transportUrl || ad.url || '').trim();
      if (!/^https?:\/\//i.test(transportUrl)) continue;
      const manifest = (ad.manifest && typeof ad.manifest === 'object') ? (ad.manifest as Record<string, unknown>) : ad;
      const name = String(manifest.name || ad.name || '').trim();
      if (!name) continue;
      const key = transportUrl.toLowerCase();
      if (seen.has(key)) continue;
      seen.add(key);
      out.push({
        name,
        url: transportUrl,
        description: String(manifest.description || ad.description || ''),
        logo: typeof manifest.logo === 'string' ? manifest.logo : undefined,
      });
      if (out.length >= 30) return out;
    }
  }
  return out;
}

async function inspectKinoPlugin(kinoBase: string): Promise<PluginInspectResult> {
  const manifestUrl = `${kinoBase}/kino-plugin.json`;
  let res: { ok?: boolean; text?: string; error?: string } = {};
  try {
    res = await desktopApi.service<{ ok?: boolean; text?: string; error?: string }>('pluginFetch', {
      url: manifestUrl,
      method: 'GET',
      timeoutMs: 12_000,
    });
  } catch {
    // The Rust fetch failed: the browser fetch below is the second, independent path.
  }
  let manifest: Record<string, unknown> | null = null;
  if (res.ok && res.text) {
    try {
      manifest = JSON.parse(res.text) as Record<string, unknown>;
    } catch {
      manifest = null;
    }
  }
  if (!manifest) manifest = await getJson(manifestUrl, 0);
  if (!manifest || !manifest.id || !manifest.name) {
    throw new Error('No se encontró un kino-plugin.json válido');
  }
  const caps = Array.isArray(manifest.capabilities) ? (manifest.capabilities as string[]) : [];
  const hasLive = caps.includes('live');
  const hasCatalog = caps.includes('home') || caps.includes('search');
  return {
    kind: 'plugin',
    plugin: {
      id: `kino_${String(manifest.id)}`,
      name: String(manifest.name),
      url: manifestUrl,
      baseUrl: kinoBase,
      kind: 'kino-js',
      description: String(manifest.description || ''),
      logo: resolveLogoUrl(manifest.icon || manifest.logo, kinoBase),
      version: String(manifest.version || ''),
      builtin: false,
      disabled: false,
      allowLan: false,
      hasCatalog,
      // A live-only adapter is not queried for movie/episode sources.
      hasStream: !hasLive || hasCatalog || caps.includes('resolve') || caps.includes('sources'),
      hasSubtitles: false,
      hasMeta: caps.includes('episodes'),
      hasLive,
      types: hasLive && !hasCatalog ? ['tv'] : hasLive ? ['movie', 'series', 'tv'] : ['movie', 'series'],
      catalogs: [],
      rawRepoBase: kinoBase,
    },
  };
}

function buildStremioPlugin(url: string, manifest: Record<string, unknown>): PluginInspectResult {
  const id = String(manifest.id || stremioBaseFromUrl(url));
  const name = String(manifest.name || id);
  const baseUrl = url.replace(/\/manifest\.json(\?.*)?$/i, '').replace(/\/$/, '');
  const resources = Array.isArray(manifest.resources) ? manifest.resources : [];

  let hasCatalog = false;
  let hasStream = false;
  let hasSubtitles = false;
  let hasMeta = false;
  for (const r of resources) {
    const rName = typeof r === 'string' ? r : String((r as Record<string, unknown>).name || '');
    if (rName === 'catalog') hasCatalog = true;
    else if (rName === 'stream') hasStream = true;
    else if (rName === 'subtitles') hasSubtitles = true;
    else if (rName === 'meta') hasMeta = true;
  }

  const rawCatalogs = Array.isArray(manifest.catalogs) ? (manifest.catalogs as Array<Record<string, unknown>>) : [];
  const catalogs: PluginCatalogDef[] = rawCatalogs
    .filter((c) => c && c.type && c.id)
    .map((c) => {
      const extras = Array.isArray(c.extra) ? (c.extra as Array<Record<string, unknown>>) : [];
      const searchEx = extras.find((e) => e.name === 'search');
      const genreEx = extras.find((e) => e.name === 'genre');
      return {
        type: String(c.type),
        id: String(c.id),
        name: String(c.name || c.id),
        supportsSearch: Boolean(searchEx),
        searchRequired: Boolean(searchEx?.isRequired),
        genres: Array.isArray(genreEx?.options) ? (genreEx.options as string[]) : [],
      };
    });

  return {
    kind: 'plugin',
    plugin: {
      id,
      name,
      url,
      baseUrl,
      kind: 'stremio',
      description: String(manifest.description || ''),
      logo: resolveLogoUrl(manifest.logo || manifest.icon, baseUrl),
      version: String(manifest.version || ''),
      builtin: isBuiltinUrl(url),
      disabled: false,
      allowLan: false,
      hasCatalog: hasCatalog || catalogs.length > 0,
      hasStream,
      hasSubtitles,
      hasMeta,
      types: Array.isArray(manifest.types) ? (manifest.types as string[]) : [],
      catalogs,
    },
  };
}

export async function inspectPlugin(rawInput: string): Promise<PluginInspectResult> {
  const plan = classifyAddonInput(rawInput);
  if (plan.kind === 'none') throw new Error('Ingresa un enlace o repositorio válido');
  if (plan.kind === 'kino') return inspectKinoPlugin(plan.base);

  const manifest = await getJson(plan.url, 0);
  if (!manifest) {
    if (plan.kind === 'site') {
      const liveWeb = liveWebPluginFromUrl(withScheme(rawInput.trim()));
      if (liveWeb) return { kind: 'plugin', plugin: liveWeb };
    }
    throw new Error('No se pudo leer el manifiesto de la fuente');
  }

  const resources = Array.isArray(manifest.resources) ? manifest.resources : [];
  const hasCaps = (name: string) =>
    resources.some((r) => (typeof r === 'string' ? r : String((r as Record<string, unknown>).name || '')) === name);
  const addonCatalogs = Array.isArray(manifest.addonCatalogs)
    ? (manifest.addonCatalogs as Array<Record<string, unknown>>)
    : [];
  const rawCatalogs = Array.isArray(manifest.catalogs) ? manifest.catalogs : [];
  const hasCatalogDef = rawCatalogs.some(
    (c) => c && typeof c === 'object' && (c as Record<string, unknown>).type && (c as Record<string, unknown>).id,
  );
  const isCollectionOnly =
    addonCatalogs.length > 0 &&
    !hasCaps('stream') &&
    !hasCaps('subtitles') &&
    !hasCaps('meta') &&
    !hasCaps('catalog') &&
    !hasCatalogDef;
  if (isCollectionOnly) {
    const baseUrl = plan.url.replace(/\/manifest\.json(\?.*)?$/i, '').replace(/\/$/, '');
    const addons = await fetchStremioAddonCollection(baseUrl, addonCatalogs);
    return { kind: 'collection', name: String(manifest.name || manifest.id || ''), addons };
  }
  return buildStremioPlugin(plan.url, manifest);
}

function parseMetaSummary(raw: Record<string, unknown>, forceAnime: boolean): MediaItem | null {
  const rawId = String(raw.id || '').trim();
  const title = String(raw.name || '').trim();
  if (!rawId || !title) return null;
  const rawType = String(raw.type || (forceAnime ? 'anime' : 'movie'));
  const isAnime = forceAnime || rawType === 'anime' || rawId.startsWith('kitsu:');
  const genres = Array.isArray(raw.genres) ? (raw.genres as string[]).map(String) : [];
  return {
    id: rawId.startsWith('stremio:') ? rawId : `stremio:${rawId}`,
    type: isAnime ? 'anime' : rawType === 'series' ? 'series' : 'movie',
    title,
    year: String(raw.releaseInfo || raw.year || '').slice(0, 4),
    score: String(raw.imdbRating || ''),
    duration: String(raw.runtime || ''),
    genres,
    synopsis: String(raw.description || ''),
    poster: String(raw.poster || ''),
    backdrop: String(raw.background || raw.poster || ''),
    logo: String(raw.logo || ''),
    isAnime,
  };
}

/**
 * Loads a section's rows in parallel. `onProgress` receives the rows in display order as
 * soon as the top ones are ready (the first row never waits for the slowest catalog).
 */
export async function loadCatalogSection(
  section: HomeTabId,
  plugins: InstalledPlugin[],
  onProgress?: (rows: CatalogRow[], done: boolean) => void,
): Promise<CatalogRow[]> {
  // Every built-in row: TMDB lists through the core first, Cinemeta/Kitsu catalog (`url`) as
  // the hidden fallback (no TMDB key, offline, empty answer).
  // Plugins never add rows: the app's sections are fixed (TMDB + hidden Cinemeta/Kitsu fallback).
  void plugins;
  const specs: SectionRowSpec[] = sectionRowSpecs(section);

  return settleInOrder(
    specs.map(async (s, index): Promise<CatalogRow | null> => {
      let title = s.title;
      let items: MediaItem[] = [];
      for (const list of s.lists) {
        items = await loadCoreList(list);
        if (items.length > 0) break;
      }
      if (items.length === 0) {
        if (s.lists.length > 0 && s.fallbackTitle) title = s.fallbackTitle;
        // A TMDB-only row (no Cinemeta/Kitsu twin) is simply left out when TMDB is unavailable.
        const data = s.url ? await getJson(s.url) : null;
        const metas = Array.isArray(data?.metas) ? (data.metas as Array<Record<string, unknown>>) : [];
        const forceAnime = section === 'anime';
        items = metas
          .map((m) => parseMetaSummary(m, forceAnime))
          .filter((x): x is MediaItem => x !== null);
        if (section === 'kids') {
          items = items.filter((it) => it.genres.length === 0 || it.genres.some((g) => g.toLowerCase() === 'family'));
        }
      }
      // The first row feeds the hero: rotate its picks once a day.
      if (index === 0 && (section === 'kids' || section === 'anime')) {
        items = dailyHeroOrder(items, `${section}:${localDayKey()}`);
      }
      items = items.slice(0, 30);
      if (items.length === 0) return null;
      return { id: s.id, title, items };
    }),
    onProgress,
  );
}

// Titles seen in the all-ages Kids lists: the Kids profile search also accepts them.
const kidsApprovedIds = new Set<string>();

// In-memory cache for the core's TMDB/Kitsu rows: tab switches and the idle prefetch reuse
// them instead of a ~300 ms IPC + network round trip each time. The last answers are also
// persisted (stale-while-revalidate) so every section paints at once on startup.
const CORE_LIST_TTL_MS = 30 * 60_000;
// No TMDB key: skip the core for a while instead of asking it again for every row.
const CORE_UNAVAILABLE_RETRY_MS = 5 * 60_000;
const coreListCache = new Map<string, { at: number; items: MediaItem[] }>();
const coreListInflight = new Map<string, Promise<MediaItem[]>>();
const persistedCoreLists = new PersistentJsonCache('opentv_core_list_cache_v2', 60);
// v1 rows predate the "already released" filter: drop them so they are never shown again.
try {
  localStorage.removeItem('opentv_core_list_cache_v1');
  localStorage.removeItem('opentv_catalog_cache_v1');
} catch {
  /* storage unavailable */
}
let coreUnavailableUntil = 0;

/** Drops the cached core rows, title details and episodes ("Borrar caché"). */
export function clearCoreListCache(): void {
  coreListCache.clear();
  persistedCoreLists.clear();
  coreUnavailableUntil = 0;
  detailCache.clear();
  seasonCache.clear();
}

function rememberCoreList(list: string, items: MediaItem[]): void {
  if (list.startsWith('kids-')) for (const it of items) kidsApprovedIds.add(it.id);
}

/** Row served by the Rust core (`cat:*`, `kids-*`, `anime:*`, `anime-season`); [] when unavailable. */
async function loadCoreList(list: string): Promise<MediaItem[]> {
  const now = Date.now();
  const hit = coreListCache.get(list);
  if (hit && now - hit.at < CORE_LIST_TTL_MS) return hit.items;
  const pending = coreListInflight.get(list);
  if (pending) return pending;

  const stored = persistedCoreLists.get(list);
  const state = stored ? swrState(now - stored.at) : 'expired';
  if (stored && state !== 'expired' && Array.isArray(stored.d.items)) {
    const items = stored.d.items as MediaItem[];
    rememberCoreList(list, items);
    coreListCache.set(list, { at: state === 'fresh' ? now : now - CORE_LIST_TTL_MS + 60_000, items });
    if (state === 'stale') void refreshCoreList(list);
    return items;
  }
  return refreshCoreList(list);
}

function refreshCoreList(list: string): Promise<MediaItem[]> {
  const pending = coreListInflight.get(list);
  if (pending) return pending;
  const p = fetchCoreList(list).then((items) => {
    if (items.length > 0) {
      coreListCache.set(list, { at: Date.now(), items });
      persistedCoreLists.set(list, { items });
    }
    coreListInflight.delete(list);
    return items;
  });
  coreListInflight.set(list, p);
  return p;
}

async function fetchCoreList(list: string): Promise<MediaItem[]> {
  // Kitsu's season list does not need TMDB.
  if (list !== 'anime-season' && Date.now() < coreUnavailableUntil) return [];
  try {
    const res = await desktopApi.tmdb<{ items?: Array<Record<string, unknown>>; unavailable?: boolean }>(list);
    if (res?.unavailable) {
      coreUnavailableUntil = Date.now() + CORE_UNAVAILABLE_RETRY_MS;
      return [];
    }
    const raw = Array.isArray(res?.items) ? res.items : [];
    const items = coreListItems(list, raw);
    rememberCoreList(list, items);
    return items;
  } catch {
    return [];
  }
}

// TMDB title details (`detail:`) and seasons (`episodes:`), kept for the session.
const detailCache = new Map<string, Promise<TmdbDetailAnswer | null>>();
const seasonCache = new Map<string, Promise<Episode[]>>();

function fetchTmdbDetail(imdbId: string, kindHint?: 'tv'): Promise<TmdbDetailAnswer | null> {
  const spec = kindHint ? `${imdbId}:${kindHint}` : imdbId;
  const hit = detailCache.get(spec);
  if (hit) return hit;
  const p = desktopApi
    .tmdb<TmdbDetailAnswer>(`detail:${spec}`)
    .then((res) => {
      if (res?.unavailable) coreUnavailableUntil = Date.now() + CORE_UNAVAILABLE_RETRY_MS;
      if (!res || res.unavailable || !res.item) detailCache.delete(spec);
      return res ?? null;
    })
    .catch(() => {
      detailCache.delete(spec);
      return null;
    });
  detailCache.set(spec, p);
  return p;
}

/** Episodes of one TMDB season (`tt…:season:episode` ids); [] on error. Cached per season. */
function fetchTmdbSeason(tmdbTvId: string, imdbId: string, season: number, fallbackThumb: string): Promise<Episode[]> {
  const key = `${tmdbTvId}:${season}`;
  const hit = seasonCache.get(key);
  if (hit) return hit;
  const p = desktopApi
    .tmdb<{ episodes?: unknown }>(`episodes:${tmdbTvId}:${season}`)
    .then((res) => mapTmdbEpisodes(imdbId, season, res?.episodes, fallbackThumb))
    .catch(() => [] as Episode[])
    .then((eps) => {
      if (eps.length === 0) seasonCache.delete(key);
      return eps;
    });
  seasonCache.set(key, p);
  return p;
}

/**
 * Episodes of `season` for a title whose detail came from TMDB (`detail.tmdbTvId`); the
 * detail screen calls it when the season selector changes and to prefetch the next season.
 */
export async function loadSeasonEpisodes(detail: TitleDetail, season: number): Promise<Episode[]> {
  const imdb = imdbIdOf(detail.item);
  if (!detail.tmdbTvId || !imdb || !detail.seasons.includes(season)) return [];
  return fetchTmdbSeason(detail.tmdbTvId, imdb, season, detail.item.backdrop);
}

/**
 * Title detail. `tt…` ids: TMDB through the core first (Spanish text, cast, director, runtime,
 * related; episodes per season, the preferred one first), Cinemeta + `localize.ts` as fallback.
 * `kitsu:` ids keep the Anime Kitsu path.
 */
export async function loadTitleDetail(item: MediaItem, preferredSeason?: number): Promise<TitleDetail> {
  const imdb = imdbIdOf(item);
  if (imdb && !item.id.replace(/^stremio:/, '').startsWith('kitsu:')) {
    const fromTmdb = await loadTmdbTitleDetail(item, imdb, preferredSeason);
    if (fromTmdb) return fromTmdb;
  }
  return loadFallbackTitleDetail(item);
}

async function loadFallbackRelated(
  item: MediaItem,
  reqType: 'movie' | 'series' | 'anime',
  metaImdbId?: string,
): Promise<MediaItem[]> {
  const isAnime = Boolean(item.isAnime || item.type === 'anime' || reqType === 'anime');
  const normTitle = item.title.trim().toLowerCase();
  const keep = (x: MediaItem | null): x is MediaItem =>
    x !== null && x.id !== item.id && (!normTitle || x.title.trim().toLowerCase() !== normTitle);

  if (isAnime) {
    // Kitsu items often expose an IMDb id: borrow TMDB's related list when available.
    if (metaImdbId && /^tt\d{5,}$/.test(metaImdbId) && Date.now() >= coreUnavailableUntil) {
      const mapped = mapTmdbDetail(item, await fetchTmdbDetail(metaImdbId));
      if (mapped && mapped.related.length > 0) return mapped.related.filter(keep).slice(0, 16);
    }
    const coreAnime = await fetchCoreList('anime:popular');
    const fromCore = coreAnime.filter(keep).slice(0, 16);
    if (fromCore.length > 0) return fromCore;

    const primaryGenre = item.genres.find((g) => !/^(animation|animaci[oó]n|anime)$/i.test(g));
    const url = primaryGenre
      ? `https://anime-kitsu.strem.fun/catalog/anime/kitsu-anime-popular/genre=${encodeURIComponent(primaryGenre)}.json`
      : 'https://anime-kitsu.strem.fun/catalog/anime/kitsu-anime-popular.json';
    const rel = await getJson(url);
    const rMetas = Array.isArray(rel?.metas) ? (rel.metas as Array<Record<string, unknown>>) : [];
    return rMetas.map((m) => parseMetaSummary(m, true)).filter(keep).slice(0, 16);
  }

  const primaryGenre = item.genres.find((g) => g.toLowerCase() !== 'animation');
  if (!primaryGenre) return [];
  const rel = await getJson(
    `https://v3-cinemeta.strem.io/catalog/${reqType}/top/genre=${encodeURIComponent(primaryGenre)}.json`,
  );
  const rMetas = Array.isArray(rel?.metas) ? (rel.metas as Array<Record<string, unknown>>) : [];
  return rMetas.map((m) => parseMetaSummary(m, false)).filter(keep).slice(0, 16);
}

async function loadTmdbTitleDetail(item: MediaItem, imdb: string, preferredSeason?: number): Promise<TitleDetail | null> {
  if (Date.now() < coreUnavailableUntil) return null;
  const mapped = mapTmdbDetail(item, await fetchTmdbDetail(imdb, item.type !== 'movie' ? 'tv' : undefined));
  if (!mapped) return null;
  const related =
    mapped.related.length > 0
      ? mapped.related
      : await loadFallbackRelated(mapped.item, mapped.item.isAnime ? 'anime' : mapped.isTv ? 'series' : 'movie');
  if (!mapped.isTv) return { item: mapped.item, episodes: [], seasons: [], related };

  const seasons = mapped.seasons;
  const first = preferredSeason && seasons.includes(preferredSeason) ? preferredSeason : seasons[0];
  const episodes =
    mapped.tmdbId && first !== undefined ? await fetchTmdbSeason(mapped.tmdbId, imdb, first, mapped.item.backdrop) : [];
  if (episodes.length > 0) {
    return { item: mapped.item, episodes, seasons, related, tmdbTvId: mapped.tmdbId };
  }
  // TMDB text but no episode list: keep the Spanish detail, take the episodes from Cinemeta.
  const fallback = await loadFallbackTitleDetail(mapped.item);
  return { ...fallback, item: mapped.item, related: related.length > 0 ? related : fallback.related };
}

/** Hidden fallback: Cinemeta (or Anime Kitsu for `kitsu:` ids) + Spanish text from `localize.ts`. */
async function loadFallbackTitleDetail(item: MediaItem): Promise<TitleDetail> {
  const rawId = item.id.replace(/^stremio:/, '');
  const isKitsu = rawId.startsWith('kitsu:') || (item.isAnime && !imdbIdOf(item));
  const base = isKitsu ? 'https://anime-kitsu.strem.fun' : 'https://v3-cinemeta.strem.io';
  const reqType = isKitsu ? 'anime' : item.type === 'movie' ? 'movie' : 'series';

  // Spanish title/synopsis (TMDB es-MX → es-ES) fetched in parallel with the Cinemeta meta.
  const esPromise = spanishInfo(imdbIdOf(item));
  const data = await getJson(`${base}/meta/${reqType}/${encodeURIComponent(rawId)}.json`);
  const meta = (data?.meta as Record<string, unknown> | undefined) || null;

  const metaImdbId = typeof meta?.imdb_id === 'string' && /^tt\d+$/.test(meta.imdb_id.trim()) ? meta.imdb_id.trim() : undefined;
  const resolvedRawId = isKitsu && metaImdbId ? metaImdbId : rawId;

  const enrichedBase: MediaItem = meta
    ? {
        ...item,
        id: isKitsu && metaImdbId ? `stremio:${metaImdbId}` : item.id,
        title: String(meta.name || item.title),
        year: String(meta.releaseInfo || meta.year || item.year).slice(0, 4),
        score: String(meta.imdbRating || item.score),
        duration: String(meta.runtime || item.duration),
        genres: Array.isArray(meta.genres) && meta.genres.length > 0 ? (meta.genres as string[]) : item.genres,
        synopsis: String(meta.description || item.synopsis),
        poster: String(meta.poster || item.poster),
        backdrop: String(meta.background || item.backdrop || item.poster),
        logo: String(meta.logo || item.logo || ''),
        cast: Array.isArray(meta.cast) ? (meta.cast as string[]).slice(0, 8) : item.cast,
        director: Array.isArray(meta.director) ? (meta.director as string[]).join(', ') : item.director,
      }
    : item;
  const es = await esPromise;
  // Cinemeta's English text is only the fallback: never let it override the localized one.
  const enriched = applySpanish(enrichedBase, es);

  const videos = Array.isArray(meta?.videos) ? (meta.videos as Array<Record<string, unknown>>) : [];
  const rawEpisodes: Episode[] = videos
    .map((v): Episode | null => {
      const season = Number(v.season ?? 1);
      const num = Number(v.episode ?? v.number ?? 0);
      if (!Number.isFinite(season) || season <= 0 || !Number.isFinite(num) || num <= 0) return null;
      return {
        id: isKitsu && metaImdbId ? `${metaImdbId}:${season}:${num}` : String(v.id || `${resolvedRawId}:${season}:${num}`),
        season,
        number: num,
        title: String(v.title || v.name || `Episodio ${num}`),
        overview: String(v.overview || v.description || ''),
        thumbnail: String(v.thumbnail || enriched.backdrop),
        released: String(v.released || '').slice(0, 10),
      };
    })
    .filter((e): e is Episode => e !== null)
    .sort((a, b) => (a.season !== b.season ? a.season - b.season : a.number - b.number));
  const episodes = await localizeEpisodes(es, rawEpisodes);

  const seasons = Array.from(new Set(episodes.map((e) => e.season))).sort((a, b) => a - b);

  // Related titles ("Quizás te guste")
  const related = await loadFallbackRelated(enriched, reqType, metaImdbId);

  return { item: enriched, episodes: episodes.map((e, i) => sanitizeEpisode(e, i)), seasons, related };
}

export type StremioStream = Partial<StreamSource> & Pick<StreamSource, 'id' | 'addonId' | 'addonName'>;

/** Slow scrapers (AnimES, etc.) get room to answer; progressive delivery hides the wait. */
const STREAM_TIMEOUT_MS = 20_000;

export async function fetchStremioStreams(
  item: MediaItem,
  episode: Episode | null,
  plugins: InstalledPlugin[],
  onPluginResult?: (plugin: InstalledPlugin, streams: StremioStream[]) => void,
): Promise<StremioStream[]> {
  const rawId = item.id.replace(/^stremio:/, '');
  const streamId = episode
    ? episode.id.includes(':')
      ? episode.id
      : `${rawId}:${episode.season}:${episode.number}`
    : rawId;
  // An anime movie (type === 'anime', episode === null, tt... id) must query /stream/movie/, not /stream/series/.
  const reqType = episode !== null || rawId.startsWith('kitsu:') ? 'series' : 'movie';
  const encId = encodeURIComponent(streamId);

  const isDirectSource = (url: string) => /^magnet:\?/i.test(url) || /^https?:\/\/.+\.(mp4|mkv|webm|avi|mov|m4v|ts|m3u8)(\?|#|$)/i.test(url);
  const streamPlugins = plugins.filter(
    (p) => !p.disabled && p.kind === 'stremio' && p.hasStream && (p.baseUrl || isDirectSource(p.url)),
  );
  const batches = await Promise.all(
    streamPlugins.map(async (plugin) => {
      if (!plugin.baseUrl && isDirectSource(plugin.url)) {
        const url = plugin.url;
        const isMagnet = /^magnet:\?/i.test(url);
        const infoHash = (isMagnet ? /btih:([a-fA-F0-9]{40}|[a-zA-Z2-7]{32})/i.exec(url)?.[1] : '') || '';
        const rows: StremioStream[] = [{
          id: `${plugin.id}_direct`,
          addonId: plugin.id,
          addonName: plugin.name,
          name: plugin.name,
          title: isMagnet ? 'Magnet directo' : 'Enlace directo',
          url: isMagnet ? '' : url,
          infoHash,
          filename: '',
          trackers: [] as string[],
          headers: {} as Record<string, string>,
        }];
        onPluginResult?.(plugin, rows);
        return rows;
      }
      // No Promise.race: getJson aborts its own request, so slow addons can't starve the fast ones
      // and the partial answers are published as each plugin lands.
      const data = await getJson(`${plugin.baseUrl}/stream/${reqType}/${encId}.json`, 3 * 60_000, STREAM_TIMEOUT_MS);
      const arr = Array.isArray(data?.streams) ? (data.streams as Array<Record<string, unknown>>) : [];
      const rows: StremioStream[] = arr
        .map((s, idx) => {
          const url = String(s.url || '');
          const infoHash = String(s.infoHash || '');
          if (!url && !infoHash) return null;
          const bh = (s.behaviorHints as Record<string, unknown> | undefined) || {};
          const ph = (bh.proxyHeaders as Record<string, unknown> | undefined) || {};
          const reqHdrs = (ph.request as Record<string, string> | undefined) || {};
          const trackers = Array.isArray(s.sources)
            ? (s.sources as string[]).filter((x) => typeof x === 'string' && x.startsWith('tracker:')).map((x) => x.slice(8))
            : [];
          return {
            id: `${plugin.id}_${infoHash || idx}_${idx}`,
            addonId: plugin.id,
            addonName: plugin.name,
            name: String(s.name || plugin.name),
            title: String(s.title || s.description || ''),
            url,
            infoHash,
            fileIdx: typeof s.fileIdx === 'number' ? s.fileIdx : undefined,
            filename: String(bh.filename || ''),
            trackers,
            headers: reqHdrs,
          };
        })
        .filter((x): x is NonNullable<typeof x> => x !== null);
      if (rows.length > 0) onPluginResult?.(plugin, rows);
      return rows;
    }),
  );

  return batches.flat();
}

/**
 * External subtitles in display order: embedded/local are added by the player, then
 * OpenSubtitles (and other subtitle plugins) and The Subtitle Database. SubDL is not
 * queried: it needs a private API key. `releaseName` is the active source's file name,
 * used by the core for an exact `by-releasename` lookup.
 */
export async function fetchExternalSubtitles(
  item: MediaItem,
  episode: Episode | null,
  plugins: InstalledPlugin[],
  onPartial?: (subs: ExternalSubtitle[]) => void,
  releaseName = '',
): Promise<ExternalSubtitle[]> {
  const rawId = item.id.replace(/^stremio:/, '');
  const subId = episode
    ? episode.id.includes(':')
      ? episode.id
      : `${rawId}:${episode.season}:${episode.number}`
    : rawId;
  const reqType = episode !== null ? 'series' : 'movie';
  const encId = encodeURIComponent(subId);

  const subPlugins = plugins.filter((p) => !p.disabled && p.kind === 'stremio' && p.hasSubtitles && p.baseUrl);
  const pluginBatches = Promise.all(
    subPlugins.map(async (plugin) => {
      const data = await getJson(`${plugin.baseUrl}/subtitles/${reqType}/${encId}.json`, 15 * 60_000);
      const arr = Array.isArray(data?.subtitles) ? (data.subtitles as Array<Record<string, unknown>>) : [];
      const isOpenSubs = plugin.builtin && /opensubtitles/i.test(plugin.baseUrl);
      return arr
        .map((s, idx): ExternalSubtitle | null => {
          const url = String(s.url || '');
          if (!url.startsWith('http')) return null;
          const lang = String(s.lang || '').toLowerCase();
          const fpsMilli = Number(s.fpsMilli);
          const release = String(s.movieReleaseName || s.subtitleFileName || '').trim();
          return {
            id: `${plugin.id}_${idx}`,
            url,
            lang,
            label: release ? `${langName(lang)} · ${release.slice(0, 60)}` : langName(lang),
            // The bundled plugin is shown as the subtitle service, never as a plugin.
            source: isOpenSubs ? 'OpenSubtitles' : plugin.name,
            origin: isOpenSubs ? 'opensubtitles' : 'plugin',
            release,
            fps: Number.isFinite(fpsMilli) && fpsMilli > 0 ? fpsMilli / 1000 : undefined,
          };
        })
        .filter((x): x is ExternalSubtitle => x !== null);
    }),
  );
  const tsdb = fetchTsdbSubtitles(item, episode, releaseName);

  const seen = new Set<string>();
  const unique = (list: ExternalSubtitle[]) =>
    list.filter((s) => {
      if (seen.has(s.url)) return false;
      seen.add(s.url);
      return true;
    });
  // Each source keeps its best entries so a long OpenSubtitles list never hides TSDB.
  const fromPlugins = orderSubtitles(unique((await pluginBatches).flat())).slice(0, 24);
  if (onPartial && fromPlugins.length > 0) onPartial(fromPlugins);
  const fromTsdb = orderSubtitles(unique(await tsdb)).slice(0, 12);
  return orderSubtitles([...fromPlugins, ...fromTsdb]);
}

/** The Subtitle Database through the core (`tsdbSearch`); [] when it has nothing. */
async function fetchTsdbSubtitles(
  item: MediaItem,
  episode: Episode | null,
  releaseName: string,
): Promise<ExternalSubtitle[]> {
  const imdbId = imdbIdOf(item);
  if (!imdbId) return [];
  try {
    const params: Record<string, unknown> = {
      imdbId,
      kind: item.type === 'movie' ? 'movie' : 'series',
      release: looksLikeRelease(releaseName) ? releaseName.trim() : '',
    };
    if (episode && item.type !== 'movie') {
      params.season = episode.season;
      params.episode = episode.number;
    }
    const res = await desktopApi.service<{
      available?: boolean;
      subtitles?: Array<{
        id?: string;
        url?: string;
        lang?: string;
        label?: string;
        release?: string;
        fps?: number;
        durationSec?: number;
      }>;
    }>('tsdbSearch', params);
    if (!res || res.available === false || !Array.isArray(res.subtitles)) return [];
    return res.subtitles
      .map((s, idx): ExternalSubtitle | null => {
        const url = String(s?.url || '');
        if (!/^https?:\/\//i.test(url)) return null;
        const lang = String(s.lang || '').toLowerCase();
        const release = String(s.release || '').trim();
        return {
          id: String(s.id || `tsdb_${idx}`),
          url,
          lang,
          label: String(s.label || '').trim() || langName(lang),
          source: 'The Subtitle DB',
          origin: 'tsdb',
          release,
          fps: Number.isFinite(Number(s.fps)) && Number(s.fps) > 0 ? Number(s.fps) : undefined,
          durationSec:
            Number.isFinite(Number(s.durationSec)) && Number(s.durationSec) > 0 ? Number(s.durationSec) : undefined,
        };
      })
      .filter((x): x is ExternalSubtitle => x !== null);
  } catch {
    return [];
  }
}

export async function searchAllCatalogs(
  query: string,
  kidsOnly: boolean,
  onPartial?: (items: MediaItem[]) => void,
): Promise<MediaItem[]> {
  const clean = query.trim();
  if (clean.length < 2) return [];

  const urlsFor = (q: string): Array<{ url: string; anime: boolean }> => {
    const enc = encodeURIComponent(q);
    const out = [
      { url: `https://v3-cinemeta.strem.io/catalog/movie/top/search=${enc}.json`, anime: false },
      { url: `https://v3-cinemeta.strem.io/catalog/series/top/search=${enc}.json`, anime: false },
    ];
    if (!kidsOnly) {
      out.push({ url: `https://anime-kitsu.strem.fun/catalog/anime/kitsu-anime-trending/search=${enc}.json`, anime: true });
    }
    return out;
  };
  const fetchBatch = (list: Array<{ url: string; anime: boolean }>) =>
    Promise.all(
      list.map(async ({ url, anime }) => {
        const data = await getJson(url, 5 * 60_000);
        const metas = Array.isArray(data?.metas) ? (data.metas as Array<Record<string, unknown>>) : [];
        return metas.map((m) => parseMetaSummary(m, anime)).filter((x): x is MediaItem => x !== null);
      }),
    ).then((b) => b.flat());

  // 100 % TMDB search (via the core): real titles in Spanish with working posters, exact
  // movie/series types, `isAnime` flag, and IMDb ids (no Kitsu duplicates or Japanese romaji).
  // Cinemeta is only the fallback when TMDB is unavailable or finds nothing.
  const found = await desktopApi
    .tmdb<{ items?: Array<Record<string, unknown>> }>(`find:${clean}`)
    .then((r) => (r?.items || []).map((x) => kidsTmdbItem(x)).filter((x): x is MediaItem => x !== null))
    .catch(() => [] as MediaItem[]);
  if (found.length > 0) {
    return rankSearchResults(found, clean, kidsOnly);
  }

  // Fallback: Cinemeta (movies + series), without entries that have no artwork.
  const basePromise = fetchBatch(urlsFor(clean).filter((u) => !u.anime)).then((list) => list.filter((it) => Boolean(it.poster)));
  const tmdbPromise = desktopApi
    .tmdb<{ items?: Array<{ originalTitle?: string }> }>(`search:${clean}`)
    .then((tmdb) => {
      const hit = (tmdb?.items || []).slice(0, 2).find(
        (h) => h.originalTitle && h.originalTitle.toLowerCase() !== clean.toLowerCase(),
      );
      return hit?.originalTitle || '';
    })
    .catch(() => ''); /* TMDB optional */

  const base = await basePromise;
  const rank = (all: MediaItem[]) => rankSearchResults(all, clean, kidsOnly);
  const original = await Promise.race([
    tmdbPromise,
    // Show the direct hits first when TMDB is slower than Cinemeta.
    new Promise<null>((r) => setTimeout(() => r(null), 0)),
  ]);
  if (original === null && onPartial) onPartial(rank(base));
  const alt = original === null ? await tmdbPromise : original;
  if (!alt) return rank(base);
  const extra = (await fetchBatch(urlsFor(alt))).filter((it) => Boolean(it.poster));
  return rank([...base, ...extra]);
}

function rankSearchResults(all: MediaItem[], clean: string, kidsOnly: boolean): MediaItem[] {
  const allowed = kidsOnly
    ? all.filter((it) => it.genres.some((g) => g.toLowerCase() === 'family') || kidsApprovedIds.has(it.id))
    : all;
  // Text match first, then newest first (owner rule).
  return orderSearchResults(allowed, clean).slice(0, 60);
}

/** A real scene/file name, not a generic `stream.mp4` or a UI label like "Xuper · 720p". */
function looksLikeRelease(name: string): boolean {
  const value = name || '';
  const episodeOrYear = /\b(?:s\d{1,2}e\d{1,3}|(?:19|20)\d{2})\b/i.test(value);
  const quality = /\b(?:2160p|1080p|720p|480p)\b/i.test(value);
  const source = /\b(?:web[- ]?dl|webrip|bluray|brrip|hdtv|x264|x265|hevc)\b/i.test(value);
  return episodeOrYear || (quality && source);
}

function langName(code: string): string {
  if (code === 'spn') return 'Español (España)';
  if (isLatamSpanish(code)) return 'Español latino';
  if (code.startsWith('spa') || code === 'es' || code.startsWith('es-')) return 'Español';
  if (code.startsWith('eng') || code === 'en') return 'Inglés';
  if (code.startsWith('por') || code === 'pt') return 'Portugués';
  if (code.startsWith('fre') || code === 'fr') return 'Francés';
  if (code.startsWith('ita') || code === 'it') return 'Italiano';
  if (code.startsWith('ger') || code === 'de') return 'Alemán';
  if (code.startsWith('jpn') || code === 'ja') return 'Japonés';
  const extra: Record<string, string> = {
    pob: 'Portugués (Brasil)', 'pt-br': 'Portugués (Brasil)', dan: 'Danés', da: 'Danés', tur: 'Turco', tr: 'Turco',
    ara: 'Árabe', ar: 'Árabe', rus: 'Ruso', ru: 'Ruso', chi: 'Chino', zho: 'Chino', zh: 'Chino', kor: 'Coreano',
    ko: 'Coreano', dut: 'Neerlandés', nld: 'Neerlandés', nl: 'Neerlandés', pol: 'Polaco', pl: 'Polaco', swe: 'Sueco',
    sv: 'Sueco', nor: 'Noruego', no: 'Noruego', fin: 'Finés', fi: 'Finés', gre: 'Griego', ell: 'Griego', el: 'Griego',
    heb: 'Hebreo', he: 'Hebreo', hun: 'Húngaro', hu: 'Húngaro', cze: 'Checo', ces: 'Checo', cs: 'Checo',
    rum: 'Rumano', ron: 'Rumano', ro: 'Rumano', hrv: 'Croata', hr: 'Croata', srp: 'Serbio', sr: 'Serbio',
    bul: 'Búlgaro', bg: 'Búlgaro', ukr: 'Ucraniano', uk: 'Ucraniano', vie: 'Vietnamita', vi: 'Vietnamita',
    tha: 'Tailandés', th: 'Tailandés', ind: 'Indonesio', id: 'Indonesio', may: 'Malayo', msa: 'Malayo',
    hin: 'Hindi', hi: 'Hindi', cat: 'Catalán', ca: 'Catalán', slv: 'Esloveno', slo: 'Eslovaco', slk: 'Eslovaco',
    per: 'Persa', fas: 'Persa', est: 'Estonio', lav: 'Letón', lit: 'Lituano', ice: 'Islandés', isl: 'Islandés',
  };
  const key = code.toLowerCase();
  if (extra[key]) return extra[key];
  return code ? code.toUpperCase() : 'Subtítulo';
}
