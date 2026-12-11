export type HomeTabId = 'live' | 'home' | 'movies' | 'series' | 'kids' | 'anime';

export interface MediaItem {
  id: string;
  type: 'movie' | 'series' | 'anime';
  title: string;
  originalTitle?: string;
  year: string;
  score: string;
  duration: string;
  genres: string[];
  synopsis: string;
  poster: string;
  backdrop: string;
  logo?: string;
  cast?: string[];
  director?: string;
  isAnime: boolean;
}

export interface Episode {
  id: string;
  season: number;
  number: number;
  title: string;
  overview: string;
  thumbnail: string;
  released: string;
  /** TMDB episode runtime in minutes (0/undefined = unknown); guards against wrong-content links. */
  runtimeMin?: number;
}

export interface TitleDetail {
  item: MediaItem;
  episodes: Episode[];
  seasons: number[];
  trailerYoutubeId?: string;
  related: MediaItem[];
  /** TMDB TV id when episodes come from TMDB: other seasons load on demand (`loadSeasonEpisodes`). */
  tmdbTvId?: string;
}

export interface StreamSubtitle {
  url: string;
  lang: string;
  label?: string;
}

export interface StreamSource {
  id: string;
  addonId: string;
  addonName: string;
  name: string;
  title: string;
  url: string;
  infoHash: string;
  fileIdx?: number;
  filename: string;
  trackers: string[];
  headers: Record<string, string>;
  subtitles?: StreamSubtitle[];
  isJsPlugin?: boolean;
  quality: '4K' | '1080p' | '720p' | 'SD' | 'unknown';
  sizeBytes: number;
  seeders: number;
  langs: string[];
  isOriginal: boolean;
  isMulti: boolean;
  hasSubsEs: boolean;
  /**
   * Subtitle languages the release name announces ('latino' | 'es' | 'en' | 'multi'), in that
   * order. Only what the name says: a file can still carry tracks it does not mention.
   */
  subLangs?: string[];
  isCam: boolean;
  isHevc: boolean;
  isTenBit: boolean;
  isHdr: boolean;
  isRemux: boolean;
  isDts: boolean;
  isTrueHd: boolean;
  isEac3: boolean;
  isAtmos: boolean;
  isAv1: boolean;
  is3d: boolean;
  isMp4: boolean;
  provider: string;
  score: number;
}

export interface ExternalSubtitle {
  id: string;
  url: string;
  /** Original (non-proxied) URL, used as a fallback when the loopback proxy cannot fetch it. */
  directUrl?: string;
  lang: string;
  label: string;
  source: string;
  /** Where it comes from; drives the list order (see `orderSubtitles`). */
  origin?: SubtitleOrigin;
  /** Scene release / file name announced by the provider (used to match the video). */
  release?: string;
  /** Subtitle frame rate when the provider knows it (OpenSubtitles `fpsMilli`, TSDB `fps`). */
  fps?: number;
  /** Subtitle duration in seconds when the provider knows it (TSDB). */
  durationSec?: number;
  /**
   * Embedded track of a source that cannot be read end to end in time (torrent): the core
   * extracts it in time windows (`?start=&dur=`) around the playback position.
   */
  windowed?: boolean;
  /** Embedded bitmap track (PGS / VobSub) index: shown by burning it into the video. */
  burnIndex?: number;
}

export type SubtitleOrigin = 'embedded' | 'local' | 'opensubtitles' | 'plugin' | 'subdl' | 'subtitlecat' | 'tsdb';

export interface PluginCatalogDef {
  type: string;
  id: string;
  name: string;
  supportsSearch: boolean;
  searchRequired: boolean;
  genres: string[];
}

export interface InstalledPlugin {
  id: string;
  name: string;
  url: string;
  baseUrl: string;
  kind: 'stremio' | 'kino-js' | 'live-web';
  description: string;
  logo: string;
  version: string;
  builtin: boolean;
  disabled: boolean;
  allowLan: boolean;
  hasCatalog: boolean;
  hasStream: boolean;
  hasSubtitles: boolean;
  hasMeta: boolean;
  /** Plugin provides current live broadcasts (`kino-plugin.json` capability `live`, or pasted web page). */
  hasLive?: boolean;
  types: string[];
  catalogs: PluginCatalogDef[];
  rawRepoBase?: string;
}

export interface CommunityPlugin {
  id: string;
  name: string;
  url: string;
  description: string;
  category: string;
  kind: 'stremio' | 'kino-js' | 'm3u';
  logo?: string;
  recommendedRank?: number;
}

export interface M3uPlaylist {
  id: string;
  name: string;
  url: string;
  description: string;
  enabled: boolean;
  allowLan?: boolean;
}

export interface LiveChannel {
  id: string;
  name: string;
  url: string;
  logo: string;
  group: string;
  tvgId: string;
  tvgName: string;
  epgUrl: string;
  userAgent: string;
  referrer: string;
  playlistId: string;
  /** The playlist was allowed on the home network: its guide may be too. */
  allowLan?: boolean;
  /** Headers the stream needs (Referer, Origin, User-Agent...); proxied by the core. */
  headers?: Record<string, string>;
}

/** One channel returned by a `live()` export of a sandboxed JS plugin. */
export interface PluginLiveChannel {
  name: string;
  url: string;
  logo?: string;
  group?: string;
  tvgId?: string;
  tvgName?: string;
  epgUrl?: string;
  userAgent?: string;
  referrer?: string;
  headers?: Record<string, string>;
}

export interface EpgProgram {
  title: string;
  description: string;
  startMs: number;
  endMs: number;
}

export interface EpgNowNext {
  now?: EpgProgram;
  next?: EpgProgram;
}

export interface UserProfile {
  id: string;
  name: string;
  avatarIndex: number;
  avatarColor: string;
  kids: boolean;
}

export interface WatchProgress {
  itemId: string;
  type: 'movie' | 'series' | 'anime';
  title: string;
  poster: string;
  backdrop: string;
  season: number;
  episode: number;
  episodeTitle: string;
  positionMs: number;
  durationMs: number;
  updatedAt: number;
  /** Episode after this one, saved with the progress so "Seguir viendo" can offer it. */
  nextSeason?: number;
  nextEpisode?: number;
  nextEpisodeTitle?: string;
  /** Display only: a "Seguir viendo" card for the episode after a finished one. */
  upNext?: boolean;
}

export interface SourcePrefs {
  langs: string[];
  quality: 'auto' | '4K' | '1080p' | '720p' | 'SD';
  /** Off by default: 4K/2160p sources are dropped completely unless the viewer enables this. */
  allow4k?: boolean;
  exclude: string[];
  minSeeds: number;
  maxMovieGb: number;
  maxEpisodeGb: number;
  autoPlay: boolean;
  subsFrom: 'file' | 'addons' | 'fileOnly' | 'addonsOnly';
  /** Runtime only, never saved: rank for an anime title (see `forTitle` in sourceRanker.ts). */
  anime?: boolean;
}

export interface AccentDef {
  id: string;
  label: string;
  color: string;
  ink: string;
}

export interface AppearancePrefs {
  /** 'dark' (default) or 'light'; the player stays dark in both. */
  theme: 'dark' | 'light';
  accentId: string;
  textLarge: boolean;
  uiDensity: 'normal' | 'compact';
  uiScale: 'normal' | 'compact' | 'xcompact';
  catalogLang: 'es' | 'en';
  liteMode: boolean;
  /** False until the viewer changes Lite mode by hand; lets weak PCs default to Lite once. */
  liteModeExplicit: boolean;
}

/** Look of the subtitles: `cine` (default, shadow without box), box, outline or yellow. */
export type SubtitlePreset = 'cine' | 'clasico' | 'contorno' | 'amarillo';

export interface SubtitleStylePrefs {
  preset?: SubtitlePreset;
  sizePx: number;
  color: string;
  bgAlpha: number;
  delayMs: number;
}

export interface PlaybackPrefs {
  autoNextEpisode: boolean;
  /** Skip the opening automatically when real timestamps exist (chapters / AniSkip / IntroDB). Off by default. */
  autoSkipIntro?: boolean;
  /** Dynamic-range compression + dialogue boost for late-night viewing ("Modo Noche"). */
  nightMode?: boolean;
  screenFormat: 'contain' | 'cover' | '16-9' | '4-3';
  preferredAudio: 'es' | 'pt' | 'en';
  subtitlesEnabled: boolean;
  preferredSubLang: 'es' | 'pt' | 'en';
  subtitleStyle: SubtitleStylePrefs;
}

export interface DownloadItem {
  id: string;
  title: string;
  subtitle: string;
  poster: string;
  status: 'queued' | 'downloading' | 'paused' | 'done' | 'error';
  bytes: number;
  total: number;
  speed: number;
  error?: string;
}

export interface CatalogRow {
  id: string;
  title: string;
  items: MediaItem[];
}

export interface ProfileBucket {
  myList: MediaItem[];
  favorites: MediaItem[];
  watchProgress: WatchProgress[];
  recentSearches: string[];
  favoriteChannelUrls: string[];
  recentChannels: LiveChannel[];
}

export interface UpdateStatus {
  state: 'idle' | 'available' | 'downloading' | 'ready' | 'installing' | 'up-to-date' | 'error';
  version?: string;
  available?: string | null;
  mandatory?: boolean;
  notes?: string;
  url?: string;
  downloadUrl?: string;
  bytes?: number;
  total?: number;
  progress?: number;
  error?: string;
}
