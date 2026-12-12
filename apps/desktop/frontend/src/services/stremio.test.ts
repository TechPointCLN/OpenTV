import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

const tmdbMock = vi.fn();
const serviceMock = vi.fn();
vi.mock('./tauri', () => ({
  desktopApi: {
    tmdb: (list: string) => tmdbMock(list),
    service: (method: string, params: Record<string, unknown>) => serviceMock(method, params),
  },
}));

import {
  classifyAddonInput,
  clearCatalogCache,
  fetchExternalSubtitles,
  inspectPlugin,
  loadCatalogSection,
  loadSeasonEpisodes,
  loadTitleDetail,
} from './stremio';
import { clearLocalizeCache } from './localize';
import { BUILTIN_PLUGINS } from './catalogs';
import type { MediaItem } from '../types/models';

const tmdbItem = (n: number, kind: 'movie' | 'tv' = 'movie') => ({
  tmdbId: n,
  kind,
  imdbId: `tt${String(1000000 + n)}`,
  title: `Título ${n}`,
  year: '2024',
  rating: 7.5,
  poster: `p${n}.jpg`,
  backdrop: `b${n}.jpg`,
  genres: ['Drama'],
});

const cinemetaMeta = (n: number, type = 'movie') => ({
  id: `tt${String(2000000 + n)}`,
  type,
  name: `Cinemeta ${n}`,
  poster: `c${n}.jpg`,
  genres: ['Family'],
});

const fetchMock = vi.fn();

function jsonResponse(body: unknown) {
  return { ok: true, json: async () => body } as unknown as Response;
}

beforeEach(() => {
  tmdbMock.mockReset();
  serviceMock.mockReset();
  fetchMock.mockReset();
  vi.stubGlobal('fetch', fetchMock);
  clearCatalogCache();
  clearLocalizeCache();
});

afterEach(() => {
  vi.unstubAllGlobals();
});

describe('loadCatalogSection: TMDB first, Cinemeta/Kitsu as hidden fallback', () => {
  it('fills every Películas row from the TMDB core lists without touching Cinemeta', async () => {
    tmdbMock.mockImplementation(async (list: string) => ({ items: [tmdbItem(1), tmdbItem(2)], list }));
    const rows = await loadCatalogSection('movies', BUILTIN_PLUGINS);
    expect(rows).toHaveLength(9);
    expect(rows.slice(0, 7).map((r) => r.title)).toEqual([
      'Tendencias de la semana',
      'Popular · Películas',
      'Acción',
      'Terror y suspenso',
      'Ciencia ficción',
      'Comedia',
      'Drama',
    ]);
    expect(tmdbMock.mock.calls.slice(0, 7).map((c) => c[0])).toEqual([
      'cat:movie:trending',
      'cat:movie:popular',
      'cat:movie:genre:28',
      'cat:movie:genre:27',
      'cat:movie:genre:878',
      'cat:movie:genre:35',
      'cat:movie:genre:18',
    ]);
    expect(rows[0].items[0]).toMatchObject({ id: 'stremio:tt1000001', type: 'movie', isAnime: false });
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it('falls back to the Cinemeta catalog per row when TMDB errors or is empty', async () => {
    tmdbMock.mockImplementation(async (list: string) =>
      list === 'cat:tv:trending' ? { items: [tmdbItem(5, 'tv')] } : list === 'cat:tv:popular' ? { error: 'HTTP 500' } : { items: [] },
    );
    fetchMock.mockImplementation(async () => jsonResponse({ metas: [cinemetaMeta(1, 'series')] }));
    const rows = await loadCatalogSection('series', []);
    expect(rows).toHaveLength(8);
    expect(rows[0].items[0]).toMatchObject({ id: 'stremio:tt1000005', type: 'series' });
    expect(rows[1].title).toBe('Popular · Series');
    expect(rows[1].items[0].id).toBe('stremio:tt2000001');
    const urls = fetchMock.mock.calls.map((c) => String(c[0]));
    expect(urls).toContain('https://v3-cinemeta.strem.io/catalog/series/imdbRating.json');
    expect(urls).not.toContain('https://v3-cinemeta.strem.io/catalog/series/top.json');
  });

  it('stops asking the core while TMDB is unavailable (no key)', async () => {
    tmdbMock.mockResolvedValue({ unavailable: true, items: [] });
    fetchMock.mockImplementation(async () => jsonResponse({ metas: [cinemetaMeta(1)] }));
    const rows = await loadCatalogSection('home', []);
    expect(rows).toHaveLength(9);
    tmdbMock.mockClear();
    const movies = await loadCatalogSection('movies', []);
    expect(movies).toHaveLength(9);
    expect(tmdbMock).not.toHaveBeenCalled();
  });

  it('Anime: 100 % TMDB anime lists with real IMDb ids and movie/anime types', async () => {
    tmdbMock.mockImplementation(async () => ({ items: [tmdbItem(7, 'tv'), tmdbItem(8, 'movie')] }));
    const rows = await loadCatalogSection('anime', []);
    expect(rows).toHaveLength(7);
    expect(rows.slice(0, 4).map((r) => r.title)).toEqual([
      'Tendencias de la temporada',
      'En emisión',
      'Más populares',
      'Mejor valorados',
    ]);
    expect(rows[6].title).toBe('Películas de anime');
    expect(rows[0].items).toHaveLength(2);
    expect(rows[0].items).toEqual(
      expect.arrayContaining([
        expect.objectContaining({ id: 'stremio:tt1000007', type: 'anime', isAnime: true }),
        expect.objectContaining({ id: 'stremio:tt1000008', type: 'movie', isAnime: true }),
      ]),
    );
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it('Kids keeps its fallback titles when TMDB is not available', async () => {
    tmdbMock.mockResolvedValue({ items: [] });
    fetchMock.mockImplementation(async () => jsonResponse({ metas: [cinemetaMeta(3)] }));
    const rows = await loadCatalogSection('kids', []);
    expect(rows[0].title).toBe('Películas familiares');
  });
});

const series: MediaItem = {
  id: 'stremio:tt0903747',
  type: 'series',
  title: 'Breaking Bad',
  year: '2008',
  score: '',
  duration: '',
  genres: [],
  synopsis: '',
  poster: '',
  backdrop: 'bb.jpg',
  isAnime: false,
};

describe('loadTitleDetail', () => {
  it('uses detail: + episodes: of the preferred season, then loads other seasons on demand', async () => {
    tmdbMock.mockImplementation(async (list: string) => {
      if (list === 'detail:tt0903747' || list === 'detail:tt0903747:tv') {
        return {
          tmdbId: 1396,
          item: { kind: 'tv', title: 'Breaking Bad', overview: 'Un profesor…', runtime: 47, genres: ['Drama'] },
          director: ['Vince Gilligan'],
          cast: ['Bryan Cranston'],
          seasons: [1, 2],
          related: [tmdbItem(9, 'tv')],
        };
      }
      const m = /^episodes:1396:(\d+)$/.exec(list);
      if (m) return { episodes: [{ season: Number(m[1]), number: 1, title: `Piloto T${m[1]}`, still: '' }] };
      return {};
    });
    const d = await loadTitleDetail(series, 2);
    expect(d.item).toMatchObject({ synopsis: 'Un profesor…', duration: '47 min', director: 'Vince Gilligan' });
    expect(d.seasons).toEqual([1, 2]);
    expect(d.tmdbTvId).toBe('1396');
    expect(d.episodes).toEqual([
      { id: 'tt0903747:2:1', season: 2, number: 1, title: 'Piloto T2', overview: '', thumbnail: 'bb.jpg', released: '' },
    ]);
    expect(d.related.map((r) => r.id)).toEqual(['stremio:tt1000009']);
    expect(fetchMock).not.toHaveBeenCalled();

    const s1 = await loadSeasonEpisodes(d, 1);
    expect(s1.map((e) => e.id)).toEqual(['tt0903747:1:1']);
    expect(await loadSeasonEpisodes(d, 7)).toEqual([]);
  });

  it('falls back to Cinemeta (+ Spanish text) when TMDB has no detail', async () => {
    tmdbMock.mockImplementation(async (list: string) => (list.startsWith('detail:') ? { error: 'not found' } : {}));
    fetchMock.mockImplementation(async () =>
      jsonResponse({
        meta: {
          name: 'Breaking Bad',
          description: 'A teacher…',
          videos: [{ id: 'tt0903747:1:1', season: 1, episode: 1, title: 'Pilot' }],
        },
      }),
    );
    const d = await loadTitleDetail(series);
    expect(d.tmdbTvId).toBeUndefined();
    expect(d.episodes.map((e) => e.id)).toEqual(['tt0903747:1:1']);
    expect(String(fetchMock.mock.calls[0][0])).toBe('https://v3-cinemeta.strem.io/meta/series/tt0903747.json');
  });

  it('keeps the Anime Kitsu path for kitsu: ids and still populates anime-only related', async () => {
    tmdbMock.mockImplementation(async (list: string) =>
      list === 'anime:popular'
        ? {
            items: [
              { imdbId: 'tt2222222', kind: 'tv', title: 'Frieren', poster: 'p.jpg' },
              { imdbId: 'tt3333333', kind: 'tv', title: 'Dungeon Meshi', poster: 'p2.jpg' },
            ],
          }
        : {},
    );
    fetchMock.mockImplementation(async () => jsonResponse({ meta: { name: 'Frieren', videos: [] } }));
    const d = await loadTitleDetail({ ...series, id: 'stremio:kitsu:46474', type: 'anime', isAnime: true });
    expect(tmdbMock.mock.calls.some((c) => String(c[0]).startsWith('detail:'))).toBe(false);
    expect(String(fetchMock.mock.calls[0][0])).toBe('https://anime-kitsu.strem.fun/meta/anime/kitsu%3A46474.json');
    expect(d.related.map((r) => r.title)).toEqual(['Dungeon Meshi']);
    expect(d.related.every((r) => r.isAnime)).toBe(true);
  });

  it('fills anime related from anime:popular when TMDB detail returns an empty related list', async () => {
    tmdbMock.mockImplementation(async (list: string) => {
      if (list === 'detail:tt9999999') {
        return {
          tmdbId: 999,
          item: { kind: 'tv', title: 'Solo Leveling', genres: ['Animación'] },
          seasons: [1],
          related: [],
        };
      }
      if (list === 'episodes:999:1') return { episodes: [{ season: 1, number: 1, title: 'Ep 1' }] };
      if (list === 'anime:popular') {
        return {
          items: [
            { imdbId: 'tt9999999', kind: 'tv', title: 'Solo Leveling', poster: 'p.jpg' },
            { imdbId: 'tt8888888', kind: 'tv', title: 'Jujutsu Kaisen', poster: 'p2.jpg' },
          ],
        };
      }
      return {};
    });
    const d = await loadTitleDetail({ ...series, id: 'stremio:tt9999999', type: 'anime', isAnime: true, genres: [] }, 1);
    expect(d.related.map((r) => r.id)).toEqual(['stremio:tt8888888']);
    expect(d.related[0].isAnime).toBe(true);
  });
});

describe('fetchExternalSubtitles', () => {
  const ep = { id: 'tt0903747:1:2', season: 1, number: 2, title: '', overview: '', thumbnail: '', released: '' };

  it('orders OpenSubtitles before The Subtitle Database, Latin-American Spanish first in each', async () => {
    fetchMock.mockImplementation(async () =>
      jsonResponse({
        subtitles: [
          { url: 'https://os/en.srt', lang: 'eng' },
          { url: 'https://os/es.srt', lang: 'spa' },
          { url: 'https://os/lat.srt', lang: 'spl' },
        ],
      }),
    );
    serviceMock.mockImplementation(async (method: string) =>
      method === 'tsdbSearch'
        ? {
            available: true,
            subtitles: [
              { id: 'a', lang: 'en', label: 'Inglés', url: 'https://tsdb/a.srt' },
              { id: 'b', lang: 'ea', label: 'Español latino', url: 'https://tsdb/b.srt' },
            ],
          }
        : {},
    );
    const partial = vi.fn();
    const subs = await fetchExternalSubtitles(series, ep, BUILTIN_PLUGINS, partial);
    expect(subs.map((s) => s.url)).toEqual([
      'https://os/lat.srt',
      'https://os/es.srt',
      'https://os/en.srt',
      'https://tsdb/b.srt',
      'https://tsdb/a.srt',
    ]);
    expect(subs[0]).toMatchObject({ source: 'OpenSubtitles', origin: 'opensubtitles', label: 'Español latino' });
    expect(subs[3]).toMatchObject({ source: 'The Subtitle DB', origin: 'tsdb' });
    expect(partial).toHaveBeenCalledTimes(1);
    expect(serviceMock).toHaveBeenCalledWith('tsdbSearch', {
      imdbId: 'tt0903747',
      kind: 'series',
      release: '',
      season: 1,
      episode: 2,
    });
  });

  it('skips The Subtitle Database silently when it is unavailable or fails', async () => {
    fetchMock.mockImplementation(async () => jsonResponse({ subtitles: [{ url: 'https://os/es.srt', lang: 'spa' }] }));
    serviceMock.mockResolvedValueOnce({ available: false, subtitles: [] });
    expect((await fetchExternalSubtitles(series, null, BUILTIN_PLUGINS)).map((s) => s.origin)).toEqual(['opensubtitles']);
    clearCatalogCache();
    serviceMock.mockRejectedValueOnce(new Error('boom'));
    expect(await fetchExternalSubtitles(series, null, BUILTIN_PLUGINS)).toHaveLength(1);
  });
});

describe('addon input classification: explicit contract wins over host heuristics', () => {
  it('treats a manifest.json on a kino-mapped host as Stremio, never as its kino repo', () => {
    const plan = classifyAddonInput('https://pigamer37.alwaysdata.net/manifest.json');
    expect(plan).toEqual({ kind: 'manifest', url: 'https://pigamer37.alwaysdata.net/manifest.json' });
  });

  it('keeps the kino host map for a bare mapped host', () => {
    const plan = classifyAddonInput('pigamer37.alwaysdata.net');
    expect(plan).toMatchObject({ kind: 'kino', source: 'host' });
    if (plan.kind === 'kino') {
      expect(plan.base).toContain('raw.githubusercontent.com/xuper-plugin/kino-plugin-animes-es/HEAD');
    }
  });

  it('does not apply the kino host map to a page path on a mapped domain', () => {
    const plan = classifyAddonInput('https://pigamer37.alwaysdata.net/watch/123');
    expect(plan).toEqual({ kind: 'site', url: 'https://pigamer37.alwaysdata.net/watch/123/manifest.json' });
  });

  it('recognizes an explicit kino-plugin.json and GitHub repo shorthand', () => {
    expect(classifyAddonInput('https://example.com/plugins/kino-plugin.json')).toMatchObject({
      kind: 'kino',
      base: 'https://example.com/plugins',
      source: 'manifest',
    });
    expect(classifyAddonInput('owner/repo')).toMatchObject({
      kind: 'kino',
      base: 'https://raw.githubusercontent.com/owner/repo/HEAD',
      source: 'repo',
    });
  });

  it('inspects pigamer as a Stremio addon from the URL the user installed', async () => {
    fetchMock.mockImplementation(async (url: string) => {
      expect(url).toBe('https://pigamer37.alwaysdata.net/manifest.json');
      return jsonResponse({
        id: 'com.animeflv.stremio.addon',
        name: 'AnimES',
        version: '1.5.5',
        resources: ['stream', 'meta', 'catalog'],
        types: ['movie', 'series', 'anime'],
        catalogs: [{ type: 'anime', id: 'AnimeAV1', name: 'AnimeAV1' }],
      });
    });
    serviceMock.mockResolvedValue({ ok: false, error: 'not a kino plugin' });

    const result = await inspectPlugin('https://pigamer37.alwaysdata.net/manifest.json');
    expect(serviceMock).not.toHaveBeenCalled();
    expect(result.kind).toBe('plugin');
    if (result.kind === 'plugin') {
      expect(result.plugin).toMatchObject({
        kind: 'stremio',
        id: 'com.animeflv.stremio.addon',
        name: 'AnimES',
        baseUrl: 'https://pigamer37.alwaysdata.net',
        hasStream: true,
        hasMeta: true,
      });
    }
  });

  it('inspects a bare mapped host through its kino repo', async () => {
    serviceMock.mockResolvedValue({ ok: true, text: JSON.stringify({ id: 'animes-es', name: 'Animes ES' }) });
    const result = await inspectPlugin('pigamer37.alwaysdata.net');
    expect(serviceMock).toHaveBeenCalledWith(
      'pluginFetch',
      expect.objectContaining({ url: 'https://raw.githubusercontent.com/xuper-plugin/kino-plugin-animes-es/HEAD/kino-plugin.json' }),
    );
    expect(result.kind).toBe('plugin');
    if (result.kind === 'plugin') expect(result.plugin.kind).toBe('kino-js');
  });
});
