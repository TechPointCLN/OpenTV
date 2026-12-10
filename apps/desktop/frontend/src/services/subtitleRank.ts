import type { ExternalSubtitle, SubtitleOrigin } from '../types/models';
import { subLangMatches, subtitleLangRank, subtitleOrigin } from './subtitles';

/** What the active video says about itself, used to prefer the matching subtitle release. */
export interface SubtitleVideoContext {
  release?: string;
  durationSec?: number;
  fps?: number;
}

const ORIGIN_SCORE: Record<SubtitleOrigin, number> = {
  embedded: 10_000,
  local: 9_000,
  opensubtitles: 500,
  tsdb: 450,
  plugin: 400,
  subdl: 300,
  subtitlecat: 200,
};

function releaseWords(value: string): string[] {
  return (value || '')
    .toLowerCase()
    .replace(/\.(srt|vtt|ass|ssa)$/i, '')
    .split(/[^a-z0-9]+/)
    .filter((w) => w.length > 2 && !/^(the|and|with|para|subtitulo|subtitulos)$/.test(w));
}

/** Embedded/local first, then language, release, FPS and duration. */
export function subtitleMatchScore(sub: ExternalSubtitle, context: SubtitleVideoContext = {}): number {
  let score = ORIGIN_SCORE[subtitleOrigin(sub)] ?? 0;
  const lang = subtitleLangRank(sub.lang, sub.label || '');
  score += lang === 0 ? 300 : lang === 1 ? 240 : lang === 2 ? 100 : -120;

  const wanted = releaseWords(context.release || '');
  const announced = releaseWords(sub.release || sub.label || '');
  if (wanted.length > 0 && announced.length > 0) {
    if (wanted.join(' ') === announced.join(' ')) score += 600;
    const shared = announced.filter((w) => wanted.includes(w)).length;
    score += Math.min(240, shared * 30);
  }
  if (sub.fps && context.fps) {
    const delta = Math.abs(sub.fps - context.fps);
    if (delta <= 0.05) score += 120;
    else if (delta > 0.5) score -= 60;
  }
  if (sub.durationSec && context.durationSec) {
    const delta = Math.abs(sub.durationSec - context.durationSec);
    if (delta <= 5) score += 80;
    else if (delta > 60) score -= 80;
  }
  return score;
}

export function rankSubtitlesForVideo(
  subs: ExternalSubtitle[],
  context: SubtitleVideoContext = {},
): ExternalSubtitle[] {
  return subs
    .map((sub, index) => ({ sub, index, score: subtitleMatchScore(sub, context) }))
    .sort((a, b) => b.score - a.score || a.index - b.index)
    .map((x) => x.sub);
}

/** Keeps the list short: all embedded/local tracks plus at most 3 per language. */
export function limitSubtitleChoices(subs: ExternalSubtitle[], perLanguage = 3): ExternalSubtitle[] {
  const counts = [0, 0, 0];
  const out: ExternalSubtitle[] = [];
  for (const sub of subs) {
    const origin = subtitleOrigin(sub);
    if (origin === 'embedded' || origin === 'local') {
      out.push(sub);
      continue;
    }
    const rank = subtitleLangRank(sub.lang, sub.label || '');
    if (rank > 2 || counts[rank] >= perLanguage) continue;
    counts[rank] += 1;
    out.push(sub);
  }
  return out;
}

/** Auto-selection: preferred language first, then English, respecting the full ranking. */
export function pickBestSubtitle(
  subs: ExternalSubtitle[],
  want: 'es' | 'pt' | 'en' = 'es',
  context: SubtitleVideoContext = {},
): ExternalSubtitle | undefined {
  const ranked = rankSubtitlesForVideo(subs, context);
  return (
    ranked.find((s) => subLangMatches(s.lang, want)) ||
    (want !== 'en' ? ranked.find((s) => subLangMatches(s.lang, 'en')) : undefined) ||
    ranked[0]
  );
}
