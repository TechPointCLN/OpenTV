import React, { useEffect, useRef, useState } from 'react';
import {
  ArrowLeftRight,
  AudioLines,
  Captions,
  Check,
  ChevronLeft,
  ChevronRight,
  Clock,
  FileUp,
  Film,
  Gauge,
  Languages,
  ListVideo,
  Maximize2,
  Moon,
  PlayCircle,
  Repeat,
  Settings2,
  SlidersHorizontal,
  Volume2,
  Wrench,
  X,
} from 'lucide-react';
import type { SubtitleStylePrefs } from '../types/models';
import { SUBTITLE_PRESETS, SUBTITLE_SIZES, subtitlePresetOf, subtitleSizeIndex } from '../services/subtitleStyle';

export type PlayerVideoFilter = 'normal' | 'cine' | 'noche' | 'claro';

export const PLAYER_VIDEO_FILTERS: Record<PlayerVideoFilter, string> = {
  normal: 'none',
  cine: 'contrast(1.08) saturate(1.08)',
  noche: 'brightness(0.78) contrast(1.1)',
  claro: 'brightness(1.12) contrast(1.02)',
};

export interface PlayerAudioOption {
  id: number;
  label: string;
  detail?: string;
}

export interface PlayerSubtitleOption {
  id: string;
  label: string;
  detail?: string;
}

interface PlayerSettingsPanelProps {
  open: boolean;
  initialPage?: Page;
  onClose: () => void;
  speed: number;
  onSpeedChange: (value: number) => void;
  loop: boolean;
  onLoopChange: (value: boolean) => void;
  sleepMinutes: number;
  sleepRemainingSec: number;
  onSleepChange: (minutes: number) => void;
  aPoint: number | null;
  bPoint: number | null;
  onSetA: () => void;
  onSetB: () => void;
  onClearAB: () => void;
  screenFit: 'contain' | 'cover' | 'stretch';
  onScreenFitChange: (value: 'contain' | 'cover' | 'stretch') => void;
  videoFilter: PlayerVideoFilter;
  onVideoFilterChange: (value: PlayerVideoFilter) => void;
  audioTracks: PlayerAudioOption[];
  activeAudioId: number;
  onSelectAudio: (id: number) => void;
  subtitles: PlayerSubtitleOption[];
  activeSubtitleId: string;
  onSelectSubtitle: (id: string) => void;
  subtitleStyle: SubtitleStylePrefs;
  onUpdateSubtitleStyle: (fn: (cur: SubtitleStylePrefs) => SubtitleStylePrefs) => void;
  onResetSubtitleDelay?: () => void;
  subtitleLoading?: boolean;
  subtitleTranslating?: boolean;
  onTranslateSubtitles?: () => void;
  onPickSubtitleFile?: (e: React.ChangeEvent<HTMLInputElement>) => void;
  nightMode: boolean;
  onToggleNightMode?: () => void;
  onOpenEpisodes?: () => void;
}

export type PlayerSettingsPage = 'root' | 'speed' | 'sleep' | 'ab' | 'aspect' | 'filter' | 'audio' | 'subtitles';
type Page = PlayerSettingsPage;

const PAGE_TITLES: Record<Exclude<Page, 'root'>, string> = {
  speed: 'Velocidad de reproducción',
  sleep: 'Temporizador',
  ab: 'Repetir tramo A-B',
  aspect: 'Aspecto de pantalla',
  filter: 'Filtro de imagen',
  audio: 'Pista de audio',
  subtitles: 'Subtítulos',
};

const SCREEN_FIT_LABEL: Record<'contain' | 'cover' | 'stretch', string> = {
  contain: 'Ajustar',
  cover: 'Rellenar',
  stretch: 'Estirar',
};

const FILTER_LABEL: Record<PlayerVideoFilter, string> = {
  normal: 'Normal',
  cine: 'Cine',
  noche: 'Noche',
  claro: 'Claro',
};

function clock(seconds: number | null): string {
  if (seconds == null || !Number.isFinite(seconds) || seconds < 0) return '--:--';
  const s = Math.floor(seconds);
  const mm = String(Math.floor(s / 60)).padStart(2, '0');
  const ss = String(s % 60).padStart(2, '0');
  return mm + ':' + ss;
}

/* ------------------------------------------------------------------ */
/* Layout primitives                                                   */
/* ------------------------------------------------------------------ */

const SectionTitle: React.FC<{ icon: React.ReactNode; children: React.ReactNode }> = ({ icon, children }) => (
  <div className="flex items-center gap-2 px-3.5 pt-2.5 pb-1.5">
    <span className="shrink-0" style={{ color: '#e8e8e8' }}>
      {icon}
    </span>
    <span
      className="text-[11px] font-bold tracking-[0.06em] uppercase"
      style={{ color: '#e8e8e8' }}
    >
      {children}
    </span>
  </div>
);

const Divider: React.FC = () => <div className="mx-3.5 my-2 border-t border-white/[0.07]" />;

const Toggle: React.FC<{ value: boolean; onChange: (value: boolean) => void; label: string }> = ({
  value,
  onChange,
  label,
}) => (
  <button
    type="button"
    role="switch"
    aria-checked={value}
    aria-label={label}
    onClick={() => onChange(!value)}
    style={value ? { backgroundColor: '#ffffff' } : undefined}
    className={'relative h-[18px] w-[32px] shrink-0 rounded-full transition cursor-pointer ' + (value ? '' : 'bg-white/20')}
  >
    <span
      style={value ? { backgroundColor: '#111111' } : undefined}
      className={
        'absolute top-[2px] h-[14px] w-[14px] rounded-full shadow-sm transition-all ' +
        (value ? 'left-[16px]' : 'left-[2px] bg-white/85')
      }
    />
  </button>
);

const Row: React.FC<{
  icon: React.ReactNode;
  label: string;
  value?: string;
  pill?: boolean;
  onClick?: () => void;
  right?: React.ReactNode;
}> = ({ icon, label, value, pill, onClick, right }) => {
  const content = (
    <>
      <span className="shrink-0 text-white/75">{icon}</span>
      <span className="min-w-0 flex-1 truncate text-[12.5px] font-medium text-white/90">{label}</span>
      {value ? (
        pill ? (
          <span
            className="shrink-0 rounded-full px-2 py-[1px] text-[11px] font-bold"
            style={{ backgroundColor: '#e8e8e8', color: '#111111' }}
          >
            {value}
          </span>
        ) : (
          <span className="max-w-[44%] shrink-0 truncate text-right text-[11.5px] font-medium text-white/50">
            {value}
          </span>
        )
      ) : null}
      {right}
    </>
  );

  if (!onClick) {
    return <div className="flex w-full items-center gap-2.5 px-3.5 py-[7px]">{content}</div>;
  }

  return (
    <button
      type="button"
      onClick={onClick}
      className="group flex w-full items-center gap-2.5 px-3.5 py-[7px] text-left transition hover:bg-white/[0.06] cursor-pointer"
    >
      {content}
      <ChevronRight className="h-3.5 w-3.5 shrink-0 text-white/35 transition group-hover:text-white/75" />
    </button>
  );
};

const OptionRow: React.FC<{ label: string; detail?: string; selected: boolean; onClick: () => void }> = ({
  label,
  detail,
  selected,
  onClick,
}) => (
  <button
    type="button"
    onClick={onClick}
    className={
      'flex w-full items-center gap-2.5 px-3.5 py-2 text-left transition cursor-pointer ' +
      (selected ? 'bg-white/[0.09]' : 'hover:bg-white/[0.05]')
    }
  >
    <span className="min-w-0 flex-1">
      <span className={'block truncate text-[12.5px] font-medium ' + (selected ? 'text-white' : 'text-white/80')}>{label}</span>
      {detail ? <span className="mt-0.5 block truncate text-[10.5px] text-white/40">{detail}</span> : null}
    </span>
    {selected ? (
      <Check className="h-3.5 w-3.5 shrink-0" style={{ color: '#ffffff' }} />
    ) : null}
  </button>
);

const ActionRow: React.FC<{ icon: React.ReactNode; label: string; onClick: () => void }> = ({ icon, label, onClick }) => (
  <button
    type="button"
    onClick={onClick}
    className="group flex w-full items-center gap-2.5 px-3.5 py-[7px] text-left transition hover:bg-white/[0.06] cursor-pointer"
  >
    <span className="shrink-0 text-white/75">{icon}</span>
    <span className="min-w-0 flex-1 truncate text-[12.5px] font-medium text-white/90">{label}</span>
    <ChevronRight className="h-3.5 w-3.5 shrink-0 text-white/35 transition group-hover:text-white/75" />
  </button>
);

/* ------------------------------------------------------------------ */
/* Panel                                                               */
/* ------------------------------------------------------------------ */

/**
 * Compact player settings popover anchored above the settings button.
 * Root shows one line per option (title + value + chevron); picking a row
 * replaces the content with that option's page (drill-down), so each
 * control has the whole panel to be read comfortably on a PC or TV.
 */
export const PlayerSettingsPanel: React.FC<PlayerSettingsPanelProps> = (props) => {
  const [page, setPage] = useState<Page>(props.initialPage || 'root');
  const subFileInputRef = useRef<HTMLInputElement>(null);

  useEffect(() => {
    if (props.open) {
      setPage(props.initialPage || 'root');
    } else {
      setPage('root');
    }
  }, [props.open, props.initialPage]);

  if (!props.open) return null;

  const sleepLabel = props.sleepMinutes <= 0 ? 'Apagado' : clock(Math.max(0, props.sleepRemainingSec));
  const abLabel = props.aPoint == null ? 'Apagado' : clock(props.aPoint) + ' - ' + clock(props.bPoint);
  const audioLabel = props.audioTracks.find((t) => t.id === props.activeAudioId)?.label || 'Original';
  const subtitleLabel =
    props.activeSubtitleId === 'off'
      ? 'Apagados'
      : props.subtitles.find((s) => s.id === props.activeSubtitleId)?.label || 'Activo';

  const back = () => setPage('root');

  const renderPage = () => {
    if (page === 'root') {
      return (
        <div className="flex flex-col pb-1.5">
          <SectionTitle icon={<PlayCircle className="h-3 w-3" />}>Reproducción</SectionTitle>
          <Row
            icon={<Gauge className="h-3.5 w-3.5" />}
            label="Velocidad"
            value={`${props.speed.toFixed(1).replace(/\.0$/, '.0')}x`}
            pill
            onClick={() => setPage('speed')}
          />
          <Row
            icon={<Repeat className="h-3.5 w-3.5" />}
            label="Repetir video"
            right={<Toggle value={props.loop} onChange={props.onLoopChange} label="Repetir video" />}
          />
          <Row
            icon={<Clock className="h-3.5 w-3.5" />}
            label="Temporizador"
            value={sleepLabel}
            onClick={() => setPage('sleep')}
          />
          <Row
            icon={<ArrowLeftRight className="h-3.5 w-3.5" />}
            label="Repetir tramo A-B"
            value={abLabel}
            onClick={() => setPage('ab')}
          />

          <Divider />
          <SectionTitle icon={<Film className="h-3 w-3" />}>Video</SectionTitle>
          <Row
            icon={<Maximize2 className="h-3.5 w-3.5" />}
            label="Aspecto de pantalla"
            value={SCREEN_FIT_LABEL[props.screenFit]}
            onClick={() => setPage('aspect')}
          />
          <Row
            icon={<SlidersHorizontal className="h-3.5 w-3.5" />}
            label="Filtro de imagen"
            value={FILTER_LABEL[props.videoFilter]}
            onClick={() => setPage('filter')}
          />

          <Divider />
          <SectionTitle icon={<Volume2 className="h-3 w-3" />}>Audio y subtítulos</SectionTitle>
          <Row
            icon={<AudioLines className="h-3.5 w-3.5" />}
            label="Pista de audio"
            value={audioLabel}
            onClick={() => setPage('audio')}
          />
          <Row
            icon={<Captions className="h-3.5 w-3.5" />}
            label="Subtítulos"
            value={subtitleLabel}
            onClick={() => setPage('subtitles')}
          />
          {props.onToggleNightMode ? (
            <Row
              icon={<Moon className="h-3.5 w-3.5" />}
              label="Modo noche"
              right={<Toggle value={props.nightMode} onChange={() => props.onToggleNightMode?.()} label="Modo noche" />}
            />
          ) : null}

          {props.onOpenEpisodes ? (
            <>
              <Divider />
              <SectionTitle icon={<Wrench className="h-3 w-3" />}>Herramientas</SectionTitle>
              <ActionRow icon={<ListVideo className="h-3.5 w-3.5" />} label="Episodios" onClick={props.onOpenEpisodes} />
            </>
          ) : null}
        </div>
      );
    }

    if (page === 'speed') {
      return (
        <div className="flex flex-col py-1">
          {[
            { value: 0.5, label: '0.5x' },
            { value: 0.75, label: '0.75x' },
            { value: 1, label: 'Normal (1.0x)' },
            { value: 1.25, label: '1.25x' },
            { value: 1.5, label: '1.5x' },
            { value: 2, label: '2.0x' },
          ].map((o) => (
            <OptionRow
              key={o.value}
              label={o.label}
              selected={props.speed === o.value}
              onClick={() => props.onSpeedChange(o.value)}
            />
          ))}
        </div>
      );
    }

    if (page === 'sleep') {
      return (
        <div className="flex flex-col py-1">
          <OptionRow
            label="Apagado"
            detail="Sin límite de tiempo"
            selected={props.sleepMinutes <= 0}
            onClick={() => props.onSleepChange(0)}
          />
          {[15, 30, 45, 60, 90].map((m) => (
            <OptionRow
              key={m}
              label={`${m} min`}
              selected={props.sleepMinutes === m}
              onClick={() => props.onSleepChange(m)}
            />
          ))}
          {props.sleepMinutes > 0 ? (
            <div className="px-3.5 pt-1 pb-1.5 text-[11px] text-white/40">Restan {sleepLabel}</div>
          ) : null}
        </div>
      );
    }

    if (page === 'ab') {
      return (
        <div className="flex flex-col py-1">
          <p className="px-3.5 py-1.5 text-[11px] text-white/45">
            {props.aPoint == null
              ? 'Marca punto A y punto B para repetir ese tramo.'
              : `A ${clock(props.aPoint)} · B ${props.bPoint == null ? '--:--' : clock(props.bPoint)}`}
          </p>
          <ActionRow icon={<ArrowLeftRight className="h-3.5 w-3.5" />} label="Marcar punto A" onClick={props.onSetA} />
          <ActionRow icon={<ArrowLeftRight className="h-3.5 w-3.5" />} label="Marcar punto B" onClick={props.onSetB} />
          {props.aPoint != null || props.bPoint != null ? (
            <button
              type="button"
              onClick={props.onClearAB}
              className="flex w-full items-center gap-2.5 px-3.5 py-[7px] text-left transition hover:bg-white/[0.05] cursor-pointer"
            >
              <span className="shrink-0 text-white/40">
                <X className="h-3.5 w-3.5" />
              </span>
              <span className="text-[12.5px] text-white/55">Limpiar tramo</span>
            </button>
          ) : null}
        </div>
      );
    }

    if (page === 'aspect') {
      return (
        <div className="flex flex-col py-1">
          {(['contain', 'cover', 'stretch'] as const).map((fit) => (
            <OptionRow
              key={fit}
              label={SCREEN_FIT_LABEL[fit]}
              detail={
                fit === 'contain'
                  ? 'Respeta la proporción original'
                  : fit === 'cover'
                    ? 'Llena la pantalla sin barras'
                    : 'Estira la imagen a la pantalla'
              }
              selected={props.screenFit === fit}
              onClick={() => props.onScreenFitChange(fit)}
            />
          ))}
        </div>
      );
    }

    if (page === 'filter') {
      return (
        <div className="flex flex-col py-1">
          {(['normal', 'cine', 'noche', 'claro'] as const).map((f) => (
            <OptionRow
              key={f}
              label={FILTER_LABEL[f]}
              selected={props.videoFilter === f}
              onClick={() => props.onVideoFilterChange(f)}
            />
          ))}
        </div>
      );
    }

    if (page === 'audio') {
      return (
        <div className="flex flex-col py-1">
          {props.audioTracks.length === 0 ? (
            <div className="px-3.5 py-3 text-[12px] text-white/45">Esta fuente solo trae una pista de audio.</div>
          ) : (
            props.audioTracks.map((t) => (
              <OptionRow
                key={t.id}
                label={t.label}
                detail={t.detail}
                selected={props.activeAudioId === t.id}
                onClick={() => props.onSelectAudio(t.id)}
              />
            ))
          )}
        </div>
      );
    }

    return (
      <div className="flex flex-col pb-1.5">
        <SectionTitle icon={<Captions className="h-3 w-3" />}>Pistas</SectionTitle>
        <OptionRow
          label="Desactivados"
          selected={props.activeSubtitleId === 'off'}
          onClick={() => props.onSelectSubtitle('off')}
        />
        {props.subtitleLoading ? (
          <div className="px-3.5 py-1.5 text-[11.5px] text-white/55">Cargando subtítulo…</div>
        ) : null}
        {props.subtitles.length === 0 ? (
          <div className="px-3.5 py-2 text-[11.5px] text-white/45">
            No hay subtítulos disponibles. Puedes cargar un archivo abajo.
          </div>
        ) : (
          props.subtitles.map((s, idx) => (
            <OptionRow
              key={`${s.id}:${idx}`}
              label={s.label}
              detail={s.detail}
              selected={props.activeSubtitleId === s.id}
              onClick={() => props.onSelectSubtitle(s.id)}
            />
          ))
        )}

        <Divider />
        <SectionTitle icon={<SlidersHorizontal className="h-3 w-3" />}>Sincronía y estilo</SectionTitle>
        <div className="flex items-center justify-between px-3.5 py-[7px] text-[12.5px]">
          <span className="font-medium text-white/90">Sincronía</span>
          <div className="flex items-center gap-1">
            <button
              type="button"
              onClick={() => props.onUpdateSubtitleStyle((s) => ({ ...s, delayMs: s.delayMs - 500 }))}
              className="rounded-md bg-white/10 px-2 py-0.5 text-[11px] font-bold text-white transition hover:bg-white/20 cursor-pointer"
            >
              -0.5 s
            </button>
            <button
              type="button"
              title="Reiniciar sincronía a 0 s"
              onClick={() => {
                if (props.subtitleStyle.delayMs !== 0) {
                  props.onUpdateSubtitleStyle((s) => ({ ...s, delayMs: 0 }));
                  props.onResetSubtitleDelay?.();
                }
              }}
              className="w-11 rounded-md py-0.5 text-center text-[11.5px] font-semibold tabular-nums text-white transition hover:bg-white/10 cursor-pointer"
            >
              {(props.subtitleStyle.delayMs / 1000).toFixed(1)}s
            </button>
            <button
              type="button"
              onClick={() => props.onUpdateSubtitleStyle((s) => ({ ...s, delayMs: s.delayMs + 500 }))}
              className="rounded-md bg-white/10 px-2 py-0.5 text-[11px] font-bold text-white transition hover:bg-white/20 cursor-pointer"
            >
              +0.5 s
            </button>
          </div>
        </div>
        <div className="flex items-center justify-between px-3.5 py-[7px] text-[12.5px]">
          <span className="font-medium text-white/90">Tamaño</span>
          <div className="flex items-center gap-1">
            {SUBTITLE_SIZES.map((sz, i) => {
              const active = subtitleSizeIndex(props.subtitleStyle.sizePx) === i;
              return (
                <button
                  key={sz.px}
                  type="button"
                  onClick={() => props.onUpdateSubtitleStyle((s) => ({ ...s, sizePx: sz.px }))}
                  style={
                    active
                      ? { backgroundColor: '#e8e8e8', color: '#111111' }
                      : undefined
                  }
                  className={
                    'rounded-md px-2 py-0.5 text-[11px] font-semibold transition cursor-pointer ' +
                    (active ? '' : 'bg-white/10 text-white/80 hover:bg-white/20')
                  }
                >
                  {sz.label}
                </button>
              );
            })}
          </div>
        </div>
        <div className="px-3.5 pt-2 pb-1 text-[11px] font-semibold text-white/45">Tipo de subtítulo</div>
        {SUBTITLE_PRESETS.map((p) => (
          <OptionRow
            key={p.id}
            label={p.label}
            detail={p.hint}
            selected={subtitlePresetOf(props.subtitleStyle) === p.id}
            onClick={() => props.onUpdateSubtitleStyle((s) => ({ ...s, preset: p.id }))}
          />
        ))}

        {props.onPickSubtitleFile || props.onTranslateSubtitles ? (
          <>
            <Divider />
            <SectionTitle icon={<Wrench className="h-3 w-3" />}>Herramientas</SectionTitle>
            {props.onPickSubtitleFile ? (
              <>
                <ActionRow
                  icon={<FileUp className="h-3.5 w-3.5" />}
                  label="Cargar .srt / .vtt / .ass"
                  onClick={() => subFileInputRef.current?.click()}
                />
                <input
                  ref={subFileInputRef}
                  type="file"
                  accept=".srt,.vtt,.ass,.ssa,.sub,.txt"
                  onChange={props.onPickSubtitleFile}
                  className="hidden"
                />
              </>
            ) : null}
            {props.onTranslateSubtitles ? (
              <button
                type="button"
                disabled={props.subtitleTranslating || props.subtitles.length === 0}
                onClick={props.onTranslateSubtitles}
                className="group flex w-full items-center gap-2.5 px-3.5 py-[7px] text-left transition hover:bg-white/[0.06] cursor-pointer disabled:cursor-not-allowed disabled:opacity-45"
              >
                <span className="shrink-0 text-white/75">
                  <Languages className={`h-3.5 w-3.5 ${props.subtitleTranslating ? 'animate-pulse' : ''}`} />
                </span>
                <span className="min-w-0 flex-1 truncate text-[12.5px] font-medium text-white/90">
                  {props.subtitleTranslating ? 'Traduciendo al español…' : 'Traducir al español'}
                </span>
                <ChevronRight className="h-3.5 w-3.5 shrink-0 text-white/35 transition group-hover:text-white/75" />
              </button>
            ) : null}
          </>
        ) : null}
      </div>
    );
  };

  return (
    <>
      <div className="fixed inset-0 z-[65] bg-transparent" onClick={props.onClose} aria-hidden="true" />
      <div
        role="dialog"
        aria-label="Ajustes de reproducción"
        className="ot-fade-up absolute right-0 bottom-[56px] z-[70] flex w-[290px] max-w-[calc(100vw-24px)] flex-col overflow-hidden rounded-2xl border border-white/[0.1] bg-[#18181b]/[0.97] shadow-[0_20px_56px_rgba(0,0,0,0.72)] backdrop-blur-md"
        style={{ height: 'min(74vh, 470px)' }}
      >
        <div className="flex shrink-0 items-center gap-2 border-b border-white/[0.08] px-3.5 py-2.5">
          {page !== 'root' ? (
            <button
              type="button"
              onClick={back}
              aria-label="Volver"
              className="flex h-6 w-6 shrink-0 items-center justify-center rounded-md text-white/65 transition hover:bg-white/[0.08] hover:text-white cursor-pointer"
            >
              <ChevronLeft className="h-4 w-4" />
            </button>
          ) : (
            <span
              className="flex h-6 w-6 shrink-0 items-center justify-center rounded-full"
              style={{ backgroundColor: '#e8e8e8', color: '#111111' }}
            >
              <Settings2 className="h-3.5 w-3.5" strokeWidth={2.3} />
            </span>
          )}
          <div className="min-w-0 flex-1 truncate text-[14px] font-bold text-white">
            {page === 'root' ? 'Ajustes' : PAGE_TITLES[page]}
          </div>
          <button
            type="button"
            onClick={props.onClose}
            aria-label="Cerrar ajustes"
            className="flex h-6 w-6 shrink-0 items-center justify-center rounded-md text-white/50 transition hover:bg-white/[0.08] hover:text-white cursor-pointer"
          >
            <X className="h-3.5 w-3.5" />
          </button>
        </div>

        <div key={page} className="ot-scroll min-h-0 flex-1 overflow-y-auto">{renderPage()}</div>
      </div>
    </>
  );
};
