import React from 'react';
import {
  AudioLines,
  Captions,
  ListVideo,
  Maximize2,
  Minimize2,
  MonitorPlay,
  PictureInPicture2,
  Repeat,
  Settings,
  Shuffle,
  Timer,
  X,
} from 'lucide-react';

export type PlayerVideoFilter = 'normal' | 'cine' | 'noche' | 'claro';

export const PLAYER_VIDEO_FILTERS: Record<PlayerVideoFilter, string> = {
  normal: 'none',
  cine: 'contrast(1.08) saturate(1.08)',
  noche: 'brightness(0.78) contrast(1.1)',
  claro: 'brightness(1.12) contrast(1.02)',
};

interface PlayerSettingsPanelProps {
  open: boolean;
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
  audioLabel: string;
  onOpenAudio: () => void;
  subtitleLabel: string;
  onOpenSubtitles: () => void;
  nightMode: boolean;
  onToggleNightMode?: () => void;
  onOpenEpisodes?: () => void;
  onOpenSources?: () => void;
  onTogglePiP: () => void;
  onToggleFullscreen: () => void;
  isFullscreen: boolean;
}

function clock(seconds: number | null): string {
  if (seconds == null || !Number.isFinite(seconds) || seconds < 0) return '—';
  const s = Math.floor(seconds);
  return `${String(Math.floor(s / 60)).padStart(2, '0')}:${String(s % 60).padStart(2, '0')}`;
}

const Section: React.FC<{ label: string; children: React.ReactNode }> = ({ label, children }) => (
  <section className="border-b border-white/[0.08] px-5 py-4 last:border-b-0">
    <div className="mb-3 text-[10px] font-bold uppercase tracking-[0.16em] text-white/38">{label}</div>
    <div className="space-y-2">{children}</div>
  </section>
);

const Row: React.FC<{ icon: React.ReactNode; label: string; value?: string; onClick?: () => void; children?: React.ReactNode }> = ({
  icon,
  label,
  value,
  onClick,
  children,
}) => {
  const body = (
    <>
      <span className="flex h-8 w-8 shrink-0 items-center justify-center rounded-lg border border-white/10 bg-white/[0.05] text-white/70">
        {icon}
      </span>
      <span className="min-w-0 flex-1 text-left text-[13.5px] font-medium text-white/88">{label}</span>
      {value && <span className="shrink-0 text-[12.5px] font-medium text-white/45">{value}</span>}
      {children}
    </>
  );
  if (!onClick) return <div className="flex w-full items-center gap-3 px-1 py-1.5">{body}</div>;
  return (
    <button
      type="button"
      onClick={onClick}
      className="flex w-full items-center gap-3 rounded-xl px-1 py-1.5 text-left transition hover:bg-white/[0.06] cursor-pointer"
    >
      {body}
    </button>
  );
};

const Toggle: React.FC<{ value: boolean; onChange: (value: boolean) => void; label: string }> = ({ value, onChange, label }) => (
  <button
    type="button"
    role="switch"
    aria-checked={value}
    aria-label={label}
    onClick={() => onChange(!value)}
    className={`relative h-6 w-11 shrink-0 rounded-full border transition cursor-pointer ${
      value ? 'border-white bg-white' : 'border-white/15 bg-white/10'
    }`}
  >
    <span
      className={`absolute top-0.5 rounded-full transition-transform ${
        value ? 'left-[22px] bg-black' : 'left-0.5 bg-white/70'
      }`}
      style={{ height: 18, width: 18 }}
    />
  </button>
);

const Group: React.FC<{
  value: string;
  options: Array<{ id: string; label: string }>;
  onChange: (id: string) => void;
}> = ({ value, options, onChange }) => (
  <div className="flex flex-wrap gap-1.5">
    {options.map((o) => (
      <button
        key={o.id}
        type="button"
        onClick={() => onChange(o.id)}
        className={`rounded-lg border px-2.5 py-1.5 text-[12px] font-semibold transition cursor-pointer ${
          value === o.id
            ? 'border-white bg-white text-black'
            : 'border-white/10 bg-white/[0.04] text-white/65 hover:bg-white/10 hover:text-white'
        }`}
      >
        {o.label}
      </button>
    ))}
  </div>
);

/**
 * PC-only player settings drawer: one entry point for playback, image, audio,
 * subtitles and player actions. Neutral black/white styling, no accent color.
 */
export const PlayerSettingsPanel: React.FC<PlayerSettingsPanelProps> = (props) => {
  if (!props.open) return null;

  const sleepLabel =
    props.sleepMinutes <= 0
      ? 'Apagado'
      : `${clock(Math.max(0, props.sleepRemainingSec))}`;

  return (
    <div className="ot-fade-up absolute inset-y-0 right-0 z-[60] flex w-[380px] flex-col border-l border-white/10 bg-[#0d0d10]/[0.985] shadow-[-30px_0_80px_rgba(0,0,0,0.6)]">
      <div className="flex items-center justify-between border-b border-white/[0.08] px-5 py-4">
        <div className="flex items-center gap-2.5">
          <span className="flex h-8 w-8 items-center justify-center rounded-lg border border-white/12 bg-white/[0.06] text-white">
            <Settings className="h-4 w-4" />
          </span>
          <h3 className="font-display text-[18px] font-bold text-white">Ajustes</h3>
        </div>
        <button
          type="button"
          onClick={props.onClose}
          aria-label="Cerrar ajustes"
          className="flex h-9 w-9 items-center justify-center rounded-full text-white/55 transition hover:bg-white/10 hover:text-white cursor-pointer"
        >
          <X className="h-[18px] w-[18px]" />
        </button>
      </div>

      <div className="min-h-0 flex-1 overflow-y-auto">
        <Section label="Reproducción">
          <Row icon={<MonitorPlay className="h-4 w-4" />} label="Velocidad">
            <span />
          </Row>
          <Group
            value={String(props.speed)}
            options={[
              { id: '0.75', label: '0.75x' },
              { id: '1', label: '1x' },
              { id: '1.25', label: '1.25x' },
              { id: '1.5', label: '1.5x' },
            ]}
            onChange={(id) => props.onSpeedChange(Number(id))}
          />
          <Row icon={<Repeat className="h-4 w-4" />} label="Repetir video">
            <Toggle value={props.loop} onChange={props.onLoopChange} label="Repetir video" />
          </Row>
          <Row icon={<Timer className="h-4 w-4" />} label="Temporizador" value={sleepLabel} />
          <Group
            value={String(props.sleepMinutes)}
            options={[
              { id: '0', label: 'Off' },
              { id: '15', label: '15 min' },
              { id: '30', label: '30 min' },
              { id: '45', label: '45 min' },
              { id: '60', label: '60 min' },
            ]}
            onChange={(id) => props.onSleepChange(Number(id))}
          />
          <Row
            icon={<Timer className="h-4 w-4" />}
            label="Repetir A-B"
            value={props.aPoint == null ? 'Sin marcar' : `${clock(props.aPoint)} · ${clock(props.bPoint)}`}
          />
          <div className="flex flex-wrap gap-1.5 pl-11">
            <button
              type="button"
              onClick={props.onSetA}
              className="rounded-lg border border-white/10 bg-white/[0.04] px-2.5 py-1.5 text-[12px] font-semibold text-white/70 transition hover:bg-white/10 hover:text-white cursor-pointer"
            >
              Marcar A
            </button>
            <button
              type="button"
              onClick={props.onSetB}
              className="rounded-lg border border-white/10 bg-white/[0.04] px-2.5 py-1.5 text-[12px] font-semibold text-white/70 transition hover:bg-white/10 hover:text-white cursor-pointer"
            >
              Marcar B
            </button>
            <button
              type="button"
              onClick={props.onClearAB}
              className="rounded-lg border border-white/10 bg-white/[0.04] px-2.5 py-1.5 text-[12px] font-semibold text-white/45 transition hover:bg-white/10 hover:text-white cursor-pointer"
            >
              Limpiar
            </button>
          </div>
        </Section>

        <Section label="Imagen">
          <Row icon={<Maximize2 className="h-4 w-4" />} label="Aspecto" />
          <Group
            value={props.screenFit}
            options={[
              { id: 'contain', label: 'Ajustar' },
              { id: 'cover', label: 'Rellenar' },
              { id: 'stretch', label: 'Estirar' },
            ]}
            onChange={(id) => props.onScreenFitChange(id as 'contain' | 'cover' | 'stretch')}
          />
          <Row icon={<MonitorPlay className="h-4 w-4" />} label="Filtro" />
          <Group
            value={props.videoFilter}
            options={[
              { id: 'normal', label: 'Normal' },
              { id: 'cine', label: 'Cine' },
              { id: 'noche', label: 'Noche' },
              { id: 'claro', label: 'Claro' },
            ]}
            onChange={(id) => props.onVideoFilterChange(id as PlayerVideoFilter)}
          />
        </Section>

        <Section label="Audio y subtítulos">
          <Row
            icon={<AudioLines className="h-4 w-4" />}
            label="Pista de audio"
            value={props.audioLabel}
            onClick={props.onOpenAudio}
          />
          <Row
            icon={<Captions className="h-4 w-4" />}
            label="Subtítulos"
            value={props.subtitleLabel}
            onClick={props.onOpenSubtitles}
          />
          {props.onToggleNightMode && (
            <Row icon={<AudioLines className="h-4 w-4" />} label="Modo Noche">
              <Toggle value={props.nightMode} onChange={() => props.onToggleNightMode?.()} label="Modo Noche" />
            </Row>
          )}
        </Section>

        <Section label="Acciones">
          {props.onOpenEpisodes && (
            <Row icon={<ListVideo className="h-4 w-4" />} label="Episodios" onClick={props.onOpenEpisodes} />
          )}
          {props.onOpenSources && (
            <Row icon={<Shuffle className="h-4 w-4" />} label="Buscar fuentes" onClick={props.onOpenSources} />
          )}
          <Row icon={<PictureInPicture2 className="h-4 w-4" />} label="Ventana flotante" onClick={props.onTogglePiP} />
          <Row
            icon={props.isFullscreen ? <Minimize2 className="h-4 w-4" /> : <Maximize2 className="h-4 w-4" />}
            label={props.isFullscreen ? 'Salir de pantalla completa' : 'Pantalla completa'}
            onClick={props.onToggleFullscreen}
          />
        </Section>
      </div>

      <div className="border-t border-white/[0.08] px-5 py-3 text-[11px] leading-relaxed text-white/35">
        Ajustes de esta sesión. La sincronía manual de subtítulos sigue disponible dentro de Subtítulos.
      </div>
    </div>
  );
};
