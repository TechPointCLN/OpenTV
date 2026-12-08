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
const COOLDOWN_STEPS_MS = [30 * 60_000, 2 * 60 * 60_000, 12 * 60 * 60_000];
const FAILURE_THRESHOLD = 3;
const EMA_ALPHA = 0.3;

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

function scheduleSave(): void {
  if (typeof localStorage === 'undefined') return;
  if (saveTimer) return;
  saveTimer = setTimeout(() => {
    saveTimer = null;
    try {
      if (memStore) localStorage.setItem(STORAGE_KEY, JSON.stringify(memStore));
    } catch {
      // Ignore quota errors.
    }
  }, 400);
}

/** Classifies a title into one of the 5 adaptive routing buckets. */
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

export function isInCooldown(addonId: string, category: ContentCategory, now = Date.now()): boolean {
  const st = getAddonStats(addonId, category);
  return st.cooldownUntil > now;
}

export function recordQueryOutcome(
  addonId: string,
  category: ContentCategory,
  outcome: {
    foundCount: number;
    latencyMs: number;
    matchedPrefLang?: boolean;
    failed?: boolean;
    now?: number;
  },
): void {
  if (!addonId) return;
  const now = outcome.now ?? Date.now();
  const store = loadStore();
  const k = keyOf(addonId, category);
  const st: AddonCategoryStats = { ...(store[k] ?? emptyStats()) };

  st.queries += 1;
  st.updatedAt = now;

  if (outcome.latencyMs > 0) {
    st.avgLatencyMs =
      st.avgLatencyMs <= 0
        ? outcome.latencyMs
        : Math.round(st.avgLatencyMs * (1 - EMA_ALPHA) + outcome.latencyMs * EMA_ALPHA);
  }

  if (outcome.failed) {
    st.consecutiveFailures += 1;
    if (st.consecutiveFailures >= FAILURE_THRESHOLD) {
      const idx = Math.min(st.cooldownLevel, COOLDOWN_STEPS_MS.length - 1);
      st.cooldownUntil = now + COOLDOWN_STEPS_MS[idx];
      st.cooldownLevel = Math.min(st.cooldownLevel + 1, COOLDOWN_STEPS_MS.length - 1);
    }
  } else {
    st.consecutiveFailures = 0;
    st.cooldownUntil = 0;
    st.cooldownLevel = 0;
    if (outcome.foundCount > 0) {
      st.hits += 1;
      if (outcome.matchedPrefLang !== undefined) {
        st.langChecks += 1;
        if (outcome.matchedPrefLang) st.langHits += 1;
      }
    }
  }

  store[k] = st;
  scheduleSave();
}

export function recordPlayOutcome(
  addonId: string,
  category: ContentCategory,
  success: boolean,
  now = Date.now(),
): void {
  if (!addonId) return;
  const store = loadStore();
  const k = keyOf(addonId, category);
  const st: AddonCategoryStats = { ...(store[k] ?? emptyStats()) };
  st.playStarts += 1;
  if (success) {
    st.playSuccesses += 1;
    st.consecutiveFailures = 0;
    st.cooldownUntil = 0;
    st.cooldownLevel = 0;
  } else {
    st.consecutiveFailures += 1;
    if (st.consecutiveFailures >= FAILURE_THRESHOLD) {
      const idx = Math.min(st.cooldownLevel, COOLDOWN_STEPS_MS.length - 1);
      st.cooldownUntil = now + COOLDOWN_STEPS_MS[idx];
      st.cooldownLevel = Math.min(st.cooldownLevel + 1, COOLDOWN_STEPS_MS.length - 1);
    }
  }
  st.updatedAt = now;
  store[k] = st;
  scheduleSave();
}

/**
 * Priority score used to order JS plugins into search waves.
 * Higher = queried earlier (Wave 1). Untested plugins receive a neutral-high exploration score
 * so newly installed sources get a fair chance to prove themselves.
 */
export function pluginPriorityScore(addonId: string, category: ContentCategory, now = Date.now()): number {
  const st = getAddonStats(addonId, category);
  const remoteAdj = remoteHintAdjustment(addonId, category);
  if (st.queries === 0) return 55 + remoteAdj; // Neutral exploration baseline + remote hint

  const hitRate = (st.hits + 1) / (st.queries + 2);
  const playRate = st.playStarts > 0 ? (st.playSuccesses + 1) / (st.playStarts + 2) : 0.65;
  const langRate = st.langChecks > 0 ? (st.langHits + 1) / (st.langChecks + 2) : 0.55;

  // Speed component: <= 2000 ms is great (+25), >= 12000 ms is slow (0)
  const latency = st.avgLatencyMs > 0 ? st.avgLatencyMs : 4500;
  const speedScore = Math.max(0, Math.min(25, ((12_000 - latency) / 10_000) * 25));

  // Local device learning dominates once we have >= 2 queries; remote degraded/disabled still helps immediately.
  const remoteWeight = st.queries >= 2 && remoteAdj > 0 ? 0.25 : 1;
  let score = hitRate * 35 + playRate * 30 + langRate * 20 + speedScore + remoteAdj * remoteWeight;
  if (st.consecutiveFailures > 0) score -= st.consecutiveFailures * 18;
  if (st.cooldownUntil > now) score -= 100;
  return score;
}

/**
 * Bounded bonus/penalty fed into SourceRanker so historically fast & reliable providers for
 * this content category rise naturally without overriding wrong language or CAM penalties.
 */
export function intelligenceScoreBonus(addonId: string, category: ContentCategory, now = Date.now()): number {
  const st = getAddonStats(addonId, category);
  if (st.queries === 0 && st.playStarts === 0) return 0;

  let bonus = 0;
  if (st.playStarts > 0) {
    const playRate = st.playSuccesses / st.playStarts;
    bonus += Math.round((playRate - 0.5) * 160); // -80 .. +80
  }
  if (st.queries >= 2) {
    const hitRate = st.hits / st.queries;
    bonus += Math.round((hitRate - 0.5) * 80); // -40 .. +40
  }
  if (st.avgLatencyMs > 0) {
    if (st.avgLatencyMs <= 2500) bonus += 35;
    else if (st.avgLatencyMs >= 10_000) bonus -= 40;
  }
  if (st.cooldownUntil > now) bonus -= 120;
  return Math.max(-200, Math.min(150, bonus));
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
