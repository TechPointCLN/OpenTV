import { beforeEach, describe, expect, it } from 'vitest';
import {
  classifyTitle,
  intelligenceScoreBonus,
  isInCooldown,
  planPluginWaves,
  recordPlayOutcome,
  recordQueryOutcome,
  resetSourceIntelligence,
} from './sourceIntelligence';
import {
  applySourcePickerFilters,
  capRankedSources,
  DEFAULT_PICKER_FILTERS,
  enrichSource,
  MIN_TORRENTS_PER_PROVIDER,
} from './sourceRanker';
import type { InstalledPlugin, SourcePrefs, StreamSource } from '../types/models';

const DEFAULT_PREFS: SourcePrefs = {
  autoPlay: true,
  langs: ['latino', 'es', 'en'],
  quality: '1080p',
  allow4k: true,
  minSeeds: 1,
  maxMovieGb: 0,
  maxEpisodeGb: 0,
  exclude: [],
  subsFrom: 'file',
};

function makePlugin(id: string): InstalledPlugin {
  return {
    id,
    name: id,
    kind: 'kino-js',
    hasStream: true,
    disabled: false,
  } as unknown as InstalledPlugin;
}

function makeTorrent(id: string, addonId: string, score: number, lang = 'en', quality: StreamSource['quality'] = '1080p', sizeBytes = 2_000_000_000, seeders = 40): StreamSource {
  return {
    ...enrichSource({
      id,
      addonId,
      addonName: addonId,
      name: `${addonId} ${quality}`,
      title: `Movie.${quality}.${lang === 'latino' ? 'Latino' : 'English'}`,
      infoHash: `hash_${id}`,
      seeders,
      sizeBytes,
    }),
    score,
  };
}

describe('sourceIntelligence', () => {
  beforeEach(() => resetSourceIntelligence());

  it('classifies titles into the 5 adaptive categories', () => {
    expect(classifyTitle({ type: 'anime', isAnime: true, year: '2025' }, 2026)).toBe('anime');
    expect(classifyTitle({ type: 'movie', genres: ['Kids', 'Animation'], year: '2024' }, 2026)).toBe('kids');
    expect(classifyTitle({ type: 'series', year: '2020' }, 2026)).toBe('series');
    expect(classifyTitle({ type: 'movie', year: '2025' }, 2026)).toBe('movie_recent');
    expect(classifyTitle({ type: 'movie', year: '1999' }, 2026)).toBe('movie_classic');
  });

  it('triggers circuit breaker after 3 consecutive failures and escalates cooldown', () => {
    const t0 = 1_000_000;
    recordQueryOutcome('bad', 'movie_recent', { foundCount: 0, latencyMs: 12000, failed: true, now: t0 });
    recordQueryOutcome('bad', 'movie_recent', { foundCount: 0, latencyMs: 12000, failed: true, now: t0 + 1000 });
    expect(isInCooldown('bad', 'movie_recent', t0 + 2000)).toBe(false);
    recordQueryOutcome('bad', 'movie_recent', { foundCount: 0, latencyMs: 12000, failed: true, now: t0 + 2000 });
    expect(isInCooldown('bad', 'movie_recent', t0 + 3000)).toBe(true);
    // Recovers after a successful response
    recordQueryOutcome('bad', 'movie_recent', { foundCount: 3, latencyMs: 1500, failed: false, now: t0 + 4000 });
    expect(isInCooldown('bad', 'movie_recent', t0 + 5000)).toBe(false);
  });

  it('orders fast reliable plugins into Wave 1 and skips cooldown plugins', () => {
    const now = 5_000_000;
    recordQueryOutcome('fast', 'series', { foundCount: 4, latencyMs: 1200, matchedPrefLang: true, now });
    recordPlayOutcome('fast', 'series', true, now);
    recordQueryOutcome('slow', 'series', { foundCount: 1, latencyMs: 11000, matchedPrefLang: false, now });
    recordPlayOutcome('slow', 'series', false, now);
    for (let i = 0; i < 3; i++) {
      recordQueryOutcome('dead', 'series', { foundCount: 0, latencyMs: 12000, failed: true, now: now + i });
    }

    const waves = planPluginWaves(
      [makePlugin('dead'), makePlugin('slow'), makePlugin('fast'), makePlugin('new1')],
      'series',
      { now: now + 100 },
    );
    expect(waves.wave1[0].id).toBe('fast');
    expect(waves.skipped.map((p) => p.id)).toEqual(['dead']);
    expect(intelligenceScoreBonus('fast', 'series', now + 100)).toBeGreaterThan(0);
    expect(intelligenceScoreBonus('dead', 'series', now + 100)).toBeLessThan(0);
  });
});

describe('capRankedSources per-provider torrent quota', () => {
  it('guarantees at least Top 3 torrents from each active torrent provider', () => {
    const list: StreamSource[] = [];
    // Addon A floods with 50 high-scoring English torrents
    for (let i = 0; i < 50; i++) {
      list.push(makeTorrent(`a_${i}`, 'addonA', 1000 - i));
    }
    // Addon B and Addon C have lower scores but are distinct providers
    for (let i = 0; i < 5; i++) {
      list.push(makeTorrent(`b_${i}`, 'addonB', 500 - i));
      list.push(makeTorrent(`c_${i}`, 'addonC', 400 - i));
    }
    const capped = capRankedSources(list, DEFAULT_PREFS, 20);
    expect(capped.length).toBe(20);
    expect(capped.filter((s) => s.addonId === 'addonB').length).toBeGreaterThanOrEqual(MIN_TORRENTS_PER_PROVIDER);
    expect(capped.filter((s) => s.addonId === 'addonC').length).toBeGreaterThanOrEqual(MIN_TORRENTS_PER_PROVIDER);
  });
});

describe('applySourcePickerFilters', () => {
  it('filters by type, lang, quality/light, provider and sorts accurately', () => {
    const direct = enrichSource({
      id: 'd1',
      addonId: 'cuevana',
      addonName: 'Cuevana',
      title: '1080p Latino',
      url: 'https://cdn.example.com/v.m3u8',
      isJsPlugin: true,
    });
    const t4k = makeTorrent('t4k', 'torrentio', 900, 'en', '4K', 14_000_000_000, 120);
    const tLight = makeTorrent('tlight', 'mediafusion', 700, 'latino', '720p', 1_100_000_000, 25);
    const all = [t4k, direct, tLight];

    expect(applySourcePickerFilters(all, { ...DEFAULT_PICKER_FILTERS, type: 'torrent' }).map((s) => s.id)).toEqual(['t4k', 'tlight']);
    expect(applySourcePickerFilters(all, { ...DEFAULT_PICKER_FILTERS, lang: 'latino' }).map((s) => s.id)).toEqual(['d1', 'tlight']);
    expect(applySourcePickerFilters(all, { ...DEFAULT_PICKER_FILTERS, quality: 'light' }).map((s) => s.id)).toEqual(['tlight']);
    expect(applySourcePickerFilters(all, { ...DEFAULT_PICKER_FILTERS, provider: 'mediafusion' }).map((s) => s.id)).toEqual(['tlight']);
    expect(applySourcePickerFilters(all, { ...DEFAULT_PICKER_FILTERS, sort: 'fastest' })[0].id).toBe('d1');
    expect(applySourcePickerFilters(all, { ...DEFAULT_PICKER_FILTERS, sort: 'quality' })[0].id).toBe('t4k');
  });
});
