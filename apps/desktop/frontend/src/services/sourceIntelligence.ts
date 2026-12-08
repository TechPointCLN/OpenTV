import type { InstalledPlugin, MediaItem } from '../types/models';

export type ContentCategory = 'movie_recent' | 'movie_classic' | 'series' | 'anime' | 'kids';

export interface AddonCategoryStats {
  queries: number;
  hits: number;
  avgLatencyMs: number;
  playStarts: number;
  playSuccesses: number;
  langHits: number;
  langChecks: number;
  consecutiveFailures: number;
  cooldownUntil: number;
  cooldownLevel: number;
  updatedAt: number;
}

const STORAGE_KEY = 'opentv_source_intel_v1';
const REMOTE_HINTS_STORAGE_KEY = 'opentv_remote_source_health_v1';
const REMOTE_HINTS_URL = 'https://raw.githubusercontent.com/TechPointCLN/opentv-sources/main/source-health.json';
const REMOTE_HINTS_TTL_MS = 6 * 60 * 60_000;

export interface RemoteSourceHealth {
  version: number;
  updatedAt?: string;
  hints?: Partial<Record<ContentCategory, string[]>>;
  degraded?: string[];
  disabled?: string[];
  fetchedAt?: number;
}

let remoteHints: RemoteSourceHealth | null = null;
let remoteFetchInFlight = false;

function loadRemoteHints(): RemoteSourceHealth | null {
  if (remoteHints) return remoteHints;
  try {
    const raw = typeof localStorage !== 'undefined' ? localStorage.getItem(REMOTE_HINTS_STORAGE_KEY) : null;
    if (raw) {
      const parsed = JSON.parse(raw) as RemoteSourceHealth;
      if (parsed && typeof parsed === 'object') {
        remoteHints = parsed;
        return remoteHints;
      }
    }
  } catch {
    // Ignore corrupt cache.
  }
  return null;
}

/**
 * Stale-While-Revalidate background refresh of `config/source-health.json` (0 ms startup delay).
 * Never blocks UI or playback; silently updates local cache every 6 h.
 */
export function refreshRemoteSourceHealth(now = Date.now()): void {
  if (remoteFetchInFlight || typeof fetch !== 'function') return;
  const cached = loadRemoteHints();
  if (cached?.fetchedAt && now - cached.fetchedAt < REMOTE_HINTS_TTL_MS) return;
  remoteFetchInFlight = true;
  const ctrl = typeof AbortController !== 'undefined' ? new AbortController() : null;
  const timer = setTimeout(() => ctrl?.abort(), 4000);
  void fetch(REMOTE_HINTS_URL, { signal: ctrl?.signal, cache: 'no-cache' })
    .then((r) => (r.ok ? r.json() : null))
    .then((data) => {
      if (data && typeof data === 'object' && typeof data.version === 'number') {
        remoteHints = { ...(data as RemoteSourceHealth), fetchedAt: Date.now() };
        try {
          if (typeof localStorage !== 'undefined') {
            localStorage.setItem(REMOTE_HINTS_STORAGE_KEY, JSON.stringify(remoteHints));
          }
        } catch {
          // Ignore quota errors.
        }
      }
    })
    .catch(() => {
      // Offline or GitHub unreachable: silently keep local cache + device learning.
    })
    .finally(() => {
      clearTimeout(timer);
      remoteFetchInFlight = false;
    });
}

function remoteHintAdjustment(addonId: string, category: ContentCategory): number {
  const h = loadRemoteHints();
  if (!h) return 0;
  const low = addonId.toLowerCase();
  if (h.disabled?.some((d) => low.includes(d.toLowerCase()))) return -90;
  if (h.degraded?.some((d) => low.includes(d.toLowerCase()))) return -35;
  const list = h.hints?.[category];
  if (!list || list.length === 0) return 0;
  const idx = list.findIndex((slug) => low.includes(slug.toLowerCase()));
  if (idx === -1) return 0;
  return Math.max(4, 24 - idx * 5);
}

type StoreMap = Record<string, AddonCategoryStats>;

let memStore: StoreMap | null = null;
let saveTimer: ReturnType<typeof setTimeout> | null = null;

function keyOf(addonId: string, category: ContentCategory): string {
  return `${addonId}::${category}`;
}

function emptyStats(): AddonCategoryStats {
  return {
    queries: 0,
    hits: 0,
    avgLatencyMs: 0,
    playStarts: 0,
    playSuccesses: 0,
    langHits: 0,
    langChecks: 0,
    consecutiveFailures: 0,
    cooldownUntil: 0,
    cooldownLevel: 0,
    updatedAt: 0,
  };
}

function loadStore(): StoreMap {
  if (memStore) return memStore;
  try {
    const raw = typeof localStorage !== 'undefined' ? localStorage.getItem(STORAGE_KEY) : null;
    if (raw) {
      const parsed = JSON.parse(raw);
      if (parsed && typeof parsed === 'object') {
        memStore = parsed as StoreMap;
        return memStore;
      }
    }
  } catch {
    // Ignore corrupt or unavailable storage.
  }
  memStore = {};
  return memStore;
}

/** Classifies a title into one of the 5 routing buckets. */
export function classifyTitle(
  item: Partial<Pick<MediaItem, 'type' | 'isAnime' | 'year' | 'genres'>>,
  nowYear = new Date().getFullYear(),
): ContentCategory {
  if (item.isAnime || item.type === 'anime') return 'anime';
  const genres = item.genres ?? [];
  if (genres.some((g) => /^(kids|infantil)$/i.test(g.trim()))) return 'kids';
  if (item.type === 'series') return 'series';
  const year = parseInt(String(item.year || '').slice(0, 4), 10);
  if (Number.isFinite(year) && year >= nowYear - 3) return 'movie_recent';
  return 'movie_classic';
}

export function getAddonStats(addonId: string, category: ContentCategory): AddonCategoryStats {
  const store = loadStore();
  return store[keyOf(addonId, category)] ?? emptyStats();
}

export function isInCooldown(_addonId: string, _category: ContentCategory, _now = Date.now()): boolean {
  return false;
}

export function recordQueryOutcome(
  _addonId: string,
  _category: ContentCategory,
  _outcome: {
    foundCount: number;
    latencyMs: number;
    matchedPrefLang?: boolean;
    failed?: boolean;
    now?: number;
  },
): void {
  // Adaptive local learning disabled: curated priority order is always deterministic.
}

export function recordPlayOutcome(
  _addonId: string,
  _category: ContentCategory,
  _success: boolean,
  _now = Date.now(),
): void {
  // Adaptive local learning disabled: curated priority order is always deterministic.
}

/**
 * Priority score used to order JS plugins into search waves.
 * Higher = queried earlier (Wave 1). Untested plugins receive a neutral-high exploration score
 * so newly installed sources get a fair chance to prove themselves.
 */
const ANIME_ONLY_RE = /\banime|animestv|animeav1|tioanime/i;

/** True for anime-specialized JS plugins that should only run on anime titles. */
export function isAnimeOnlyPlugin(p: Pick<InstalledPlugin, 'id' | 'name'>): boolean {
  return ANIME_ONLY_RE.test(`${p.id || ''} ${p.name || ''}`);
}

/**
 * Curated priority boost for the recommended core sources:
 * - Movies / Series / Kids: Xuper TV #1 (if installed), then FuentesTV.
 * - Anime: Xuper TV #1, then AnimesTV, then FuentesTV.
 */
function recommendedWaveBoost(addonId: string, category: ContentCategory): number {
  const id = (addonId || '').toLowerCase();
  if (category === 'anime') {
    if (id.includes('xuper')) return 70;
    if (id.includes('animestv') || id.includes('anime')) return 55;
    if (id.includes('fuentestv')) return 20;
    return 0;
  }
  if (id.includes('xuper')) return 60;
  if (id.includes('fuentestv')) return 50;
  return 0;
}

export function pluginPriorityScore(addonId: string, category: ContentCategory, _now = Date.now()): number {
  const remoteAdj = remoteHintAdjustment(addonId, category);
  const recBoost = recommendedWaveBoost(addonId, category);
  return 55 + recBoost + Math.min(0, remoteAdj);
}

/**
 * Adaptive local learning disabled: curated priority order in SourceRanker governs ordering.
 */
export function intelligenceScoreBonus(_addonId: string, _category: ContentCategory, _now = Date.now()): number {
  return 0;
}

export interface PluginWaves {
  wave1: InstalledPlugin[];
  wave2: InstalledPlugin[];
  wave3: InstalledPlugin[];
  skipped: InstalledPlugin[];
}

/**
 * Splits active JS plugins into progressive waves ordered by adaptive priority.
 * Never skips every plugin: if all are in cooldown, the least-recently-failed ones are promoted.
 */
export function planPluginWaves(
  jsPlugins: InstalledPlugin[],
  category: ContentCategory,
  opts: { ignoreCooldown?: boolean; wave1Size?: number; wave2Size?: number; now?: number } = {},
): PluginWaves {
  const now = opts.now ?? Date.now();
  const wave1Size = opts.wave1Size ?? 2;
  const wave2Size = opts.wave2Size ?? 2;

  const eligible: InstalledPlugin[] = [];
  const skipped: InstalledPlugin[] = [];

  for (const p of jsPlugins) {
    // Anime-only sources (e.g. AnimesTV) never run on non-anime movies, series, or kids titles.
    if (category !== 'anime' && isAnimeOnlyPlugin(p)) continue;
    if (!opts.ignoreCooldown && isInCooldown(p.id, category, now)) {
      skipped.push(p);
    } else {
      eligible.push(p);
    }
  }

  // Never leave zero plugins if the user has active ones installed.
  const pool = eligible.length > 0 ? eligible : [...skipped];
  const finalSkipped = eligible.length > 0 ? skipped : [];

  const sorted = [...pool].sort(
    (a, b) => pluginPriorityScore(b.id, category, now) - pluginPriorityScore(a.id, category, now),
  );

  return {
    wave1: sorted.slice(0, wave1Size),
    wave2: sorted.slice(wave1Size, wave1Size + wave2Size),
    wave3: sorted.slice(wave1Size + wave2Size),
    skipped: finalSkipped,
  };
}

/** Resets all learned stats (used by tests and optional user reset). */
export function resetSourceIntelligence(): void {
  memStore = {};
  remoteHints = null;
  if (saveTimer) {
    clearTimeout(saveTimer);
    saveTimer = null;
  }
  try {
    if (typeof localStorage !== 'undefined') {
      localStorage.removeItem(STORAGE_KEY);
      localStorage.removeItem(REMOTE_HINTS_STORAGE_KEY);
    }
  } catch {
    // Ignore storage errors.
  }
}
