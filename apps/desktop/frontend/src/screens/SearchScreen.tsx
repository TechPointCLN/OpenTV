import React, { useEffect, useMemo, useRef, useState } from 'react';
import { ChevronLeft, LayoutGrid, List, Search, X } from 'lucide-react';
import type { InstalledPlugin, MediaItem } from '../types/models';
import { loadCatalogSection, searchAllCatalogs } from '../services/stremio';
import { coreListItems } from '../services/sectionContent';
import { desktopApi, resizedImageUrl } from '../services/tauri';
import { PickerSelect, PosterCard } from '../components/CommonComponents';

interface BrowsePreset {
  id: string;
  label: string;
  group: 'time' | 'genre';
  lists: string[];
  matchGenres?: string[];
}

const TIME_PRESETS: BrowsePreset[] = [
  { id: 't_90', label: '≤ 90 min', group: 'time', lists: ['cat:movie:short:90'] },
  { id: 't_120', label: '≤ 2 h', group: 'time', lists: ['cat:movie:short:120'] },
  { id: 't_mini', label: 'Miniseries', group: 'time', lists: ['cat:tv:miniseries'] },
];

const GENRE_PRESETS: BrowsePreset[] = [
  { id: 'g_action', label: 'Acción', group: 'genre', lists: ['cat:movie:genre:28', 'cat:tv:genre:10759'], matchGenres: ['acción', 'action'] },
  { id: 'g_adventure', label: 'Aventura', group: 'genre', lists: ['cat:movie:genre:12', 'cat:tv:genre:10759'], matchGenres: ['aventura', 'adventure'] },
  { id: 'g_comedy', label: 'Comedia', group: 'genre', lists: ['cat:movie:genre:35', 'cat:tv:genre:35'], matchGenres: ['comedia', 'comedy'] },
  { id: 'g_drama', label: 'Drama', group: 'genre', lists: ['cat:movie:genre:18', 'cat:tv:genre:18'], matchGenres: ['drama'] },
  { id: 'g_romance', label: 'Romance', group: 'genre', lists: ['cat:movie:genre:10749'], matchGenres: ['romance'] },
  { id: 'g_horror', label: 'Terror', group: 'genre', lists: ['cat:movie:genre:27'], matchGenres: ['terror', 'horror'] },
  { id: 'g_thriller', label: 'Suspenso', group: 'genre', lists: ['cat:movie:genre:53'], matchGenres: ['suspenso', 'suspense', 'thriller'] },
  { id: 'g_crime', label: 'Crimen', group: 'genre', lists: ['cat:movie:genre:80', 'cat:tv:genre:80'], matchGenres: ['crimen', 'crime'] },
  { id: 'g_mystery', label: 'Misterio', group: 'genre', lists: ['cat:movie:genre:9648', 'cat:tv:genre:9648'], matchGenres: ['misterio', 'mystery'] },
  { id: 'g_scifi', label: 'Ciencia ficción', group: 'genre', lists: ['cat:movie:genre:878', 'cat:tv:genre:10765'], matchGenres: ['ciencia ficción', 'sci-fi', 'science fiction'] },
  { id: 'g_fantasy', label: 'Fantasía', group: 'genre', lists: ['cat:movie:genre:14', 'cat:tv:genre:10765'], matchGenres: ['fantasía', 'fantasy'] },
  { id: 'g_anim', label: 'Animación', group: 'genre', lists: ['cat:movie:genre:16'], matchGenres: ['animación', 'animation'] },
  { id: 'g_anime', label: 'Anime', group: 'genre', lists: ['anime:popular'], matchGenres: ['anime'] },
  { id: 'g_family', label: 'Familia', group: 'genre', lists: ['cat:movie:genre:10751'], matchGenres: ['familia', 'family'] },
  { id: 'g_doc', label: 'Documental', group: 'genre', lists: ['cat:movie:genre:99', 'cat:tv:genre:99'], matchGenres: ['documental', 'documentary'] },
  { id: 'g_war', label: 'Bélica', group: 'genre', lists: ['cat:movie:genre:10752', 'cat:tv:genre:10768'], matchGenres: ['bélica', 'guerra', 'war'] },
  { id: 'g_western', label: 'Western', group: 'genre', lists: ['cat:movie:genre:37', 'cat:tv:genre:37'], matchGenres: ['western', 'vaqueros'] },
  { id: 'g_music', label: 'Música', group: 'genre', lists: ['cat:movie:genre:10402'], matchGenres: ['música', 'music'] },
  { id: 'g_history', label: 'Historia', group: 'genre', lists: ['cat:movie:genre:36'], matchGenres: ['historia', 'history'] },
];

interface SearchScreenProps {
  kidsOnly: boolean;
  plugins: InstalledPlugin[];
  recentSearches: string[];
  onAddRecent: (q: string) => void;
  onRemoveRecent: (q: string) => void;
  onClearRecents: () => void;
  onOpenTitle: (item: MediaItem) => void;
  onBack: () => void;
}

/**
 * Exact 1:1 replica of OpenTV v1 Search screen (`docs/screenshots/buscador.jpg`
 * + `02-busqueda-menu-componentes.css` + `05-filas-busqueda-guia.css`):
 * - Floating top-left round `( < )` button
 * - Centered rounded search bar + solid white `🔍 Buscar` button separated by hairline divider
 * - When empty: Búsquedas recientes (removable chips) + Búsqueda popular (6-col grid)
 * - Results header: `N resultados` on left + `[⊞ Cuadrícula | ☰ Lista]` white-pill toggle on right
 * - Clean 6-column poster grid with authentic generic TV-logo cover fallback & `Year · Type` captions.
 */
export const SearchScreen: React.FC<SearchScreenProps> = ({
  kidsOnly,
  plugins,
  onAddRecent,
  onOpenTitle,
  onBack,
}) => {
  const inputRef = useRef<HTMLInputElement>(null);
  const [query, setQuery] = useState('');
  const [results, setResults] = useState<MediaItem[]>([]);
  const [popular, setPopular] = useState<MediaItem[]>([]);
  const [searching, setSearching] = useState(false);
  const [hasSearched, setHasSearched] = useState(false);
  const [viewMode, setViewMode] = useState<'grid' | 'list'>('grid');
  const [typeFilter, setTypeFilter] = useState<'all' | 'movie' | 'series' | 'anime'>('all');
  const [genreFilter, setGenreFilter] = useState<string>('all');
  const [timeFilter, setTimeFilter] = useState<string>('all');
  const [presetResults, setPresetResults] = useState<MediaItem[]>([]);
  const [loadingPreset, setLoadingPreset] = useState(false);

  const typeOptions = useMemo(
    () =>
      kidsOnly
        ? [
            { value: 'all', label: 'Todo' },
            { value: 'movie', label: 'Películas' },
            { value: 'series', label: 'Series' },
          ]
        : [
            { value: 'all', label: 'Todo' },
            { value: 'movie', label: 'Películas' },
            { value: 'series', label: 'Series' },
            { value: 'anime', label: 'Anime' },
          ],
    [kidsOnly],
  );
  const genreOptions = useMemo(
    () => [{ value: 'all', label: 'Todos' }, ...GENRE_PRESETS.map((p) => ({ value: p.id, label: p.label }))],
    [],
  );
  const timeOptions = useMemo(
    () => [{ value: 'all', label: 'Todas' }, ...TIME_PRESETS.map((p) => ({ value: p.id, label: p.label }))],
    [],
  );
  const activeGenre = useMemo(() => GENRE_PRESETS.find((p) => p.id === genreFilter) ?? null, [genreFilter]);
  const activeTime = useMemo(() => TIME_PRESETS.find((p) => p.id === timeFilter) ?? null, [timeFilter]);
  const selectedGenre = genreFilter;
  const selectedTime = timeFilter;

  const anyFilter = typeFilter !== 'all' || genreFilter !== 'all' || timeFilter !== 'all';

  // Fetch combined TMDB browse lists whenever filters change without an active text query.
  useEffect(() => {
    if (hasSearched) {
      setLoadingPreset(false);
      return;
    }
    if (!anyFilter) {
      setPresetResults([]);
      setLoadingPreset(false);
      return;
    }

    const lists: string[] = [];
    if (kidsOnly) {
      if (typeFilter === 'movie') lists.push('kids-movies');
      else if (typeFilter === 'series') lists.push('kids-series');
    } else if (activeGenre && activeTime) {
      const movieId = activeGenre.lists.find((l) => l.startsWith('cat:movie:genre:'))?.split(':')[3];
      const tvId = activeGenre.lists.find((l) => l.startsWith('cat:tv:genre:'))?.split(':')[3];
      if (activeTime.id === 't_90' && movieId && typeFilter !== 'series' && typeFilter !== 'anime') {
        lists.push(`cat:movie:genre:${movieId}:short:90`);
      } else if (activeTime.id === 't_120' && movieId && typeFilter !== 'series' && typeFilter !== 'anime') {
        lists.push(`cat:movie:genre:${movieId}:short:120`);
      } else if (activeTime.id === 't_mini' && tvId && typeFilter !== 'movie' && typeFilter !== 'anime') {
        lists.push(`cat:tv:genre:${tvId}:miniseries`);
      }
    } else if (activeGenre) {
      for (const l of activeGenre.lists) {
        if (typeFilter === 'movie' && l.startsWith('cat:tv:')) continue;
        if (typeFilter === 'series' && l.startsWith('cat:movie:')) continue;
        lists.push(l);
      }
    } else if (activeTime) {
      for (const l of activeTime.lists) {
        if (typeFilter === 'movie' && l.startsWith('cat:tv:')) continue;
        if (typeFilter === 'series' && l.startsWith('cat:movie:')) continue;
        lists.push(l);
      }
    } else {
      if (typeFilter === 'movie') lists.push('cat:movie:popular');
      else if (typeFilter === 'series') lists.push('cat:tv:popular');
      else if (typeFilter === 'anime') lists.push('anime:popular');
    }

    if (lists.length === 0) {
      setPresetResults([]);
      setLoadingPreset(false);
      return;
    }

    let alive = true;
    setLoadingPreset(true);
    setPresetResults([]);
    void (async () => {
      try {
        const batches = await Promise.all(
          lists.map(async (list) => {
            const res = await desktopApi.tmdb<{ items?: Array<Record<string, unknown>> }>(list);
            return coreListItems(list, Array.isArray(res?.items) ? res.items : []);
          }),
        );
        if (!alive) return;
        const seen = new Set<string>();
        const merged: MediaItem[] = [];
        for (const batch of batches) {
          for (const it of batch) {
            if (!seen.has(it.id)) {
              seen.add(it.id);
              merged.push(it);
            }
          }
        }
        setPresetResults(merged);
      } finally {
        if (alive) setLoadingPreset(false);
      }
    })();
    return () => {
      alive = false;
    };
  }, [activeGenre, activeTime, anyFilter, hasSearched, kidsOnly, typeFilter]);

  const handleTypeChange = (next: string) => {
    setTypeFilter(next as 'all' | 'movie' | 'series' | 'anime');
  };

  const handleGenreChange = (id: string) => {
    setGenreFilter(id);
  };

  const handleTimeChange = (id: string) => {
    setTimeFilter(id);
  };

  const displayedResults = useMemo(() => {
    let base = hasSearched ? results : presetResults;
    if (hasSearched && activeGenre?.matchGenres) {
      if (activeGenre.id === 'g_anime') {
        base = base.filter((r) => r.isAnime || r.type === 'anime');
      } else {
        const needles = activeGenre.matchGenres;
        base = base.filter((r) => r.genres.some((g) => needles.some((n) => g.toLowerCase().includes(n))));
      }
    }
    if (hasSearched && activeTime) {
      if (activeTime.id === 't_mini') {
        base = base.filter((r) => r.type === 'series');
      } else {
        const maxMin = activeTime.id === 't_90' ? 90 : 120;
        base = base.filter((r) => {
          if (r.type !== 'movie') return false;
          const m = /(\d+)\s*min/i.exec(r.duration || '');
          return !m || Number(m[1]) <= maxMin;
        });
      }
    }
    if (typeFilter === 'movie') return base.filter((r) => r.type === 'movie');
    if (typeFilter === 'series') return base.filter((r) => r.type === 'series' && !r.isAnime);
    if (typeFilter === 'anime') return base.filter((r) => r.isAnime || r.type === 'anime');
    return base;
  }, [activeGenre, activeTime, hasSearched, presetResults, results, typeFilter]);

  const showingResults = hasSearched || anyFilter;
  const isBusy = hasSearched ? searching : loadingPreset;

  useEffect(() => {
    inputRef.current?.focus();
  }, []);

  // Load "Búsqueda popular" items for empty state
  useEffect(() => {
    let alive = true;
    loadCatalogSection(kidsOnly ? 'kids' : 'home', plugins).then((rows) => {
      if (!alive) return;
      const seen = new Set<string>();
      const out: MediaItem[] = [];
      for (const r of rows.slice(0, 2)) {
        for (const it of r.items) {
          if (!seen.has(it.id)) {
            seen.add(it.id);
            out.push(it);
            if (out.length >= 12) break;
          }
        }
        if (out.length >= 12) break;
      }
      setPopular(out);
    });
    return () => {
      alive = false;
    };
  }, [kidsOnly, plugins]);

  const searchSeq = useRef(0);
  const executeSearch = async (text: string, addRecent = true) => {
    const clean = text.trim();
    if (clean.length < 2) return;
    const seq = ++searchSeq.current;
    setSearching(true);
    setHasSearched(true);
    if (addRecent) onAddRecent(clean);
    // Direct hits show at once; the TMDB original-title query merges in when it lands.
    const hits = await searchAllCatalogs(clean, kidsOnly, (partial) => {
      if (seq !== searchSeq.current || partial.length === 0) return;
      setResults(partial);
      setSearching(false);
    });
    // Ignore stale responses from earlier keystrokes.
    if (seq !== searchSeq.current) return;
    setResults(hits);
    setSearching(false);
  };

  // Search as you type (debounced); Enter still searches immediately and saves it as recent.
  useEffect(() => {
    const clean = query.trim();
    if (clean.length < 2) return;
    const t = setTimeout(() => void executeSearch(clean, false), 450);
    return () => clearTimeout(t);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [query, kidsOnly]);

  return (
    <div className="relative flex h-full w-full flex-col overflow-hidden bg-page">
      {/* Floating top-left round Back button (`buscador.jpg`) */}
      <button
        type="button"
        onClick={onBack}
        aria-label="Volver"
        className="fixed top-[50px] left-4 z-40 flex h-11 w-11 items-center justify-center rounded-full border border-fg/20 bg-surface/[0.93] text-fg transition hover:border-fg/40 hover:bg-[color-mix(in_srgb,var(--ot-text)_15%,var(--ot-surface))] cursor-pointer"
      >
        <ChevronLeft className="h-5 w-5" />
      </button>

      {/* Top Search Bar separated by hairline (`02-busqueda-menu-componentes.css:10`) */}
      <div className="flex shrink-0 items-center justify-center border-b border-fg/[0.07] px-16 py-5 sm:px-20 lg:py-7">
        <form
          onSubmit={(e) => {
            e.preventDefault();
            void executeSearch(query);
          }}
          className="flex w-full max-w-[820px] items-center gap-2.5 sm:gap-3"
        >
          <div className="relative flex-1">
            <Search className="pointer-events-none absolute top-1/2 left-5 h-5 w-5 -translate-y-1/2 text-fg/45 light:text-muted" />
            <input
              ref={inputRef}
              type="text"
              value={query}
              onChange={(e) => {
                const v = e.target.value;
                setQuery(v);
                if (!v.trim()) {
                  setResults([]);
                  setHasSearched(false);
                }
              }}
              placeholder="Buscar películas, series o anime"
              className="h-[56px] w-full rounded-[16px] border border-fg/[0.12] bg-fg/[0.06] pr-11 pl-14 text-[18px] text-fg placeholder-fg/40 light:placeholder-faint shadow-[inset_0_1px_0_rgba(255,255,255,0.06),0_10px_30px_rgba(0,0,0,0.35)] outline-none transition hover:border-fg/25 focus:border-fg focus:bg-fg/[0.09]"
            />
            {query && (
              <button
                type="button"
                onClick={() => {
                  setQuery('');
                  setResults([]);
                  setHasSearched(false);
                  inputRef.current?.focus();
                }}
                className="absolute top-1/2 right-3.5 flex h-8 w-8 -translate-y-1/2 items-center justify-center rounded-full text-fg/55 light:text-muted hover:bg-fg/10 hover:text-fg cursor-pointer"
              >
                <X className="h-4 w-4" />
              </button>
            )}
          </div>

          <button
            type="submit"
            className="flex h-[56px] shrink-0 items-center gap-2.5 rounded-[16px] bg-white px-7 text-[17px] font-semibold text-[#0e0e11] shadow-[0_10px_30px_rgba(255,255,255,0.12)] transition hover:brightness-90 active:scale-[0.98] cursor-pointer"
          >
            <Search className="h-5 w-5" />
            <span>Buscar</span>
          </button>
        </form>
      </div>

      {/* Minimal left-aligned dropdown filters (Tipo / Género / Duración) */}
      <div
        style={{ paddingLeft: 'var(--ot-gutter)', paddingRight: 'var(--ot-gutter)' }}
        className="relative z-20 flex shrink-0 flex-wrap items-center justify-start gap-2 pt-4 pb-1"
      >
        <PickerSelect label="Tipo" value={typeFilter} options={typeOptions} onChange={handleTypeChange} />
        {!kidsOnly && (
          <>
            <PickerSelect label="Género" value={selectedGenre} options={genreOptions} onChange={handleGenreChange} />
            <PickerSelect label="Duración" value={selectedTime} options={timeOptions} onChange={handleTimeChange} />
          </>
        )}
        {anyFilter && (
          <button
            type="button"
            onClick={() => {
              setTypeFilter('all');
              setGenreFilter('all');
              setTimeFilter('all');
            }}
            className="h-9 rounded-full px-3 text-[12.5px] font-semibold text-fg/55 transition hover:bg-fg/[0.06] hover:text-fg cursor-pointer"
          >
            Quitar filtros
          </button>
        )}
      </div>

      {/* Scrollable Results / Popular Body */}
      <div
        style={{ paddingLeft: 'var(--ot-gutter)', paddingRight: 'var(--ot-gutter)' }}
        className="ot-scroll flex-1 overflow-y-auto pt-5 pb-16"
      >
        {!showingResults ? (
          <div className="space-y-9">
            {/* Búsqueda popular (`02-busqueda-menu-componentes.css:60-81`) */}
            {popular.length > 0 && (
              <section className="space-y-4">
                <div className="flex items-baseline justify-between">
                  <h2 className="font-display text-[22px] font-bold tracking-[-0.02em] text-fg">
                    Búsqueda popular
                  </h2>
                  <span className="text-[14px] text-fg/45 light:text-muted">Total: {popular.length}</span>
                </div>
                <div className="grid grid-cols-2 gap-x-4 gap-y-6 sm:grid-cols-3 md:grid-cols-4 lg:grid-cols-5 xl:grid-cols-6 2xl:grid-cols-7 lg:gap-x-5 lg:gap-y-7">
                  {popular.map((item) => (
                    <PosterCard
                      key={item.id}
                      item={item}
                      fluid
                      captionMode="title"
                      onSelect={onOpenTitle}
                    />
                  ))}
                </div>
              </section>
            )}
          </div>
        ) : (
          <div className="space-y-6">
            {/* Exact `buscador.jpg` results bar: count on left, Cuadrícula | Lista capsule on right */}
            <div className="flex items-center justify-between">
              <span className="text-[16px] font-semibold text-fg/85">
                {isBusy
                  ? 'Buscando…'
                  : `${displayedResults.length} ${displayedResults.length === 1 ? 'resultado' : 'resultados'}${
                      [
                        typeFilter !== 'all' ? typeOptions.find((o) => o.value === typeFilter)?.label : null,
                        activeGenre?.label,
                        activeTime?.label,
                      ]
                        .filter(Boolean)
                        .join(' · ')
                        ? ` · ${[
                            typeFilter !== 'all' ? typeOptions.find((o) => o.value === typeFilter)?.label : null,
                            activeGenre?.label,
                            activeTime?.label,
                          ]
                            .filter(Boolean)
                            .join(' · ')}`
                        : ''
                    }`}
              </span>

              <div className="inline-flex rounded-full border border-fg/10 bg-fg/[0.06] p-1">
                <button
                  type="button"
                  onClick={() => setViewMode('grid')}
                  style={
                    viewMode === 'grid' ? { backgroundColor: 'var(--ot-accent)', color: 'var(--ot-accent-ink)' } : undefined
                  }
                  className={`flex items-center gap-1.5 rounded-full px-3.5 py-1.5 text-[13px] font-semibold transition cursor-pointer ${
                    viewMode === 'grid' ? '' : 'text-fg/65 hover:text-fg'
                  }`}
                >
                  <LayoutGrid className="h-3.5 w-3.5" />
                  <span>Cuadrícula</span>
                </button>
                <button
                  type="button"
                  onClick={() => setViewMode('list')}
                  style={
                    viewMode === 'list' ? { backgroundColor: 'var(--ot-accent)', color: 'var(--ot-accent-ink)' } : undefined
                  }
                  className={`flex items-center gap-1.5 rounded-full px-3.5 py-1.5 text-[13px] font-semibold transition cursor-pointer ${
                    viewMode === 'list' ? '' : 'text-fg/65 hover:text-fg'
                  }`}
                >
                  <List className="h-3.5 w-3.5" />
                  <span>Lista</span>
                </button>
              </div>
            </div>

            {isBusy ? (
              <div className="flex justify-center py-24">
                <div
                  style={{ borderTopColor: 'var(--ot-accent)' }}
                  className="h-9 w-9 animate-spin rounded-full border-2 border-fg/15"
                />
              </div>
            ) : displayedResults.length === 0 ? (
              <div className="space-y-2 py-24 text-center">
                <div className="font-display text-[22px] font-bold text-fg">No hay resultados</div>
                <p className="text-[14.5px] text-fg/55 light:text-muted">
                  Prueba con otro nombre de película, serie, director o actor, o revisa cómo está escrito.
                </p>
                <p className="text-[13.5px] text-fg/40 light:text-muted">
                  Para buscar un canal, abre TV en vivo y usa la Guía.
                </p>
              </div>
            ) : viewMode === 'grid' ? (
              <div className="grid grid-cols-4 gap-x-5 gap-y-7 md:grid-cols-6">
                {displayedResults.map((item) => (
                  <PosterCard
                    key={item.id}
                    item={item}
                    fluid
                    captionMode="full"
                    onSelect={onOpenTitle}
                  />
                ))}
              </div>
            ) : (
              <div className="space-y-2.5">
                {displayedResults.map((item) => {
                  const img = resizedImageUrl(item.poster, 180);
                  const kind = item.type === 'movie' ? 'Película' : 'Serie';
                  return (
                    <button
                      key={item.id}
                      type="button"
                      onClick={() => onOpenTitle(item)}
                      className="flex w-full items-center gap-4 rounded-[16px] border border-fg/[0.07] bg-fg/[0.04] p-3 text-left transition hover:border-fg/20 hover:bg-fg/[0.08] cursor-pointer"
                    >
                      <div className="aspect-[2/3] w-14 shrink-0 overflow-hidden rounded-lg bg-elev">
                        {img && <img src={img} alt={item.title} loading="lazy" className="h-full w-full object-cover" />}
                      </div>
                      <div className="min-w-0 flex-1">
                        <div className="flex items-center gap-2">
                          <span className="truncate text-[16px] font-bold text-fg">{item.title}</span>
                          {item.score && (
                            <span className="rounded bg-fg/10 px-1.5 py-0.5 text-[11.5px] font-bold text-fg/90">
                              ★ {item.score}
                            </span>
                          )}
                        </div>
                        <div className="mt-0.5 text-[13px] text-fg/55 light:text-muted">
                          {[item.year || null, kind].filter(Boolean).join(' · ')}
                        </div>
                        {item.synopsis && (
                          <p className="mt-1 line-clamp-1 text-[13px] text-fg/45 light:text-muted">{item.synopsis}</p>
                        )}
                      </div>
                    </button>
                  );
                })}
              </div>
            )}
          </div>
        )}
      </div>
    </div>
  );
};
