import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import Hls from 'hls.js';
import {
  ArrowLeft,
  FileUp,
  Languages,
  Moon,
  Pause,
  Play,
  RotateCcw,
  RotateCw,
  Search,
  Settings,
  SkipForward,
  Volume2,
  VolumeX,
  ChevronsLeft,
  ChevronsRight,
  X,
} from 'lucide-react';
import type {
  Episode,
  ExternalSubtitle,
  InstalledPlugin,
  MediaItem,
  PlaybackPrefs,
  SourcePrefs,
  StreamSource,
  SubtitleStylePrefs,
} from '../types/models';
import { fetchExternalSubtitles } from '../services/stremio';
import { forTitle, rankSources, recordSourceHealth, runtimeMinutesOf, torrentRaceAlternatives } from '../services/sourceRanker';
import { describeSearch, getSourceSearch, peekSourceSearch, type SourceSearch } from '../services/sourceSearch';
import { classifyTitle, recordPlayOutcome } from '../services/sourceIntelligence';
import {
  buildCompatStreamUrl,
  pickPreferredAudioIndex,
  proactiveCompatHint,
  type MediaProbeResponse,
  type ProbedAudioTrack,
  type ProbedSubtitleTrack,
  isHlsUrl,
  isRefusalStatus,
  pickNextSourceIndex,
  pickSameLanguageSourceIndex,
  playbackFailureMessage,
  SOURCES_REFUSED_MESSAGE,
  streamHost,
} from '../services/mediaCompat';
import { desktopApi, resizedImageUrl } from '../services/tauri';
import { detectPlaybackEnv, isCapablePc, recordBandwidthEstimate } from '../services/deviceProfile';
import { PlayerSeekBar } from '../components/PlayerSeekBar';
import {
  cueTextAt,
  decodeSubtitleBytes,
  maybeGunzip,
  parseSubtitles,
  type SubtitleCue,
} from '../services/subtitles';
import {
  limitSubtitleChoices,
  pickBestSubtitle,
  rankSubtitlesForVideo,
  type SubtitleVideoContext,
} from '../services/subtitleRank';
import { applyNightModeAudio, disposeNightModeAudio } from '../services/audioNightMode';
import { SourcePickerModal } from '../components/CommonComponents';
import { PlayerSettingsPanel, PLAYER_VIDEO_FILTERS, type PlayerVideoFilter } from '../components/PlayerSettingsPanel';
import { pushNotice, type PlayerNotice } from '../services/playerNotice';
import {
  autoNextCountdown,
  creditsStartSec,
  endPhaseAt,
  endScreenActions,
  episodeLabel,
  fetchSkipData,
  loadFollowingEpisodes,
  type MediaChapter,
  mergeEpisodes,
  mergeSkipData,
  nextEpisodeAfter,
  runtimeMismatch,
  segmentsFromChapters,
  type SkipData,
  skipPromptAt,
} from '../services/episodeFlow';
import { EpisodeThumb } from '../components/EpisodeThumb';
import { LiveSelect } from '../components/LiveSelect';
import { episodeTitle } from '../services/episodeDisplay';
import { SUBTITLE_PRESETS, SUBTITLE_SIZES, subtitlePresetOf, subtitleSizeIndex, subtitleTextStyle } from '../services/subtitleStyle';

export interface PlayerSession {
  item: MediaItem;
  episode: Episode | null;
  allEpisodes: Episode[];
  /** All known season numbers (from detail metadata). */
  seasons?: number[];
  /** TMDB TV id (needed to lazy-load season episodes in the player). */
  tmdbTvId?: string;
  /** `null` (and no `offlineUrl`) = search sources and auto-pick inside the player. */
  chosen: StreamSource | null;
  ranked: StreamSource[];
  offlineUrl?: string;
  initialSubtitles?: ExternalSubtitle[];
  startPositionMs?: number;
}

interface PlayerScreenProps {
  session: PlayerSession;
  plugins: InstalledPlugin[];
  sourcePrefs: SourcePrefs;
  playbackPrefs: PlaybackPrefs;
  isFullscreen: boolean;
  onToggleFullscreen: () => void;
  onSaveProgress: (posMs: number, durMs: number) => void;
  onUpdateSubtitleStyle: (fn: (cur: SubtitleStylePrefs) => SubtitleStylePrefs) => void;
  onToggleNightMode?: () => void;
  onSwitchSession: (next: PlayerSession) => void;
  onLoadSeasonEpisodes?: (season: number) => Promise<Episode[]>;
  onExit: () => void;
  /** App-level info to show inside the player (pin, file drop, local subtitles). */
  externalNotice?: { id: number; text: string } | null;
}

/**
 * Resolves once the element can play `url` (first `canplay`/`playing`), or after `timeoutMs`.
 * Background work (ffmpeg probe) waits for it so it never competes with the first bytes of the
 * video on single-connection hosts (429 / stalls).
 */
function waitForFirstFrame(
  video: HTMLVideoElement | null,
  url: string,
  isAlive: () => boolean,
  timeoutMs = 8000,
): Promise<boolean> {
  return new Promise((resolve) => {
    if (!video) {
      resolve(isAlive());
      return;
    }
    let target = url;
    try {
      target = new URL(url, window.location.href).href;
    } catch {
      /* keep as is */
    }
    // hls.js attaches a blob: MediaSource, so only a direct src can be matched.
    const matches = () => !video.src || video.src.startsWith('blob:') || video.src === target;
    if (video.readyState >= 3 && video.src === target) {
      resolve(isAlive());
      return;
    }
    let done = false;
    const finish = () => {
      if (done) return;
      done = true;
      clearTimeout(timer);
      video.removeEventListener('canplay', onReady);
      video.removeEventListener('playing', onReady);
      resolve(isAlive());
    };
    const onReady = () => {
      if (matches()) finish();
    };
    const timer = setTimeout(finish, timeoutMs);
    video.addEventListener('canplay', onReady);
    video.addEventListener('playing', onReady);
  });
}

/**
 * Exact 1:1 replica of OpenTV v1 Netflix-style VOD Player (`07-inicio-hero-perfiles.css:191-301`
 * + `08-en-vivo-reproductor.css:321-370` + `06-ventana-arranque.css:151-219`):
 * - Top-left circular `( < )` + bold Title + resolution/peers pill
 * - Bottom thin seek bar expanding on hover with floating hover timestamp bubble (`vod-seek-hover`)
 * - 3-group bottom bar: Volume (left) | -10s · White Play/Pause · +10s (center) | Speed, Subs, Episodes, Sources, PiP, Fullscreen (right)
 * - Right slide-in Episodes panel with season pills & numbered episode cards (`● Viendo` badge).
 */

/** Seconds of media extracted per windowed-subtitle request (torrent embedded tracks). */
const SUB_WINDOW_SECS = 180;
/** The next window is requested once playback is this close to the end of what is loaded. */
const SUB_WINDOW_LEAD_SECS = 60;

interface SubWindowState {
  id: string;
  ranges: Array<[number, number]>;
  busy: boolean;
  retryAt: number;
}

/** Progressive loopback streams that are still downloading (torrent `/t/`, download `/d/`). */
function isGrowingStreamUrl(url: string): boolean {
  try {
    const path = new URL(url).pathname;
    return path.startsWith('/t/') || path.startsWith('/d/');
  } catch {
    return false;
  }
}

function mergeRanges(ranges: Array<[number, number]>): Array<[number, number]> {
  const sorted = [...ranges].sort((a, b) => a[0] - b[0]);
  const out: Array<[number, number]> = [];
  for (const [a, b] of sorted) {
    const last = out[out.length - 1];
    if (last && a <= last[1]) last[1] = Math.max(last[1], b);
    else out.push([a, b]);
  }
  return out;
}

/**
 * Subtitle-list entries for a file's embedded tracks: text tracks are extracted to WebVTT by the
 * compat session (`baseUrl`); bitmap tracks (PGS / VobSub) are burned into the video instead.
 */
function embeddedSubtitleList(
  tracks: ProbedSubtitleTrack[],
  token: string,
  baseUrl: string,
  mediaUrl: string,
): ExternalSubtitle[] {
  const text: ExternalSubtitle[] = baseUrl
    ? tracks
        .filter((st) => st.textBased)
        .map((st) => ({
          id: `emb_${token}_${st.index}`,
          url: `${baseUrl}/${st.index}.vtt`,
          lang: st.lang || 'und',
          label: st.label,
          source: 'Incrustado en el archivo',
          windowed: isGrowingStreamUrl(mediaUrl),
        }))
    : [];
  const image: ExternalSubtitle[] = tracks
    .filter((st) => st.imageBased)
    .map((st) => ({
      id: `emb_img_${st.index}`,
      url: '',
      lang: st.lang || 'und',
      label: st.label,
      source: 'Incrustado (imagen) · se dibuja sobre el video',
      burnIndex: st.index,
    }));
  return [...text, ...image];
}

/** Adds `extra` to `base` (both cue lists), dropping cues repeated by overlapping windows. */
function mergeCues(base: SubtitleCue[], extra: SubtitleCue[]): SubtitleCue[] {
  const seen = new Set(base.map((c) => `${c.start.toFixed(2)}|${c.text}`));
  const added = extra.filter((c) => !seen.has(`${c.start.toFixed(2)}|${c.text}`));
  if (added.length === 0) return base;
  return [...base, ...added].sort((a, b) => a.start - b.start);
}

export const PlayerScreen: React.FC<PlayerScreenProps> = ({
  session,
  plugins,
  sourcePrefs,
  playbackPrefs,
  isFullscreen,
  onToggleFullscreen,
  onSaveProgress,
  onUpdateSubtitleStyle,
  onToggleNightMode,
  onSwitchSession,
  onLoadSeasonEpisodes,
  onExit,
  externalNotice,
}) => {
  const videoRef = useRef<HTMLVideoElement>(null);
  const preloadedNextRef = useRef<{ episodeId: string; chosen: StreamSource; ranked: StreamSource[] } | null>(null);
  const hlsRef = useRef<Hls | null>(null);
  const hudTimerRef = useRef<ReturnType<typeof setTimeout> | null>(null);
  const triedProxyRef = useRef<boolean>(false);
  const triedCompatRef = useRef<'none' | 'copy' | 'transcode'>('none');
  const sourceIndexRef = useRef<number>(0);
  // Fallback bookkeeping: sources already tried, servers that refused us, and whether the
  // last failure was a refusal (so the final message doesn't blame the video format).
  const triedSourceIdsRef = useRef<Set<string>>(new Set());
  const failedHostsRef = useRef<Set<string>>(new Set());
  const lastFailureRefusedRef = useRef<boolean>(false);
  // Wrong-content guard: sources whose duration was already checked against the TMDB runtime,
  // and whether the current swap came from it (neutral "Buscando otra fuente…" status).
  const runtimeCheckedIdsRef = useRef<Set<string>>(new Set());
  const searchingOtherRef = useRef<boolean>(false);
  const compatOffsetRef = useRef<number>(0);
  const compatBaseUrlRef = useRef<string>('');
  const compatModeRef = useRef<'copy' | 'transcode'>('copy');
  const compatAudioRef = useRef<number>(0);
  /** Bitmap subtitle burned into the compat stream (`0:s:N`), or null. */
  const compatBurnRef = useRef<number | null>(null);
  /** Compat mode to go back to once the burned subtitle is turned off. */
  const modeBeforeBurnRef = useRef<'copy' | 'transcode'>('copy');
  const probedHevcRef = useRef<boolean>(false);
  /** Set below `activateCompatMode` (declared after `selectSubtitle`, which needs it). */
  const applyBurnRef = useRef<(idx: number | null) => Promise<boolean>>(async () => false);
  const rawStreamUrlRef = useRef<string>('');
  // Playlists the Rust resolver identified as HLS even without a `.m3u8` extension.
  const knownHlsRef = useRef<Set<string>>(new Set());
  // Last `MediaError.code` seen and whether FFmpeg compat refused to start, for a clear final error.
  const mediaErrorCodeRef = useRef<number | null>(null);
  const compatUnavailableRef = useRef<boolean>(false);
  // Kept in a ref so the save effect never churns when the parent re-renders.
  const onSaveProgressRef = useRef(onSaveProgress);
  onSaveProgressRef.current = onSaveProgress;

  const [activeSource, setActiveSource] = useState<StreamSource | null>(session.chosen);
  const [rankedSources, setRankedSources] = useState<StreamSource[]>(session.ranked);
  const [resolvedUrl, setResolvedUrl] = useState<string>('');
  const [statusMsg, setStatusMsg] = useState<string>(
    session.offlineUrl
      ? 'Abriendo descarga local…'
      : session.chosen
        ? 'Cargando…'
        : 'Buscando la mejor fuente…',
  );
  /** True while the in-player search has not picked a source yet. */
  const awaitingPickRef = useRef<boolean>(!session.chosen && !session.offlineUrl);
  /** Plugins still answering (the source picker shows its loading state meanwhile). */
  const [searchPending, setSearchPending] = useState<boolean>(false);
  /** First frame shown: until then the player shows the loading screen (Esc cancels). */
  const [started, setStarted] = useState<boolean>(false);
  const startedRef = useRef<boolean>(false);
  startedRef.current = started;
  const unmountedRef = useRef<boolean>(false);
  const sourcePrefsRef = useRef(sourcePrefs);
  sourcePrefsRef.current = sourcePrefs;
  const [errorMsg, setErrorMsg] = useState<string>('');
  const [loading, setLoading] = useState<boolean>(true);
  const [_torrentBadge, setTorrentBadge] = useState<string>('');
  const [_compatBadge, setCompatBadge] = useState<string>('');
  const [compatActive, setCompatActive] = useState<boolean>(false);
  const compatActiveRef = useRef<boolean>(false);
  compatActiveRef.current = compatActive;
  const [probedDuration, setProbedDuration] = useState<number>(0);
  const [probedFps, setProbedFps] = useState<number>(0);
  // What the active file says about itself, so the best-matching subtitle can be chosen.
  const subtitleVideoContext = useMemo<SubtitleVideoContext>(
    () => ({
      release: activeSource?.filename?.trim() || activeSource?.title?.trim() || '',
      durationSec: probedDuration > 0 ? probedDuration : undefined,
      fps: probedFps > 0 ? probedFps : undefined,
    }),
    [activeSource?.filename, activeSource?.title, probedDuration, probedFps],
  );
  /** Last subtitle chosen automatically (so a late embedded track can still take priority). */
  const autoSubIdRef = useRef<string | null>(null);
  /** Live count of embedded text tracks, readable from the external-fetch closure. */
  const embeddedTextCountRef = useRef(0);
  const [audioTracks, setAudioTracks] = useState<ProbedAudioTrack[]>([]);
  const [activeAudioIdx, setActiveAudioIdx] = useState<number>(0);
  const activeAudioIdxRef = useRef<number>(0);
  activeAudioIdxRef.current = activeAudioIdx;
  const [embeddedSubs, setEmbeddedSubs] = useState<ExternalSubtitle[]>([]);
  embeddedTextCountRef.current = embeddedSubs.filter((s) => Boolean(s.url)).length;
  const [audioOpen, setAudioOpen] = useState<boolean>(false);

  const [playing, setPlaying] = useState<boolean>(false);
  // Playback position lives in `currentTimeRef` (written on every `timeupdate`); this tick only
  // re-renders the tree when something derived from the position changes (see `timeSignatureRef`).
  const [, setTimeTick] = useState<number>(0);
  const bumpTimeTick = useCallback(() => setTimeTick((n) => (n + 1) % 1_000_000), []);
  const [duration, setDuration] = useState<number>(0);
  /** Paints the seek bar immediately (owned by `PlayerSeekBar`). */
  const seekBarSyncRef = useRef<((sec: number) => void) | null>(null);

  const [volume, setVolume] = useState<number>(1);
  const [muted, setMuted] = useState<boolean>(false);
  const systemVolRef = useRef(false);
  const [speed, setSpeed] = useState<number>(1);
  const [settingsOpen, setSettingsOpen] = useState<boolean>(false);
  const [loopVideo, setLoopVideo] = useState<boolean>(false);
  const [sleepMinutes, setSleepMinutes] = useState<number>(0);
  const [sleepRemainingSec, setSleepRemainingSec] = useState<number>(0);
  const sleepDeadlineRef = useRef<number>(0);
  const [aPoint, setAPoint] = useState<number | null>(null);
  const [bPoint, setBPoint] = useState<number | null>(null);
  const [videoFilter, setVideoFilter] = useState<PlayerVideoFilter>('normal');
  const [hudVisible, setHudVisible] = useState<boolean>(true);
  // In-player notice (replaces the app's global toast while the player is open).
  const [notice, setNotice] = useState<PlayerNotice | null>(null);
  const notify = useCallback((msg: string) => {
    setNotice((prev) => pushNotice(prev, msg, Date.now()));
  }, []);
  useEffect(() => {
    if (!notice) return;
    const t = setTimeout(() => setNotice((cur) => (cur && cur.id === notice.id && cur.until <= Date.now() + 50 ? null : cur)), Math.max(0, notice.until - Date.now()));
    return () => clearTimeout(t);
  }, [notice]);

  // PC-only room settings: loop, sleep timer and A-B repeat.
  useEffect(() => {
    const v = videoRef.current;
    if (v) v.loop = loopVideo;
  }, [loopVideo, resolvedUrl]);

  useEffect(() => {
    if (sleepMinutes <= 0) return;
    const tick = () => {
      const left = Math.max(0, Math.ceil((sleepDeadlineRef.current - Date.now()) / 1000));
      setSleepRemainingSec(left);
      if (left <= 0) {
        videoRef.current?.pause();
        setSleepMinutes(0);
        notify('Temporizador: video pausado');
      }
    };
    tick();
    const id = setInterval(tick, 1000);
    return () => clearInterval(id);
  }, [sleepMinutes, notify]);

  useEffect(() => {
    const v = videoRef.current;
    if (!v || aPoint == null || bPoint == null || bPoint <= aPoint) return;
    const id = setInterval(() => {
      if (v.paused) return;
      const current = (compatActive ? compatOffsetRef.current : 0) + v.currentTime;
      if (current >= bPoint - 0.05) {
        v.currentTime = Math.max(0, aPoint - (compatActive ? compatOffsetRef.current : 0));
      }
    }, 200);
    return () => clearInterval(id);
  }, [aPoint, bPoint, compatActive]);

  useEffect(() => {
    setAPoint(null);
    setBPoint(null);
  }, [session.item.id, session.episode?.id]);
  useEffect(() => {
    if (externalNotice?.text) notify(externalNotice.text);
  }, [externalNotice, notify]);

  const [subsOpen, setSubsOpen] = useState<boolean>(false);
  const [episodesOpen, setEpisodesOpen] = useState<boolean>(false);
  const [epSeasonFilter, setEpSeasonFilter] = useState<number>(session.episode?.season || 1);

  const [sourcesOpen, setSourcesOpen] = useState<boolean>(false);
  const [screenFit, setScreenFit] = useState<'contain' | 'cover' | 'stretch'>(() =>
    playbackPrefs.screenFormat === 'cover' ? 'cover' : playbackPrefs.screenFormat === '16-9' ? 'stretch' : 'contain',
  );
  const [hasMoreWaves, setHasMoreWaves] = useState<boolean>(false);
  const activeSearchRef = useRef<SourceSearch | null>(null);
  const playSuccessRecordedRef = useRef<string>('');
  const activeProviders = useMemo(
    () =>
      plugins
        .filter((p) => !p.disabled && (p.hasStream || p.kind === 'kino-js'))
        .map((p) => ({ id: p.id, name: p.name })),
    [plugins],
  );

  const [extSubs, setExtSubs] = useState<ExternalSubtitle[]>([]);
  /** Latest external list, readable by the async fetch without waiting for a render. */
  const externalSubsRef = useRef<ExternalSubtitle[]>([]);
  externalSubsRef.current = extSubs;
  const [activeSubId, setActiveSubId] = useState<string>('off');
  const activeSubIdRef = useRef<string>('off');
  const playbackPrefsRef = useRef(playbackPrefs);
  playbackPrefsRef.current = playbackPrefs;
  const [subCues, setSubCues] = useState<SubtitleCue[]>([]);
  // Parsed cues per subtitle id, so re-selecting (or a local file with no URL) never re-downloads.
  const subCueCacheRef = useRef<Map<string, SubtitleCue[]>>(new Map());
  const [loadingSub, setLoadingSub] = useState<boolean>(false);
  const currentTimeRef = useRef<number>(0);
  /** Last derived-state signature computed from the position (skip prompt, end phase, cue…). */
  const timeSigRef = useRef<string>('');
  const timeSignatureRef = useRef<(t: number) => string>(() => '');
  /** Windowed embedded subtitle (torrent): time ranges already extracted + request state. */
  const subWindowRef = useRef<SubWindowState>({ id: '', ranges: [], busy: false, retryAt: 0 });

  const [nextCountdown, setNextCountdown] = useState<number | null>(null);
  /** Seconds the current auto-next countdown started from (fills the button). */
  const nextCountdownStartRef = useRef(1);
  /** "Seguir viendo" on the next-episode card: no card, no auto-next for this episode. */
  const [nextDismissed, setNextDismissed] = useState<boolean>(false);
  // Next episode whose source search was already started in the last 35 s (no torrent is started until played).
  const preloadingNextRef = useRef<string>('');
  /** Segments already skipped (or auto-skipped) in this episode: 'intro' / 'recap'. */
  const [skippedKinds, setSkippedKinds] = useState<string[]>([]);
  // Real intro/credits data: container chapters (probe) and the core's online lookup.
  const [chapters, setChapters] = useState<MediaChapter[]>([]);
  const [remoteSkip, setRemoteSkip] = useState<SkipData | null>(null);
  const skipLookupRef = useRef<string>('');
  // Episodes of the current/next season loaded here when the session's list ends (lazy seasons).
  const [extraEpisodes, setExtraEpisodes] = useState<Episode[]>([]);
  const [loadingEpSeason, setLoadingEpSeason] = useState<boolean>(false);
  /** `ended` event of the <video>; cleared on play/seek. */
  const [endedEvent, setEndedEvent] = useState<boolean>(false);
  const endButtonsRef = useRef<Array<HTMLButtonElement | null>>([]);
  const [subQuery, setSubQuery] = useState<string>('');
  const [subSearching, setSubSearching] = useState<boolean>(false);
  const [subTranslating, setSubTranslating] = useState<boolean>(false);
  const subFileInputRef = useRef<HTMLInputElement>(null);

  const { item, episode, offlineUrl } = session;
  const allEpisodes = useMemo(() => mergeEpisodes(session.allEpisodes, extraEpisodes), [extraEpisodes, session.allEpisodes]);

  const seasons = useMemo(() => {
    const s = new Set<number>((session.seasons || []).filter((n) => Number.isFinite(n)));
    for (const e of allEpisodes) s.add(e.season);
    return Array.from(s).sort((a, b) => a - b);
  }, [allEpisodes, session.seasons]);

  // Load episodes for a season on demand (detail loads lazily; player may know seasons but not episodes).
  useEffect(() => {
    if (!episodesOpen || !onLoadSeasonEpisodes) {
      setLoadingEpSeason(false);
      return;
    }
    if (allEpisodes.some((e) => e.season === epSeasonFilter)) {
      setLoadingEpSeason(false);
      return;
    }
    let alive = true;
    setLoadingEpSeason(true);
    void onLoadSeasonEpisodes(epSeasonFilter)
      .then((eps) => {
        if (!alive || !eps?.length) return;
        setExtraEpisodes((prev) => mergeEpisodes(prev, eps));
      })
      .catch(() => {})
      .finally(() => {
        if (alive) setLoadingEpSeason(false);
      });
    return () => {
      alive = false;
    };
  }, [episodesOpen, epSeasonFilter, allEpisodes, onLoadSeasonEpisodes]);

  // By (season, number), so it also crosses into a lazily loaded next season.
  const nextEpisode = useMemo(() => nextEpisodeAfter(allEpisodes, episode), [allEpisodes, episode]);

  const titleHeading = episode ? `${item.title} · T${episode.season} E${episode.number}` : item.title;
  const loadingArt = useMemo(() => {
    const raw = item.backdrop || item.poster || '';
    const hd = raw.replace(/^(https:\/\/image\.tmdb\.org\/t\/p\/)w\d+\//i, '$1w1280/');
    return resizedImageUrl(hd, 1280);
  }, [item.backdrop, item.poster]);

  // Windows media overlay (WebView2 feeds it from the page's media session): show the
  // title, "OpenTV" and the poster instead of an empty card. Its top line (the page
  // origin) cannot be changed from the page.
  useEffect(() => {
    const ms = typeof navigator !== 'undefined' ? navigator.mediaSession : undefined;
    if (!ms || typeof MediaMetadata === 'undefined') return;
    const poster = /^https:\/\//i.test(item.poster || '') ? item.poster : '';
    try {
      ms.metadata = new MediaMetadata({
        title: episode ? episodeTitle(episode) : item.title,
        artist: episode ? `${item.title} · T${episode.season} E${episode.number} · OpenTV` : 'OpenTV',
        artwork: poster ? [{ src: poster, sizes: '500x750', type: 'image/jpeg' }] : [],
      });
    } catch {
      /* metadata is cosmetic */
    }
    return () => {
      try {
        ms.metadata = null;
      } catch {
        /* ignore */
      }
    };
  }, [item.title, item.poster, episode]);

  useEffect(() => {
    setActiveSource(session.chosen);
    setRankedSources(session.ranked);
    setEpSeasonFilter(session.episode?.season || 1);
    sourceIndexRef.current = session.chosen
      ? Math.max(0, session.ranked.findIndex((s) => s.id === session.chosen?.id))
      : 0;
    triedSourceIdsRef.current = new Set(session.chosen ? [session.chosen.id] : []);
    failedHostsRef.current = new Set();
    lastFailureRefusedRef.current = false;
    setNextDismissed(false);
    setNextCountdown(null);
    setSkippedKinds([]);
    setChapters([]);
    setRemoteSkip(null);
    setEndedEvent(false);
    skipLookupRef.current = '';
    preloadingNextRef.current = '';
  // eslint-disable-next-line react-hooks/exhaustive-deps -- reset only on real playback switches, not when the session is enriched with lazy-loaded episodes.
  }, [session.item.id, session.episode?.id, session.episode?.season, session.episode?.number, session.chosen?.id, session.offlineUrl]);

  // The player's episode list ends here (seasons load lazily in the detail): fetch the rest of
  // this season and the next one so "Siguiente episodio" also crosses a season boundary.
  useEffect(() => {
    setExtraEpisodes([]);
    const cur = session.episode;
    if (!cur || session.item.id.startsWith('local:')) return;
    if (nextEpisodeAfter(session.allEpisodes, cur)) return;
    let alive = true;
    void loadFollowingEpisodes(session.item, cur).then((eps) => {
      if (alive && eps.length > 0) setExtraEpisodes(eps);
    });
    return () => {
      alive = false;
    };
  // eslint-disable-next-line react-hooks/exhaustive-deps -- reset only on real episode switches, not when session is enriched with lazy-loaded episodes.
  }, [session.item.id, session.episode?.id, session.episode?.season, session.episode?.number]);

  // In-player source search: Stremio + JS plugins arrive in adaptive waves, auto-pick cancels
  // remaining waves on play (Kill on Play), and opening "Buscar fuentes" expands on demand.
  useEffect(() => {
    if (session.offlineUrl || session.item.id.startsWith('local:')) return;
    const autoPick = !session.chosen;
    // Re-armed on every run: the reset effect above puts `activeSource` back to `session.chosen`.
    awaitingPickRef.current = autoPick;
    const search = autoPick
      ? getSourceSearch(session.item, session.episode, pluginsRef.current, undefined, 'autoplay')
      : peekSourceSearch(session.item, session.episode, pluginsRef.current);
    activeSearchRef.current = search;
    if (!search) {
      setHasMoreWaves(true);
      return;
    }
    let alive = true;
    const isEpisode = Boolean(session.episode);
    const runtimeMin = runtimeMinutesOf(session.item, session.episode);
    const category = classifyTitle(session.item);
    const capable = isCapablePc();
    let rankedFor = -1;
    let ranked: StreamSource[] = [];
    let timer: ReturnType<typeof setInterval> | null = null;

    const evaluate = () => {
      if (!alive) return;
      const st = search.state;
      setSearchPending(!(st.stremioDone && st.jsDone));
      setHasMoreWaves(st.hasMoreWaves);
      const count = st.raw.length;
      if (count !== rankedFor) {
        ranked = rankSources(st.raw, forTitle(sourcePrefsRef.current, session.item), isEpisode, undefined, runtimeMin, category);
        rankedFor = count;
        // After the pick (or when "Buscar fuentes" expands waves), update the picker and fallbacks.
        if (!awaitingPickRef.current && ranked.length > 0) setRankedSources(ranked);
      }
      if (!awaitingPickRef.current) return;
      const prog = describeSearch(st, forTitle(sourcePrefsRef.current, session.item), isEpisode, Date.now(), capable, ranked, category);
      if (!prog.ready) {
        setStatusMsg(prog.status);
        return;
      }
      awaitingPickRef.current = false;
      if (timer) clearInterval(timer);
      timer = null;
      const best = prog.ranked[0];
      if (!best) {
        const why = st.failures.slice(0, 2).map((f) => f.message).join(' · ');
        setErrorMsg(why || 'No se encontraron fuentes para este título');
        setLoading(false);
        return;
      }
      // Kill on Play: stop remaining slow waves immediately so playback gets full CPU/network.
      search.cancel();
      setRankedSources(prog.ranked);
      sourceIndexRef.current = 0;
      triedSourceIdsRef.current = new Set([best.id]);
      setStatusMsg('Cargando…');
      setActiveSource(best);
    };

    const unsubscribe = search.subscribe(evaluate);
    // Time-based readiness (grace window) needs a tick even when nothing new arrives.
    if (autoPick && awaitingPickRef.current) timer = setInterval(evaluate, 400);
    return () => {
      alive = false;
      unsubscribe();
      if (timer) clearInterval(timer);
    };
  // eslint-disable-next-line react-hooks/exhaustive-deps -- run only on real playback switches, not when the session is enriched with lazy-loaded episodes.
  }, [session.item.id, session.episode?.id, session.episode?.season, session.episode?.number, session.chosen?.id, session.offlineUrl]);

  // Record a positive playback outcome once the active source has played smoothly for >= 30 s.
  useEffect(() => {
    if (!activeSource) return;
    if (playSuccessRecordedRef.current === activeSource.id) return;
    const id = window.setInterval(() => {
      if (currentTimeRef.current >= 30 && playSuccessRecordedRef.current !== activeSource.id) {
        playSuccessRecordedRef.current = activeSource.id;
        recordPlayOutcome(activeSource.addonId, classifyTitle(session.item), true);
        window.clearInterval(id);
      }
    }, 3000);
    return () => window.clearInterval(id);
  }, [activeSource, session.item]);

  // When the user opens "Buscar fuentes" in the player, expand any waves stopped by Kill on Play.
  useEffect(() => {
    if (!sourcesOpen || session.offlineUrl || session.item.id.startsWith('local:')) return;
    let search = activeSearchRef.current;
    if (!search) {
      search = getSourceSearch(session.item, session.episode, pluginsRef.current, undefined, 'full');
      activeSearchRef.current = search;
      const isEpisode = Boolean(session.episode);
      const runtimeMin = runtimeMinutesOf(session.item, session.episode);
      const category = classifyTitle(session.item);
      const unsub = search.subscribe((st) => {
        setSearchPending(!(st.stremioDone && st.jsDone));
        setHasMoreWaves(st.hasMoreWaves);
        const ranked = rankSources(st.raw, forTitle(sourcePrefsRef.current, session.item), isEpisode, undefined, runtimeMin, category);
        if (ranked.length > 0) setRankedSources(ranked);
      });
      return () => unsub();
    }
    if (search.state.hasMoreWaves) {
      search.expandSearch({ mode: 'full' });
    }
  }, [sourcesOpen, session.item, session.episode, session.offlineUrl]);

  // Sync player volume with OS system volume (desktop/Tauri), including external system changes.
  const volumeRef = useRef(volume);
  volumeRef.current = volume;
  const mutedRef = useRef(muted);
  mutedRef.current = muted;
  useEffect(() => {
    let alive = true;
    const tick = async () => {
      try {
        const r: any = await desktopApi.systemVolume('get');
        if (!alive) return;
        const v = typeof r?.volume === 'number' ? r.volume : typeof r?.level === 'number' ? r.level : null;
        if (typeof v === 'number' && !Number.isNaN(v)) {
          systemVolRef.current = true;
          const nv = Math.max(0, Math.min(1, v));
          if (Math.abs(nv - volumeRef.current) > 0.01) setVolume(nv);
        }
        if (typeof r?.muted === 'boolean') {
          systemVolRef.current = true;
          const nm = Boolean(r.muted);
          if (nm !== mutedRef.current) setMuted(nm);
        }
      } catch {}
    };
    void tick();
    const id = window.setInterval(() => { void tick(); }, 1000);
    return () => { alive = false; window.clearInterval(id); };
  }, []);

  const applyVolume = useCallback((next: number, nextMuted?: boolean) => {
    const clamped = Math.max(0, Math.min(1, Number(next.toFixed(2))));
    setVolume(clamped);
    if (typeof nextMuted === 'boolean') setMuted(nextMuted);
    else if (clamped > 0) setMuted(false);
    if (systemVolRef.current) {
      void desktopApi.systemVolume('set', clamped).catch(() => {});
      if (typeof nextMuted === 'boolean') void desktopApi.systemVolume('mute', nextMuted).catch(() => {});
    } else {
      const v = videoRef.current;
      if (v) { v.volume = clamped; if (typeof nextMuted === 'boolean') v.muted = nextMuted; }
    }
  }, []);

  const toggleMute = useCallback(() => {
    setMuted((m) => {
      const next = !m;
      if (systemVolRef.current) void desktopApi.systemVolume('mute', next).catch(() => {});
      else if (videoRef.current) videoRef.current.muted = next;
      return next;
    });
  }, []);

  const wakeHud = useCallback(() => {
    setHudVisible(true);
    if (hudTimerRef.current) clearTimeout(hudTimerRef.current);
    hudTimerRef.current = setTimeout(() => {
      if (videoRef.current && !videoRef.current.paused) setHudVisible(false);
    }, 3200);
  }, []);

  /**
   * Makes sure the cues around `t` of a windowed embedded subtitle are loaded: extracts the
   * window that covers `t` (or the next one when playback nears the end of what is loaded)
   * and merges its cues. Returns false when nothing could be loaded this time.
   */
  const ensureSubWindow = useCallback(async (sub: ExternalSubtitle, t: number): Promise<boolean> => {
    if (subWindowRef.current.id !== sub.id) {
      subWindowRef.current = { id: sub.id, ranges: [], busy: false, retryAt: 0 };
    }
    const w = subWindowRef.current;
    const pos = Math.max(0, t);
    const cur = w.ranges.find(([a, b]) => pos >= a && pos < b);
    if (cur && cur[1] - pos > SUB_WINDOW_LEAD_SECS) return true;
    if (w.busy || Date.now() < w.retryAt) return false;
    const start = cur ? cur[1] : Math.max(0, Math.floor(pos - 5));
    w.busy = true;
    const ctrl = new AbortController();
    const timer = setTimeout(() => ctrl.abort(), 100_000);
    try {
      const sep = sub.url.includes('?') ? '&' : '?';
      const resp = await fetch(`${sub.url}${sep}start=${start}&dur=${SUB_WINDOW_SECS}`, { signal: ctrl.signal });
      if (!resp.ok) throw new Error(`HTTP ${resp.status}`);
      const partial = resp.headers.get('X-OpenTV-Partial') === '1';
      const cues = parseSubtitles(decodeSubtitleBytes(new Uint8Array(await resp.arrayBuffer())));
      if (subWindowRef.current !== w) return false;
      // A partial window (the torrent stalled) only covers up to its last cue; retry later.
      const end = partial ? Math.max(start + 1, ...cues.map((c) => c.start)) : start + SUB_WINDOW_SECS;
      if (partial) w.retryAt = Date.now() + 15_000;
      w.ranges = mergeRanges([...w.ranges, [start, end]]);
      const merged = mergeCues(subCueCacheRef.current.get(sub.id) || [], cues);
      subCueCacheRef.current.set(sub.id, merged);
      if (activeSubIdRef.current === sub.id) setSubCues(merged);
      return true;
    } catch {
      if (subWindowRef.current === w) w.retryAt = Date.now() + 10_000;
      return false;
    } finally {
      clearTimeout(timer);
      w.busy = false;
    }
  }, []);

  const selectSubtitle = useCallback(
    async (sub: ExternalSubtitle | null) => {
      // Leaving a burned (bitmap) subtitle: restart the stream without it.
      if (compatBurnRef.current !== null && sub?.burnIndex === undefined) void applyBurnRef.current(null);
      if (sub && sub.burnIndex !== undefined) {
        activeSubIdRef.current = sub.id;
        setActiveSubId(sub.id);
        setSubCues([]);
        const ok = await applyBurnRef.current(sub.burnIndex);
        if (!ok && activeSubIdRef.current === sub.id) {
          notify('No se pudo dibujar este subtítulo en el video');
          activeSubIdRef.current = 'off';
          setActiveSubId('off');
        }
        return;
      }
      if (!sub) {
        activeSubIdRef.current = 'off';
        setActiveSubId('off');
        setSubCues([]);
        return;
      }
      activeSubIdRef.current = sub.id;
      setActiveSubId(sub.id);
      const cached = subCueCacheRef.current.get(sub.id);
      if (sub.windowed) {
        // Torrent: cues arrive window by window around the playback position (see the effect below).
        setSubCues(cached || []);
        setLoadingSub(true);
        const ok = await ensureSubWindow(sub, currentTimeRef.current);
        if (activeSubIdRef.current !== sub.id) return;
        setLoadingSub(false);
        if (!ok && !subCueCacheRef.current.get(sub.id)?.length) {
          notify('El subtítulo incrustado aún se está descargando; se reintentará');
        }
        return;
      }
      if (cached) {
        setSubCues(cached);
        return;
      }
      setLoadingSub(true);
      try {
        const download = async (url: string): Promise<SubtitleCue[]> => {
          const ctrl = new AbortController();
          const timer = setTimeout(() => ctrl.abort(), 25_000);
          try {
            const resp = await fetch(url, { signal: ctrl.signal });
            if (!resp.ok) throw new Error(`HTTP ${resp.status}`);
            const bytes = await maybeGunzip(new Uint8Array(await resp.arrayBuffer()));
            return parseSubtitles(decodeSubtitleBytes(bytes));
          } finally {
            clearTimeout(timer);
          }
        };
        const candidates = [sub.url, sub.directUrl].filter(
          (u, i, arr): u is string => Boolean(u) && arr.indexOf(u) === i,
        );
        if (candidates.length === 0) throw new Error('sin URL');
        let cues: SubtitleCue[] = [];
        let lastErr: unknown = null;
        for (const url of candidates) {
          try {
            cues = await download(url);
            lastErr = null;
            if (cues.length > 0) break;
          } catch (err) {
            lastErr = err;
          }
        }
        if (lastErr && cues.length === 0) throw lastErr;
        // Only apply if this subtitle is still the active selection.
        if (activeSubIdRef.current !== sub.id) return;
        if (cues.length > 0) subCueCacheRef.current.set(sub.id, cues);
        setSubCues(cues);
        if (cues.length === 0) notify('No se pudieron leer las líneas del subtítulo');
      } catch {
        if (activeSubIdRef.current !== sub.id) return;
        notify('No se pudo descargar el subtítulo');
        activeSubIdRef.current = 'off';
        setActiveSubId('off');
        setSubCues([]);
      } finally {
        if (activeSubIdRef.current === sub.id || activeSubIdRef.current === 'off') {
          setLoadingSub(false);
        }
      }
    },
    [ensureSubWindow, notify],
  );

  // Windowed embedded subtitle: keep the cues ahead of the playback position loaded
  // (also called on every `timeupdate` through `timeSignatureRef`).
  const windowedSub = useMemo(
    () => (activeSubId === 'off' || loadingSub ? null : embeddedSubs.find((s) => s.id === activeSubId && s.windowed) || null),
    [activeSubId, embeddedSubs, loadingSub],
  );
  useEffect(() => {
    if (windowedSub) void ensureSubWindow(windowedSub, currentTimeRef.current);
  }, [ensureSubWindow, windowedSub]);

  // Reset subtitles only when the actual media item/episode changes.
  useEffect(() => {
    const seeded = session.initialSubtitles || [];
    activeSubIdRef.current = 'off';
    subCueCacheRef.current.clear();
    setExtSubs(seeded);
    externalSubsRef.current = seeded;
    setActiveSubId('off');
    setSubCues([]);

    if (seeded.length > 0 && playbackPrefsRef.current.subtitlesEnabled) {
      // Sibling files next to a local video are the user's own: fall back to the first one.
      const autoLocal = pickBestSubtitle(seeded, playbackPrefsRef.current.preferredSubLang) || seeded[0];
      if (autoLocal) void selectSubtitle(autoLocal);
    }
  }, [item.id, episode?.id, session.initialSubtitles, selectSubtitle]);

  // Embedded tracks are the absolute priority: the file's own subtitles match its timing
  // exactly. A late probe may arrive after an online subtitle was auto-picked, so replace
  // only that automatic choice (never a track the viewer picked by hand).
  useEffect(() => {
    if (embeddedSubs.length === 0 || !playbackPrefsRef.current.subtitlesEnabled) return;
    if (activeSubIdRef.current !== 'off' && activeSubIdRef.current !== autoSubIdRef.current) return;
    const auto = pickBestSubtitle(embeddedSubs, playbackPrefsRef.current.preferredSubLang, subtitleVideoContext);
    if (!auto) return;
    autoSubIdRef.current = auto.id;
    void selectSubtitle(auto);
  }, [embeddedSubs, selectSubtitle, subtitleVideoContext.release]);

  // Only re-query subtitle plugins when the set of enabled subtitle plugins really changes
  // (the plugin array identity changes on every store save, e.g. each progress tick).
  const pluginsRef = useRef(plugins);
  pluginsRef.current = plugins;
  const subPluginsKey = useMemo(
    () =>
      plugins
        .filter((p) => !p.disabled && p.hasSubtitles)
        .map((p) => p.baseUrl || p.url)
        .join('|'),
    [plugins],
  );

  // Attach subtitles bundled directly by the active JS source (e.g. Xuper TV synced .srt tracks).
  useEffect(() => {
    const bundled = activeSource?.subtitles;
    if (!bundled || bundled.length === 0) return;
    let alive = true;
    const mappedRaw: ExternalSubtitle[] = bundled.map((s, idx) => ({
      id: `src_${activeSource.addonId}_${idx}`,
      url: s.url,
      directUrl: s.url,
      lang: s.lang || 'es',
      label: s.label || (s.lang?.startsWith('es') ? 'Español' : s.lang?.startsWith('en') ? 'Inglés' : s.lang || 'Subtítulo'),
      source: activeSource.addonName || 'Fuente',
      origin: 'embedded',
    }));
    void desktopApi
      .service<{ subtitles?: Array<{ url: string }> }>('proxySubtitles', {
        subtitles: mappedRaw.map((s) => ({ url: s.url, lang: s.lang })),
        allowLan: false,
      })
      .catch(() => null)
      .then((proxied) => {
        if (!alive) return;
        const mapped = mappedRaw.map((s, idx) => ({
          ...s,
          url: proxied?.subtitles?.[idx]?.url || s.url,
        }));
        const seen = new Set(externalSubsRef.current.map((x) => x.directUrl || x.url));
        const next = [...mapped.filter((x) => !seen.has(x.directUrl || x.url)), ...externalSubsRef.current];
        externalSubsRef.current = next;
        setExtSubs(next);
        if (
          (activeSubIdRef.current === 'off' || activeSubIdRef.current === autoSubIdRef.current) &&
          embeddedTextCountRef.current === 0 &&
          playbackPrefsRef.current.subtitlesEnabled
        ) {
          const autoSub = pickBestSubtitle(next, playbackPrefsRef.current.preferredSubLang, subtitleVideoContext);
          if (autoSub && autoSub.id !== activeSubIdRef.current) {
            autoSubIdRef.current = autoSub.id;
            void selectSubtitle(autoSub);
          }
        }
      });
    return () => {
      alive = false;
    };
  }, [activeSource]);

  // Fetch external subtitles without clobbering a subtitle the user already activated.
  // Plugin subtitles (OpenSubtitles) arrive first, SubDL (through the core) right after.
  useEffect(() => {
    if (item.id.startsWith('local:')) return;
    let alive = true;
    const added = new Set<string>();
    const apply = async (all: ExternalSubtitle[]) => {
      const subs = all.filter((s) => !added.has(s.id));
      if (!alive || subs.length === 0) return;
      subs.forEach((s) => added.add(s.id));
      // SubDL files are already served by the local core: only remote URLs go through the proxy.
      const remote = subs.filter((s) => s.origin !== 'subdl');
      const proxied =
        remote.length > 0
          ? await desktopApi
              .service<{ subtitles?: Array<{ lang: string; url: string | null } | null> }>('proxySubtitles', {
                subtitles: remote.map((s) => ({ lang: s.lang, url: s.url })),
                allowLan: false,
              })
              .catch(() => null)
          : null;
      if (!alive) return;
      const proxiedUrl = new Map(remote.map((s, idx) => [s.id, proxied?.subtitles?.[idx]?.url || s.url]));
      const mapped: ExternalSubtitle[] = subs.map((s) => ({
        ...s,
        url: proxiedUrl.get(s.id) || s.url,
        directUrl: s.url,
      }));
      const seen = new Set(externalSubsRef.current.map((x) => x.id));
      const next = [...externalSubsRef.current, ...mapped.filter((x) => !seen.has(x.id))];
      externalSubsRef.current = next;
      setExtSubs(next);
      // Auto-select only when the viewer has no manual choice. This runs for the partial
      // OpenSubtitles list and again for the final TSDB list, so a better release/FPS
      // match can replace the first automatic pick.
      if (
        (activeSubIdRef.current === 'off' || activeSubIdRef.current === autoSubIdRef.current) &&
        embeddedTextCountRef.current === 0 &&
        playbackPrefsRef.current.subtitlesEnabled
      ) {
        const autoSub = pickBestSubtitle(next, playbackPrefsRef.current.preferredSubLang, subtitleVideoContext);
        if (autoSub && autoSub.id !== activeSubIdRef.current) {
          autoSubIdRef.current = autoSub.id;
          void selectSubtitle(autoSub);
        }
      }
    };
    // Sequential: the final list only adds what the partial one did not have.
    let chain = Promise.resolve();
    void fetchExternalSubtitles(
      item,
      episode,
      pluginsRef.current,
      (partial) => {
        chain = chain.then(() => apply(partial));
      },
      subtitleVideoContext.release || '',
    )
      .then((subs) => {
        chain = chain.then(() => apply(subs));
        return chain;
      })
      .catch(() => {});
    return () => {
      alive = false;
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [item.id, episode?.id, subPluginsKey, session.initialSubtitles, selectSubtitle, subtitleVideoContext.release]);

  // The probe often finishes after the subtitle search: re-evaluate the automatic pick
  // with the real FPS/duration, but never override a manual choice.
  useEffect(() => {
    if (!playbackPrefsRef.current.subtitlesEnabled) return;
    if (embeddedTextCountRef.current > 0) return;
    if (extSubs.length === 0) return;
    if (activeSubIdRef.current !== 'off' && activeSubIdRef.current !== autoSubIdRef.current) return;
    const best = pickBestSubtitle(extSubs, playbackPrefsRef.current.preferredSubLang, subtitleVideoContext);
    if (!best || best.id === activeSubIdRef.current) return;
    autoSubIdRef.current = best.id;
    void selectSubtitle(best);
  }, [probedDuration, probedFps]);

  useEffect(() => {
    unmountedRef.current = false;
    return () => {
      unmountedRef.current = true;
      if (hlsRef.current) {
        hlsRef.current.destroy();
        hlsRef.current = null;
      }
      void desktopApi.service('compatStop', {});
      void desktopApi.service('abortMedia', {});
      void desktopApi.service('torrentStop', {});
    };
  }, []);

  // One FFmpeg probe per media URL: the pre-play check, the background track probe and the
  // duration probe used to spawn up to three ffmpeg processes against the same remote file.
  const probeCacheRef = useRef<Map<string, Promise<MediaProbeResponse | null>>>(new Map());
  // FFmpeg inputs on the home network need the same per-plugin LAN permission as playback.
  const allowLanRef = useRef(false);
  allowLanRef.current = Boolean(
    activeSource?.isJsPlugin && plugins.find((p) => p.id === activeSource.addonId)?.allowLan,
  );
  const probeMedia = useCallback((url: string, headers: Record<string, string>) => {
    let p = probeCacheRef.current.get(url);
    if (!p) {
      p = desktopApi.service<MediaProbeResponse>('mediaProbe', { url, headers, allowLan: allowLanRef.current }).catch(() => null);
      probeCacheRef.current.set(url, p);
      // Container chapters ("Opening", "Ending"...) give exact intro/credits for this file.
      void p.then((r) => {
        if (unmountedRef.current || url !== rawStreamUrlRef.current) return;
        setChapters(Array.isArray(r?.chapters) ? r.chapters.slice(0, 256) : []);
      });
      // A failed probe may be retried later (e.g. after a proxy fallback).
      void p.then((r) => {
        if (!r) probeCacheRef.current.delete(url);
      });
    }
    return p;
  }, []);

  const activateCompatMode = useCallback(
    async (
      rawUrl: string,
      mode: 'copy' | 'transcode',
      startSec: number,
      audioIdx: number,
      hevc = false,
      subTracks?: ProbedSubtitleTrack[],
    ): Promise<boolean> => {
      const res = await desktopApi.service<{
        returnValue?: boolean;
        token?: string;
        streamUrl?: string;
        subtitleBaseUrl?: string;
        hwEncoder?: string;
      }>('compatStart', {
        url: rawUrl,
        headers: activeSource?.headers || {},
        hevc,
        audio: audioIdx,
        mode,
        allowLan: allowLanRef.current,
      });
      // Cancelled while FFmpeg was starting: never leave it running behind the Detail screen.
      if (unmountedRef.current) {
        void desktopApi.service('compatStop', {});
        return false;
      }
      if (!res?.returnValue || !res.streamUrl) {
        compatUnavailableRef.current = true;
        return false;
      }
      const base = res.streamUrl.split('?')[0];
      compatBaseUrlRef.current = base;
      compatModeRef.current = mode;
      compatAudioRef.current = audioIdx;
      compatOffsetRef.current = Math.max(0, startSec);
      triedCompatRef.current = mode;
      setCompatActive(true);
      setActiveAudioIdx(audioIdx);
      setCompatBadge(
        mode === 'copy'
          ? 'Remux HD'
          : res.hwEncoder && res.hwEncoder !== 'libx264'
            ? `GPU ${res.hwEncoder.replace('h264_', '').toUpperCase()}`
            : 'Modo compatible',
      );
      if (res.subtitleBaseUrl && subTracks && subTracks.length > 0) {
        setEmbeddedSubs(embeddedSubtitleList(subTracks, res.token || '', res.subtitleBaseUrl, rawUrl));
      }
      setResolvedUrl(buildCompatStreamUrl(base, startSec, audioIdx, mode, compatBurnRef.current));
      return true;
    },
    [activeSource?.headers],
  );

  /**
   * Burns bitmap subtitle `idx` into the video (null = stop burning) by restarting the compat
   * stream at the current position; switches to compat first when playing natively.
   */
  const applyBurn = useCallback(
    async (idx: number | null): Promise<boolean> => {
      const prev = compatBurnRef.current;
      if (prev === idx) return true;
      const pos = currentTimeRef.current;
      compatBurnRef.current = idx;
      if (compatActiveRef.current && compatBaseUrlRef.current) {
        if (idx !== null) {
          if (prev === null) modeBeforeBurnRef.current = compatModeRef.current;
          compatModeRef.current = 'transcode';
        } else {
          compatModeRef.current = modeBeforeBurnRef.current;
        }
        compatOffsetRef.current = pos;
        setLoading(true);
        setStatusMsg(idx !== null ? 'Dibujando los subtítulos en el video…' : 'Quitando los subtítulos del video…');
        setResolvedUrl(
          buildCompatStreamUrl(compatBaseUrlRef.current, pos, compatAudioRef.current, compatModeRef.current, idx),
        );
        return true;
      }
      if (idx === null) return true;
      const rawUrl = rawStreamUrlRef.current;
      if (!rawUrl) {
        compatBurnRef.current = prev;
        return false;
      }
      // It was playing natively: turning the subtitle off later goes back to a plain remux.
      modeBeforeBurnRef.current = 'copy';
      setLoading(true);
      setStatusMsg('Dibujando los subtítulos en el video…');
      const ok = await activateCompatMode(rawUrl, 'transcode', pos, activeAudioIdxRef.current, probedHevcRef.current);
      if (!ok) {
        compatBurnRef.current = prev;
        setLoading(false);
      }
      return ok;
    },
    [activateCompatMode],
  );
  applyBurnRef.current = applyBurn;

  // Resolve and start stream
  useEffect(() => {
    let alive = true;
    triedProxyRef.current = false;
    triedCompatRef.current = 'none';
    compatOffsetRef.current = 0;
    compatBaseUrlRef.current = '';
    rawStreamUrlRef.current = '';
    compatBurnRef.current = null;
    probedHevcRef.current = false;
    if (activeSubIdRef.current.startsWith('emb_img_')) {
      activeSubIdRef.current = 'off';
      setActiveSubId('off');
    }
    setErrorMsg('');
    setTorrentBadge('');
    setCompatBadge('');
    setCompatActive(false);
    setProbedDuration(0);
    setProbedFps(0);
    // The <video> duration belongs to the previous source until the new one reports its own.
    setDuration(0);
    setAudioTracks([]);
    setActiveAudioIdx(0);
    setEmbeddedSubs([]);
    setLoading(true);
    setResolvedUrl('');

    const run = async () => {
      let mediaUrl = '';
      if (offlineUrl) {
        setStatusMsg('Abriendo descarga local…');
        mediaUrl = offlineUrl;
      } else {
        const src = activeSource;
        if (!src) {
          // The in-player search is still choosing; its effect sets the source.
          if (awaitingPickRef.current) return;
          setErrorMsg('No se seleccionó ninguna fuente');
          setLoading(false);
          return;
        }

        if (src.infoHash && !src.url) {
          setStatusMsg(searchingOtherRef.current ? 'Buscando otra fuente…' : 'Cargando…');
          const alts = torrentRaceAlternatives(src, rankedSources, 3).map((a) => ({
            infoHash: a.infoHash,
            fileIdx: a.fileIdx,
            sources: a.trackers,
            filename: a.filename,
          }));
          const res = await desktopApi.service<{ url?: string; errorText?: string }>('torrentStart', {
            infoHash: src.infoHash,
            fileIdx: src.fileIdx,
            sources: src.trackers,
            filename: src.filename,
            season: episode?.season || 0,
            episode: episode?.number || 0,
            alternatives: alts,
          });
          // Cancelled (Esc / Volver) while the torrent was starting: stop it, play nothing.
          if (unmountedRef.current) {
            void desktopApi.service('torrentStop', {});
            return;
          }
          if (!alive) return;
          if (res?.url) {
            recordSourceHealth(src, true);
            mediaUrl = res.url;
          } else {
            recordSourceHealth(src, false);
            setErrorMsg(res?.errorText || 'No se pudo iniciar el torrent');
            setLoading(false);
            return;
          }
        } else {
          setStatusMsg(searchingOtherRef.current ? 'Buscando otra fuente…' : 'Cargando…');
          const hasHeaders = Object.keys(src.headers || {}).length > 0;
          const allowLan = Boolean(src.isJsPlugin && plugins.find((p) => p.id === src.addonId)?.allowLan);
          // Cheap 2-byte check: free file hosts often answer 403/429 (expired link or rate
          // limit), so a refusal skips straight to the next source instead of trying FFmpeg.
          // It runs in parallel with the resolve (both hit the same host) to save a round trip.
          const resolvePromise = desktopApi.service<{ url?: string; proxyPath?: string; token?: string; isHls?: boolean }>(
            'resolveExternal',
            {
              url: src.url,
              headers: src.headers || {},
              forceProxy: hasHeaders,
              allowLan,
            },
          ).catch(() => null);
          if (!allowLan) {
            const check = await desktopApi.service<{ status?: number; code?: string }>('pluginFetch', {
              url: src.url,
              method: 'GET',
              headers: { ...(src.headers || {}), Range: 'bytes=0-1' },
              maxBytes: 2,
              timeoutMs: 7000,
            });
            if (!alive) return;
            const status = Number(check?.status || 0);
            const refused = check ? isRefusalStatus(status) || check.code === 'timeout' || check.code === 'network' : false;
            if (refused) {
              const host = streamHost(src.url);
              if (host) failedHostsRef.current.add(host);
              lastFailureRefusedRef.current = true;
              recordSourceHealth(src, false);
              tryFallbackSourceRef.current();
              return;
            }
          }
          const res = await resolvePromise;
          if (unmountedRef.current) {
            void desktopApi.service('abortMedia', {});
            return;
          }
          if (!alive) return;
          if (res?.token) void desktopApi.service('abortMedia', { exceptToken: res.token });
          mediaUrl = res?.proxyPath || res?.url || src.url;
          // Extension-less playlists (sniffed by Content-Type in Rust) must still go through hls.js.
          if (res?.isHls) knownHlsRef.current.add(mediaUrl);
        }
      }

      if (!alive || !mediaUrl) return;
      rawStreamUrlRef.current = mediaUrl;
      const isHls = isHlsUrl(mediaUrl, knownHlsRef.current);
      const startSec = session.startPositionMs && session.startPositionMs > 5000 ? session.startPositionMs / 1000 : 0;
      const hint = proactiveCompatHint(activeSource, mediaUrl);

      if (!isHls && hint) {
        setStatusMsg('Preparando el video…');
        const probe = await probeMedia(mediaUrl, activeSource?.headers || {});
        if (!alive) return;
        if (probe?.available) {
          if (probe.durationSec && probe.durationSec > 0) setProbedDuration(probe.durationSec);
          if (probe.frameRate && probe.frameRate > 0) setProbedFps(probe.frameRate);
          probedHevcRef.current = probe.videoCodec === 'hevc';
          const tracks = probe.audioTracks || [];
          setAudioTracks(tracks);
          const bestAudio = pickPreferredAudioIndex(tracks, playbackPrefs.preferredAudio);
          const probed: 'copy' | 'transcode' | null =
            probe.recommendation === 'videoCopy'
              ? 'copy'
              : probe.recommendation === 'transcode'
                ? 'transcode'
                : null;
          // A probe that identified the codecs and says "native" wins over the filename heuristic.
          const mode = probed ?? (probe.videoCodec ? null : hint);
          if (mode) {
            const started = await activateCompatMode(
              mediaUrl,
              mode,
              startSec,
              bestAudio,
              probe.videoCodec === 'hevc',
              probe.subtitleTracks,
            );
            if (started || !alive) return;
          }
        }
      }

      // Fast native path + background probe for multi-audio / embedded subtitles / silent-audio protection
      setStatusMsg('Cargando video…');
      setResolvedUrl(mediaUrl);
      if (!isHls) {
        // Wait for the first playable frame: the probe opens its own connection to the host.
        const probeUrl = mediaUrl;
        void waitForFirstFrame(videoRef.current, probeUrl, () => alive)
          .then((stillAlive) => (stillAlive ? probeMedia(probeUrl, activeSource?.headers || {}) : null))
          .then(async (probe) => {
            if (!alive || !probe?.available) return;
            if (probe.durationSec && probe.durationSec > 0) setProbedDuration(probe.durationSec);
            if (probe.frameRate && probe.frameRate > 0) setProbedFps(probe.frameRate);
            probedHevcRef.current = probe.videoCodec === 'hevc';
            const tracks = probe.audioTracks || [];
            setAudioTracks(tracks);
            const bestAudio = pickPreferredAudioIndex(tracks, playbackPrefs.preferredAudio);
            setActiveAudioIdx(bestAudio);
            // Bitmap-only file: list its tracks right away (burning needs no subtitle session).
            if (!probe.subtitleTracks?.some((st) => st.textBased) && probe.subtitleTracks?.some((st) => st.imageBased)) {
              setEmbeddedSubs(embeddedSubtitleList(probe.subtitleTracks, '', '', mediaUrl));
            }
            if (probe.subtitleTracks?.some((st) => st.textBased)) {
              const sess = await desktopApi.service<{ token?: string; subtitleBaseUrl?: string }>('compatStart', {
                url: mediaUrl,
                headers: activeSource?.headers || {},
                hevc: probe.videoCodec === 'hevc',
                audio: bestAudio,
                mode: probe.recommendation === 'videoCopy' ? 'copy' : 'transcode',
                allowLan: allowLanRef.current,
              });
              if (!alive) return;
              if (sess?.subtitleBaseUrl) {
                compatBaseUrlRef.current = (sess as { streamUrl?: string }).streamUrl?.split('?')[0] || compatBaseUrlRef.current;
                setEmbeddedSubs(
                  embeddedSubtitleList(probe.subtitleTracks, sess.token || '', sess.subtitleBaseUrl, mediaUrl),
                );
              }
            }
            // If file actually has an incompatible audio/video codec (e.g. MKV AC3/DTS) and we aren't in compat yet, switch seamlessly!
            if (
              triedCompatRef.current === 'none' &&
              (probe.recommendation === 'videoCopy' || probe.recommendation === 'transcode')
            ) {
              const cur = videoRef.current?.currentTime || startSec;
              const mode = probe.recommendation === 'videoCopy' ? 'copy' : 'transcode';
              await activateCompatMode(mediaUrl, mode, cur, bestAudio, probe.videoCodec === 'hevc', probe.subtitleTracks);
            }
          });
      }
    };

    void run();
    return () => {
      alive = false;
    };
  }, [activeSource, offlineUrl, episode?.season, episode?.number]);

  // Torrent stats badge polling
  useEffect(() => {
    if (offlineUrl || !activeSource?.infoHash || activeSource.url) return;
    const timer = setInterval(async () => {
      const st = await desktopApi.service<{
        active?: boolean;
        ready?: boolean;
        racing?: number;
        peers?: number;
        speed?: number;
      }>('torrentStats', {});
      if (!st?.active) return;
      if (!st.ready) {
        setStatusMsg('Cargando video…');
      } else {
        setTorrentBadge('');
      }
    }, 1200);
    return () => clearInterval(timer);
  }, [activeSource, offlineUrl]);

  const tryFallbackSource = useCallback(() => {
    const failure = lastFailureRefusedRef.current
      ? SOURCES_REFUSED_MESSAGE
      : playbackFailureMessage(mediaErrorCodeRef.current, !compatUnavailableRef.current);
    if (offlineUrl) {
      setErrorMsg(
        mediaErrorCodeRef.current === 3 || mediaErrorCodeRef.current === 4 ? failure : 'No se pudo reproducir el archivo',
      );
      setLoading(false);
      return;
    }
    const nextIdx = pickNextSourceIndex(rankedSources, triedSourceIdsRef.current, failedHostsRef.current);
    if (nextIdx >= 0) {
      sourceIndexRef.current = nextIdx;
      const fallback = rankedSources[nextIdx];
      triedSourceIdsRef.current.add(fallback.id);
      const q = fallback.quality === 'unknown' ? 'Auto' : fallback.quality;
      notify(
        lastFailureRefusedRef.current
          ? `El servidor rechazó la fuente · probando otra (${q})…`
          : `Probando siguiente fuente (${q})…`,
      );
      mediaErrorCodeRef.current = null;
      triedProxyRef.current = false;
      triedCompatRef.current = 'none';
      setActiveSource(fallback);
    } else {
      setErrorMsg(failure);
      setLoading(false);
    }
  }, [offlineUrl, notify, rankedSources]);
  const tryFallbackSourceRef = useRef(tryFallbackSource);
  tryFallbackSourceRef.current = tryFallbackSource;

  // Attach resolvedUrl to <video> / Hls.js
  useEffect(() => {
    const video = videoRef.current;
    if (!video || !resolvedUrl) return;
    if (hlsRef.current) {
      hlsRef.current.destroy();
      hlsRef.current = null;
    }

    const isHls = isHlsUrl(resolvedUrl, knownHlsRef.current);
    const isCompat = resolvedUrl.includes('/compat/');
    const startSec =
      !isCompat && session.startPositionMs && session.startPositionMs > 5000 ? session.startPositionMs / 1000 : 0;
    // One recovery chain per attached URL: hls.js and the <video> element can both report the same failure.
    let handling = false;
    let hlsMediaRecoveries = 0;
    const playbackPos = () => {
      const t = video.currentTime || 0;
      const pos = isCompat ? compatOffsetRef.current + t : t;
      return pos > 0 ? pos : startSec;
    };
    const audioIdx = () => (isCompat ? compatAudioRef.current : activeAudioIdxRef.current);
    const hevcSource = Boolean(activeSource?.isHevc);

    const handleFatalNetwork = async (decodeFailure = false) => {
      if (handling) return;
      handling = true;
      const rawUrl = rawStreamUrlRef.current || resolvedUrl;
      // 1) Try automatic FFmpeg compatibility fallback before giving up on a source (copy -> full transcode).
      // HLS only goes to FFmpeg when hls.js could not decode it (e.g. HEVC/AC3 segments), never on network errors.
      const compatAllowed = Boolean(rawUrl) && (!isHls || decodeFailure);
      if (compatAllowed && triedCompatRef.current === 'none' && !isHls && !hevcSource) {
        setStatusMsg('Preparando el video…');
        const ok = await activateCompatMode(rawUrl, 'copy', playbackPos(), audioIdx());
        if (ok) return;
      } else if (compatAllowed && triedCompatRef.current !== 'transcode') {
        setStatusMsg('Convirtiendo el video para reproducirlo…');
        const ok = await activateCompatMode(rawUrl, 'transcode', playbackPos(), audioIdx(), hevcSource);
        if (ok) return;
      }
      if (!triedProxyRef.current && activeSource?.url && !offlineUrl && !isCompat) {
        triedProxyRef.current = true;
        setStatusMsg('Intentando otra conexión…');
        const allowLan = Boolean(activeSource.isJsPlugin && plugins.find((p) => p.id === activeSource.addonId)?.allowLan);
        const prox = await desktopApi.service<{ url?: string; proxyPath?: string }>('resolveExternal', {
          url: activeSource.url,
          headers: activeSource.headers || {},
          forceProxy: true,
          allowLan,
        });
        const proxUrl = prox?.proxyPath || prox?.url;
        if (proxUrl && proxUrl !== resolvedUrl) {
          rawStreamUrlRef.current = proxUrl;
          setResolvedUrl(proxUrl);
          return;
        }
      }
      if (activeSource) recordSourceHealth(activeSource, false);
      lastFailureRefusedRef.current = false;
      tryFallbackSource();
    };

    if (isHls && Hls.isSupported()) {
      // Seed ABR with the last measured throughput (hls.js assumes 500 kbit/s otherwise) so the
      // first level is not needlessly low; it keeps adapting from real fragment timings.
      const measuredBps = detectPlaybackEnv().measuredMbps * 1_000_000;
      const hls = new Hls({
        enableWorker: true,
        startFragPrefetch: true,
        backBufferLength: 30,
        maxBufferLength: 45,
        // Resume: load the right fragment first instead of fragment 0 + a seek after MANIFEST_PARSED.
        startPosition: startSec > 0 ? startSec : -1,
        ...(measuredBps > 0 ? { abrEwmaDefaultEstimate: Math.min(measuredBps, 200_000_000) } : {}),
      });
      hlsRef.current = hls;
      hls.loadSource(resolvedUrl);
      hls.attachMedia(video);
      hls.on(Hls.Events.MANIFEST_PARSED, () => {
        video.play().catch(() => {});
      });
      // Feed the measured bandwidth into the auto-quality profile (throttled).
      let fragCount = 0;
      hls.on(Hls.Events.FRAG_LOADED, () => {
        fragCount += 1;
        if (fragCount % 8 === 0) recordBandwidthEstimate(hls.bandwidthEstimate);
      });
      hls.on(Hls.Events.ERROR, (_ev, data) => {
        if (data.fatal) {
          if (data.type === Hls.ErrorTypes.NETWORK_ERROR) {
            void handleFatalNetwork();
          } else if (data.type === Hls.ErrorTypes.MEDIA_ERROR && hlsMediaRecoveries < 2) {
            // Standard hls.js recovery ladder: recover, then swap audio codec and recover once more.
            if (hlsMediaRecoveries === 1) hls.swapAudioCodec();
            hlsMediaRecoveries += 1;
            hls.recoverMediaError();
          } else {
            mediaErrorCodeRef.current = 3;
            void handleFatalNetwork(true);
          }
        }
      });
    } else {
      video.src = resolvedUrl;
      video.load();
      if (startSec > 0) {
        const onMeta = () => {
          video.currentTime = startSec;
          video.removeEventListener('loadedmetadata', onMeta);
        };
        video.addEventListener('loadedmetadata', onMeta);
      }
      video.play().catch(() => {});
    }

    const onError = () => {
      // hls.js reports its own fatal errors; the element error would only duplicate them.
      if (hlsRef.current) return;
      if (!video.src) return;
      const code = video.error?.code ?? null;
      mediaErrorCodeRef.current = code;
      void handleFatalNetwork(code === 3 || code === 4);
    };
    video.addEventListener('error', onError);
    return () => {
      video.removeEventListener('error', onError);
      if (hlsRef.current) {
        hlsRef.current.destroy();
        hlsRef.current = null;
      }
    };
  }, [resolvedUrl]);

  useEffect(() => {
    const v = videoRef.current;
    if (!v) return;
    // In Tauri desktop we control OS volume; keep element at full scale to avoid double attenuation.
    v.volume = systemVolRef.current ? 1 : volume;
    v.muted = muted;
    v.playbackRate = speed;
  }, [volume, muted, speed]);

  // Save watch progress every 10s & on unmount
  useEffect(() => {
    const save = () => {
      const v = videoRef.current;
      const effTime = compatActive ? compatOffsetRef.current + (v?.currentTime || 0) : v?.currentTime || 0;
      const effDur = probedDuration > 0 ? probedDuration : (Number.isFinite(v?.duration) && (v?.duration || 0) > 30 ? v!.duration : 0);
      if (effDur > 30 && effTime > 5) {
        onSaveProgressRef.current(Math.floor(effTime * 1000), Math.floor(effDur * 1000));
      }
    };
    const timer = setInterval(save, 10_000);
    return () => {
      clearInterval(timer);
      save();
    };
  }, [compatActive, probedDuration]);

  const nightMode = Boolean(playbackPrefs.nightMode);
  useEffect(() => {
    applyNightModeAudio(videoRef.current, nightMode);
  }, [nightMode, resolvedUrl]);
  useEffect(() => {
    const v = videoRef.current;
    return () => disposeNightModeAudio(v);
  }, []);

  const toggleNightMode = useCallback(() => {
    if (!onToggleNightMode) return;
    const next = !playbackPrefs.nightMode;
    onToggleNightMode();
    notify(next ? 'Modo Noche activado · voces claras' : 'Modo Noche desactivado');
  }, [notify, onToggleNightMode, playbackPrefs.nightMode]);

  const playNextEpisode = useCallback(() => {
    if (!nextEpisode) return;
    setNextCountdown(null);
    setEndedEvent(false);
    // Reuse preloaded ranked sources from the last 2 minutes for an instant jump (0 s search).
    const cached = preloadedNextRef.current;
    if (cached && cached.episodeId === nextEpisode.id && cached.ranked.length > 0) {
      onSwitchSession({
        item,
        episode: nextEpisode,
        allEpisodes,
        chosen: cached.chosen,
        ranked: cached.ranked,
        seasons: session.seasons,
        tmdbTvId: session.tmdbTvId,
      });
      return;
    }
    onSwitchSession({
      item,
      episode: nextEpisode,
      allEpisodes,
      chosen: null,
      ranked: [],
      seasons: session.seasons,
      tmdbTvId: session.tmdbTvId,
    });
  }, [allEpisodes, item, nextEpisode, onSwitchSession, session.seasons, session.tmdbTvId]);

  const effectiveDuration = useMemo(() => {
    if (probedDuration > 0) return probedDuration;
    if (Number.isFinite(duration) && duration > 0) return duration;
    return 0;
  }, [duration, probedDuration]);

  // Wrong-content guard: a direct link whose real duration is far from the episode's TMDB
  // runtime is another version/show (e.g. a remake matched by its Spanish title). Checked once
  // per source; never for torrents (extended cuts), movies, local files or offline downloads.
  useEffect(() => {
    const src = activeSource;
    const runtimeMin = episode?.runtimeMin || 0;
    if (!src || !episode || runtimeMin <= 0 || offlineUrl || item.id.startsWith('local:')) return;
    if (!src.url) return; // torrent (no direct link)
    if (!resolvedUrl || runtimeCheckedIdsRef.current.has(src.id)) return;
    // In compat mode the <video> element only sees an FFmpeg segment: trust the probe only.
    const dur = probedDuration > 0 ? probedDuration : compatActive ? 0 : duration;
    if (!Number.isFinite(dur) || dur <= 0) return;
    runtimeCheckedIdsRef.current.add(src.id);
    if (!runtimeMismatch(dur, runtimeMin)) return;
    triedSourceIdsRef.current.add(src.id);
    const nextIdx = pickSameLanguageSourceIndex(rankedSources, src, triedSourceIdsRef.current, failedHostsRef.current);
    if (nextIdx < 0) {
      console.info(
        `[player] ${src.addonName || src.provider}: duración ${Math.round(dur)} s vs ${runtimeMin} min (TMDB); sin otra fuente, se mantiene`,
      );
      return;
    }
    const next = rankedSources[nextIdx];
    console.info(
      `[player] ${src.addonName || src.provider}: duración ${Math.round(dur)} s vs ${runtimeMin} min (TMDB), parece otra versión; probando ${next.addonName || next.provider}`,
    );
    triedSourceIdsRef.current.add(next.id);
    sourceIndexRef.current = nextIdx;
    searchingOtherRef.current = true;
    mediaErrorCodeRef.current = null;
    videoRef.current?.pause();
    setStatusMsg('Buscando otra fuente…');
    setLoading(true);
    setActiveSource(next);
  }, [activeSource, compatActive, duration, episode, item.id, offlineUrl, probedDuration, rankedSources, resolvedUrl]);

  // Start the next episode's source search in the background during the last 2 minutes
  // (no torrent is started; ranked sources are cached so switching episodes is instant).
  const playbackSec = currentTimeRef.current;
  const inPreloadWindow =
    Boolean(nextEpisode) &&
    !loading &&
    effectiveDuration > 180 &&
    playbackSec > 0 &&
    (playbackSec / effectiveDuration >= 0.85 || effectiveDuration - playbackSec <= 120);
  useEffect(() => {
    if (!inPreloadWindow || !nextEpisode) return;
    if (preloadingNextRef.current === nextEpisode.id) return;
    preloadingNextRef.current = nextEpisode.id;
    // Prefer the winning provider first for a lightweight, silent E+1 pre-resolution.
    const winnerId = activeSource?.addonId || '';
    const winnerOnly = winnerId ? plugins.filter((p) => !p.disabled && p.id === winnerId) : [];
    const targetPlugins = winnerOnly.length > 0 ? winnerOnly : plugins;
    const search = getSourceSearch(item, nextEpisode, targetPlugins, undefined, 'autoplay');
    const titlePrefs = forTitle(sourcePrefs, item);
    const runtimeMin = runtimeMinutesOf(item, nextEpisode);
    const category = classifyTitle(item);
    const unsub = search.subscribe((st) => {
      if (st.raw.length === 0) return;
      const ranked = rankSources(st.raw, titlePrefs, true, undefined, runtimeMin, category);
      if (ranked.length > 0) {
        preloadedNextRef.current = { episodeId: nextEpisode.id, chosen: ranked[0], ranked };
        search.cancel();
      }
    });
    return () => unsub();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [inPreloadWindow, nextEpisode?.id]);

  // Online intro/credits timestamps once the duration is known (AniSkip / IntroDB / TheIntroDB via the core).
  const durationKnown = effectiveDuration > 0;
  useEffect(() => {
    if (!episode || !durationKnown || item.id.startsWith('local:')) return;
    const key = `${item.id}|${episode.id}`;
    if (skipLookupRef.current === key) return;
    skipLookupRef.current = key;
    let alive = true;
    let settled = false;
    void fetchSkipData(item, episode, effectiveDuration).then((d) => {
      settled = true;
      if (alive && d) setRemoteSkip(d);
    });
    return () => {
      alive = false;
      // A source swap resets the duration while the lookup is in flight: allow it to run again
      // (the per-episode cache answers instantly) instead of dropping the result for good.
      if (!settled && skipLookupRef.current === key) skipLookupRef.current = '';
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [durationKnown, episode, item]);

  const skipData = useMemo(
    () => mergeSkipData(segmentsFromChapters(chapters, effectiveDuration), remoteSkip),
    [chapters, effectiveDuration, remoteSkip],
  );
  const creditsStart = episode ? creditsStartSec(effectiveDuration, skipData) : null;
  // The credits time came from real data (chapters / skip databases), not the end-of-file guess.
  const realCredits = creditsStart !== null && skipData?.credits != null && creditsStart === skipData.credits.start;
  const endPhase =
    episode && (started || Boolean(offlineUrl)) ? endPhaseAt(playbackSec, effectiveDuration, creditsStart, endedEvent) : 'playing';
  const showNextCard = Boolean(nextEpisode) && endPhase === 'credits' && !nextDismissed && !errorMsg;
  const showEndScreen = endPhase === 'ended' && !errorMsg;
  const endActions = useMemo(() => endScreenActions(Boolean(nextEpisode)), [nextEpisode]);
  const rawSkipPrompt = episode ? skipPromptAt(playbackSec, effectiveDuration, skipData, false) : null;
  const skipPrompt =
    rawSkipPrompt && !skippedKinds.includes(rawSkipPrompt.kind) && endPhase === 'playing' ? rawSkipPrompt : null;
  const nextStill = useMemo(
    () => (nextEpisode?.thumbnail ? resizedImageUrl(nextEpisode.thumbnail, 480) : ''),
    [nextEpisode?.thumbnail],
  );
  const nextStillFallback = useMemo(
    () => resizedImageUrl(item.backdrop || item.poster, 480),
    [item.backdrop, item.poster],
  );

  // Manual subtitle search (SubtitleCat via Rust) — runs only when the user presses "Buscar".
  const searchMoreSubtitles = useCallback(async () => {
    if (subSearching) return;
    const custom = subQuery.trim();
    setSubSearching(true);
    try {
      const rawId = item.id.replace(/^stremio:/, '');
      const res = await desktopApi.service<{ subtitles?: Array<{ lang: string; url: string }> }>('subtitleCat', {
        imdbId: !custom && /^tt\d+/.test(rawId) ? rawId.split(':')[0] : '',
        kind: item.type === 'movie' ? 'movie' : 'series',
        title: custom || item.title,
        year: item.year || '',
        season: episode?.season || 0,
        episode: episode?.number || 0,
      });
      const found = Array.isArray(res?.subtitles) ? res.subtitles.slice(0, 20) : [];
      if (found.length === 0) {
        notify('No se encontraron más subtítulos');
        return;
      }
      const proxied = await desktopApi.service<{ subtitles?: Array<{ lang: string; url: string | null } | null> }>('proxySubtitles', {
        subtitles: found,
        allowLan: false,
      });
      const mapped: ExternalSubtitle[] = found.map((s, idx) => ({
        id: `scat_${idx}_${s.url}`,
        url: proxied?.subtitles?.[idx]?.url || s.url,
        directUrl: s.url,
        lang: s.lang || 'es',
        label: (s.lang || '').toLowerCase().startsWith('es') ? 'Español' : (s.lang || '').toLowerCase().startsWith('en') ? 'Inglés' : s.lang || 'Subtítulo',
        source: 'Búsqueda manual',
        origin: 'subtitlecat',
      }));
      setExtSubs((prev) => {
        const seen = new Set(prev.map((x) => x.url));
        return [...prev, ...mapped.filter((x) => !seen.has(x.url))];
      });
      notify(`${mapped.length} subtítulo(s) encontrados`);
    } finally {
      setSubSearching(false);
    }
  }, [episode, item, notify, subQuery, subSearching]);

  const loadLocalSubtitleFile = useCallback(
    (e: React.ChangeEvent<HTMLInputElement>) => {
      const file = e.target.files?.[0];
      e.target.value = '';
      if (!file) return;
      if (file.size > 4 * 1024 * 1024) {
        notify('El archivo de subtítulos es demasiado grande');
        return;
      }
      const reader = new FileReader();
      reader.onload = () => {
        const cues = parseSubtitles(decodeSubtitleBytes(reader.result as ArrayBuffer));
        if (cues.length === 0) {
          notify('No se pudieron leer las líneas del subtítulo');
          return;
        }
        const id = `file_${Date.now()}`;
        subCueCacheRef.current.set(id, cues);
        setExtSubs((prev) => [...prev, { id, url: '', lang: 'es', label: file.name, source: 'Archivo de tu equipo' }]);
        activeSubIdRef.current = id;
        autoSubIdRef.current = null;
        setActiveSubId(id);
        setSubCues(cues);
        notify('Subtítulo cargado');
      };
      reader.readAsArrayBuffer(file);
    },
    [notify],
  );

  // Auto-next: a short countdown starts when the "Siguiente episodio" button appears at REAL
  // credits; seeking back (or Esc) cancels it. Without real credits data the button shows with no
  // countdown, so the actual ending is never cut — auto-next then happens at the real end.
  useEffect(() => {
    if (!showNextCard || !playbackPrefs.autoNextEpisode || !realCredits) {
      if (nextCountdown !== null) setNextCountdown(null);
      return;
    }
    if (nextCountdown === null) {
      const secs = autoNextCountdown(effectiveDuration - currentTimeRef.current);
      nextCountdownStartRef.current = secs;
      setNextCountdown(secs);
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [showNextCard, playbackPrefs.autoNextEpisode, realCredits]);

  // Reaching the end with auto-next on (and not dismissed) goes straight to the next episode;
  // otherwise the end screen stays over the last frame (never a silent exit).
  const reachedEnd = endPhase === 'ended';
  useEffect(() => {
    if (!reachedEnd || !nextEpisode || !playbackPrefs.autoNextEpisode || nextDismissed) return;
    playNextEpisode();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [reachedEnd]);

  // The end screen focuses its primary button.
  useEffect(() => {
    if (!showEndScreen) return;
    const t = setTimeout(() => endButtonsRef.current[0]?.focus(), 30);
    return () => clearTimeout(t);
  }, [showEndScreen]);

  // Probe duration for sources where HTML5 reports unknown/Infinity (common in torrents/MKV).
  useEffect(() => {
    if (!resolvedUrl || probedDuration > 0 || offlineUrl) return;
    let alive = true;
    const probe = async () => {
      try {
        // HLS reports its own duration; compat URLs are FFmpeg output (duration comes from the source probe).
        if (isHlsUrl(resolvedUrl, knownHlsRef.current) || resolvedUrl.includes('/compat/')) return;
        const res = await probeMedia(resolvedUrl, activeSource?.headers || {});
        if (!alive) return;
        if (res && typeof res.durationSec === 'number' && res.durationSec > 0) setProbedDuration(res.durationSec);
    if (res && typeof res.frameRate === 'number' && res.frameRate > 0) setProbedFps(res.frameRate);
      } catch {}
    };
    void probe();
    return () => { alive = false; };
  }, [activeSource?.headers, offlineUrl, probeMedia, probedDuration, resolvedUrl]);

  // Native-playback watchdog (WebView2 rarely raises an error for these, it just plays badly):
  // - Black screen: the container opened but the video codec (e.g. HEVC without the Windows extension)
  //   is not decodable, so `videoWidth` stays 0 while audio plays -> full FFmpeg transcode.
  // - Silent audio: H.264 video from MKV plays but AC3/DTS audio decodes 0 bytes -> FFmpeg remux.
  useEffect(() => {
    if (!playing || compatActive || !resolvedUrl) return;
    if (isHlsUrl(resolvedUrl, knownHlsRef.current)) return;
    if (triedCompatRef.current !== 'none') return;
    const t = setTimeout(() => {
      const v = videoRef.current as (HTMLVideoElement & { webkitAudioDecodedByteCount?: number }) | null;
      if (!v || v.paused || v.currentTime < 2) return;
      const rawUrl = rawStreamUrlRef.current || resolvedUrl;
      if (v.videoWidth === 0 && v.readyState >= 2) {
        setLoading(true);
        setStatusMsg('Convirtiendo el video para reproducirlo…');
        void activateCompatMode(rawUrl, 'transcode', v.currentTime, activeAudioIdx, Boolean(activeSource?.isHevc)).then(
          (ok) => {
            if (!ok) {
              setLoading(false);
              notify('Este video no se puede mostrar en este equipo. Prueba otra fuente.');
            }
          },
        );
        return;
      }
      if (v.muted || muted || volume <= 0) return;
      if (typeof v.webkitAudioDecodedByteCount === 'number' && v.webkitAudioDecodedByteCount === 0) {
        void activateCompatMode(rawUrl, 'copy', v.currentTime, activeAudioIdx);
      }
    }, 3200);
    return () => clearTimeout(t);
  }, [activateCompatMode, activeAudioIdx, activeSource?.isHevc, compatActive, muted, notify, playing, resolvedUrl, volume]);

  useEffect(() => {
    if (nextCountdown === null) return;
    if (nextCountdown <= 0) {
      void playNextEpisode();
      return;
    }
    // Paused = the countdown waits too.
    if (!playing) return;
    const t = setTimeout(() => setNextCountdown((c) => (c !== null ? c - 1 : null)), 1000);
    return () => clearTimeout(t);
  }, [nextCountdown, playNextEpisode, playing]);

  const togglePlay = useCallback(() => {
    const v = videoRef.current;
    if (!v) return;
    if (v.paused) v.play().catch(() => {});
    else v.pause();
    wakeHud();
  }, [wakeHud]);

  const seekTo = useCallback(
    (targetSec: number) => {
      const maxDur = effectiveDuration > 0 ? effectiveDuration : Number.MAX_SAFE_INTEGER;
      const clamped = Math.max(0, Math.min(maxDur, targetSec));
      if (compatActive && compatBaseUrlRef.current) {
        compatOffsetRef.current = clamped;
        currentTimeRef.current = clamped;
        seekBarSyncRef.current?.(clamped);
        bumpTimeTick();
        setLoading(true);
        setStatusMsg('Cargando…');
        setResolvedUrl(
          buildCompatStreamUrl(
            compatBaseUrlRef.current,
            clamped,
            compatAudioRef.current,
            compatModeRef.current,
            compatBurnRef.current,
          ),
        );
      } else {
        const v = videoRef.current;
        if (v && Number.isFinite(v.duration)) {
          v.currentTime = clamped;
          currentTimeRef.current = clamped;
          seekBarSyncRef.current?.(clamped);
          bumpTimeTick();
        }
      }
      wakeHud();
    },
    [bumpTimeTick, compatActive, effectiveDuration, wakeHud],
  );

  // "+10 s" / "−10 s" bubble; quick repeated presses add up ("+30 s").
  const [seekBubble, setSeekBubble] = useState<{ dir: 1 | -1; total: number; id: number } | null>(null);
  const seekBubbleTimerRef = useRef<ReturnType<typeof setTimeout> | null>(null);
  useEffect(
    () => () => {
      if (seekBubbleTimerRef.current) clearTimeout(seekBubbleTimerRef.current);
    },
    [],
  );
  const seekBy = useCallback(
    (delta: number) => {
      seekTo(currentTimeRef.current + delta);
      const dir: 1 | -1 = delta >= 0 ? 1 : -1;
      setSeekBubble((cur) => ({
        dir,
        total: cur && cur.dir === dir ? cur.total + Math.abs(delta) : Math.abs(delta),
        id: (cur?.id ?? 0) + 1,
      }));
      if (seekBubbleTimerRef.current) clearTimeout(seekBubbleTimerRef.current);
      seekBubbleTimerRef.current = setTimeout(() => setSeekBubble(null), 750);
    },
    [seekTo],
  );

  const skipSegment = useCallback(
    (kind: string, target: number) => {
      setSkippedKinds((k) => (k.includes(kind) ? k : [...k, kind]));
      seekTo(target);
    },
    [seekTo],
  );

  // Exact intro timestamps + "Omitir intro automáticamente" (off by default): skip once per episode.
  useEffect(() => {
    if (!playbackPrefs.autoSkipIntro || !skipPrompt || !skipPrompt.exact || skipPrompt.kind !== 'intro') return;
    skipSegment('intro', skipPrompt.target);
    notify('Intro omitida');
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [skipPrompt?.kind, skipPrompt?.exact, playbackPrefs.autoSkipIntro]);

  const dismissNextCard = useCallback(() => {
    setNextDismissed(true);
    setNextCountdown(null);
  }, []);

  const replayEpisode = useCallback(() => {
    setEndedEvent(false);
    setNextDismissed(false);
    setSkippedKinds([]);
    seekTo(0);
    videoRef.current?.play().catch(() => {});
  }, [seekTo]);

  const runEndAction = useCallback(
    (a: 'next' | 'exit' | 'replay') => {
      if (a === 'next') playNextEpisode();
      else if (a === 'replay') replayEpisode();
      else onExit();
    },
    [onExit, playNextEpisode, replayEpisode],
  );

  const selectAudioTrack = useCallback(
    async (idx: number) => {
      setAudioOpen(false);
      if (idx === activeAudioIdx && compatActive) return;
      const rawUrl = rawStreamUrlRef.current || resolvedUrl;
      if (!rawUrl) return;
      setLoading(true);
      setStatusMsg('Cambiando pista de audio…');
      const pos = currentTimeRef.current;
      if (compatActive && compatBaseUrlRef.current) {
        compatAudioRef.current = idx;
        compatOffsetRef.current = pos;
        setActiveAudioIdx(idx);
        setResolvedUrl(
          buildCompatStreamUrl(compatBaseUrlRef.current, pos, idx, compatModeRef.current, compatBurnRef.current),
        );
      } else {
        const ok = await activateCompatMode(rawUrl, 'copy', pos, idx);
        if (!ok) {
          notify('No se pudo cambiar la pista de audio en este archivo');
          setLoading(false);
        }
      }
    },
    [activateCompatMode, activeAudioIdx, compatActive, notify, resolvedUrl],
  );

  const togglePiP = useCallback(async () => {
    const v = videoRef.current;
    if (!v) return;
    try {
      if (document.pictureInPictureElement) await document.exitPictureInPicture();
      else if (document.pictureInPictureEnabled) await v.requestPictureInPicture();
    } catch {
      notify('Ventana flotante no disponible');
    }
  }, [notify]);


  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      if (e.target instanceof HTMLInputElement || e.target instanceof HTMLTextAreaElement) return;
      // End screen: arrows move between its buttons, Enter/Space press the focused one, Esc = Salir.
      if (showEndScreen && !sourcesOpen) {
        const btns = endButtonsRef.current.filter((b): b is HTMLButtonElement => Boolean(b));
        const idx = btns.findIndex((b) => b === document.activeElement);
        if (e.key === 'ArrowRight' || e.key === 'ArrowLeft' || e.key === 'Tab') {
          e.preventDefault();
          const dir = e.key === 'ArrowLeft' || (e.key === 'Tab' && e.shiftKey) ? -1 : 1;
          btns[(Math.max(0, idx) + dir + btns.length) % btns.length]?.focus();
        } else if (e.key === 'Enter' && idx < 0) {
          e.preventDefault();
          btns[0]?.click();
        } else if (e.key === 'Escape') {
          e.preventDefault();
          onExit();
        } else if (e.key === 'f' || e.key === 'F') {
          e.preventDefault();
          onToggleFullscreen();
        }
        return;
      }
      // Next-episode card: Enter plays it, Esc dismisses it and keeps watching.
      if (showNextCard && !sourcesOpen && !subsOpen && !audioOpen && !episodesOpen) {
        if (e.key === 'Enter') {
          e.preventDefault();
          playNextEpisode();
          return;
        }
        if (e.key === 'Escape') {
          e.preventDefault();
          dismissNextCard();
          return;
        }
      }
      if (e.key === ' ' || e.key === 'k' || e.key === 'K') {
        e.preventDefault();
        togglePlay();
      } else if (e.key === 'ArrowRight') {
        e.preventDefault();
        seekBy(10);
      } else if (e.key === 'ArrowLeft') {
        e.preventDefault();
        seekBy(-10);
      } else if (e.key === 'ArrowUp') {
        e.preventDefault();
        applyVolume(Math.min(1, volume + 0.05), false);
        wakeHud();
      } else if (e.key === 'ArrowDown') {
        e.preventDefault();
        const next = Math.max(0, volume - 0.05);
        applyVolume(next, next === 0);
        wakeHud();
      } else if (e.key === 'm' || e.key === 'M') {
        e.preventDefault();
        toggleMute();
        wakeHud();
      } else if (e.key === 'f' || e.key === 'F') {
        e.preventDefault();
        onToggleFullscreen();
      } else if (e.key === 'p' || e.key === 'P') {
        e.preventDefault();
        void togglePiP();
      } else if (e.key === 'c' || e.key === 'C') {
        e.preventDefault();
        setSubsOpen((o) => !o);
        setEpisodesOpen(false);
      } else if (e.key === 'n' || e.key === 'N') {
        e.preventDefault();
        toggleNightMode();
        wakeHud();
      } else if (e.key === 'Escape') {
        e.preventDefault();
        if (sourcesOpen) setSourcesOpen(false);
        else if (settingsOpen) setSettingsOpen(false);
        // Before the first frame Esc cancels everything and goes back.
        else if (!startedRef.current) onExit();
        else if (audioOpen) setAudioOpen(false);
        else if (subsOpen) setSubsOpen(false);
        else if (episodesOpen) setEpisodesOpen(false);
        else if (isFullscreen) onToggleFullscreen();
        else onExit();
      }
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [applyVolume, audioOpen, dismissNextCard, episodesOpen, isFullscreen, onExit, onToggleFullscreen, playNextEpisode, seekBy, settingsOpen, showEndScreen, showNextCard, sourcesOpen, subsOpen, toggleMute, toggleNightMode, togglePiP, togglePlay, volume, wakeHud]);

  const activeCueText = useMemo(() => {
    if (activeSubId === 'off' || subCues.length === 0) return '';
    return cueTextAt(subCues, playbackSec - playbackPrefs.subtitleStyle.delayMs / 1000);
  }, [activeSubId, playbackSec, playbackPrefs.subtitleStyle.delayMs, subCues]);

  // Everything the tree derives from the position, as one string: `timeupdate` only re-renders
  // the player when it changes (the seek bar paints itself). Recomputed here so a render caused
  // by other state (new cues, skip data…) also refreshes the baseline.
  const endPhaseActive = Boolean(episode) && (started || Boolean(offlineUrl));
  timeSignatureRef.current = (t: number) => {
    const phase = endPhaseActive ? endPhaseAt(t, effectiveDuration, creditsStart, endedEvent) : 'playing';
    const sp = episode ? skipPromptAt(t, effectiveDuration, skipData, false) : null;
    const cue =
      activeSubId === 'off' || subCues.length === 0
        ? ''
        : cueTextAt(subCues, t - playbackPrefs.subtitleStyle.delayMs / 1000);
    const nearEnd = t >= effectiveDuration - 35 ? 1 : 0;
    return `${phase}|${sp ? `${sp.kind}:${sp.target}:${sp.label}:${sp.exact ? 1 : 0}` : ''}|${nearEnd}|${t > 0 ? 1 : 0}|${cue}`;
  };
  timeSigRef.current = timeSignatureRef.current(playbackSec);

  // Embedded first, then the best release/FPS match, then language. Only a few choices
  // are shown (3 per language) so the panel stays light on a 1 GB TV.
  const allSubs = useMemo(
    () => rankSubtitlesForVideo([...embeddedSubs, ...extSubs], subtitleVideoContext),
    [embeddedSubs, extSubs, subtitleVideoContext],
  );
  const shownSubs = useMemo(() => limitSubtitleChoices(allSubs), [allSubs]);

  const translateSubtitleToSpanish = useCallback(async () => {
    if (subTranslating) return;
    const translatable = allSubs.filter((s) => s.burnIndex === undefined && !s.id.startsWith('tr_'));
    const active = translatable.find((s) => s.id === activeSubId);
    const isSpanish = (s: ExternalSubtitle) => /^(es|spa|spl|ea)/i.test(s.lang || '') || /español|latino/i.test(s.label || '');
    const isEnglish = (s: ExternalSubtitle) => /^(en|eng)/i.test(s.lang || '') || /inglés|english/i.test(s.label || '');
    const candidate =
      (active && !isSpanish(active) ? active : null) ||
      translatable.find(isEnglish) ||
      translatable.find((s) => !isSpanish(s)) ||
      active ||
      translatable[0];
    if (!candidate) {
      notify('Primero carga o busca un subtítulo para traducir');
      return;
    }

    const trId = `tr_${candidate.id}`;
    const cachedCues = subCueCacheRef.current.get(trId);
    if (cachedCues && cachedCues.length > 0) {
      activeSubIdRef.current = trId;
      setActiveSubId(trId);
      setSubCues(cachedCues);
      notify('Subtítulos traducidos al español');
      return;
    }

    setSubTranslating(true);
    notify('Traduciendo subtítulos al español…');
    try {
      const payload: Record<string, string> = { target: 'es' };
      if (candidate.url) {
        payload.url = candidate.directUrl || candidate.url;
      } else {
        const localCues = subCueCacheRef.current.get(candidate.id);
        if (localCues && localCues.length > 0) {
          const fmt = (sec: number) => {
            const ms = Math.max(0, Math.round(sec * 1000));
            const h = Math.floor(ms / 3_600_000);
            const m = Math.floor((ms % 3_600_000) / 60_000);
            const s = Math.floor((ms % 60_000) / 1000);
            const r = ms % 1000;
            return `${String(h).padStart(2, '0')}:${String(m).padStart(2, '0')}:${String(s).padStart(2, '0')},${String(r).padStart(3, '0')}`;
          };
          payload.text = localCues.map((c, i) => `${i + 1}\n${fmt(c.start)} --> ${fmt(c.end)}\n${c.text}\n`).join('\n');
        }
      }
      const res = await desktopApi.service<{ url?: string; text?: string; errorText?: string }>('translateSubtitle', payload);
      if (!res?.text) {
        notify(res?.errorText || 'No se pudieron traducir los subtítulos');
        return;
      }
      const cues = parseSubtitles(res.text);
      if (cues.length === 0) {
        notify('La traducción no devolvió líneas válidas');
        return;
      }
      subCueCacheRef.current.set(trId, cues);
      const entry: ExternalSubtitle = {
        id: trId,
        url: res.url || '',
        lang: 'es',
        label: 'Español (Traducido)',
        source: `Traductor · ${candidate.label}`,
      };
      setExtSubs((prev) => [entry, ...prev.filter((x) => x.id !== trId)]);
      activeSubIdRef.current = trId;
      setActiveSubId(trId);
      setSubCues(cues);
      notify('Subtítulos traducidos al español');
    } catch {
      notify('No se pudieron traducir los subtítulos');
    } finally {
      setSubTranslating(false);
    }
  }, [activeSubId, allSubs, notify, subTranslating]);

  const showHud = hudVisible || !playing || subsOpen || audioOpen || episodesOpen || loading || Boolean(errorMsg);

  const videoObjectClass =
    screenFit === 'cover'
      ? 'h-full w-full bg-black object-cover'
      : screenFit === 'stretch'
      ? 'h-full w-full bg-black object-fill'
      : playbackPrefs.screenFormat === '4-3'
      ? 'aspect-[4/3] max-h-full max-w-full bg-black object-fill'
      : 'h-full w-full bg-black object-contain';

  return (
    <div
      onMouseMove={wakeHud}
      onWheel={() => {
        wakeHud();
      }}
      className={`relative flex h-full w-full items-center justify-center overflow-hidden bg-black select-none ${
        showHud ? '' : 'cursor-none'
      }`}
    >
      <video
        ref={videoRef}
        crossOrigin={resolvedUrl.startsWith('http://127.0.0.1:') ? 'anonymous' : undefined}
        onClick={togglePlay}
        onDoubleClick={onToggleFullscreen}
        onPlay={() => {
          setPlaying(true);
          setEndedEvent(false);
          wakeHud();
        }}
        onSeeking={() => setEndedEvent(false)}
        onEnded={() => {
          // Compat (FFmpeg) streams end per segment too: only the real end of the episode counts.
          const v = videoRef.current;
          const pos = (compatActive ? compatOffsetRef.current : 0) + (v?.currentTime || 0);
          if (effectiveDuration <= 0 || pos >= effectiveDuration - 5) setEndedEvent(true);
        }}
        onPlaying={() => {
          searchingOtherRef.current = false;
          setStarted(true);
          setLoading(false);
        }}
        onPause={() => {
          setPlaying(false);
          setHudVisible(true);
        }}
        onWaiting={() => setLoading(true)}
        onCanPlay={() => {
          if (startedRef.current) setLoading(false);
        }}
        onTimeUpdate={(e) => {
          const v = e.currentTarget;
          const off = compatActive ? compatOffsetRef.current : 0;
          const t = off + v.currentTime;
          currentTimeRef.current = t;
          if (windowedSub) void ensureSubWindow(windowedSub, t);
          const sig = timeSignatureRef.current(t);
          if (sig !== timeSigRef.current) {
            timeSigRef.current = sig;
            bumpTimeTick();
          }
        }}
        onDurationChange={(e) => {
          const d = e.currentTarget.duration;
          if (Number.isFinite(d) && d > 0) setDuration(d);
        }}
        className={videoObjectClass}
        style={{ filter: PLAYER_VIDEO_FILTERS[videoFilter] }}
      />

      {/* Seek feedback: "+10 s" on the right, "−10 s" on the left */}
      {seekBubble && (
        <div
          className={`pointer-events-none absolute top-1/2 z-[35] -translate-y-1/2 ${
            seekBubble.dir > 0 ? 'right-[14%]' : 'left-[14%]'
          }`}
        >
          <div
            key={seekBubble.id}
            className="ot-seek-pop flex items-center gap-1.5 rounded-full bg-black/55 px-5 py-3 text-[20px] font-bold text-white tabular-nums shadow-2xl"
          >
            {seekBubble.dir > 0 ? (
              <>
                {`+${seekBubble.total} s`}
                <ChevronsRight className="h-6 w-6" />
              </>
            ) : (
              <>
                <ChevronsLeft className="h-6 w-6" />
                {`−${seekBubble.total} s`}
              </>
            )}
          </div>
        </div>
      )}

      {/* Subtitle overlay (style preset from Settings / the subtitles drawer) */}
      {activeCueText && (
        <div
          style={{ bottom: showHud ? '128px' : 'max(44px, 7vh)' }}
          className="pointer-events-none absolute inset-x-0 z-30 flex justify-center px-[8%] text-center transition-[bottom] duration-200"
        >
          <div className="max-w-[min(82vw,1400px)]">
            <span style={subtitleTextStyle(playbackPrefs.subtitleStyle)}>{activeCueText}</span>
          </div>
        </div>
      )}

      {/* In-player notice: small pill, top-center, auto-hides (no global toast while playing) */}
      {notice && (
        <div className="pointer-events-none absolute inset-x-0 top-7 z-[45] flex justify-center px-40">
          <div
            key={notice.id}
            role="status"
            aria-live="polite"
            className="ot-fade-up max-w-[560px] truncate rounded-full border border-white/12 bg-[#141418]/88 px-4 py-2 text-[13px] font-semibold text-white/90 shadow-[0_10px_30px_rgba(0,0,0,0.5)]"
          >
            {notice.text}
          </div>
        </div>
      )}

      {/* Loading screen until the first frame: black, dimmed backdrop, title, status and original top-left Back button */}
      {!started && !offlineUrl && (
        <div className="absolute inset-0 z-10 bg-black">
          {loadingArt && (
            <img src={loadingArt} alt="" className="pointer-events-none h-full w-full object-cover opacity-35" />
          )}
          <div className="pointer-events-none absolute inset-0 bg-gradient-to-b from-black/60 via-black/75 to-black/95" />
          {!errorMsg && (
            <button
              type="button"
              onClick={onExit}
              aria-label="Volver"
              className="absolute top-6 left-8 z-20 flex h-11 w-11 items-center justify-center rounded-full border border-white/15 bg-[#0e0e11]/75 text-white transition hover:scale-105 hover:bg-white/20 cursor-pointer"
            >
              <ArrowLeft className="h-5 w-5" />
            </button>
          )}
          {!errorMsg && (
            <div className="pointer-events-none absolute inset-0 flex flex-col items-center justify-center gap-2.5 px-12 text-center">
              <div className="line-clamp-2 max-w-3xl font-display text-[28px] font-extrabold text-white">{item.title}</div>
              {episode && (
                <div className="max-w-2xl truncate text-[14px] text-white/70">
                  {`T${episode.season}·E${episode.number}`}
                  {episode.title ? ` · ${episode.title}` : ''}
                </div>
              )}
              <div
                style={{ borderTopColor: 'var(--ot-accent)' }}
                className="mt-5 h-10 w-10 animate-spin rounded-full border-[3px] border-white/20"
              />
              <div className="mt-2 text-[15px] font-semibold text-white">{statusMsg}</div>
            </div>
          )}
        </div>
      )}

      {/* Center Loading / Error */}
      {((loading && (started || Boolean(offlineUrl))) || errorMsg) && (
        <div className="pointer-events-none absolute inset-0 z-20 flex flex-col items-center justify-center bg-black/50">
          {errorMsg ? (
            <div className="pointer-events-auto max-w-md space-y-4 rounded-[22px] border border-white/10 bg-[#141418]/96 p-6 text-center shadow-2xl">
              <div className="text-[16px] font-bold text-white">Error de reproducción</div>
              <p className="text-[13.5px] text-white/70">{errorMsg}</p>
              <div className="flex flex-wrap justify-center gap-2.5">
                {rankedSources.length > 0 && !offlineUrl && (
                  <button
                    type="button"
                    onClick={() => setSourcesOpen(true)}
                    style={{ backgroundColor: 'var(--ot-accent)', color: 'var(--ot-accent-ink)' }}
                    className="rounded-xl px-4 py-2 text-[13.5px] font-bold cursor-pointer"
                  >
                    Elegir otra fuente
                  </button>
                )}

                <button
                  type="button"
                  onClick={onExit}
                  className="rounded-xl px-4 py-2 text-[13.5px] font-semibold text-white/70 hover:text-white cursor-pointer"
                >
                  Volver
                </button>
              </div>
            </div>
          ) : (
            <div className="flex flex-col items-center gap-3">
              <div
                style={{ borderTopColor: 'var(--ot-accent)' }}
                className="h-11 w-11 animate-spin rounded-full border-[3px] border-white/20"
              />
              <span className="rounded-full bg-black/75 px-4 py-1.5 text-[13px] font-medium text-white/85">
                {statusMsg}
              </span>
            </div>
          )}
        </div>
      )}

      {/* "Omitir intro" / "Omitir resumen": only with real timestamps */}
      {skipPrompt && !showEndScreen && (
        <button
          type="button"
          onClick={() => skipSegment(skipPrompt.kind, skipPrompt.target)}
          className={`ot-fade-up absolute right-10 z-30 flex h-11 items-center gap-2 rounded-xl border border-white/25 bg-[#0e0e11]/80 px-5 text-[14px] font-bold text-white shadow-2xl transition-[bottom] hover:bg-white hover:text-[#0e0e11] cursor-pointer ${
            showHud ? 'bottom-36' : 'bottom-12'
          }`}
        >
          <SkipForward className="h-4 w-4" />
          <span>{skipPrompt.label}</span>
        </button>
      )}

      {/* "Siguiente episodio" at the credits: one pill like "Omitir intro" (Enter = play it,
          Esc = keep watching); with auto-next its fill shows the countdown. */}
      {showNextCard && nextEpisode && !showEndScreen && (
        <button
          type="button"
          onClick={() => playNextEpisode()}
          className={`ot-fade-up absolute right-10 z-30 flex h-11 items-center gap-2 overflow-hidden rounded-xl border border-white/25 bg-[#0e0e11]/80 px-5 text-[14px] font-bold text-white shadow-2xl transition-[bottom] hover:bg-white hover:text-[#0e0e11] cursor-pointer ${
            showHud ? 'bottom-36' : 'bottom-12'
          }`}
        >
          {nextCountdown !== null && (
            <span
              aria-hidden="true"
              style={{ width: `${Math.round((1 - nextCountdown / Math.max(1, nextCountdownStartRef.current)) * 100)}%` }}
              className="absolute inset-y-0 left-0 bg-white/20 transition-[width] duration-1000 ease-linear"
            />
          )}
          <SkipForward className="relative h-4 w-4 fill-current" />
          <span className="relative">Siguiente episodio</span>
        </button>
      )}

      {/* End screen over the last frame: next episode / exit / watch again (never a silent exit) */}
      {showEndScreen && (
        <div className="ot-fade-up absolute inset-0 z-40 flex items-end bg-gradient-to-t from-black/95 via-black/70 to-black/35 px-14 pb-16">
          <div className="flex w-full max-w-5xl items-end gap-8">
            {nextEpisode && (
              <div className="relative hidden aspect-video w-[340px] shrink-0 overflow-hidden rounded-2xl border border-white/12 shadow-2xl md:block">
                <EpisodeThumb
                  src={nextStill}
                  fallbackSrc={nextStillFallback}
                  label={`T${nextEpisode.season} · E${nextEpisode.number}`}
                />
              </div>
            )}
            <div className="min-w-0 flex-1">
              <div className="text-[12px] font-bold tracking-[0.16em] text-white/55 uppercase">
                {nextEpisode ? 'Siguiente episodio' : 'Has llegado al final'}
              </div>
              <div className="mt-2 line-clamp-2 font-display text-[30px] leading-tight font-extrabold text-white">
                {nextEpisode ? episodeLabel(nextEpisode) : item.title}
              </div>
              {!nextEpisode && episode && (
                <div className="mt-1 text-[14px] text-white/65">{`Último episodio disponible · ${episodeLabel(episode)}`}</div>
              )}
              <div className="mt-6 flex flex-wrap items-center gap-3">
                {endActions.map((a, i) => (
                  <button
                    key={a}
                    ref={(el) => {
                      endButtonsRef.current[i] = el;
                    }}
                    type="button"
                    onClick={() => runEndAction(a)}
                    style={i === 0 ? { backgroundColor: 'var(--ot-accent)', color: 'var(--ot-accent-ink)' } : undefined}
                    className={`flex h-12 items-center gap-2 rounded-xl px-6 text-[15px] font-bold outline-none focus-visible:ring-4 focus-visible:ring-white/70 cursor-pointer ${
                      i === 0 ? 'focus:ring-4 focus:ring-white/70' : 'border border-white/20 bg-white/[0.08] text-white hover:bg-white/15 focus:bg-white focus:text-[#0e0e11]'
                    }`}
                  >
                    {a === 'next' && <SkipForward className="h-5 w-5 fill-current" />}
                    {a === 'replay' && <RotateCcw className="h-5 w-5" />}
                    {a === 'exit' && <ArrowLeft className="h-5 w-5" />}
                    <span>{a === 'next' ? 'Siguiente episodio' : a === 'replay' ? 'Volver a ver' : 'Salir'}</span>
                  </button>
                ))}
              </div>
            </div>
          </div>
        </div>
      )}

      {/* Top HUD (`vod-topbar`: round back + bold title) */}
      <div
        className={`absolute inset-x-0 top-0 z-20 flex items-center justify-between bg-gradient-to-b from-black/75 via-black/35 to-transparent px-8 pt-6 pb-14 transition-opacity duration-200 ${
          showHud && (started || Boolean(offlineUrl)) ? 'opacity-100' : 'pointer-events-none opacity-0'
        }`}
      >
        <div className="flex min-w-0 items-center gap-4">
          <button
            type="button"
            onClick={onExit}
            aria-label="Volver"
            className="flex h-11 w-11 shrink-0 items-center justify-center rounded-full border border-white/15 bg-[#0e0e11]/75 text-white transition hover:scale-105 hover:bg-white/20 cursor-pointer"
          >
            <ArrowLeft className="h-5 w-5" />
          </button>
          <div className="min-w-0">
            <div className="truncate font-display text-[23px] font-bold text-white drop-shadow-[0_2px_12px_rgba(0,0,0,0.6)]">
              {titleHeading}
            </div>
            <div className="flex items-center gap-2 text-[12.5px] text-white/65">
              {episode?.title && <span className="truncate">{episode.title}</span>}
              {offlineUrl && <span className="text-[#7ee2a8]">Sin conexión</span>}
            </div>
          </div>
        </div>
      </div>

      {/* Bottom HUD (`vod-controls`: Thin Seek Bar + 3-Group Control Row) */}
      <div
        className={`absolute inset-x-0 bottom-0 z-20 space-y-3.5 bg-gradient-to-t from-black/90 via-black/55 to-transparent px-8 pt-20 pb-7 transition-opacity duration-200 ${
          showHud && (started || Boolean(offlineUrl)) ? 'opacity-100' : 'pointer-events-none opacity-0'
        }`}
      >
        {/* Thin Seek Bar with Hover Preview Timestamp Bubble (`vod-seek-hover`) */}
        <PlayerSeekBar
          videoRef={videoRef}
          offsetRef={compatOffsetRef}
          compatActive={compatActive}
          duration={effectiveDuration}
          onSeek={seekTo}
          syncRef={seekBarSyncRef}
        />

        {/* 3-Group Control Row: Left (Volume) | Center (-10 · Play · +10) | Right (Tools) */}
        <div className="grid grid-cols-3 items-center">
          {/* Left: Volume */}
          <div className="flex items-center gap-2.5">
            <button
              type="button"
              onClick={toggleMute}
              title={muted ? 'Activar sonido (M)' : 'Silenciar (M)'}
              className="flex h-11 w-11 items-center justify-center rounded-full text-white transition hover:bg-white/14 cursor-pointer"
            >
              {muted || volume === 0 ? <VolumeX className="h-5 w-5" /> : <Volume2 className="h-5 w-5" />}
            </button>
            <input
              type="range"
              min={0}
              max={1}
              step={0.02}
              value={muted ? 0 : volume}
              onChange={(e) => {
                const val = Number(e.target.value);
                applyVolume(val, val === 0);
              }}
              className="ot-range w-28 cursor-pointer"
            />
            <span className="text-[13px] font-medium tabular-nums text-white/70">
              {muted || volume === 0 ? 'Sin sonido' : `${Math.round(volume * 100)}%`}
            </span>
          </div>

          {/* Center: -10s · White Play/Pause · +10s */}
          <div className="flex items-center justify-center gap-4">
            <button
              type="button"
              onClick={() => seekBy(-10)}
              title="Retroceder 10 s (←)"
              className="flex h-11 w-11 items-center justify-center rounded-full text-white/90 transition hover:scale-105 hover:bg-white/14 cursor-pointer"
            >
              <RotateCcw className="h-5 w-5" />
            </button>

            <button
              type="button"
              onClick={togglePlay}
              style={{ backgroundColor: 'var(--ot-accent)', color: 'var(--ot-accent-ink)' }}
              className="flex h-14 w-14 items-center justify-center rounded-full shadow-xl transition hover:scale-105 hover:brightness-90 cursor-pointer"
            >
              {playing ? <Pause className="h-6 w-6 fill-current" /> : <Play className="ml-0.5 h-6 w-6 fill-current" />}
            </button>

            <button
              type="button"
              onClick={() => seekBy(10)}
              title="Adelantar 10 s (→)"
              className="flex h-11 w-11 items-center justify-center rounded-full text-white/90 transition hover:scale-105 hover:bg-white/14 cursor-pointer"
            >
              <RotateCw className="h-5 w-5" />
            </button>
          </div>

          {/* Right: one settings entry. Every player tool lives in the side panel. */}
          <div className="flex items-center justify-end">
            <button
              type="button"
              onClick={() => {
                setSettingsOpen((v) => !v);
                setAudioOpen(false);
                setSubsOpen(false);
                setEpisodesOpen(false);
                setSourcesOpen(false);
                wakeHud();
              }}
              title="Ajustes de reproducción"
              aria-label="Ajustes de reproducción"
              className={`flex h-11 w-11 items-center justify-center rounded-full transition hover:bg-white/14 cursor-pointer ${
                settingsOpen ? 'bg-white text-black' : 'text-white/90'
              }`}
            >
              <Settings className="h-5 w-5" />
            </button>
          </div>
        </div>
      </div>

      {/* One PC-only settings drawer replaces the individual player buttons. */}
      <PlayerSettingsPanel
        open={settingsOpen}
        onClose={() => setSettingsOpen(false)}
        speed={speed}
        onSpeedChange={(v) => {
          setSpeed(v);
          notify(`Velocidad ${v}x`);
        }}
        loop={loopVideo}
        onLoopChange={setLoopVideo}
        sleepMinutes={sleepMinutes}
        sleepRemainingSec={sleepRemainingSec}
        onSleepChange={(minutes) => {
          if (minutes <= 0) {
            sleepDeadlineRef.current = 0;
            setSleepMinutes(0);
            setSleepRemainingSec(0);
            notify('Temporizador desactivado');
            return;
          }
          sleepDeadlineRef.current = Date.now() + minutes * 60_000;
          setSleepRemainingSec(minutes * 60);
          setSleepMinutes(minutes);
          notify(`Temporizador: ${minutes} min`);
        }}
        aPoint={aPoint}
        bPoint={bPoint}
        onSetA={() => {
          const t = currentTimeRef.current;
          setAPoint(t);
          if (bPoint != null && bPoint <= t) setBPoint(null);
          notify('Punto A marcado');
        }}
        onSetB={() => {
          const t = currentTimeRef.current;
          if (aPoint == null) {
            notify('Marca primero el punto A');
            return;
          }
          if (t <= aPoint) {
            notify('El punto B debe estar después de A');
            return;
          }
          setBPoint(t);
          notify('Repetición A-B activada');
        }}
        onClearAB={() => {
          setAPoint(null);
          setBPoint(null);
          notify('Repetición A-B desactivada');
        }}
        screenFit={screenFit}
        onScreenFitChange={(fit) => {
          setScreenFit(fit);
          notify(fit === 'cover' ? 'Aspecto: rellenar' : fit === 'stretch' ? 'Aspecto: estirar' : 'Aspecto: ajustar');
        }}
        videoFilter={videoFilter}
        onVideoFilterChange={setVideoFilter}
        audioLabel={
          audioTracks[activeAudioIdx]?.label ||
          audioTracks[activeAudioIdx]?.lang ||
          'Original'
        }
        onOpenAudio={() => {
          setSettingsOpen(false);
          setAudioOpen(true);
          setSubsOpen(false);
          setEpisodesOpen(false);
          setSourcesOpen(false);
        }}
        subtitleLabel={
          activeSubId === 'off'
            ? 'Desactivados'
            : allSubs.find((s) => s.id === activeSubId)?.label || 'Activo'
        }
        onOpenSubtitles={() => {
          setSettingsOpen(false);
          setSubsOpen(true);
          setAudioOpen(false);
          setEpisodesOpen(false);
          setSourcesOpen(false);
        }}
        nightMode={nightMode}
        onToggleNightMode={onToggleNightMode ? toggleNightMode : undefined}
        onOpenEpisodes={
          allEpisodes.length > 0
            ? () => {
                setSettingsOpen(false);
                setEpisodesOpen(true);
                setSubsOpen(false);
                setAudioOpen(false);
              }
            : undefined
        }
        onOpenSources={
          !offlineUrl && !session.item.id.startsWith('local:')
            ? () => {
                setSettingsOpen(false);
                setSourcesOpen(true);
              }
            : undefined
        }
        onTogglePiP={() => {
          setSettingsOpen(false);
          void togglePiP();
        }}
        onToggleFullscreen={() => {
          setSettingsOpen(false);
          onToggleFullscreen();
        }}
        isFullscreen={isFullscreen}
      />

      {/* Audio Drawer (Night Mode + Multi-audio tracks) */}
      {audioOpen && (audioTracks.length > 0 || Boolean(onToggleNightMode)) && (
        <div className="ot-fade-up absolute top-0 right-0 bottom-0 z-40 flex w-[360px] flex-col border-l border-white/10 bg-[#101014]/[0.97] shadow-[-30px_0_80px_rgba(0,0,0,0.55)]">
          <div className="flex items-center justify-between border-b border-white/[0.08] px-6 py-5">
            <h3 className="font-display text-[19px] font-bold text-white">Audio</h3>
            <button
              type="button"
              onClick={() => setAudioOpen(false)}
              className="flex h-9 w-9 items-center justify-center rounded-xl border border-white/10 bg-white/[0.08] text-white hover:bg-white/18 cursor-pointer"
            >
              <X className="h-4 w-4" />
            </button>
          </div>

          {onToggleNightMode && (
            <div className="border-b border-white/[0.08] p-4">
              <button
                type="button"
                onClick={toggleNightMode}
                className={`flex w-full items-center justify-between gap-3 rounded-xl border px-4 py-3 text-left transition cursor-pointer ${
                  nightMode
                    ? 'border-white/30 bg-white/15 text-white'
                    : 'border-white/[0.08] bg-white/[0.05] text-white/80 hover:bg-white/[0.10]'
                }`}
              >
                <div className="flex min-w-0 items-center gap-3">
                  <Moon className="h-4 w-4 shrink-0" />
                  <div className="min-w-0">
                    <div className="truncate text-[14px] font-semibold">Modo Noche</div>
                    <div className="truncate text-[12px] text-white/50">Voces claras · menos explosiones (N)</div>
                  </div>
                </div>
                <span className={`text-[12.5px] font-bold ${nightMode ? 'text-[#7ee2a8]' : 'text-white/40'}`}>
                  {nightMode ? 'Activo' : 'Off'}
                </span>
              </button>
            </div>
          )}

          {/* Subtle screen fit selector tucked inside the Audio drawer (no extra player button) */}
          <div className="border-b border-white/[0.08] px-4 py-3.5">
            <div className="mb-2 text-[11.5px] font-semibold tracking-wider text-white/45 uppercase">
              Pantalla
            </div>
            <div className="grid grid-cols-3 gap-1.5">
              {(
                [
                  ['contain', 'Original'],
                  ['cover', 'Llenar'],
                  ['stretch', 'Estirar'],
                ] as const
              ).map(([id, label]) => (
                <button
                  key={id}
                  type="button"
                  onClick={() => {
                    setScreenFit(id);
                    notify(`Pantalla: ${label}`);
                  }}
                  className={`rounded-lg border px-2.5 py-2 text-[12.5px] font-semibold transition cursor-pointer ${
                    screenFit === id
                      ? 'border-white/35 bg-white/16 text-white'
                      : 'border-white/[0.07] bg-white/[0.04] text-white/65 hover:bg-white/[0.09] hover:text-white'
                  }`}
                >
                  {label}
                </button>
              ))}
            </div>
          </div>

          <div className="ot-scroll flex-1 space-y-1 overflow-y-auto p-4">
            {audioTracks.length > 0 ? (
              audioTracks.map((tr) => (
                <button
                  key={tr.index}
                  type="button"
                  onClick={() => {
                    if (tr.index !== activeAudioIdx) notify(`Audio: ${tr.label}`);
                    void selectAudioTrack(tr.index);
                  }}
                  className={`flex w-full items-center justify-between rounded-xl px-4 py-3 text-left transition cursor-pointer ${
                    activeAudioIdx === tr.index ? 'bg-white/15 text-white' : 'text-white/75 hover:bg-white/[0.07]'
                  }`}
                >
                  <div className="min-w-0">
                    <div className="truncate text-[14px] font-semibold">{tr.label}</div>
                    <div className="truncate text-[12px] text-white/45">
                      Pista {tr.index + 1} · {tr.codec.toUpperCase()}
                      {tr.channels ? ` · ${tr.channels}` : ''}
                    </div>
                  </div>
                  {activeAudioIdx === tr.index && <span className="ml-2 text-[#7ee2a8]">✓</span>}
                </button>
              ))
            ) : (
              <div className="px-4 py-6 text-center text-[13px] text-white/45">
                Esta fuente tiene una sola pista de audio.
              </div>
            )}
          </div>
        </div>
      )}

      {/* Subtitles Drawer */}
      {subsOpen && (
        <div className="ot-fade-up absolute top-0 right-0 bottom-0 z-40 flex w-[360px] flex-col border-l border-white/10 bg-[#101014]/[0.97] shadow-[-30px_0_80px_rgba(0,0,0,0.55)]">
          <div className="flex items-center justify-between border-b border-white/[0.08] px-6 py-5">
            <h3 className="font-display text-[19px] font-bold text-white">Subtítulos</h3>
            <button
              type="button"
              onClick={() => setSubsOpen(false)}
              className="flex h-9 w-9 items-center justify-center rounded-xl border border-white/10 bg-white/[0.08] text-white hover:bg-white/18 cursor-pointer"
            >
              <X className="h-4 w-4" />
            </button>
          </div>

          <div className="space-y-2.5 border-b border-white/[0.08] px-6 py-3.5 text-[13px]">
            <div className="flex items-center justify-between">
              <span className="text-white/65">Sincronía</span>
              <div className="flex items-center gap-1.5">
                <button
                  type="button"
                  onClick={() => onUpdateSubtitleStyle((s) => ({ ...s, delayMs: s.delayMs - 500 }))}
                  className="rounded-lg bg-white/10 px-2.5 py-1 font-bold text-white hover:bg-white/20 cursor-pointer"
                >
                  -0.5 s
                </button>
                <button
                  type="button"
                  title="Reiniciar sincronía a 0 s"
                  onClick={() => {
                    if (playbackPrefs.subtitleStyle.delayMs !== 0) {
                      onUpdateSubtitleStyle((s) => ({ ...s, delayMs: 0 }));
                      notify('Sincronía reiniciada (0.0 s)');
                    }
                  }}
                  className="w-12 rounded-lg py-1 text-center font-semibold tabular-nums text-white transition hover:bg-white/10 cursor-pointer"
                >
                  {(playbackPrefs.subtitleStyle.delayMs / 1000).toFixed(1)}s
                </button>
                <button
                  type="button"
                  onClick={() => onUpdateSubtitleStyle((s) => ({ ...s, delayMs: s.delayMs + 500 }))}
                  className="rounded-lg bg-white/10 px-2.5 py-1 font-bold text-white hover:bg-white/20 cursor-pointer"
                >
                  +0.5 s
                </button>
              </div>
            </div>
          </div>

          <div className="space-y-2.5 border-b border-white/[0.08] px-5 py-3.5">
            <div className="grid grid-cols-4 gap-1.5">
              {SUBTITLE_PRESETS.map((p) => {
                const on = subtitlePresetOf(playbackPrefs.subtitleStyle) === p.id;
                return (
                  <button
                    key={p.id}
                    type="button"
                    title={p.hint}
                    onClick={() => onUpdateSubtitleStyle((s) => ({ ...s, preset: p.id }))}
                    className={`flex h-14 flex-col items-center justify-center gap-0.5 rounded-xl border transition cursor-pointer ${
                      on ? 'border-white/60 bg-white/[0.14]' : 'border-white/[0.08] bg-white/[0.04] hover:bg-white/[0.09]'
                    }`}
                  >
                    <span style={{ ...subtitleTextStyle({ ...playbackPrefs.subtitleStyle, preset: p.id, sizePx: 18 }, true), fontSize: '15px' }}>
                      Aa
                    </span>
                    <span className={`text-[10.5px] font-semibold ${on ? 'text-white' : 'text-white/55'}`}>{p.label}</span>
                  </button>
                );
              })}
            </div>
            <div className="flex items-center justify-between text-[13px]">
              <span className="text-white/65">Tamaño</span>
              <div className="flex items-center gap-1">
                {SUBTITLE_SIZES.map((sz, i) => (
                  <button
                    key={sz.px}
                    type="button"
                    onClick={() => onUpdateSubtitleStyle((s) => ({ ...s, sizePx: sz.px }))}
                    className={`rounded-lg px-2.5 py-1 font-semibold transition cursor-pointer ${
                      subtitleSizeIndex(playbackPrefs.subtitleStyle.sizePx) === i
                        ? 'bg-white text-[#0e0e11]'
                        : 'bg-white/10 text-white hover:bg-white/20'
                    }`}
                  >
                    {sz.label}
                  </button>
                ))}
              </div>
            </div>
          </div>

          <div className="space-y-2.5 border-b border-white/[0.08] px-5 py-3.5">
            <form
              onSubmit={(e) => {
                e.preventDefault();
                void searchMoreSubtitles();
              }}
              className="flex items-center gap-2"
            >
              <input
                value={subQuery}
                onChange={(e) => setSubQuery(e.target.value)}
                onKeyDown={(e) => e.stopPropagation()}
                placeholder={item.title}
                className="h-9 min-w-0 flex-1 rounded-lg border border-white/12 bg-white/[0.06] px-3 text-[13px] text-white placeholder:text-white/35 outline-none focus:border-white/35"
              />
              <button
                type="submit"
                disabled={subSearching}
                className="flex h-9 items-center gap-1.5 rounded-lg bg-white/12 px-3 text-[12.5px] font-bold text-white hover:bg-white/20 cursor-pointer disabled:opacity-50"
              >
                <Search className={`h-3.5 w-3.5 ${subSearching ? 'animate-pulse' : ''}`} />
                <span>{subSearching ? 'Buscando…' : 'Buscar'}</span>
              </button>
            </form>
            <button
              type="button"
              onClick={() => subFileInputRef.current?.click()}
              className="flex h-9 w-full items-center justify-center gap-2 rounded-lg border border-white/12 bg-white/[0.05] text-[12.5px] font-semibold text-white/85 hover:bg-white/12 cursor-pointer"
            >
              <FileUp className="h-3.5 w-3.5" />
              <span>Cargar archivo .srt / .vtt / .ass</span>
            </button>
            <button
              type="button"
              disabled={subTranslating || allSubs.length === 0}
              onClick={() => void translateSubtitleToSpanish()}
              className="flex h-9 w-full items-center justify-center gap-2 rounded-lg border border-white/12 bg-white/[0.05] text-[12.5px] font-semibold text-white/85 hover:bg-white/12 cursor-pointer disabled:opacity-45"
            >
              <Languages className={`h-3.5 w-3.5 ${subTranslating ? 'animate-pulse' : ''}`} />
              <span>{subTranslating ? 'Traduciendo al español…' : 'Traducir subtítulos al español'}</span>
            </button>
            <input
              ref={subFileInputRef}
              type="file"
              accept=".srt,.vtt,.ass,.ssa,.sub,.txt"
              onChange={loadLocalSubtitleFile}
              className="hidden"
            />
          </div>

          <div className="ot-scroll flex-1 space-y-1 overflow-y-auto p-4">
            <button
              type="button"
              onClick={() => {
                if (activeSubId !== 'off') notify('Subtítulos desactivados');
                autoSubIdRef.current = null;
                void selectSubtitle(null);
              }}
              className={`flex w-full items-center justify-between rounded-xl px-4 py-3 text-left text-[14px] font-semibold cursor-pointer ${
                activeSubId === 'off' ? 'bg-white/15 text-white' : 'text-white/75 hover:bg-white/[0.07]'
              }`}
            >
              <span>Desactivados</span>
              {activeSubId === 'off' && <span className="text-[#7ee2a8]">✓</span>}
            </button>

            {loadingSub && <div className="px-4 py-2 text-[13px] text-white/55">Cargando subtítulo…</div>}

            {shownSubs.map((s, idx) => (
              <button
                key={s.id}
                type="button"
                onClick={() => {
                  if (activeSubId !== s.id) notify(`Subtítulos: ${s.label}`);
                  autoSubIdRef.current = null;
                  void selectSubtitle(s);
                }}
                className={`flex w-full items-center justify-between rounded-xl px-4 py-3 text-left transition cursor-pointer ${
                  activeSubId === s.id ? 'bg-white/15 text-white' : 'text-white/75 hover:bg-white/[0.07]'
                }`}
              >
                <div className="min-w-0">
                  <div className="truncate text-[14px] font-semibold">
                    {s.label} #{idx + 1}
                  </div>
                  <div className="truncate text-[12px] text-white/45">{s.source}</div>
                </div>
                {activeSubId === s.id && <span className="text-[#7ee2a8]">✓</span>}
              </button>
            ))}

            {shownSubs.length === 0 && (
              <div className="px-4 py-8 text-center text-[13.5px] text-white/50">
                No hay subtítulos todavía. Usa «Buscar» o carga un archivo de tu equipo.
              </div>
            )}
          </div>
        </div>
      )}

      {/* Side menu de episodios (PC): minimalista, temporada como select. */}
      {episodesOpen && allEpisodes.length > 0 && (
        <div className="ot-fade-up absolute top-0 right-0 bottom-0 z-40 flex w-[400px] flex-col border-l border-white/[0.10] bg-[#101012] shadow-[-20px_0_60px_rgba(0,0,0,0.45)]">
          <div className="flex items-center justify-between px-5 pt-5 pb-4">
            <div>
              <h3 className="text-[18px] font-semibold tracking-[-0.01em] text-white">Episodios</h3>
              <p className="mt-1 text-[12px] text-white/45 tabular-nums">
                {loadingEpSeason && allEpisodes.every((e) => e.season !== epSeasonFilter)
                  ? 'Cargando episodios…'
                  : `${allEpisodes.filter((e) => e.season === epSeasonFilter).length} episodios`}
              </p>
            </div>
            <button
              type="button"
              onClick={() => setEpisodesOpen(false)}
              className="flex h-8 w-8 items-center justify-center rounded-md text-white/55 transition hover:bg-white/[0.07] hover:text-white cursor-pointer"
              aria-label="Cerrar"
            >
              <X className="h-4 w-4" />
            </button>
          </div>

          {seasons.length > 1 && (
            <div className="px-5 pb-3">
              <LiveSelect
                ariaLabel="Temporada"
                compact
                value={String(epSeasonFilter)}
                options={seasons.map((s) => ({ value: String(s), label: `Temporada ${s}` }))}
                onChange={(v) => setEpSeasonFilter(Number(v))}
              />
            </div>
          )}

          <div className="mx-5 h-px bg-white/[0.07]" />

          <div className="ot-scroll flex-1 overflow-y-auto px-3 py-2">
            {loadingEpSeason && allEpisodes.every((e) => e.season !== epSeasonFilter) && (
              <div className="flex items-center justify-center py-12">
                <div
                  style={{ borderTopColor: 'var(--ot-accent)' }}
                  className="h-6 w-6 animate-spin rounded-full border-2 border-white/15"
                />
              </div>
            )}
            {allEpisodes
              .filter((e) => e.season === epSeasonFilter)
              .map((ep) => {
                const current = Boolean(episode && ep.season === episode.season && ep.number === episode.number);
                const thumb = resizedImageUrl(ep.thumbnail, 320);
                const fallbackThumb = resizedImageUrl(item.backdrop || item.poster, 320);
                return (
                  <button
                    key={ep.id}
                    type="button"
                    onClick={() => {
                      setEpisodesOpen(false);
                      if (current) return;
                      onSwitchSession({
                        item,
                        episode: ep,
                        allEpisodes,
                        chosen: null,
                        ranked: [],
                        seasons: session.seasons,
                        tmdbTvId: session.tmdbTvId,
                      });
                    }}
                    className={`group flex w-full items-center gap-3.5 rounded-xl px-2.5 py-2.5 text-left transition cursor-pointer ${
                      current ? 'bg-white/[0.06]' : 'hover:bg-white/[0.04]'
                    }`}
                  >
                    <div className="relative aspect-video w-[132px] shrink-0 overflow-hidden rounded-md bg-[#18181b] ring-1 ring-white/[0.06]">
                      <EpisodeThumb
                        src={thumb}
                        fallbackSrc={fallbackThumb}
                        label={`E${ep.number}`}
                        imgClassName="transition duration-300 group-hover:scale-[1.02]"
                      />
                      {current && (
                        <div className="absolute inset-0 flex items-center justify-center bg-black/35">
                          <Play className="h-5 w-5 fill-current text-white" />
                        </div>
                      )}
                    </div>
                    <div className="min-w-0 flex-1 py-1">
                      <div className={`text-[12px] ${current ? 'font-semibold text-[var(--ot-accent)]' : 'font-medium text-white/45'}`}>
                        E{String(ep.number).padStart(2, '0')}{ep.runtimeMin ? ` - ${ep.runtimeMin} min` : ''}
                      </div>
                      <div className={`mt-1 line-clamp-2 text-[15px] leading-[1.35] ${current ? 'font-semibold text-white' : 'font-medium text-white/88'}`}>
                        {episodeTitle(ep)}
                      </div>
                    </div>
                    <div className="flex w-4 shrink-0 justify-center">
                      {current && <span className="h-2 w-2 rounded-full" style={{ backgroundColor: 'var(--ot-accent)' }} />}
                    </div>
                  </button>
                );
              })}
          </div>
        </div>
      )}

      {sourcesOpen && (
        <SourcePickerModal
          title={titleHeading}
          sources={rankedSources}
          loading={searchPending}
          isEpisode={Boolean(session.episode)}
          providers={activeProviders}
          hasMoreWaves={hasMoreWaves}
          onSearchDirective={(directive) => {
            activeSearchRef.current?.expandSearch(directive);
          }}
          onSelect={(src) => {
            setSourcesOpen(false);
            activeSearchRef.current?.cancel();
            if (activeSource && src.id !== activeSource.id) {
              if (currentTimeRef.current < 30 && playSuccessRecordedRef.current !== activeSource.id) {
                recordPlayOutcome(activeSource.addonId, classifyTitle(session.item), false);
              }
              notify('Cambiando de fuente…');
            }
            awaitingPickRef.current = false;
            setErrorMsg('');
            setLoading(true);
            sourceIndexRef.current = Math.max(0, rankedSources.findIndex((s) => s.id === src.id));
            // A manual pick starts a fresh fallback chain from that source.
            triedSourceIdsRef.current = new Set([src.id]);
            failedHostsRef.current = new Set();
            lastFailureRefusedRef.current = false;
            setActiveSource(src);
          }}
          onClose={() => setSourcesOpen(false)}
        />
      )}
    </div>
  );
};
