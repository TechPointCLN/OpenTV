import React, { useEffect } from 'react';
import { ArrowRight, X } from 'lucide-react';

interface SourcesNoticeModalProps {
  onClose: () => void;
  onOpenSources: () => void;
}

/**
 * One-time post-update notice. Some releases reset/repair the source list, so the
 * first launch of a new version explains how to restore it without adding noise
 * to every later start.
 */
export const SourcesNoticeModal: React.FC<SourcesNoticeModalProps> = ({ onClose, onOpenSources }) => {
  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') {
        e.preventDefault();
        e.stopPropagation();
        onClose();
      }
    };
    window.addEventListener('keydown', onKey, true);
    return () => window.removeEventListener('keydown', onKey, true);
  }, [onClose]);

  return (
    <div
      role="dialog"
      aria-modal="true"
      aria-labelledby="sources-notice-title"
      className="fixed inset-0 z-[120] flex items-center justify-center bg-black/78 p-5 backdrop-blur-[2px]"
      onClick={onClose}
    >
      <div
        onClick={(e) => e.stopPropagation()}
        className="ot-fade-up w-full max-w-[500px] overflow-hidden rounded-[24px] border border-fg/12 bg-surface/98 shadow-[0_32px_90px_rgba(0,0,0,0.78),inset_0_1px_0_rgba(255,255,255,0.05)]"
      >
        <div className="flex items-start gap-4 px-6 pb-5 pt-6">
          <div className="min-w-0 flex-1">
            <h2 id="sources-notice-title" className="font-display text-[23px] font-bold leading-tight text-fg">
              Revisa tus fuentes
            </h2>
            <p className="mt-3 text-[14.5px] leading-relaxed text-fg/72">
              Si desaparecieron al actualizar, vuelve a agregarlas desde Fuentes.
            </p>
            <p className="mt-1.5 text-[14.5px] leading-relaxed text-fg/72">
              Usa primero las recomendadas para tu sistema.
            </p>
          </div>
          <button
            type="button"
            onClick={onClose}
            aria-label="Cerrar"
            className="flex h-9 w-9 shrink-0 items-center justify-center rounded-full border border-fg/10 bg-fg/[0.05] text-fg/60 transition hover:bg-fg/12 hover:text-fg focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--ot-accent)] cursor-pointer"
          >
            <X className="h-4 w-4" />
          </button>
        </div>

        <div className="flex flex-col-reverse gap-2.5 border-t border-fg/[0.08] bg-fg/[0.025] px-6 py-4 sm:flex-row sm:items-center sm:justify-end">
          <button
            type="button"
            onClick={onOpenSources}
            className="flex h-11 items-center justify-center gap-2 rounded-[12px] border border-fg/14 bg-fg/[0.06] px-4 text-[14px] font-semibold text-fg transition hover:bg-fg/12 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--ot-accent)] cursor-pointer"
          >
            Ver fuentes
            <ArrowRight className="h-4 w-4" />
          </button>
          <button
            type="button"
            onClick={onClose}
            className="flex h-11 items-center justify-center rounded-[12px] border border-[var(--ot-accent)]/35 bg-[var(--ot-accent)]/[0.13] px-5 text-[14px] font-bold text-fg transition hover:bg-[var(--ot-accent)]/20 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--ot-accent)] cursor-pointer"
          >
            Entendido
          </button>
        </div>
      </div>
    </div>
  );
};
