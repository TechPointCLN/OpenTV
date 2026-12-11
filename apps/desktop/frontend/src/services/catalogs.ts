import type { AccentDef, CommunityPlugin, InstalledPlugin, M3uPlaylist } from '../types/models';

export const ACCENTS: AccentDef[] = [
  { id: 'white', label: 'Blanco', color: '#ffffff', ink: '#0e0e11' },
  { id: 'red', label: 'Rojo', color: '#e50914', ink: '#ffffff' },
  { id: 'blue', label: 'Azul', color: '#3b82f6', ink: '#ffffff' },
  { id: 'purple', label: 'Morado', color: '#8b5cf6', ink: '#ffffff' },
  { id: 'green', label: 'Verde', color: '#22c55e', ink: '#0e0e11' },
  { id: 'amber', label: 'Ámbar', color: '#f59e0b', ink: '#0e0e11' },
];

export const CINEMETA_URL = 'https://v3-cinemeta.strem.io/manifest.json';
export const KITSU_URL = 'https://anime-kitsu.strem.fun/manifest.json';
export const OPENSUBTITLES_URL = 'https://opensubtitles-v3.strem.io/manifest.json';

export const BUILTIN_PLUGINS: InstalledPlugin[] = [
  {
    id: 'default_cinemeta',
    name: 'Cinemeta',
    url: CINEMETA_URL,
    baseUrl: 'https://v3-cinemeta.strem.io',
    kind: 'stremio',
    description: 'Catálogo oficial de películas y series',
    logo: '',
    version: '3.0',
    builtin: true,
    disabled: false,
    allowLan: false,
    hasCatalog: true,
    hasStream: false,
    hasSubtitles: false,
    hasMeta: true,
    types: ['movie', 'series'],
    catalogs: [],
  },
  {
    id: 'default_kitsu',
    name: 'Anime Kitsu',
    url: KITSU_URL,
    baseUrl: 'https://anime-kitsu.strem.fun',
    kind: 'stremio',
    description: 'Catálogo de anime en emisión, populares y mejor valorados',
    logo: '',
    version: '1.0',
    builtin: true,
    disabled: false,
    allowLan: false,
    hasCatalog: true,
    hasStream: false,
    hasSubtitles: false,
    hasMeta: true,
    types: ['anime'],
    catalogs: [],
  },
  {
    id: 'default_opensubtitles',
    name: 'OpenSubtitles v3',
    url: OPENSUBTITLES_URL,
    baseUrl: 'https://opensubtitles-v3.strem.io',
    kind: 'stremio',
    description: 'Subtítulos automáticos en español y otros idiomas',
    logo: 'https://www.strem.io/images/addons/opensubtitles-logo.png',
    version: '3.0',
    builtin: true,
    disabled: false,
    allowLan: false,
    hasCatalog: false,
    hasStream: false,
    hasSubtitles: true,
    hasMeta: false,
    types: ['movie', 'series'],
    catalogs: [],
  },
];

export function stremioBaseFromUrl(url: string): string {
  return String(url || '')
    .trim()
    .replace(/^stremio:\/\//i, 'https://')
    .split('?')[0]
    .replace(/\/manifest\.json$/i, '')
    .replace(/\/$/, '')
    .toLowerCase();
}

/**
 * Installed plugin that only serves live channels (Stremio `tv` / `channel` types).
 * It is listed under "TV en vivo" together with the M3U lists; everything else is "Películas y series".
 */
export function isLiveTvPlugin(p: { types?: string[]; hasLive?: boolean; kind?: string }): boolean {
  if (p.hasLive || p.kind === 'live-web') return true;
  const types = (p.types || []).map((t) => String(t).toLowerCase());
  return types.some((t) => t === 'tv' || t === 'channel') && !types.some((t) => t === 'movie' || t === 'series' || t === 'anime');
}

export function isBuiltinUrl(url: string): boolean {
  const base = stremioBaseFromUrl(url);
  return BUILTIN_PLUGINS.some((p) => stremioBaseFromUrl(p.url) === base);
}

const ANIMESTV_URL = 'https://raw.githubusercontent.com/TechPointCLN/opentv-sources/main/animestv/kino-plugin.json';
export const XUPER_URL = 'https://opentv-xuper-relay.opentv-xuper-relay.workers.dev/tpX9mK4vR7qW2nL8zB5cH3jP/xuper/kino-plugin.json';
const OLD_ANIMEAV1_BASE = stremioBaseFromUrl('https://raw.githubusercontent.com/LifReizei/K-Av1/HEAD/kino-plugin.json');
const ANIMESTV_BASE = stremioBaseFromUrl(ANIMESTV_URL);

export function seedBuiltinPlugins(current: InstalledPlugin[]): InstalledPlugin[] {
  const builtinByBase = new Map(BUILTIN_PLUGINS.map((b) => [stremioBaseFromUrl(b.url), b]));
  const list = current
    .filter((p) => !isRetiredPluginUrl(p.url))
    .map((p) => {
      const base = stremioBaseFromUrl(p.url);
      const b = builtinByBase.get(base);
      // Built-in plugins keep their capabilities even if an old save lost them (e.g. OpenSubtitles without `hasSubtitles`).
      if (b) {
        return {
          ...p,
          builtin: true,
          disabled: false,
          logo: p.logo || b.logo,
          baseUrl: p.baseUrl || b.baseUrl,
          hasSubtitles: p.hasSubtitles || b.hasSubtitles,
          hasCatalog: p.hasCatalog || b.hasCatalog,
          hasMeta: p.hasMeta || b.hasMeta,
        };
      }
      if (base === OLD_ANIMEAV1_BASE) {
        return { ...p, url: ANIMESTV_URL, baseUrl: ANIMESTV_BASE, name: 'AnimesTV' };
      }
      if (base === ANIMESTV_BASE && p.name !== 'AnimesTV') {
        return { ...p, name: 'AnimesTV' };
      }
      return p;
    });
  const seen = new Set(list.map((p) => stremioBaseFromUrl(p.url)));
  for (const b of BUILTIN_PLUGINS) {
    const base = stremioBaseFromUrl(b.url);
    if (!seen.has(base)) {
      if (b.id === 'default_kitsu') {
        const cinIdx = list.findIndex((x) => stremioBaseFromUrl(x.url) === stremioBaseFromUrl(CINEMETA_URL));
        list.splice(cinIdx >= 0 ? cinIdx + 1 : list.length, 0, b);
      } else {
        list.push(b);
      }
      seen.add(base);
    }
  }
  return list;
}

export const JS_PLUGIN_HOST_MAP: Record<string, string> = {
  'addonlatam.duckdns.org': 'xuper-plugin/kino-plugin-addon-latam',
  'bingebang.st': 'syberia1/bingebang',
  'bingebang.to': 'syberia1/bingebang',
  'framextv.cc': 'baskettv23/Framextv',
  'framextv.xyz': 'syberia1/frametv',
  'gnulahd.nu': 'JuanDEVYT/GnulaHD_plugin',
  'latinomegahd.net': 'baskettv23/Latinomegahd',
  'pelispanda.org': 'baskettv23/Pelispanda',
  'pelispro.net': 'baskettv23/Pelispro',
  'sololatino.net': 'xuper-plugin/kino-plugin-sololatino',
  'cuevana3.eu': 'xuper-plugin/kino-plugin-cuevanapro',
  'cinehdplus.org': 'xuper-plugin/kino-plugin-cinehdplus',
  'pelispedia.is': 'xuper-plugin/kino-plugin-pelispedia',
  'serieskao.top': 'xuper-plugin/kino-plugin-serieskao',
  'fuegocine.com': 'JuanDEVYT/FuegoCine_plugin',
  'animeav1.com': 'LifReizei/K-Av1',
  'jkanime.net': 'Susejing/kino-plugin-Jkanime',
  'monoschinos.st': 'syberia1/MonosChinos',
  'pigamer37.alwaysdata.net': 'xuper-plugin/kino-plugin-animes-es',
  'latanime.org': 'sonny-debug12/latanime-kino',
  'doramasyt.com': 'xuper-plugin/kino-plugin-doramasyt',
  'mundodonghua.com': 'xuper-plugin/kino-plugin-mundodonghua',
  'lacartoons.com': 'xuper-plugin/kino-plugin-lacartoons',
  'area-documental.com': 'xuper-plugin/kino-plugin-areadocumental',
  'tvenvivo.org': 'xuper-plugin/kino-plugin-tvenvivo',
};

const RETIRED_M3U_URLS = new Set(
  [
    'https://dearbulut.github.io/iptv/playlists/category/sports.m3u',
    'https://m3u.cl/lista/MX.m3u',
    'https://iptv-org.github.io/iptv/countries/ar.m3u',
    'https://iptv-org.github.io/iptv/countries/co.m3u',
    'https://iptv-org.github.io/iptv/countries/mx.m3u',
    'https://iptv-org.github.io/iptv/languages/spa.m3u',
    'https://iptv-org.github.io/iptv/categories/kids.m3u',
    'https://iptv-org.github.io/iptv/categories/news.m3u',
    'https://iptv-org.github.io/iptv/categories/documentary.m3u',
    'https://iptv-org.github.io/iptv/categories/sports.m3u',
    'https://iptv-org.github.io/iptv/categories/movies.m3u',
    'https://raw.githubusercontent.com/BuddyChewChew/app-m3u-generator/main/playlists/plex_mx.m3u',
    'https://raw.githubusercontent.com/BuddyChewChew/app-m3u-generator/main/playlists/plutotv_ar.m3u',
    'https://raw.githubusercontent.com/BuddyChewChew/app-m3u-generator/main/playlists/samsungtvplus_es.m3u',
    'https://raw.githubusercontent.com/BuddyChewChew/app-m3u-generator/main/playlists/plutotv_es.m3u',
    'https://raw.githubusercontent.com/Free-TV/IPTV/master/playlist.m3u8',
    'https://www.tdtchannels.com/lists/tv.m3u8',
  ].map((url) => url.toLowerCase()),
);

export function isRetiredM3uUrl(url: string): boolean {
  return RETIRED_M3U_URLS.has(url.trim().toLowerCase());
}

const RETIRED_PLUGIN_BASES = new Set(
  [
    'https://raw.githubusercontent.com/xuper-plugin/kino-plugin-pelispedia/HEAD/kino-plugin.json',
    'https://raw.githubusercontent.com/xuper-plugin/kino-plugin-cinehdplus/HEAD/kino-plugin.json',
    'https://raw.githubusercontent.com/xuper-plugin/kino-plugin-sololatino/HEAD/kino-plugin.json',
    'https://raw.githubusercontent.com/xuper-plugin/kino-plugin-serieskao/HEAD/kino-plugin.json',
    'https://raw.githubusercontent.com/xuper-plugin/kino-plugin-animes-es/HEAD/kino-plugin.json',
    'https://raw.githubusercontent.com/baskettv23/Pelispanda/HEAD/kino-plugin.json',
    'https://raw.githubusercontent.com/syberia1/frametv/HEAD/kino-plugin.json',
    'https://raw.githubusercontent.com/baskettv23/Framextv/HEAD/kino-plugin.json',
    'https://cncverse.dpdns.org/manifest.json',
    'https://pigamer37.alwaysdata.net/manifest.json',
    'https://7a82163c306e-stremio-netflix-catalog-addon.baby-beamup.club/manifest.json',
    'https://1fe84bc728af-imdb-catalogs.baby-beamup.club/manifest.json',
  ].map((url) => stremioBaseFromUrl(url)),
);

export function isRetiredPluginUrl(url: string): boolean {
  const base = stremioBaseFromUrl(url);
  return Boolean(base && RETIRED_PLUGIN_BASES.has(base));
}

export const PRESET_M3U_LISTS: M3uPlaylist[] = [
  { id: 'pluto_mx', name: 'Pluto TV México y Latam', url: 'https://raw.githubusercontent.com/BuddyChewChew/app-m3u-generator/main/playlists/plutotv_mx.m3u', description: '200+ canales gratis en español: cine, series, anime, deportes e infantil', enabled: true },
  { id: 'free_sports_world', name: 'Deportes del Mundo', url: 'https://raw.githubusercontent.com/freecasthub/public-iptv/main/sports.m3u', description: 'Fuentes deportivas oficiales: FIFA+, Red Bull TV, Motorsport.tv, Teledeporte, Esport3 y L’Équipe', enabled: true },
  { id: 'official_news_world', name: 'Noticias Oficiales del Mundo', url: 'https://raw.githubusercontent.com/freecasthub/public-iptv/main/news.m3u', description: 'HLS oficial: DW Español, France 24, BBC, ABC News Live, Al Jazeera, NHK World y Euronews', enabled: true },
  { id: 'official_channels_world', name: 'Emisoras Oficiales del Mundo', url: 'https://raw.githubusercontent.com/freecasthub/public-iptv/main/playlist.m3u', description: 'Canales públicos y legales verificados: noticias, deportes, cultura, educación y meteorología', enabled: true },
];

export const COMMUNITY_PLUGINS: CommunityPlugin[] = [
  { id: 'fuentestv', name: 'FuentesTV', url: 'https://raw.githubusercontent.com/TechPointCLN/opentv-sources/main/fuentestv/kino-plugin.json', description: 'Películas y series en español latino, castellano y subtitulado en HD por enlace directo', category: 'directas', kind: 'kino-js', logo: 'https://raw.githubusercontent.com/TechPointCLN/opentv-sources/main/fuentestv/icon.png', recommendedRank: 1 },
  { id: 'animestv', name: 'AnimesTV', url: ANIMESTV_URL, description: 'Anime en español latino y subtitulado en HD por enlace directo HLS', category: 'directas', kind: 'kino-js', logo: 'https://raw.githubusercontent.com/TechPointCLN/opentv-sources/main/animestv/icon.png', recommendedRank: 2 },
  { id: 'xuper', name: 'Xuper TV', url: XUPER_URL, description: 'Películas, series y canales en vivo en español latino por enlace directo', category: 'directas', kind: 'kino-js', logo: 'https://opentv-xuper-relay.opentv-xuper-relay.workers.dev/tpX9mK4vR7qW2nL8zB5cH3jP/xuper/icon.png', recommendedRank: 3 },
  { id: 'torrentio', name: 'Torrentio', url: 'https://torrentio.strem.fun/manifest.json', description: 'El catálogo torrent más amplio con audio latino, castellano, 4K HDR y Dolby', category: 'torrents', kind: 'stremio', logo: 'https://torrentio.strem.fun/images/logo_v1.png', recommendedRank: 4 },
  { id: 'cuevana_pro', name: 'Cuevana Pro', url: 'https://raw.githubusercontent.com/xuper-plugin/kino-plugin-cuevanapro/HEAD/kino-plugin.json', description: 'Catálogo amplio de películas y series en español latino y subtitulado', category: 'directas', kind: 'kino-js', logo: 'https://raw.githubusercontent.com/xuper-plugin/kino-plugin-cuevanapro/HEAD/icon.png' },
  { id: 'peerflix_es', name: 'Peerflix ES', url: 'https://addon.peerflix.mov/language=es,en/manifest.json', description: 'Películas y series con audio en español latino y castellano primero', category: 'torrents', kind: 'stremio', logo: 'https://peerflix.mov/static/logo.png' },
  { id: 'notorrent', name: 'NoTorrent', url: 'https://addon.notorrent2.workers.dev/manifest.json', description: 'Películas y series en español desde los catálogos de Netflix, Disney+, Max, Prime Video, Apple TV+ y más', category: 'directas', kind: 'stremio' },
  { id: 'torrentsdb', name: 'TorrentsDB', url: 'https://torrentsdb.com/manifest.json', description: 'Fuentes torrent sin debrid, con proveedores y estrenos en varios idiomas', category: 'torrents', kind: 'stremio', logo: 'https://torrentsdb.com/icon.svg' },
  { id: 'area_documental', name: 'Área Documental', url: 'https://raw.githubusercontent.com/xuper-plugin/kino-plugin-areadocumental/HEAD/kino-plugin.json', description: 'Más de 2.000 documentales en español con capítulos y subtítulos', category: 'documentales', kind: 'kino-js', logo: 'https://raw.githubusercontent.com/xuper-plugin/kino-plugin-areadocumental/HEAD/icon.png' },
  { id: 'deepflix', name: 'DeepFlix', url: 'https://mg.homelabx.qzz.io/manifest.json', description: 'Fuente latina; actualmente no devuelve enlaces verificados', category: 'directas', kind: 'stremio' },
  { id: 'torrentclaw', name: 'TorrentClaw', url: 'https://torrentclaw.com/api/stremio/manifest.json', description: 'Más de 30 fuentes de películas y series con audio en español e inglés', category: 'torrents', kind: 'stremio', logo: 'https://torrentclaw.com/icon-512.png' },
  { id: 'subtitles_website', name: 'Subtitles Website', url: 'https://subtitles.website/stremio/manifest.json', description: 'Más de 630.000 subtítulos en español y otros idiomas', category: 'subtitulos', kind: 'stremio' },
  ...PRESET_M3U_LISTS.map((m): CommunityPlugin => ({
    id: `m3u_${m.id}`,
    name: m.name,
    url: m.url,
    description: m.description,
    category: ['pluto_mx', 'free_tv_curated', 'official_channels_world'].includes(m.id)
      ? 'gratis'
      : m.id === 'free_sports_world'
      ? 'deportes'
      : m.id === 'official_news_world'
      ? 'noticias'
      : 'paises',
    kind: 'm3u',
  })),
];

export const PLUGIN_CATEGORIES: Array<{ id: string; label: string }> = [
  { id: 'all', label: 'Todas' },
  { id: 'recomendados', label: 'Recomendados' },
  { id: 'directas', label: 'Fuentes directas' },
  { id: 'torrents', label: 'Torrents' },
  { id: 'catalogos', label: 'Catálogos' },
  { id: 'subtitulos', label: 'Subtítulos' },
  { id: 'gratis', label: 'Televisión gratis' },
  { id: 'deportes', label: 'Deportes en vivo' },
  { id: 'paises', label: 'TV por país' },
  { id: 'noticias', label: 'Noticias' },
  { id: 'infantil', label: 'Infantil' },
  { id: 'cine', label: 'Cine TV' },
  { id: 'documentales', label: 'Documentales' },
];

export const COMMUNITY_CATALOG_URL =
  'https://raw.githubusercontent.com/TechPointCLN/opentv-sources/main/community-sources.json';

const COMMUNITY_CACHE_KEY = 'opentv_community_catalog_v1';
const COMMUNITY_CACHE_TTL_MS = 15 * 60_000;
let memoryCommunity: { at: number; list: CommunityPlugin[] } | null = null;
let inflightCommunity: Promise<CommunityPlugin[]> | null = null;

function isHttpsUrl(raw: unknown): raw is string {
  return typeof raw === 'string' && /^https:\/\/[^\s]+$/i.test(raw.trim());
}

/** Validates a remote `community-sources.json` payload into safe `CommunityPlugin` entries. */
export function parseCommunityCatalog(raw: unknown): CommunityPlugin[] {
  const arr = Array.isArray(raw)
    ? raw
    : raw && typeof raw === 'object' && Array.isArray((raw as { sources?: unknown }).sources)
      ? (raw as { sources: unknown[] }).sources
      : [];
  const seen = new Set<string>();
  const out: CommunityPlugin[] = [];
  for (const item of arr) {
    if (!item || typeof item !== 'object') continue;
    const r = item as Record<string, unknown>;
    const id = typeof r.id === 'string' ? r.id.trim() : '';
    const name = typeof r.name === 'string' ? r.name.trim() : '';
    const url = isHttpsUrl(r.url) ? r.url.trim() : '';
    const kind = r.kind === 'stremio' || r.kind === 'kino-js' || r.kind === 'm3u' ? r.kind : null;
    if (!id || !name || !url || !kind || seen.has(id) || isRetiredPluginUrl(url) || isRetiredM3uUrl(url)) continue;
    seen.add(id);
    const entry: CommunityPlugin = {
      id,
      name,
      url,
      description: typeof r.description === 'string' ? r.description.trim() : '',
      category: typeof r.category === 'string' && r.category.trim() ? r.category.trim() : 'directas',
      kind,
    };
    if (isHttpsUrl(r.logo)) entry.logo = r.logo.trim();
    if (typeof r.recommendedRank === 'number' && Number.isFinite(r.recommendedRank) && r.recommendedRank > 0) {
      entry.recommendedRank = Math.floor(r.recommendedRank);
    }
    out.push(entry);
  }
  return out;
}

/** Synchronous catalog for instant first paint: memory/localStorage cache, else bundled fallback. */
const VITE_ENV = (import.meta as unknown as { env?: { DEV?: boolean; MODE?: string } }).env;
const IS_TEST_MODE = Boolean(VITE_ENV?.MODE === 'test');

export function getCachedCommunityCatalog(): CommunityPlugin[] {
  if (IS_TEST_MODE) return COMMUNITY_PLUGINS;
  if (memoryCommunity) return memoryCommunity.list;
  try {
    const saved = localStorage.getItem(COMMUNITY_CACHE_KEY);
    if (saved) {
      const parsed = JSON.parse(saved) as { at?: number; list?: unknown };
      const list = parseCommunityCatalog(parsed?.list);
      if (list.length > 0) {
        memoryCommunity = { at: typeof parsed.at === 'number' ? parsed.at : 0, list };
        return list;
      }
    }
  } catch {
    /* corrupted cache: use bundled fallback */
  }
  return COMMUNITY_PLUGINS;
}

/** Fetches the live community catalog from GitHub (15 min TTL), falling back to cache/bundled list. */
export async function loadCommunityCatalog(force = false): Promise<CommunityPlugin[]> {
  if (IS_TEST_MODE) return COMMUNITY_PLUGINS;
  const cached = getCachedCommunityCatalog();
  if (!force && memoryCommunity && Date.now() - memoryCommunity.at < COMMUNITY_CACHE_TTL_MS) {
    return memoryCommunity.list;
  }
  if (inflightCommunity) return inflightCommunity;
  inflightCommunity = (async () => {
    try {
      const ctrl = new AbortController();
      const timer = setTimeout(() => ctrl.abort(), 6000);
      try {
        const res = await fetch(COMMUNITY_CATALOG_URL, { cache: 'no-store', signal: ctrl.signal });
        if (!res.ok) return cached;
        const json: unknown = await res.json();
        const list = parseCommunityCatalog(json);
        if (list.length === 0) return cached;
        const now = Date.now();
        memoryCommunity = { at: now, list };
        try {
          localStorage.setItem(COMMUNITY_CACHE_KEY, JSON.stringify({ at: now, list }));
        } catch {
          /* ignore quota errors */
        }
        return list;
      } finally {
        clearTimeout(timer);
      }
    } catch {
      return cached;
    } finally {
      inflightCommunity = null;
    }
  })();
  return inflightCommunity;
}
