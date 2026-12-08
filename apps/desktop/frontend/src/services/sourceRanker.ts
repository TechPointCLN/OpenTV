import type { SourcePrefs, StreamSource } from '../types/models';
import { autoTargetQuality, detectPlaybackEnv, type PlaybackEnv } from './deviceProfile';
import { intelligenceScoreBonus, type ContentCategory } from './sourceIntelligence';

export const LANG_LABELS: Record<string, string> = {
  latino: 'Latino',
  castellano: 'Castellano',
  es: 'Español',
  en: 'Inglés',
  pt: 'Portugués',
  fr: 'Francés',
  it: 'Italiano',
  de: 'Alemán',
  ru: 'Ruso',
  ja: 'Japonés',
  ko: 'Coreano',
  multi: 'Multi',
};

const FLAG_LANGS: Array<[string, string]> = [
  ['🇲🇽', 'latino'], ['🇦🇷', 'latino'], ['🇨🇴', 'latino'], ['🇨🇱', 'latino'], ['🇵🇪', 'latino'], ['🇻🇪', 'latino'],
  ['🇪🇸', 'castellano'], ['🇬🇧', 'en'], ['🇺🇸', 'en'], ['🇵🇹', 'pt'], ['🇧🇷', 'pt'],
  ['🇫🇷', 'fr'], ['🇮🇹', 'it'], ['🇩🇪', 'de'], ['🇷🇺', 'ru'], ['🇯🇵', 'ja'], ['🇰🇷', 'ko'],
];
// Globe emojis are decoration in plugin names ("🌐 1080p"), never a language.

const COUNTRY_FLAG_RE = /[\u{1F1E6}-\u{1F1FF}]{2}/gu;
/** A bare flag list this long lists subtitle tracks too (no release carries that many dubs). */
const MANY_FLAGS = 4;
const MULTI_SUB_MARK_RE = /\b(multi[\s._-]?subs?|m[\s._-]?subs?)\b/i;

function flagLang(flag: string): string {
  for (const [f, code] of FLAG_LANGS) if (f === flag) return code;
  return 'other';
}

/**
 * Languages announced with flags, split by role:
 * - "🔊 … 🇺🇸🇯🇵" lines (TorrentClaw and similar) are audio, "💬 … 🇪🇸 +26" lines are subtitles;
 * - a bare list (Torrentio "🇬🇧 / 🇷🇺 / …") is audio only when short and not next to
 *   "Multi Subs"; otherwise it names the subtitle tracks and never counts as audio.
 */
export function splitFlagLangs(text: string): { audio: string[]; subs: string[]; manySubs: boolean } {
  const audio = new Set<string>();
  const subs = new Set<string>();
  let manySubs = false;
  for (const line of text.split('\n')) {
    const flags = line.match(COUNTRY_FLAG_RE) || [];
    const more = /\+\s*\d+/.test(line);
    if (line.includes('💬')) {
      flags.forEach((f) => subs.add(flagLang(f)));
      if (more || flags.length >= MANY_FLAGS) manySubs = true;
    } else if (line.includes('🔊')) {
      flags.forEach((f) => audio.add(flagLang(f)));
    } else if (flags.length > 0) {
      if (flags.length < MANY_FLAGS && !MULTI_SUB_MARK_RE.test(line)) flags.forEach((f) => audio.add(flagLang(f)));
      else {
        flags.forEach((f) => subs.add(flagLang(f)));
        manySubs = true;
      }
    }
  }
  audio.delete('other');
  return { audio: [...audio], subs: [...subs], manySubs };
}

/** Subtitle codes ('latino' | 'es' | 'en' | 'multi') from flag languages. */
function subCodesFromFlags(flagLangs: string[], manySubs: boolean): string[] {
  const out = new Set<string>();
  for (const l of flagLangs) {
    if (l === 'latino') out.add('latino');
    else if (l === 'castellano') out.add('es');
    else if (l === 'en') out.add('en');
  }
  if (manySubs || flagLangs.some((l) => l !== 'latino' && l !== 'castellano' && l !== 'en')) out.add('multi');
  return [...out];
}

const SUBS_ES_RE = /\b(vose|v\.o\.s\.e|subtitulad[oa]s?|subs?[\s._-]*(esp|spa|español|espanol|latino|lat|es))\b/gi;
// ---- Subtitle languages announced in a release name ----

const SUB_WORDS = new Set([
  'sub', 'subs', 'subt', 'subtitulo', 'subtítulo', 'subtitulos', 'subtítulos', 'subtitle', 'subtitles',
  'subtitulado', 'subtitulada', 'subtitulados', 'subtituladas', 'subbed',
]);
const SUB_LANG_WORDS: Record<string, string> = {
  lat: 'latino', latino: 'latino', latina: 'latino', latam: 'latino',
  esp: 'es', spa: 'es', español: 'es', espanol: 'es', spanish: 'es', es: 'es', castellano: 'es',
  eng: 'en', english: 'en', inglés: 'en', ingles: 'en',
  multi: 'multi', varios: 'multi',
};
/** Words allowed between "Subs" and its languages: "Sub en español", "Subs Esp + Eng", "subs y latino". */
const SUB_CONNECTORS = new Set(['en', 'y', 'and', 'in', 'con', 'e']);
/** Single words that announce subtitles by themselves. */
const SUB_STANDALONE: Record<string, string> = {
  vose: 'es', esub: 'en', esubs: 'en', engsub: 'en', engsubs: 'en',
  multisub: 'multi', multisubs: 'multi', msub: 'multi', msubs: 'multi',
};
const SUB_ORDER = ['latino', 'es', 'en', 'multi'];

/**
 * Subtitle languages a release name announces ('latino', 'es', 'en', 'multi', best first) and
 * the text with those mentions blanked out, so "English Sub Latino" never counts as Latino audio.
 */
export function scanSubtitleMentions(raw: string): { langs: string[]; rest: string } {
  const words: Array<{ w: string; start: number; end: number }> = [];
  const re = /[a-z0-9áéíóúñü]+/gi;
  for (let m = re.exec(raw); m; m = re.exec(raw)) words.push({ w: m[0].toLowerCase(), start: m.index, end: m.index + m[0].length });
  const found = new Set<string>();
  const used = new Set<number>();
  // "V.O.S.E" written with dots.
  if (/\bv\.o\.s\.e\b/i.test(raw)) found.add('es');
  for (let i = 0; i < words.length; i += 1) {
    const w = words[i].w;
    if (SUB_STANDALONE[w]) {
      found.add(SUB_STANDALONE[w]);
      used.add(i);
      continue;
    }
    // "MULTi-SUBS"
    if (w === 'multi' && words[i + 1] && SUB_WORDS.has(words[i + 1].w)) {
      found.add('multi');
      used.add(i).add(i + 1);
      i += 1;
      continue;
    }
    if (!SUB_WORDS.has(w)) continue;
    used.add(i);
    const after: string[] = [];
    let j = i + 1;
    while (j < words.length) {
      const t = words[j].w;
      if (SUB_LANG_WORDS[t]) {
        after.push(SUB_LANG_WORDS[t]);
        used.add(j);
      } else if (!SUB_CONNECTORS.has(t)) {
        break;
      }
      j += 1;
    }
    let langs = after;
    if (langs.length === 0) {
      // "Eng Subs", "Lat Sub": the language right before the word.
      const prev = words[i - 1];
      if (prev && SUB_LANG_WORDS[prev.w]) {
        langs = [SUB_LANG_WORDS[prev.w]];
        used.add(i - 1);
      } else if (w.startsWith('subtitulad')) {
        langs = ['es'];
      } else if (w === 'subbed') {
        langs = ['en'];
      }
    }
    // "español latino" is one language: Latin American Spanish.
    if (langs.includes('latino')) langs = langs.filter((l) => l !== 'es');
    langs.forEach((l) => found.add(l));
  }
  let rest = raw;
  for (const i of [...used].sort((x, y) => y - x)) {
    const { start, end } = words[i];
    rest = rest.slice(0, start) + ' '.repeat(end - start) + rest.slice(end);
  }
  return { langs: SUB_ORDER.filter((l) => found.has(l)), rest };
}

/** Subtitle languages a release name announces, best first: 'latino', 'es', 'en', 'multi'. */
export function detectSubtitleLangs(raw: string): string[] {
  return scanSubtitleMentions(raw).langs;
}

const SUB_LANG_LABELS: Record<string, string> = { latino: 'Latino', es: 'Español', en: 'Inglés', multi: 'Varios idiomas' };

/**
 * Subtitle languages shown on one source row, best first: the ones its release name announces
 * (inside the file) plus the external ones (OpenSubtitles/SubDL, usable with any source).
 */
export function rowSubtitleLangs(subLangs: string[] | undefined, external: string[] | null | undefined): string[] {
  const all = new Set([...(subLangs || []), ...(external || [])]);
  return SUB_ORDER.filter((l) => all.has(l));
}

/**
 * The source exactly as its plugin sent it (name, title/description, file name), one line
 * each, without repeated lines: the "Nombre original" view of the source picker.
 */
export function rawSourceText(s: Pick<StreamSource, 'name' | 'title' | 'filename'>): string {
  const seen = new Set<string>();
  const out: string[] = [];
  for (const line of `${s.name || ''}\n${s.title || ''}\n${s.filename || ''}`.split('\n')) {
    const t = line.trim();
    if (t && !seen.has(t)) {
      seen.add(t);
      out.push(t);
    }
  }
  return out.join('\n');
}

/**
 * The plugin's own text arranged to read well in the source picker:
 * `main` = the file name (or the first real release line), shown big and never cut;
 * `details` = every other line as sent, with short labels ("Torrentio", "1080p") joined by " · ".
 */
export function sourceDisplayText(s: Pick<StreamSource, 'name' | 'title' | 'filename'>): { main: string; details: string[] } {
  const lines = rawSourceText(s).split('\n').filter(Boolean);
  const file = (s.filename || '').trim();
  const isRelease = (l: string) => l.length > 20 && /[a-z]/i.test(l.slice(0, 3));
  const main = file || lines.find(isRelease) || lines[0] || '';
  const details: string[] = [];
  let shortRun: string[] = [];
  const flush = () => {
    if (shortRun.length) details.push(shortRun.join(' · '));
    shortRun = [];
  };
  for (const l of lines) {
    if (l === main) continue;
    if (l.length <= 20) shortRun.push(l);
    else {
      flush();
      details.push(l);
    }
  }
  flush();
  return { main, details };
}

/** "Latino · Inglés" for the subtitle chip of a source row; '' when the name says nothing. */
export function subtitleLangsLabel(s: Pick<StreamSource, 'subLangs'>): string {
  return (s.subLangs || []).map((l) => SUB_LANG_LABELS[l] || l).join(' · ');
}

const LATINO_RE = /\b(latino|latina|latam|lat|latinoamerican[oa]|espa[ñn]ol[\s._-]*latino|dual[\s._-]*lat(ino)?)\b/i;
const CASTELLANO_RE = /\b(castellano|castilian|es[-_]es|espa[ñn]ol[\s._-]*(de[\s._-]*)?espa[ñn]a)\b/i;
const SPANISH_RE = /\b(spanish|espa[ñn]ol|esp|spa)\b/i;
const ENGLISH_RE = /\b(english|eng|ingl[eé]s)\b/i;
const MULTI_RE = /\b(multi([\s._-]?(audio|lang|language|sub))?|dual([\s._-]?audio)?)\b/i;
const CAM_RE = /\b((hd)?cam(rip)?|hd-?ts|telesync|tele-?cine|hd-?tc|(dvd|bd)?scr(eener)?|pre-?dvd)\b/i;
const SEEDS_RE = /(?:(?:👤|👥)\s*|seeds?[:\s]+)(\d+)/i;
const SIZE_RE = /(?:💾\s*|\b)(\d+(?:[.,]\d+)?)\s*(TB|GB|MB)\b/i;

const healthFailures = new Map<string, number>();
const healthSuccess = new Map<string, number>();

type HealthSource = Pick<StreamSource, 'infoHash' | 'url' | 'addonId' | 'provider'> & { fileIdx?: number };

/** Key of ONE source: the torrent file (infoHash + fileIdx) or the stream URL without its token query. */
export function sourceHealthKey(s: HealthSource): string {
  if (s.infoHash && !s.url) return `t:${s.infoHash.toLowerCase()}:${s.fileIdx ?? ''}`;
  if (s.url) return `u:${s.url.split(/[?#]/)[0]}`;
  return '';
}

function pluginHealthKey(s: HealthSource): string {
  const k = s.addonId || s.provider || '';
  return k ? `p:${k}` : '';
}

function bump(key: string, ok: boolean): void {
  if (!key) return;
  if (ok) {
    healthSuccess.set(key, (healthSuccess.get(key) ?? 0) + 1);
    healthFailures.delete(key);
  } else {
    healthFailures.set(key, (healthFailures.get(key) ?? 0) + 1);
  }
}

/**
 * Records a playback outcome. A failure sinks THAT source; its plugin only loses a little,
 * so one dead torrent does not drag every other result of the same plugin down.
 */
export function recordSourceHealth(src: HealthSource, ok: boolean): void {
  bump(sourceHealthKey(src), ok);
  bump(pluginHealthKey(src), ok);
}

/** Score adjustment from the session's playback history (see `recordSourceHealth`). */
function healthScore(s: StreamSource): number {
  const sk = sourceHealthKey(s);
  const pk = pluginHealthKey(s);
  let score = 0;
  if (sk) {
    score -= (healthFailures.get(sk) ?? 0) * SOURCE_FAIL_PENALTY;
    if ((healthSuccess.get(sk) ?? 0) > 0) score += 40;
  }
  if (pk) {
    score -= Math.min(3, healthFailures.get(pk) ?? 0) * 40;
    score += Math.min(60, (healthSuccess.get(pk) ?? 0) * 15);
  }
  return score;
}

const SOURCE_FAIL_PENALTY = 400;

/** Test hook: forget the session's playback history. */
export function resetSourceHealth(): void {
  healthFailures.clear();
  healthSuccess.clear();
}

// ---- Bitrate vs connection ----

/** Assumed connection when the app has not measured one yet (Mbit/s). */
const DEFAULT_BUDGET_MBPS = 20;
/** Never larger than one language step (140), so a heavy file in a better language still wins. */
const MAX_BITRATE_PENALTY = 130;

/** Runtime in minutes from TMDB/Cinemeta labels ("129 min", "2h 9min", "129"); 0 = unknown. */
export function parseRuntimeMinutes(label: string | number | undefined | null): number {
  if (typeof label === 'number') return label > 0 ? Math.round(label) : 0;
  const s = String(label || '').toLowerCase();
  const h = /(\d+)\s*h/.exec(s);
  const m = /(\d+)\s*m/.exec(s);
  if (h || m) return (h ? Number(h[1]) * 60 : 0) + (m ? Number(m[1]) : 0);
  const n = parseInt(s, 10);
  return Number.isFinite(n) && n > 0 ? n : 0;
}

/** Runtime of what is being played: the episode's TMDB runtime, else the title's duration label. */
export function runtimeMinutesOf(item: { duration?: string } | null | undefined, episode?: { runtimeMin?: number } | null): number {
  if (episode) return episode.runtimeMin && episode.runtimeMin > 0 ? episode.runtimeMin : 0;
  return parseRuntimeMinutes(item?.duration);
}

/** Average video bitrate a file needs (Mbit/s); 0 when size is unknown. */
export function estimatedBitrateMbps(sizeBytes: number, runtimeMin: number, isEpisode: boolean): number {
  if (!sizeBytes || sizeBytes <= 0) return 0;
  const minutes = runtimeMin > 0 ? runtimeMin : isEpisode ? 45 : 120;
  return (sizeBytes * 8) / (minutes * 60) / 1_000_000;
}

/** Mbit/s the connection can sustain for playback (80 % of the measured speed). */
export function bitrateBudgetMbps(env: PlaybackEnv): number {
  if (env.measuredMbps > 0) return env.measuredMbps * 0.8;
  // `downlink` saturates at 10: only a value below that is a real (slow) reading.
  if (env.apiMbps > 0 && env.apiMbps < 10) return env.apiMbps * 0.8;
  return DEFAULT_BUDGET_MBPS;
}

/** Penalty for a torrent heavier than the connection can stream without stalls. */
export function bitratePenalty(bitrateMbps: number, budgetMbps: number): number {
  if (bitrateMbps <= 0 || budgetMbps <= 0 || bitrateMbps <= budgetMbps) return 0;
  return Math.min(MAX_BITRATE_PENALTY, (bitrateMbps / budgetMbps - 1) * 120);
}

function parseSizeBytes(text: string): number {
  const m = SIZE_RE.exec(text);
  if (!m) return 0;
  const num = Number(m[1].replace(',', '.'));
  if (!Number.isFinite(num) || num <= 0) return 0;
  const unit = m[2].toUpperCase();
  if (unit === 'TB') return Math.round(num * 1_099_511_627_776);
  if (unit === 'GB') return Math.round(num * 1_073_741_824);
  if (unit === 'MB') return Math.round(num * 1_048_576);
  return 0;
}

export function enrichSource(raw: Partial<StreamSource> & Pick<StreamSource, 'id' | 'addonId' | 'addonName'>): StreamSource {
  const name = raw.name || '';
  const title = raw.title || '';
  const filename = raw.filename || '';
  const combined = `${name}\n${title}\n${filename}`;
  const text = combined.replace(/[[\]()]/g, ' ');

  // Subtitle mentions never count as audio languages ("Sub Latino" is not Latino audio).
  const subScan = scanSubtitleMentions(text);
  const flagRoles = splitFlagLangs(combined);
  const subSet = new Set([...subScan.langs, ...subCodesFromFlags(flagRoles.subs, flagRoles.manySubs)]);
  // "Varios idiomas" only when no wanted language is known.
  if (subSet.has('latino') || subSet.has('es') || subSet.has('en')) subSet.delete('multi');
  const subLangs = SUB_ORDER.filter((l) => subSet.has(l));
  let hasSubsEs = subLangs.includes('latino') || subLangs.includes('es');
  const audioText = subScan.rest.replace(SUBS_ES_RE, () => {
    hasSubsEs = true;
    return ' ';
  });

  const langs: string[] = [];
  const addLang = (l: string) => {
    if (!langs.includes(l)) langs.push(l);
  };
  flagRoles.audio.forEach(addLang);
  if (LATINO_RE.test(audioText)) addLang('latino');
  if (CASTELLANO_RE.test(audioText)) addLang('castellano');
  if (!langs.includes('latino') && !langs.includes('castellano') && SPANISH_RE.test(audioText)) addLang('es');
  if (ENGLISH_RE.test(audioText)) addLang('en');
  if (/\b(portugu[eê]s|portuguese|dublado)\b/i.test(audioText)) addLang('pt');
  if (/\b(french|fran[cç]ais|vff|truefrench)\b/i.test(audioText)) addLang('fr');
  if (/\b(italian|ita)\b/i.test(audioText)) addLang('it');
  if (/\b(german|deutsch|ger)\b/i.test(audioText)) addLang('de');
  if (/\b(russian|rus)\b/i.test(audioText)) addLang('ru');
  if (/\b(japanese|jap|jpn|japon[eé]s)\b/i.test(audioText)) addLang('ja');

  const isMulti = MULTI_RE.test(audioText);
  if (isMulti && !langs.includes('en')) addLang('en');
  const cleanLangs = langs.filter((l) => l !== 'multi');

  let quality: StreamSource['quality'] = raw.quality && raw.quality !== 'unknown' ? raw.quality : 'unknown';
  if (quality === 'unknown') {
    if (/\b(2160p?|4k|uhd)\b/i.test(text)) quality = '4K';
    else if (/\b(1080p?|fhd|full[\s._-]?hd)\b/i.test(text)) quality = '1080p';
    else if (/\b(720p?|hdrip)\b/i.test(text)) quality = '720p';
    else if (/\b(480p?|360p?|sd|dvdrip|xvid)\b/i.test(text)) quality = 'SD';
  }

  const seedsMatch = SEEDS_RE.exec(combined);
  const seeders = raw.seeders && raw.seeders > 0 ? raw.seeders : seedsMatch ? Number(seedsMatch[1]) : 0;
  const sizeBytes = raw.sizeBytes && raw.sizeBytes > 0 ? raw.sizeBytes : parseSizeBytes(combined);
  const provMatch = /⚙️?\s*([^\n👤💾⚙]+)/.exec(title);

  return {
    id: raw.id,
    addonId: raw.addonId,
    addonName: raw.addonName,
    name,
    title,
    url: raw.url || '',
    infoHash: raw.infoHash || '',
    fileIdx: raw.fileIdx,
    filename,
    trackers: raw.trackers || [],
    headers: raw.headers || {},
    isJsPlugin: !!raw.isJsPlugin,
    quality,
    sizeBytes,
    seeders,
    langs: cleanLangs,
    isOriginal: cleanLangs.length === 0,
    isMulti,
    hasSubsEs,
    subLangs,
    isCam: CAM_RE.test(text) || /(^|[\s.-])TS($|[\s.-])/.test(combined.replace(/\.ts$/i, '')),
    isHevc: /\b(x\.?265|h\.?265|hevc)\b/i.test(text),
    isTenBit: /\b10[\s._-]?bits?\b/i.test(text),
    isHdr: /\b(hdr(10)?\+?|dv|dovi|dolby[\s._-]?vision)\b/i.test(text),
    isRemux: /\bremux\b/i.test(text),
    isDts: /\bdts([\s._-]?(hd|ma|x|es))*\b/i.test(text),
    isTrueHd: /\btrue[\s._-]?hd\b/i.test(text),
    isEac3: /\b(e-?ac-?3|ddp|dd\+)([\s._-]?[257]\.[01])?\b/i.test(text),
    isAtmos: /\batmos\b/i.test(text),
    isAv1: /\bav1\b/i.test(text),
    is3d: /\b(3d|h-?sbs|half-?sbs|h-?ou)\b/i.test(text),
    isMp4: /\.(mp4|m4v)\b/i.test(`${filename} ${title}`),
    provider: raw.provider || (provMatch ? provMatch[1].trim().slice(0, 40) : ''),
    score: 0,
  };
}

/** Anime title: TMDB/Kitsu anime section, anime type or an old `kitsu:` id. */
export function isAnimeTitle(item: { isAnime?: boolean; type?: string; id?: string } | null | undefined): boolean {
  return Boolean(item && (item.isAnime || item.type === 'anime' || item.id?.startsWith('kitsu:')));
}

/** Source prefs for one title: anime titles rank by `animeLangRank` instead of the audio list. */
export function forTitle(prefs: SourcePrefs, item: Parameters<typeof isAnimeTitle>[0]): SourcePrefs {
  return isAnimeTitle(item) ? { ...prefs, anime: true } : prefs;
}

/**
 * Anime language order:
 * - When the user picked "Original" as primary source language (`prefs.langs[0] === 'original'`),
 *   original audio with Spanish subtitles comes first, then English subtitles, then Latino dub.
 * - Otherwise (default: Latino, or Castellano/English), the user's preferred audio language
 *   always comes FIRST ("sea cual sea"), falling back to original + Spanish subs if no dub exists.
 */
export function animeLangRank(
  s: Pick<StreamSource, 'langs' | 'isOriginal' | 'subLangs'>,
  primaryLang = 'latino',
): number {
  const original = s.isOriginal || s.langs.includes('ja');
  const subs = s.subLangs || [];
  if (primaryLang === 'original') {
    if (original && (subs.includes('latino') || subs.includes('es'))) return 0;
    if (original && subs.includes('en')) return 1;
    if (s.langs.includes('latino')) return 2;
    if (s.langs.includes('castellano') || s.langs.includes('es')) return 3;
    if (original) return 4;
    return 5;
  }
  const hasPrimary =
    primaryLang === 'en'
      ? s.langs.includes('en')
      : primaryLang === 'castellano'
        ? s.langs.includes('castellano') || s.langs.includes('es')
        : s.langs.includes(primaryLang);
  if (hasPrimary) return 0;
  if (original && (subs.includes('latino') || subs.includes('es'))) return 1;
  if (original && subs.includes('en')) return 2;
  if (s.langs.includes('latino') || s.langs.includes('castellano') || s.langs.includes('es')) return 3;
  if (original) return 4;
  return 5;
}

const ANIME_LANG_POINTS = [2200, 1500, 1150, 950, 650, 150];

export function sourceHasLang(src: StreamSource, lang: string): boolean {
  if (lang === 'original') return src.isOriginal || src.langs.includes('ja') || src.langs.length === 0;
  if (lang === 'en') return src.langs.includes('en') || src.isOriginal;
  return src.langs.includes(lang);
}

export function languageSummary(src: StreamSource): string {
  const parts: string[] = [];
  for (const l of src.langs) {
    if (LANG_LABELS[l]) parts.push(LANG_LABELS[l]);
  }
  if (src.isMulti && parts.length < 2) parts.push('Multi');
  if (src.hasSubsEs) parts.push('Subs ES');
  return parts.join(' · ');
}

export function formatBytes(bytes: number): string {
  if (!bytes || bytes <= 0) return '';
  const gb = bytes / 1_073_741_824;
  if (gb >= 1) return `${gb.toFixed(2).replace('.', ',')} GB`;
  return `${Math.max(1, Math.round(bytes / 1_048_576))} MB`;
}

/** Quality points per target: the target wins, the neighbour below comes next, 4K is never an accident. */
const QUALITY_POINTS: Record<SourcePrefs['quality'] & string, Record<StreamSource['quality'], number>> = {
  '4K': { '4K': 330, '1080p': 300, '720p': 230, SD: 90, unknown: 130 },
  '1080p': { '4K': 190, '1080p': 320, '720p': 265, SD: 90, unknown: 130 },
  '720p': { '4K': 110, '1080p': 250, '720p': 320, SD: 120, unknown: 140 },
  SD: { '4K': 60, '1080p': 160, '720p': 250, SD: 320, unknown: 140 },
  auto: { '4K': 190, '1080p': 320, '720p': 265, SD: 90, unknown: 130 },
};

/** The quality the ranker aims for: the viewer's choice, or the device/network rule when "auto". */
export function effectiveTargetQuality(prefs: SourcePrefs, env?: PlaybackEnv): Exclude<SourcePrefs['quality'], 'auto'> {
  if (prefs.quality === 'auto') return autoTargetQuality(env ?? detectPlaybackEnv());
  if (prefs.quality === '4K' && !prefs.allow4k) return '1080p';
  return prefs.quality;
}

export function rankSources(
  sources: Array<Partial<StreamSource> & Pick<StreamSource, 'id' | 'addonId' | 'addonName'>>,
  prefs: SourcePrefs,
  isEpisode = false,
  env?: PlaybackEnv,
  /** TMDB runtime of the movie/episode (0 = unknown: 120 min movie, 45 min episode). */
  runtimeMin = 0,
  /** Optional content category for adaptive per-category routing bonuses. */
  category?: ContentCategory,
): StreamSource[] {
  const playbackEnv = env ?? detectPlaybackEnv();
  const target = effectiveTargetQuality(prefs, playbackEnv);
  const budgetMbps = bitrateBudgetMbps(playbackEnv);
  const isAuto = prefs.quality === 'auto';
  const points = QUALITY_POINTS[target];
  const enriched = sources.map(enrichSource);
  // 4K is disabled by default: drop every 4K/2160p source before ranking or fallback.
  const allowed = prefs.allow4k ? enriched : enriched.filter((s) => s.quality !== '4K');
  if (allowed.length === 0) return [];
  // Quality gate: no dead / CAM / duplicate torrents. If that would leave nothing at all,
  // the best few of the dropped torrents are still offered instead of an empty list.
  const { kept, dropped } = splitTorrentQuality(allowed);
  const healthy = kept.length > 0 ? kept : dropped;
  const filtered = healthy.filter((s) => {
    if (s.is3d) return false;
    if (prefs.exclude.includes(s.quality)) return false;
    if (prefs.exclude.includes('CAM') && s.isCam) return false;
    const isTorrent = Boolean(s.infoHash && !s.url);
    if (isTorrent && prefs.minSeeds > 0 && s.seeders < prefs.minSeeds) return false;
    const maxGb = isEpisode ? prefs.maxEpisodeGb : prefs.maxMovieGb;
    if (maxGb > 0 && s.sizeBytes > 0 && s.sizeBytes > maxGb * 1_073_741_824) return false;
    return true;
  });

  const pool = filtered.length > 0 ? filtered : healthy;
  const scored = pool
    .map((s) => {
      let score = 0;

      // 1. Language: decisive tier gap so a working source in the preferred language
      // (Latino by default) always beats higher-seeder sources in other languages.
      const primaryLang = prefs.langs[0] || 'latino';
      let matched = Boolean(prefs.anime);
      if (prefs.anime) score += ANIME_LANG_POINTS[animeLangRank(s, primaryLang)];
      for (let i = 0; i < prefs.langs.length && !matched; i++) {
        if (sourceHasLang(s, prefs.langs[i])) {
          score += Math.max(400, 2200 - i * 700);
          matched = true;
          break;
        }
      }
      if (!matched) {
        if ((prefs.langs.includes('latino') || prefs.langs.includes('castellano')) && s.langs.includes('es')) {
          score += 1350;
        } else if (s.hasSubsEs) {
          score += 320;
        } else if (s.isOriginal) {
          score += 160;
        }
      }

      // 2. CAM penalty
      if (s.isCam) score -= 1100;

      // 3. Quality vs target (auto: 1080p on a capable PC with fast internet, else 720p).
      // A direct stream without a quality tag is usually an adaptive HLS ladder: it plays at the target.
      const isDirect = Boolean(s.url || s.isJsPlugin);
      score += s.quality === 'unknown' && isDirect ? points[target] - 40 : points[s.quality];
      // Auto never leans on formats WebView2 cannot decode natively (they need
      // the FFmpeg transcode path): HEVC, 10-bit, HDR.
      if (isAuto && (s.isHevc || s.isTenBit)) score -= 150;
      if (isAuto && s.isHdr) score -= 60;

      // 4. Direct vs Torrent seeders
      if (isDirect) {
        score += 110;
      } else if (s.seeders <= 0) {
        score -= 350;
      } else {
        score += Math.min(220, Math.log(s.seeders + 1) * 44);
      }

      // 5. WebView2 playback friendliness (MP4 / AAC / E-AC-3 great; DTS/TrueHD penalized)
      if (s.isMp4) score += 25;
      if (s.isDts) score -= 180;
      if (s.isTrueHd) score -= 180;

      // 6. Torrent heavier than the connection: it would stall while playing.
      if (!isDirect) {
        score -= bitratePenalty(estimatedBitrateMbps(s.sizeBytes, runtimeMin, isEpisode), budgetMbps);
        // A remux is overkill for "auto" (huge, lossless audio WebView2 cannot decode).
        if (isAuto && s.isRemux) score -= 80;
      }

      // 7. Playback history: per source, plus adaptive per-category provider score
      score += healthScore(s);
      if (category) score += intelligenceScoreBonus(s.addonId, category);

      // Preferred providers: Xuper TV is #1 when installed (beats 1080p vs 720p gap), then FuentesTV / AnimesTV;
      // Torrents: Torrentio #1, then Peerflix ES #2. Language tier still dominates.
      const addonPref = (s.addonId || s.addonName || '').toLowerCase();
      if (isDirect) {
        if (addonPref.includes('xuper')) score += 350;
        else if (category === 'anime' && (addonPref.includes('animestv') || addonPref.includes('anime'))) score += 200;
        else if (addonPref.includes('fuentestv')) score += 200;
      } else {
        if (addonPref.includes('torrentio')) score += 120;
        else if (addonPref.includes('peerflix')) score += 60;
      }

      return { ...s, score };
    })
    .sort((a, b) => b.score - a.score);
  const ranked = promoteDirectSources(scored, prefs);
  if (kept.length === 0) return ranked.slice(0, FALLBACK_TORRENTS);
  return capRankedSources(ranked, prefs);
}

/** Max sources kept after ranking so multi-plugin searches stay fast and lean on TV and PC. */
export const MAX_RANKED_SOURCES = 18;
/** Guaranteed top torrents preserved per active torrent provider so no single addon crowds out the rest. */
export const MIN_TORRENTS_PER_PROVIDER = 3;

/**
 * Caps a ranked list to [maxTotal] while guaranteeing:
 * 1. At least the top 3 torrents from every active torrent provider (and top 2 per direct provider),
 * 2. Balanced representation for the main useful languages (Latino, Castellano/Español, Inglés,
 *    and Japonés/Original for anime),
 * preserving the exact ranked order.
 */
export function capRankedSources(
  ranked: StreamSource[],
  prefs: SourcePrefs,
  maxTotal = MAX_RANKED_SOURCES,
): StreamSource[] {
  if (ranked.length <= maxTotal) return ranked;
  const picked = new Set<number>();

  // 1. Guarantee fair representation per provider: top 3 torrents per torrent provider, top 2 per direct provider.
  const torrentPerAddon = new Map<string, number>();
  const directPerAddon = new Map<string, number>();
  for (let i = 0; i < ranked.length && picked.size < maxTotal; i++) {
    const s = ranked[i];
    const isDirect = isDirectSource(s);
    const addonKey = s.addonId || s.addonName || 'unknown';
    if (!isDirect) {
      const count = torrentPerAddon.get(addonKey) ?? 0;
      if (count < MIN_TORRENTS_PER_PROVIDER) {
        picked.add(i);
        torrentPerAddon.set(addonKey, count + 1);
      }
    } else {
      const count = directPerAddon.get(addonKey) ?? 0;
      if (count < 2) {
        picked.add(i);
        directPerAddon.set(addonKey, count + 1);
      }
    }
  }

  const takeMatching = (limit: number, pred: (s: StreamSource) => boolean) => {
    let n = 0;
    for (let i = 0; i < ranked.length && n < limit && picked.size < maxTotal; i++) {
      if (picked.has(i)) continue;
      if (pred(ranked[i])) {
        picked.add(i);
        n++;
      }
    }
  };
  // 2. Reserve slots per language so a flood of English torrents never hides Latino/Spanish/Japanese.
  takeMatching(12, (s) => s.langs.includes('latino'));
  takeMatching(6, (s) => s.langs.includes('castellano') || s.langs.includes('es'));
  if (prefs.anime) {
    takeMatching(8, (s) => s.langs.includes('ja') || s.isOriginal);
  } else {
    takeMatching(8, (s) => s.langs.includes('en') || s.isOriginal);
  }
  // 3. Fill remaining slots with the highest-ranked sources overall.
  for (let i = 0; i < ranked.length && picked.size < maxTotal; i++) {
    picked.add(i);
  }
  return ranked.filter((_, i) => picked.has(i));
}

export type PickerLangFilter = 'all' | 'latino' | 'castellano' | 'original' | 'multi';
export type PickerTypeFilter = 'all' | 'direct' | 'torrent';
export type PickerQualityFilter = 'all' | '4K' | '1080p' | 'light';
export type PickerSortMode = 'recommended' | 'fastest' | 'quality' | 'lightest';

export interface SourcePickerFilters {
  lang: PickerLangFilter;
  type: PickerTypeFilter;
  quality: PickerQualityFilter;
  sort: PickerSortMode;
  /** Empty string = all providers. */
  provider: string;
}

export const DEFAULT_PICKER_FILTERS: SourcePickerFilters = {
  lang: 'all',
  type: 'all',
  quality: 'all',
  sort: 'recommended',
  provider: '',
};

const QUALITY_RANK_ORDER: Record<StreamSource['quality'], number> = {
  '4K': 4,
  '1080p': 3,
  '720p': 2,
  SD: 1,
  unknown: 2,
};

/** Applies the 5 interactive "Buscar fuentes" filters and sort mode to a ranked source list. */
export function applySourcePickerFilters(
  sources: StreamSource[],
  filters: SourcePickerFilters,
  isEpisode = false,
): StreamSource[] {
  const lightMaxBytes = isEpisode ? 900 * 1_048_576 : 2_600 * 1_048_576;

  const filtered = sources.filter((s) => {
    const direct = isDirectSource(s);
    if (filters.type === 'direct' && !direct) return false;
    if (filters.type === 'torrent' && direct) return false;

    if (filters.provider && s.addonId !== filters.provider && s.addonName !== filters.provider) {
      return false;
    }

    if (filters.lang !== 'all') {
      if (filters.lang === 'latino' && !s.langs.includes('latino')) return false;
      if (filters.lang === 'castellano' && !s.langs.includes('castellano') && !s.langs.includes('es')) return false;
      if (filters.lang === 'original' && !s.langs.includes('en') && !s.langs.includes('ja') && !s.isOriginal) return false;
      if (filters.lang === 'multi' && s.langs.length < 2) return false;
    }

    if (filters.quality !== 'all') {
      if (filters.quality === '4K' && s.quality !== '4K') return false;
      if (filters.quality === '1080p' && s.quality !== '1080p') return false;
      if (filters.quality === 'light') {
        const isSmallQuality = s.quality === '720p' || s.quality === 'SD' || (direct && s.quality === 'unknown');
        const isLightFile = !direct && s.sizeBytes > 0 && s.sizeBytes <= lightMaxBytes;
        if (!isSmallQuality && !isLightFile) return false;
      }
    }

    return true;
  });

  if (filters.sort === 'recommended') return filtered;

  return [...filtered].sort((a, b) => {
    if (filters.sort === 'fastest') {
      const aDir = isDirectSource(a) ? 1 : 0;
      const bDir = isDirectSource(b) ? 1 : 0;
      if (aDir !== bDir) return bDir - aDir;
      if (!aDir && !bDir && a.seeders !== b.seeders) return b.seeders - a.seeders;
      return b.score - a.score;
    }
    if (filters.sort === 'quality') {
      const qa = QUALITY_RANK_ORDER[a.quality] ?? 0;
      const qb = QUALITY_RANK_ORDER[b.quality] ?? 0;
      if (qa !== qb) return qb - qa;
      const hdrDiff = (b.isHdr ? 1 : 0) - (a.isHdr ? 1 : 0);
      if (hdrDiff !== 0) return hdrDiff;
      return b.score - a.score;
    }
    if (filters.sort === 'lightest') {
      const aDir = isDirectSource(a);
      const bDir = isDirectSource(b);
      if (aDir && !bDir) return -1;
      if (!aDir && bDir) return 1;
      const sa = a.sizeBytes > 0 ? a.sizeBytes : Number.MAX_SAFE_INTEGER;
      const sb = b.sizeBytes > 0 ? b.sizeBytes : Number.MAX_SAFE_INTEGER;
      if (sa !== sb) return sa - sb;
      return b.score - a.score;
    }
    return b.score - a.score;
  });
}

/** Torrents with fewer known seeders than this are never listed (dead or near-dead swarms). */
export const MIN_TORRENT_SEEDERS = 5;
const SPANISH_TORRENT_AUDIO = ['latino', 'castellano', 'es'];
/** How many dropped torrents are still offered when nothing else exists. */
const FALLBACK_TORRENTS = 5;

// Bad release tags. Short ones only count in upper case ("CAM", "TS") so titles such as
// "Cam (2018)" or words containing "ts" are not caught; long ones match in any case.
const BAD_RELEASE_UPPER = new Set(['CAM', 'TS', 'TC', 'SCR']);
const BAD_RELEASE_ANYCASE = new Set([
  'hdcam', 'camrip', 'hdcamrip', 'hqcam', 'telesync', 'telecine', 'hdts', 'hdtc', 'tsrip', 'hdtsrip',
  'screener', 'dvdscr', 'bdscr', 'dvdscreener', 'predvd', 'predvdrip',
]);
const BAD_RELEASE_JOINED_RE = /\b(hd[\s._-]?(ts|tc|cam)|(dvd|bd)[\s._-]?scr(eener)?|pre[\s._-]?dvd(rip)?|tele[\s._-]?(sync|cine))\b/i;

const isTorrentSource = (s: Pick<StreamSource, 'infoHash' | 'url' | 'isJsPlugin'>): boolean =>
  Boolean(s.infoHash && !s.url && !s.isJsPlugin);

/** True when the release name says CAM / TS / TC / screener (whole tokens only). */
export function isBadRelease(s: Pick<StreamSource, 'name' | 'title' | 'filename'>): boolean {
  // The file extension is not a release tag (".ts" is MPEG-TS).
  const filename = (s.filename || '').replace(/\.[a-z0-9]{2,4}$/i, '');
  const text = `${s.name || ''}\n${s.title || ''}\n${filename}`;
  if (BAD_RELEASE_JOINED_RE.test(text)) return true;
  for (const tok of text.split(/[^A-Za-z0-9]+/)) {
    if (!tok) continue;
    if (BAD_RELEASE_UPPER.has(tok) || BAD_RELEASE_ANYCASE.has(tok.toLowerCase())) return true;
  }
  return false;
}

/** Seeders are "known" when the plugin reported them (a number > 0 or a "👤 N" tag). */
export function seedersKnown(s: Pick<StreamSource, 'seeders' | 'name' | 'title' | 'filename'>): boolean {
  return s.seeders > 0 || SEEDS_RE.test(`${s.name || ''}\n${s.title || ''}\n${s.filename || ''}`);
}

/**
 * Splits sources into the ones worth listing and the dropped torrents:
 * - a torrent with known seeders below `MIN_TORRENT_SEEDERS` (0 included) is dropped; Spanish-audio
 *   torrents only need one seeder;
 * - a CAM / TS / TC / screener torrent is dropped;
 * - the same infoHash is listed once (the copy with the most seeders).
 * Direct (HTTP/HLS) sources are never dropped. Order is preserved.
 */
export function splitTorrentQuality<T extends StreamSource>(sources: T[]): { kept: T[]; dropped: T[] } {
  const bestByHash = new Map<string, T>();
  for (const s of sources) {
    if (!isTorrentSource(s)) continue;
    const key = s.infoHash.toLowerCase();
    const cur = bestByHash.get(key);
    if (!cur || s.seeders > cur.seeders) bestByHash.set(key, s);
  }
  const kept: T[] = [];
  const dropped: T[] = [];
  for (const s of sources) {
    if (!isTorrentSource(s)) {
      kept.push(s);
      continue;
    }
    if (bestByHash.get(s.infoHash.toLowerCase()) !== s) continue;
    // Spanish audio is scarce on torrents (The Office: one Latino release, 3 seeders, plays at
    // ~1 MB/s), so it only needs a live seeder; everything else needs MIN_TORRENT_SEEDERS.
    const minSeeds = s.langs.some((l) => SPANISH_TORRENT_AUDIO.includes(l)) ? 1 : MIN_TORRENT_SEEDERS;
    const deadSwarm = seedersKnown(s) && s.seeders < minSeeds;
    if (deadSwarm || isBadRelease(s)) dropped.push(s);
    else kept.push(s);
  }
  return { kept, dropped };
}

// ---- Picker display helpers (same wording as Android `SourceRanker.kt`) ----

/** Short quality badge: 4K / 1080p / 720p / SD, or "Auto" for adaptive / untagged streams. */
export function qualityLabel(s: Pick<StreamSource, 'quality'>): string {
  return s.quality === 'unknown' ? 'Auto' : s.quality;
}

const LANG_ORDER = ['latino', 'castellano', 'es', 'en', 'pt', 'fr', 'it', 'de', 'ru', 'ja', 'ko'];

/** Audio language in plain Spanish: "Latino", "Latino + Inglés", "Subtitulado", "Idioma original". */
/** Audio language in plain Spanish ("Latino", "Inglés + Japonés", "Idioma original"); subtitles go in the row chip. */
export function plainLanguageLabel(s: Pick<StreamSource, 'langs' | 'hasSubsEs'>): string {
  const labels = LANG_ORDER.filter((l) => s.langs.includes(l)).map((l) => LANG_LABELS[l]);
  if (labels.length === 0) return 'Idioma original';
  return labels.slice(0, 2).join(' + ');
}

/** "Directo" (HTTP/HLS, starts at once) or "Torrent". */
export function typeLabel(s: Pick<StreamSource, 'url' | 'isJsPlugin'>): string {
  return isDirectSource(s) ? 'Directo' : 'Torrent';
}

/** The one short secondary line of a picker row: plugin name plus HDR / Dolby Atmos. */
export function sourceDetailLine(s: Pick<StreamSource, 'addonName' | 'isHdr' | 'isAtmos'>): string {
  return [s.addonName || 'Fuente', s.isHdr ? 'HDR' : '', s.isAtmos ? 'Dolby Atmos' : ''].filter(Boolean).join(' · ');
}

export type PickerOption = { value: string; label: string; count: number };

const QUALITY_FILTERS: Array<[string, string]> = [
  ['4K', '4K'], ['1080p', '1080p'], ['720p', '720p'], ['SD', 'SD'], ['unknown', 'Auto'],
];
const LANG_FILTERS: Array<[string, string]> = [
  ['latino', 'Latino'], ['castellano', 'Castellano'], ['es', 'Español'], ['en', 'Inglés'], ['subs', 'Subtitulado'],
  ['pt', 'Portugués'], ['fr', 'Francés'], ['it', 'Italiano'], ['de', 'Alemán'], ['ru', 'Ruso'], ['ja', 'Japonés'], ['ko', 'Coreano'],
];

export function matchesQualityFilter(s: StreamSource, value: string): boolean {
  return value === 'all' || s.quality === value;
}

export function matchesLangFilter(s: StreamSource, value: string): boolean {
  if (value === 'all') return true;
  if (value === 'subs') return s.hasSubsEs;
  return sourceHasLang(s, value);
}

export function matchesTypeFilter(s: StreamSource, value: string): boolean {
  if (value === 'direct') return isDirectSource(s);
  if (value === 'torrent') return !isDirectSource(s);
  return true;
}

/** Dropdown options for the picker: "all" first, then only the values present in `sources`. */
export function pickerFilterOptions(sources: StreamSource[]): {
  quality: PickerOption[];
  lang: PickerOption[];
  type: PickerOption[];
} {
  const opts = (allLabel: string, pairs: Array<[string, string]>, match: (s: StreamSource, v: string) => boolean) => [
    { value: 'all', label: allLabel, count: sources.length },
    ...pairs
      .map(([value, label]) => ({ value, label, count: sources.filter((s) => match(s, value)).length }))
      .filter((o) => o.count > 0),
  ];
  return {
    quality: opts('Todas', QUALITY_FILTERS, matchesQualityFilter),
    lang: opts('Todos', LANG_FILTERS, matchesLangFilter),
    type: opts('Todas', [['direct', 'Directas'], ['torrent', 'Torrents']], matchesTypeFilter),
  };
}

/** True for HTTP/HLS sources (JS plugins or Stremio URLs); torrents are `infoHash` without `url`. */
export function isDirectSource(s: Pick<StreamSource, 'url' | 'isJsPlugin'>): boolean {
  return Boolean(s.url || s.isJsPlugin);
}

/**
 * Language tier of a source for the viewer: 0 = first preferred language, 1 = second...,
 * then generic Spanish, Spanish subtitles, original audio and anything else.
 */
export function langTier(s: StreamSource, prefs: SourcePrefs): number {
  if (prefs.anime) return animeLangRank(s, prefs.langs[0] || 'latino');
  for (let i = 0; i < prefs.langs.length; i++) {
    if (sourceHasLang(s, prefs.langs[i])) return i;
  }
  const n = prefs.langs.length;
  if ((prefs.langs.includes('latino') || prefs.langs.includes('castellano')) && s.langs.includes('es')) return n;
  if (s.hasSubsEs) return n + 1;
  if (s.isOriginal) return n + 2;
  return n + 3;
}

/**
 * Direct HTTP/HLS streams start at once (no peers, no piece cache), so they always go before
 * torrents. Relative order is preserved within each group (already ranked by language/quality/health).
 */
export function promoteDirectSources(scored: StreamSource[], _prefs: SourcePrefs): StreamSource[] {
  const directs: StreamSource[] = [];
  const torrents: StreamSource[] = [];
  for (const s of scored) {
    (isDirectSource(s) ? directs : torrents).push(s);
  }
  if (directs.length === 0 || torrents.length === 0) return scored;
  return [...directs, ...torrents];
}

/** Grace window for slow JS plugins once the first results are in. */
export function directWaitMs(capable: boolean): number {
  return capable ? 10_000 : 16_000;
}

export const AUTO_PICK_MAX_WAIT_MS = 70_000;

/**
 * Auto-play decision while sources are still arriving (player loading screen):
 * - everything answered -> pick now;
 * - the best one is a direct stream in the viewer's first language -> nothing will beat it;
 * - results are in but JS plugins are slow -> wait `directWaitMs`, then pick;
 * - nothing yet -> keep waiting until `maxWaitMs`.
 */
export function autoPickReady(args: {
  ranked: StreamSource[];
  allDone: boolean;
  prefs: SourcePrefs;
  msSinceFirstResult: number;
  msTotal: number;
  capable: boolean;
  maxWaitMs?: number;
  waitForXuper?: boolean;
}): boolean {
  if (args.allDone) return true;
  if (args.msTotal >= (args.maxWaitMs ?? AUTO_PICK_MAX_WAIT_MS)) return true;
  const top = args.ranked[0];
  if (!top) return false;
  // If Xuper TV is installed and still searching, give it up to 5.5 s before settling for another direct source.
  const topIsXuper = `${top.addonId || ''} ${top.addonName || ''}`.toLowerCase().includes('xuper');
  if (args.waitForXuper && !topIsXuper && args.msTotal < 5_500) return false;
  if (isDirectSource(top) && !top.isCam && langTier(top, args.prefs) === 0) return true;
  return args.msSinceFirstResult >= directWaitMs(args.capable);
}

export function torrentRaceAlternatives(chosen: StreamSource, ranked: StreamSource[], maxAlts = 2): StreamSource[] {
  if (!chosen.infoHash || chosen.url || maxAlts <= 0) return [];
  const chosenHash = chosen.infoHash.toLowerCase();
  return ranked
    .filter((s) => Boolean(s.infoHash && !s.url))
    .filter((s) => s.infoHash.toLowerCase() !== chosenHash)
    .filter((s) => !s.isCam || chosen.isCam)
    .filter((s) => s.seeders > 0)
    .filter((s) => sameRaceLanguage(chosen, s))
    .slice(0, maxAlts);
}

/**
 * A race alternative must sound and read like the chosen source: same audio (original stays
 * original, never a dub) and, when the chosen one carries subtitles, at least one of them.
 * Otherwise a faster torrent without the promised subtitles could win the race.
 */
function sameRaceLanguage(chosen: StreamSource, alt: StreamSource): boolean {
  const audioOk = chosen.langs.length === 0 ? alt.langs.length === 0 : alt.langs.some((l) => chosen.langs.includes(l));
  if (!audioOk) return false;
  const wanted = (chosen.subLangs || []).filter((l) => l !== 'multi');
  if (wanted.length === 0) return true;
  return (alt.subLangs || []).some((l) => wanted.includes(l));
}
