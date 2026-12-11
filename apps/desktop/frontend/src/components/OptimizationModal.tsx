import React from 'react';
import { Check, Sparkles } from 'lucide-react';

interface OptimizationModalProps {
  lowSpec: boolean;
  onAccept: () => void;
}

/** First-run / Ayuda repair: only the four supported sources stay installed. */
export const OptimizationModal: React.FC<OptimizationModalProps> = ({ lowSpec, onAccept }) => (
  <div className="fixed inset-0 z-[200] flex items-center justify-center bg-black/75 p-6 backdrop-blur-sm">
    <div className="w-full max-w-[620px] rounded-[26px] border border-white/15 bg-[#111116] p-8 shadow-2xl">
      <div className="flex items-center gap-3">
        <span className="flex h-10 w-10 items-center justify-center rounded-full bg-white/10">
          <Sparkles className="h-5 w-5" />
        </span>
        <div>
          <h2 className="text-[26px] font-extrabold text-white">Optimizando aplicación</h2>
          <p className="text-[14px] text-white/60">Vamos a dejar OpenTV lista para este equipo.</p>
        </div>
      </div>

      <div className="mt-6 rounded-2xl border border-white/10 bg-white/[0.04] p-5">
        <div className="flex items-center justify-between gap-4">
          <span className="text-[15px] text-white/70">Modo recomendado</span>
          <span className="rounded-full bg-white px-4 py-1 text-[14px] font-bold text-black">
            {lowSpec ? 'Ligero' : 'Normal'}
          </span>
        </div>
        <p className="mt-2 text-[13px] leading-5 text-white/55">
          {lowSpec
            ? 'Misma interfaz, animaciones y precarga reducidas para mantener la fluidez.'
            : 'Misma interfaz, mayor calidad de imagen y animaciones.'}
        </p>
      </div>

      <div className="mt-5">
        <div className="text-[12px] font-bold tracking-wide text-white/45 uppercase">Fuentes activas</div>
        <div className="mt-2 flex flex-wrap gap-2">
          {['Xuper', 'FuentesTV', 'Anime TV', 'Torrentio'].map((s) => (
            <span key={s} className="inline-flex items-center gap-1.5 rounded-full bg-white/10 px-3 py-1.5 text-[13px] text-white">
              <Check className="h-3.5 w-3.5" /> {s}
            </span>
          ))}
        </div>
        <p className="mt-3 text-[12.5px] text-white/45">
          Las demás fuentes se quitarán. Tus perfiles, listas, historial y ajustes no se borran.
        </p>
      </div>

      <button
        type="button"
        onClick={onAccept}
        className="mt-7 h-14 w-full rounded-full bg-white text-[16px] font-bold text-black transition hover:brightness-90 cursor-pointer"
      >
        Aplicar y continuar
      </button>
    </div>
  </div>
);
