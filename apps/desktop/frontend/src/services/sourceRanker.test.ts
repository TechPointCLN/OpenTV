import { describe, expect, it } from 'vitest';
import { seedBuiltinPlugins } from './catalogs';
import {
  autoPickReady,
  detectSubtitleLangs,
  directWaitMs,
  enrichSource,
  isBadRelease,
  pickerFilterOptions,
  plainLanguageLabel,
  qualityLabel,
  parseRuntimeMinutes,
  rankSources,
  recordSourceHealth,
  resetSourceHealth,
  splitTorrentQuality,
  subtitleLangsLabel,
  torrentRaceAlternatives,
  forTitle,
  rawSourceText,
  sourceDisplayText,
  rowSubtitleLangs,
} from './sourceRanker';

describe('subtitle languages announced by the release name', () => {
  it('reads Latino, Spanish, English and multi subtitle tags', () => {
    expect(detectSubtitleLangs('Movie.2023.1080p.WEB-DL.Sub.Latino.mkv')).toEqual(['latino']);
    expect(detectSubtitleLangs('Serie S01E02 [Subs Esp + Eng]')).toEqual(['es', 'en']);
    expect(detectSubtitleLangs('Pelicula (VOSE) 720p')).toEqual(['es']);
    expect(detectSubtitleLangs('Movie 2160p MULTi-SUBS HEVC')).toEqual(['multi']);
    expect(detectSubtitleLangs('Anime - 05 [1080p] ESub')).toEqual(['en']);
    expect(detectSubtitleLangs('Película subtitulada en español latino')).toEqual(['latino']);
    expect(detectSubtitleLangs('Sub en español')).toEqual(['es']);
  });

  it('ignores names that only describe the audio', () => {
    expect(detectSubtitleLangs('Movie 1080p Latino Dual Audio')).toEqual([]);
    expect(detectSubtitleLangs('Movie.English.1080p')).toEqual([]);
  });

  it('never takes a subtitle tag for an audio language', () => {
    const src = enrichSource({ id: 'a', addonId: 'x', addonName: 'X', title: 'Movie 1080p English Sub Latino' });
    expect(src.subLangs).toEqual(['latino']);
    expect(src.langs).not.toContain('latino');
    expect(src.langs).toContain('en');
    expect(src.hasSubsEs).toBe(true);
    expect(subtitleLangsLabel(src)).toBe('Latino');
  });
});
import type { PlaybackEnv } from './deviceProfile';
import type { SourcePrefs } from '../types/models';

const DEFAULT_PREFS: SourcePrefs = {
  langs: ['latino', 'castellano'],
  quality: 'auto',
  exclude: [],
  minSeeds: 0,
  maxMovieGb: 0,
  maxEpisodeGb: 0,
  autoPlay: true,
  subsFrom: 'file',
};

const FAST_PC: PlaybackEnv = { memoryGb: 8, cores: 8, measuredMbps: 50, apiMbps: 0, constrained: false };

describe('sourceRanker', () => {
  it('distinguishes latino, castellano, subtitles, seeders and size', () => {
    const lat = enrichSource({
      id: '1',
      addonId: 't',
      addonName: 'Torrentio',
      name: '1080p',
      title: 'Movie 2025 🇲🇽 Dual Latino 👤 80 💾 2.5 GB',
      infoHash: 'aaa',
    });
    const cast = enrichSource({
      id: '2',
      addonId: 't',
      addonName: 'Torrentio',
      name: '1080p',
      title: 'Movie 2025 🇪🇸 Castellano 👤 90 💾 2.5 GB',
      infoHash: 'bbb',
    });
    const subsOnly = enrichSource({
      id: '3',
      addonId: 't',
      addonName: 'Torrentio',
      name: '1080p',
      title: 'Movie 2025 English VOSE Subtitulada Español',
      infoHash: 'ccc',
    });

    expect(lat.langs).toContain('latino');
    expect(cast.langs).toContain('castellano');
    expect(subsOnly.langs).not.toContain('latino');
    expect(subsOnly.hasSubsEs).toBe(true);
    expect(lat.seeders).toBe(80);
    expect(lat.sizeBytes).toBeGreaterThan(2_000_000_000);
  });

  it('prefers viewer language over 4K English and penalizes CAM', () => {
    const ranked = rankSources(
      [
        { id: 'en4k', addonId: 't', addonName: 'T', title: 'Movie 2160p 4K HDR English 👤 200 💾 14 GB', infoHash: '222' },
        { id: 'cam', addonId: 't', addonName: 'T', title: 'Movie HDCAM Latino 👤 500 💾 1.2 GB', infoHash: '333' },
        { id: 'lat', addonId: 't', addonName: 'T', title: 'Movie 1080p Latino 👤 50 💾 2.1 GB', infoHash: '111' },
      ],
      DEFAULT_PREFS,
    );
    expect(ranked[0].id).toBe('lat');
    // CAM torrents are not listed at all.
    expect(ranked.map((s) => s.id)).not.toContain('cam');
  });

  it('selects compatible torrent race alternatives without CAM', () => {
    const ranked = rankSources(
      [
        { id: '1', addonId: 't', addonName: 'T', title: '1080p Latino 👤 80', infoHash: 'h1' },
        { id: '2', addonId: 't', addonName: 'T', title: '1080p Latino 👤 45', infoHash: 'h2' },
        { id: '3', addonId: 't', addonName: 'T', title: '1080p HDCAM Latino 👤 200', infoHash: 'h3' },
        { id: '4', addonId: 't', addonName: 'T', title: '1080p English 👤 150', infoHash: 'h4' },
      ],
      DEFAULT_PREFS,
    );
    const alts = torrentRaceAlternatives(ranked[0], ranked, 2);
    expect(alts.map((a) => a.infoHash)).toEqual(['h2']);
  });

  it('always seeds Cinemeta, Anime Kitsu and OpenSubtitles v3', () => {
    const seeded = seedBuiltinPlugins([]);
    expect(seeded).toHaveLength(3);
    expect(seeded.every((p) => p.builtin && !p.disabled)).toBe(true);
    expect(seeded.map((p) => p.id)).toEqual(['default_cinemeta', 'default_kitsu', 'default_opensubtitles']);
  });

  it('a direct source in the preferred language beats seeded torrents of the same language', () => {
    const ranked = rankSources(
      [
        { id: 'tor', addonId: 't', addonName: 'Torrentio', title: 'Movie 1080p Latino 👤 900 💾 2.1 GB', infoHash: 'a1' },
        { id: 'tor4k', addonId: 't', addonName: 'Torrentio', title: 'Movie 2160p Latino 👤 300 💾 9 GB', infoHash: 'a2' },
        // JS plugin HLS: no quality tag ("auto") -> treated as the target quality.
        { id: 'js', addonId: 'pelis', addonName: 'Pelispedia', title: 'Latino · fastream', url: 'https://cdn.example/master.m3u8', isJsPlugin: true },
      ],
      { ...DEFAULT_PREFS, allow4k: true },
      false,
      FAST_PC,
    );
    expect(ranked[0].id).toBe('js');
    expect(ranked.map((s) => s.id).slice(1)).toEqual(['tor', 'tor4k']);
  });

  it('keeps language first: a torrent in a better language stays above a direct one', () => {
    const ranked = rankSources(
      [
        { id: 'js-en', addonId: 'pelis', addonName: 'Pelispedia', title: 'English · server', url: 'https://cdn.example/a.m3u8', isJsPlugin: true },
        { id: 'tor-cast', addonId: 't', addonName: 'Torrentio', title: 'Movie 1080p Castellano 👤 40', infoHash: 'b1' },
        { id: 'tor-en', addonId: 't', addonName: 'Torrentio', title: 'Movie 1080p English 👤 900', infoHash: 'b2' },
      ],
      DEFAULT_PREFS,
      false,
      FAST_PC,
    );
    expect(ranked.map((s) => s.id)).toEqual(['tor-cast', 'js-en', 'tor-en']);
  });

  it('never promotes CAM or HEVC/10-bit direct sources over torrents (auto)', () => {
    const ranked = rankSources(
      [
        { id: 'tor', addonId: 't', addonName: 'T', title: 'Movie 1080p Latino 👤 120', infoHash: 'c1' },
        { id: 'cam', addonId: 'j', addonName: 'J', title: 'Latino HDCAM', url: 'https://x.example/cam.m3u8', isJsPlugin: true },
        { id: 'hevc', addonId: 'j', addonName: 'J', title: 'Latino 1080p x265 10bit', url: 'https://x.example/h.mkv', isJsPlugin: true },
      ],
      DEFAULT_PREFS,
      false,
      FAST_PC,
    );
    expect(ranked[0].id).toBe('tor');
    expect(ranked[ranked.length - 1].id).toBe('cam');
  });

  it('auto-pick waits for direct sources within bounds', () => {
    const prefs = DEFAULT_PREFS;
    const torrents = rankSources([{ id: 't', addonId: 't', addonName: 'T', title: '1080p Latino 👤 50', infoHash: 'd1' }], prefs);
    const directLat = rankSources(
      [{ id: 'j', addonId: 'j', addonName: 'J', title: 'Latino', url: 'https://x.example/a.m3u8', isJsPlugin: true }],
      prefs,
    );
    const directCast = rankSources(
      [{ id: 'j2', addonId: 'j', addonName: 'J', title: 'Castellano', url: 'https://x.example/b.m3u8', isJsPlugin: true }],
      prefs,
    );
    const base = { prefs, capable: true, allDone: false };
    // Nothing yet: keep waiting up to 70 s.
    expect(autoPickReady({ ...base, ranked: [], msSinceFirstResult: 0, msTotal: 30_000 })).toBe(false);
    expect(autoPickReady({ ...base, ranked: [], msSinceFirstResult: 0, msTotal: 70_000 })).toBe(true);
    // Only torrents: grace window for slow JS plugins.
    expect(autoPickReady({ ...base, ranked: torrents, msSinceFirstResult: 2_500, msTotal: 4_000 })).toBe(false);
    expect(autoPickReady({ ...base, ranked: torrents, msSinceFirstResult: directWaitMs(true), msTotal: 12_000 })).toBe(true);
    // Direct in the first preferred language: stop at once.
    expect(autoPickReady({ ...base, ranked: directLat, msSinceFirstResult: 0, msTotal: 1_000 })).toBe(true);
    // Direct in the second language: still worth waiting for a better one.
    expect(autoPickReady({ ...base, ranked: directCast, msSinceFirstResult: 1_000, msTotal: 3_000 })).toBe(false);
    // Everything answered.
    expect(autoPickReady({ ...base, allDone: true, ranked: [], msSinceFirstResult: 0, msTotal: 100 })).toBe(true);
    expect(directWaitMs(false)).toBeGreaterThan(directWaitMs(true));
  });
  it('drops torrents with fewer than 5 known seeders (Spanish audio: 1), keeps unknown ones and direct sources', () => {
    const ranked = rankSources(
      [
        { id: 'good', addonId: 't', addonName: 'T', title: 'Movie 1080p Latino 👤 40', infoHash: 'e1' },
        { id: 'four', addonId: 't', addonName: 'T', title: 'Movie 1080p Latino 👤 4', infoHash: 'e2' },
        { id: 'fourEn', addonId: 't', addonName: 'T', title: 'Movie 1080p English 👤 4', infoHash: 'e6' },
        { id: 'zero', addonId: 't', addonName: 'T', title: 'Movie 2160p Latino 👤 0', infoHash: 'e3' },
        { id: 'five', addonId: 't', addonName: 'T', title: 'Movie 720p Latino 👤 5', infoHash: 'e4' },
        { id: 'unknown', addonId: 'x', addonName: 'X', title: 'Movie 1080p Latino', infoHash: 'e5' },
        { id: 'direct', addonId: 'j', addonName: 'J', title: 'Latino', url: 'https://cdn.example/a.m3u8', isJsPlugin: true },
      ],
      DEFAULT_PREFS,
      false,
      FAST_PC,
    );
    const ids = ranked.map((s) => s.id);
    // Latino is scarce: a Latino torrent with a few seeders stays; zero never does.
    expect(ids).toEqual(expect.arrayContaining(['good', 'four', 'five', 'unknown', 'direct']));
    expect(ids).not.toContain('fourEn');
    expect(ids).not.toContain('zero');
  });

  it('detects CAM / TS / TC / screener releases as whole tokens only', () => {
    const bad = ['Movie.2025.HDCAM.x264', 'Movie 2025 TS Latino', 'Movie.2025.TC.XviD', 'Movie 2025 TeleSync', 'Movie.2025.DVDSCR', 'Movie [HD-TS]', 'Movie 2025 CAM', 'Movie.2025.SCREENER', 'Movie 2025 hdts'];
    for (const title of bad) expect(isBadRelease({ name: '', title, filename: '' }), title).toBe(true);
    const good = ['Cam (2018) 1080p WEB-DL', 'Kids.2025.1080p', 'Movie 2025 YTS 1080p', 'Avatar 2160p UHD', 'Lights Out 720p', 'Scream 1996 BluRay'];
    for (const title of good) expect(isBadRelease({ name: '', title, filename: '' }), title).toBe(false);
    // A ".ts" file extension is not a release tag.
    expect(isBadRelease({ name: '', title: 'Movie 1080p', filename: 'Movie.2025.1080p.ts' })).toBe(false);
  });

  it('never drops direct sources even if they look like CAM or .ts streams', () => {
    const ranked = rankSources(
      [
        { id: 'hls', addonId: 'j', addonName: 'J', title: 'Latino TS', url: 'https://cdn.example/seg.ts', isJsPlugin: true },
        { id: 'tor', addonId: 't', addonName: 'T', title: 'Movie 1080p Latino 👤 30', infoHash: 'f1' },
      ],
      DEFAULT_PREFS,
      false,
      FAST_PC,
    );
    expect(ranked.map((s) => s.id)).toContain('hls');
  });

  it('lists the same infoHash once, keeping the best seeded copy', () => {
    const enriched = [
      enrichSource({ id: 'a', addonId: 't', addonName: 'T', title: '1080p Latino 👤 20', infoHash: 'ABC' }),
      enrichSource({ id: 'b', addonId: 'u', addonName: 'U', title: '1080p Latino 👤 90', infoHash: 'abc' }),
    ];
    const { kept, dropped } = splitTorrentQuality(enriched);
    expect(kept.map((s) => s.id)).toEqual(['b']);
    expect(dropped).toHaveLength(0);
  });

  it('falls back to the best dropped torrents instead of an empty list', () => {
    const ranked = rankSources(
      [
        { id: 'cam', addonId: 't', addonName: 'T', title: 'Movie HDCAM Latino 👤 300', infoHash: 'g1' },
        { id: 'dead', addonId: 't', addonName: 'T', title: 'Movie 1080p Latino 👤 1', infoHash: 'g2' },
      ],
      DEFAULT_PREFS,
      false,
      FAST_PC,
    );
    expect(ranked.length).toBeGreaterThan(0);
    expect(ranked.length).toBeLessThanOrEqual(5);
  });

  it('describes sources in plain Spanish for the picker', () => {
    const lat = enrichSource({ id: '1', addonId: 't', addonName: 'T', title: 'Movie 1080p Dual Latino English 👤 40', infoHash: 'h' });
    const subs = enrichSource({ id: '2', addonId: 't', addonName: 'T', title: 'Movie 720p English VOSE', infoHash: 'i' });
    const orig = enrichSource({ id: '3', addonId: 'j', addonName: 'J', title: 'Server 1', url: 'https://x.example/a.m3u8' });
    expect(plainLanguageLabel(lat)).toBe('Latino + Inglés');
    // Audio stays visible; the Spanish subtitles show in the row's subtitle chip.
    expect(plainLanguageLabel(subs)).toBe('Inglés');
    expect(subtitleLangsLabel(subs)).toBe('Español');
    expect(plainLanguageLabel(orig)).toBe('Idioma original');
    expect(qualityLabel(orig)).toBe('Auto');
    const opts = pickerFilterOptions([lat, subs, orig]);
    expect(opts.quality.map((o) => o.label)).toEqual(['Todas', '1080p', '720p', 'Auto']);
    expect(opts.lang.map((o) => o.label)).toEqual(['Todos', 'Latino', 'Inglés', 'Subtitulado']);
    expect(opts.type.map((o) => o.label)).toEqual(['Todas', 'Directas', 'Torrents']);
  });

  describe('bitrate vs connection', () => {
    const SLOW_PC: PlaybackEnv = { memoryGb: 8, cores: 8, measuredMbps: 15, apiMbps: 0, constrained: false };
    const PREFS_1080: SourcePrefs = { ...DEFAULT_PREFS, quality: '1080p' };
    const remux = {
      id: 'remux', addonId: 't', addonName: 'Torrentio', name: '1080p',
      title: 'Movie 2025 1080p BluRay Latino 👤 300 💾 30 GB', infoHash: 'r1',
    };
    const webdl = {
      id: 'web', addonId: 't', addonName: 'Torrentio', name: '1080p',
      title: 'Movie 2025 1080p WEB-DL Latino 👤 60 💾 2.4 GB', infoHash: 'w1',
    };

    it('parses runtime labels', () => {
      expect(parseRuntimeMinutes('129 min')).toBe(129);
      expect(parseRuntimeMinutes('2h 9min')).toBe(129);
      expect(parseRuntimeMinutes('45')).toBe(45);
      expect(parseRuntimeMinutes('')).toBe(0);
    });

    it('prefers a file the connection can stream over a heavier one with more seeders', () => {
      const ranked = rankSources([remux, webdl], PREFS_1080, false, SLOW_PC, 120);
      expect(ranked.map((s) => s.id)).toEqual(['web', 'remux']);
    });

    it('keeps the heavy file first when the connection is fast enough', () => {
      const ranked = rankSources([remux, webdl], PREFS_1080, false, { ...FAST_PC, measuredMbps: 100 }, 120);
      expect(ranked[0].id).toBe('remux');
    });

    it('never lets the bitrate penalty beat the viewer language', () => {
      const castellano = { ...webdl, id: 'cast', infoHash: 'c1', title: 'Movie 2025 1080p WEB-DL Castellano 👤 60 💾 2.4 GB' };
      const ranked = rankSources([castellano, remux], PREFS_1080, false, SLOW_PC, 120);
      expect(ranked[0].id).toBe('remux');
    });
  });

  describe('playback history', () => {
    it('sinks the failed torrent but barely moves the rest of its plugin', () => {
      resetSourceHealth();
      const a = { id: 'a', addonId: 'tio', addonName: 'Torrentio', name: '1080p', title: 'Movie 1080p Latino 👤 200 💾 2 GB', infoHash: 'aa' };
      const b = { id: 'b', addonId: 'tio', addonName: 'Torrentio', name: '1080p', title: 'Movie 1080p Latino 👤 120 💾 2 GB', infoHash: 'bb' };
      const c = { id: 'c', addonId: 'other', addonName: 'Otro', name: '720p', title: 'Movie 720p Latino 👤 120 💾 1 GB', infoHash: 'cc' };
      const prefs: SourcePrefs = { ...DEFAULT_PREFS, quality: '1080p' };
      expect(rankSources([a, b, c], prefs, false, FAST_PC).map((s) => s.id)).toEqual(['a', 'b', 'c']);
      recordSourceHealth(enrichSource(a), false);
      // `a` drops to the bottom; `b` (same plugin) still beats the 720p one from another plugin.
      expect(rankSources([a, b, c], prefs, false, FAST_PC).map((s) => s.id)).toEqual(['b', 'c', 'a']);
      resetSourceHealth();
    });
  });
});

describe('rowSubtitleLangs', () => {
  it('joins the release-name languages with the external ones, best first', () => {
    expect(rowSubtitleLangs(['en'], ['latino'])).toEqual(['latino', 'en']);
    expect(rowSubtitleLangs(['multi'], ['es', 'en'])).toEqual(['es', 'en', 'multi']);
    expect(rowSubtitleLangs(undefined, null)).toEqual([]);
    expect(rowSubtitleLangs([], [])).toEqual([]);
  });
});

describe('flag languages by role (real Fool Night releases)', () => {
  it('Torrentio: a long flag list next to "Multi Subs" is subtitles, not Latino audio', () => {
    const s = enrichSource({
      id: 'e', addonId: 't', addonName: 'Torrentio', name: 'Torrentio\n1080p', infoHash: 'h',
      title: '[Erai-raws] Fool Night - 01 ~ 12 [1080p NF WEB-DL HEVC EAC3][MultiSub] [BATCH]\n👤 455 💾 401.44 MB ⚙️ EXT\nMulti Subs / 🇬🇧 / 🇷🇺 / 🇲🇽 / 🇪🇸 / 🇧🇷',
    });
    expect(s.langs).toEqual([]);
    expect(plainLanguageLabel(s)).toBe('Idioma original');
    expect(subtitleLangsLabel(s)).toBe('Latino · Español · Inglés');
  });

  it('TorrentClaw: 🔊 flags are audio, 💬 flags are subtitles, 🌐 is not a language', () => {
    const s = enrichSource({
      id: 'c', addonId: 'c', addonName: 'TorrentClaw', name: '🌐 1080p', infoHash: 'i',
      title: '🔵 60/100 · 👤 94\n🔊 eac3 · 5.1 · 🇺🇸🇯🇵\n💬 🇸🇦🇨🇿🇩🇰🇩🇪 +26\n💾 1.1 GB',
    });
    expect(s.langs).toEqual(['en', 'ja']);
    expect(s.isMulti).toBe(false);
    expect(subtitleLangsLabel(s)).toBe('Varios idiomas');
  });

  it('a short bare flag list is still the audio (Spanish dub release)', () => {
    const s = enrichSource({
      id: 'p', addonId: 'p', addonName: 'Peerflix', name: 'Peerflix 1080p', infoHash: 'j',
      title: 'Fool Night [HDTV 1080p][Cap.101]\n🇪🇸 🇯🇵\n👤 17 💾 501.38 MB',
    });
    expect(plainLanguageLabel(s)).toBe('Castellano + Japonés');
    expect(s.subLangs).toEqual([]);
  });
});

describe('torrent race keeps the promised language and subtitles', () => {
  const t = (id: string, title: string) =>
    enrichSource({ id, addonId: 't', addonName: 'T', infoHash: `${id}${'0'.repeat(39)}`, title: `${title}\n👤 50` });

  it('never races a subtitled release against one without those subtitles', () => {
    const chosen = t('a', 'Fool Night S01E01 1080p NF WEB-DL\nMulti Subs / 🇬🇧 / 🇲🇽 / 🇪🇸 / 🇷🇺');
    const noSubs = t('b', 'Fool Night S01E01 1080p HEVC x265-MeGusta');
    const withSubs = t('c', '[Erai-raws] Fool Night - 01 [1080p][MultiSub]\nMulti Subs / 🇬🇧 / 🇲🇽 / 🇪🇸 / 🇫🇷');
    expect(torrentRaceAlternatives(chosen, [chosen, noSubs, withSubs], 3).map((s) => s.id)).toEqual(['c']);
  });

  it('original audio never races a dubbed release', () => {
    const chosen = t('a', 'Fool Night S01E01 1080p WEB H264-SUGOI');
    const rus = t('b', 'Fool Night - 01 [1080p][Rus]');
    const orig = t('c', 'Fool Night S01E01 1080p HEVC x265-MeGusta');
    expect(torrentRaceAlternatives(chosen, [chosen, rus, orig], 3).map((s) => s.id)).toEqual(['c']);
  });
});

describe('anime ranking and source cap', () => {
  const prefs = { langs: ['latino', 'castellano', 'en'], quality: 'auto', exclude: [], minSeeds: 0, maxMovieGb: 0, maxEpisodeGb: 0, autoPlay: true, subsFrom: 'file' } as const;
  const origPrefs = { ...prefs, langs: ['original', 'latino', 'castellano', 'en'] } as const;
  const env = { measuredMbps: 50, apiMbps: 0 } as never;
  const t = (id: string, title: string) => ({ id, addonId: 't', addonName: 'T', infoHash: `${id}${'0'.repeat(39)}`, title: `${title}\n👤 200 💾 1.1 GB` });
  const sources = [
    t('lat', 'Frieren - 01 1080p WEB-DL Latino'),
    t('ensub', 'Frieren - 01 1080p WEB-DL [Eng Sub]'),
    t('essub', '[Erai-raws] Frieren - 01 [1080p][MultiSub]\nMulti Subs / 🇬🇧 / 🇲🇽 / 🇪🇸 / 🇷🇺'),
    t('raw', 'Frieren - 01 1080p WEB-DL'),
  ];

  it('prefers Latino first by default even for anime, falling back to original with Spanish subs', () => {
    const ranked = rankSources(sources, { ...prefs, anime: true } as never, true, env, 24);
    expect(ranked.map((s) => s.id)).toEqual(['lat', 'essub', 'ensub', 'raw']);
  });

  it('prefers original audio with Spanish subtitles when priority is set to Original', () => {
    const ranked = rankSources(sources, { ...origPrefs, anime: true } as never, true, env, 24);
    expect(ranked.map((s) => s.id)).toEqual(['essub', 'ensub', 'lat', 'raw']);
  });

  it('only anime titles use anime order', () => {
    expect(forTitle(prefs as never, { isAnime: true }).anime).toBe(true);
    expect(forTitle(prefs as never, { id: 'kitsu:123' }).anime).toBe(true);
    expect(forTitle(prefs as never, { type: 'series', id: 'tt1' }).anime).toBeUndefined();
    const ranked = rankSources(sources, prefs as never, true, env, 24);
    expect(ranked[0].id).toBe('lat');
  });

  it('caps large source lists to 40 while preserving Latino, Spanish and English diversity', () => {
    const many = [
      ...Array.from({ length: 60 }, (_, i) => t(`en${i}`, `Movie 1080p WEB-DL English ${i}`)),
      ...Array.from({ length: 5 }, (_, i) => t(`lat${i}`, `Movie 720p WEB-DL Latino ${i}`)),
      ...Array.from({ length: 5 }, (_, i) => t(`es${i}`, `Movie 1080p WEB-DL Castellano ${i}`)),
    ];
    const ranked = rankSources(many, prefs as never, false, env, 120);
    expect(ranked.length).toBe(40);
    expect(ranked.slice(0, 5).every((s) => s.langs.includes('latino'))).toBe(true);
    expect(ranked.some((s) => s.langs.includes('castellano'))).toBe(true);
    expect(ranked.some((s) => s.langs.includes('en'))).toBe(true);
  });
});

describe('rawSourceText', () => {
  it('shows the plugin text as sent, one line each, without repeats', () => {
    expect(
      rawSourceText({
        name: 'Torrentio\n1080p',
        title: 'Fool Night S01E01 1080p WEB H264-SUGOI\n👤 103 💾 1.1 GB ⚙️ EZTV',
        filename: 'Fool Night S01E01 1080p WEB H264-SUGOI',
      }),
    ).toBe('Torrentio\n1080p\nFool Night S01E01 1080p WEB H264-SUGOI\n👤 103 💾 1.1 GB ⚙️ EZTV');
  });
});

describe('sourceDisplayText', () => {
  it('puts the file name first and joins short labels', () => {
    const t = sourceDisplayText({
      name: 'Torrentio\n1080p',
      title: '[Erai-raws] Fool Night - 01 ~ 12 [1080p NF WEB-DL HEVC EAC3][MultiSub] [BATCH]\n👤 455 💾 401.44 MB ⚙️ EXT\nMulti Subs / 🇬🇧 / 🇲🇽',
      filename: '[Erai-raws] Fool Night - 01 [1080p NF WEB-DL HEVC EAC3][MultiSub][23DA25A3].mkv',
    });
    expect(t.main).toBe('[Erai-raws] Fool Night - 01 [1080p NF WEB-DL HEVC EAC3][MultiSub][23DA25A3].mkv');
    expect(t.details).toEqual([
      'Torrentio · 1080p',
      '[Erai-raws] Fool Night - 01 ~ 12 [1080p NF WEB-DL HEVC EAC3][MultiSub] [BATCH]',
      '👤 455 💾 401.44 MB ⚙️ EXT',
      'Multi Subs / 🇬🇧 / 🇲🇽',
    ]);
  });

  it('uses the first release line when there is no file name', () => {
    const t = sourceDisplayText({ name: '🌐 1080p', title: 'Fool Night S01E01 1080p WEB H264-SUGOI\n👤 103', filename: '' });
    expect(t.main).toBe('Fool Night S01E01 1080p WEB H264-SUGOI');
    expect(t.details).toEqual(['🌐 1080p · 👤 103']);
  });
});
