/**
 * Persistent cache of JS plugin sources (`kino-plugin.json` + entry script) across app
 * launches, so a plugin's sandbox can start right away with the last known code while the
 * runner revalidates it in the background (stale-while-revalidate).
 *
 * Stored in IndexedDB (NOT localStorage: the app store and catalog cache live there and
 * must never hit the quota because of plugin code). Every access is wrapped so a blocked,
 * cleared or broken database simply behaves as an empty cache.
 *
 * Integrity: each record is keyed by the plugin repo base, remembers the exact code URL
 * it was downloaded from and a SHA-256 of the code; a record that does not match the
 * requested base, has a code URL outside it, or whose hash differs is discarded on read.
 * The code is only ever handed to the existing isolated sandbox path.
 * Mirrors `apps/android/.../core/jsplugins/JsPluginCodeCache.kt`.
 */
import { sha256Hex } from './jsPluginSecurity';

/** Total persisted code (characters) before the oldest records are evicted. */
export const MAX_PERSISTED_CODE_CHARS = 4 * 1024 * 1024;
/** Same per-plugin ceiling as the runner. */
export const MAX_CACHED_PLUGIN_CODE = 512 * 1024;

export interface PersistedPluginSource {
  /** Plugin repo base (record key). */
  base: string;
  /** Exact URL the code was downloaded from (`<base>/<entry>`). */
  codeUrl: string;
  code: string;
  manifest: Record<string, unknown>;
  /** Lower-case hex SHA-256 of `code`. */
  sha256: string;
  savedAt: number;
}

export interface PluginCodeStore {
  get(base: string): Promise<PersistedPluginSource | null>;
  put(record: PersistedPluginSource): Promise<void>;
  remove(base: string): Promise<void>;
  clear?(): Promise<void>;
}

/** The manifest's entry script, or `plugin.js` when missing or unsafe. */
export function pluginEntry(manifest: Record<string, unknown>): string {
  const entry = manifest.entry;
  return typeof entry === 'string' && /^[A-Za-z0-9_./-]{1,80}\.js$/.test(entry) && !entry.includes('..')
    ? entry
    : 'plugin.js';
}

export function pluginCodeUrl(base: string, manifest: Record<string, unknown>): string {
  return `${base}/${pluginEntry(manifest)}`;
}

/** Builds a record (hashing the code) ready to persist. */
export async function makePersistedSource(
  base: string,
  codeUrl: string,
  code: string,
  manifest: Record<string, unknown>,
  now = Date.now(),
): Promise<PersistedPluginSource> {
  return { base, codeUrl, code, manifest, sha256: await sha256Hex(code), savedAt: now };
}

/** True when `record` is a well-formed, untampered copy of `base`'s code. */
export async function verifyPersistedSource(record: unknown, base: string): Promise<boolean> {
  if (!record || typeof record !== 'object') return false;
  const r = record as Partial<PersistedPluginSource>;
  if (r.base !== base || typeof r.codeUrl !== 'string' || !r.codeUrl.startsWith(`${base}/`)) return false;
  if (typeof r.code !== 'string' || !r.code || r.code.length > MAX_CACHED_PLUGIN_CODE) return false;
  if (!r.manifest || typeof r.manifest !== 'object' || Array.isArray(r.manifest)) return false;
  if (r.codeUrl !== pluginCodeUrl(base, r.manifest as Record<string, unknown>)) return false;
  if (typeof r.sha256 !== 'string' || !/^[0-9a-f]{64}$/.test(r.sha256)) return false;
  try {
    return (await sha256Hex(r.code)) === r.sha256;
  } catch {
    return false;
  }
}

/**
 * Keys to delete so that, after storing `incoming`, the total stays within `cap`:
 * oldest records first; the record being replaced is never counted.
 */
export function planEviction(
  existing: Array<{ base: string; size: number; savedAt: number }>,
  incoming: { base: string; size: number },
  cap = MAX_PERSISTED_CODE_CHARS,
): string[] {
  const others = existing.filter((e) => e.base !== incoming.base).sort((a, b) => a.savedAt - b.savedAt);
  let total = incoming.size + others.reduce((acc, e) => acc + e.size, 0);
  const out: string[] = [];
  for (const e of others) {
    if (total <= cap) break;
    out.push(e.base);
    total -= e.size;
  }
  return out;
}

/** Plain in-memory store (tests, and the fallback shape of the IndexedDB store). */
export class MemoryPluginCodeStore implements PluginCodeStore {
  readonly records = new Map<string, PersistedPluginSource>();
  constructor(private readonly cap = MAX_PERSISTED_CODE_CHARS) {}

  async get(base: string): Promise<PersistedPluginSource | null> {
    return this.records.get(base) ?? null;
  }

  async put(record: PersistedPluginSource): Promise<void> {
    const existing = [...this.records.values()].map((r) => ({ base: r.base, size: r.code.length, savedAt: r.savedAt }));
    for (const base of planEviction(existing, { base: record.base, size: record.code.length }, this.cap)) {
      this.records.delete(base);
    }
    this.records.set(record.base, record);
  }

  async remove(base: string): Promise<void> {
    this.records.delete(base);
  }
}

const DB_NAME = 'opentv_plugin_code';
const DB_STORE = 'sources';

function promisify<T>(req: IDBRequest<T>): Promise<T> {
  return new Promise((resolve, reject) => {
    req.onsuccess = () => resolve(req.result);
    req.onerror = () => reject(req.error);
  });
}

/** IndexedDB-backed store; every failure degrades to "no cache". */
export class IndexedDbPluginCodeStore implements PluginCodeStore {
  private db: Promise<IDBDatabase | null> | null = null;
  constructor(
    private readonly factory: IDBFactory,
    private readonly cap = MAX_PERSISTED_CODE_CHARS,
  ) {}

  private open(): Promise<IDBDatabase | null> {
    if (!this.db) {
      this.db = new Promise<IDBDatabase | null>((resolve) => {
        try {
          const req = this.factory.open(DB_NAME, 1);
          req.onupgradeneeded = () => {
            try {
              if (!req.result.objectStoreNames.contains(DB_STORE)) req.result.createObjectStore(DB_STORE, { keyPath: 'base' });
            } catch {
              /* open fails below */
            }
          };
          req.onsuccess = () => resolve(req.result);
          req.onerror = () => resolve(null);
          req.onblocked = () => resolve(null);
        } catch {
          resolve(null);
        }
      });
    }
    return this.db;
  }

  async get(base: string): Promise<PersistedPluginSource | null> {
    try {
      const db = await this.open();
      if (!db) return null;
      const value = await promisify(db.transaction(DB_STORE, 'readonly').objectStore(DB_STORE).get(base));
      return (value as PersistedPluginSource | undefined) ?? null;
    } catch {
      return null;
    }
  }

  async put(record: PersistedPluginSource): Promise<void> {
    try {
      const db = await this.open();
      if (!db) return;
      const existing: Array<{ base: string; size: number; savedAt: number }> = [];
      await new Promise<void>((resolve, reject) => {
        const req = db.transaction(DB_STORE, 'readonly').objectStore(DB_STORE).openCursor();
        req.onerror = () => reject(req.error);
        req.onsuccess = () => {
          const cursor = req.result;
          if (!cursor) return resolve();
          const v = cursor.value as Partial<PersistedPluginSource>;
          existing.push({
            base: String(v.base || cursor.key),
            size: typeof v.code === 'string' ? v.code.length : 0,
            savedAt: Number(v.savedAt) || 0,
          });
          cursor.continue();
        };
      });
      const tx = db.transaction(DB_STORE, 'readwrite');
      const store = tx.objectStore(DB_STORE);
      for (const base of planEviction(existing, { base: record.base, size: record.code.length }, this.cap)) {
        store.delete(base);
      }
      store.put(record);
      await new Promise<void>((resolve, reject) => {
        tx.oncomplete = () => resolve();
        tx.onerror = () => reject(tx.error);
        tx.onabort = () => reject(tx.error);
      });
    } catch {
      /* quota / blocked database: the cache is only an optimisation */
    }
  }

  async remove(base: string): Promise<void> {
    try {
      const db = await this.open();
      if (!db) return;
      await promisify(db.transaction(DB_STORE, 'readwrite').objectStore(DB_STORE).delete(base));
    } catch {
      /* ignore */
    }
  }

  async clear(): Promise<void> {
    try {
      const db = await this.open();
      if (!db) return;
      await promisify(db.transaction(DB_STORE, 'readwrite').objectStore(DB_STORE).clear());
    } catch {
      /* ignore */
    }
  }
}

/** The production store, or null where IndexedDB is unavailable (tests, locked-down WebView). */
export function defaultPluginCodeStore(): PluginCodeStore | null {
  try {
    return typeof indexedDB !== 'undefined' && indexedDB ? new IndexedDbPluginCodeStore(indexedDB) : null;
  } catch {
    return null;
  }
}
