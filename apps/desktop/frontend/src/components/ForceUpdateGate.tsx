import React, { useEffect, useRef } from 'react';
import { ArrowRight, Download, ExternalLink, RefreshCw, X } from 'lucide-react';
import type { UpdateStatus } from '../types/models';
import { formatBytes } from '../services/sourceRanker';
import { OpenTvLogo } from './CommonComponents';

interface ForceUpdateGateProps {
  currentVersion: string;
  status: UpdateStatus;
  isFullscreen?: boolean;
  /** Optional (non-mandatory) update: shows a close button and lets Escape dismiss it. */
  onDismiss?: () => void;
  /** Mandatory gate launches the installer by itself; optional updates wait for the user. */
  autoInstall?: boolean;
  onDownload: () => void;
  onInstall: () => void;
  onRetryCheck: () => void;
  onOpenReleases: () => void;
}

/**
 * Clean, minimal full-screen update gate. In windowed mode it leaves the top 36px window bar
 * accessible; in fullscreen it covers the entire viewport (`top-0`) with no gap.
 */
export const ForceUpdateGate: React.FC<ForceUpdateGateProps> = ({
  currentVersion,
  status,
  isFullscreen = false,
  onDismiss,
  autoInstall = true,
  onDownload,
  onInstall,
  onRetryCheck,
  onOpenReleases,
}) => {
  const autoInstalledRef = useRef(false);
  const dialogRef = useRef<HTMLDivElement>(null);

  // Focus the first actionable button inside the dialog on mount so keyboard focus stays trapped.
  useEffect(() => {
    const firstBtn = dialogRef.current?.querySelector<HTMLButtonElement>('button:not([disabled])');
    firstBtn?.focus();
  }, []);

  // Auto-launch the downloaded installer as soon as download finishes (mandatory gate only).
  useEffect(() => {
    if (!autoInstall) return;
    if (status.state === 'ready' && !autoInstalledRef.current) {
      autoInstalledRef.current = true;
      onInstall();
    }
    if (status.state !== 'ready' && status.state !== 'installing') {
      autoInstalledRef.current = false;
    }
  }, [status.state, onInstall, autoInstall]);

  // Keep app shortcuts and focus strictly inside the update modal; Escape closes an optional one.
  useEffect(() => {
    const trap = (e: KeyboardEvent) => {
      if (e.key === 'Escape') {
        e.preventDefault();
        e.stopPropagation();
        if (onDismiss) onDismiss();
        return;
      }
      if (e.key === 'Tab' && dialogRef.current) {
        const focusables = Array.from(
          dialogRef.current.querySelectorAll<HTMLElement>('button:not([disabled]), [tabindex]:not([tabindex="-1"])'),
        );
        if (focusables.length > 0) {
          const first = focusables[0];
          const last = focusables[focusables.length - 1];
          const active = document.activeElement as HTMLElement | null;
          if (!active || !dialogRef.current.contains(active)) {
            e.preventDefault();
            first.focus();
            return;
          }
          if (e.shiftKey && active === first) {
            e.preventDefault();
            last.focus();
            return;
          }
          if (!e.shiftKey && active === last) {
            e.preventDefault();
            first.focus();
            return;
          }
        }
      }
      if (!onDismiss && (e.key === 'Backspace' || (e.altKey && (e.key === 'ArrowLeft' || e.key === 'ArrowRight')))) {
        e.preventDefault();
        e.stopPropagation();
        return;
      }
      if ((e.ctrlKey || e.metaKey) && ['f', 'h', ',', 'k', 'r'].includes(e.key.toLowerCase())) {
        e.preventDefault();
        e.stopPropagation();
      }
    };
    window.addEventListener('keydown', trap, true);
    return () => window.removeEventListener('keydown', trap, true);
  }, [onDismiss]);

  const targetVer = status.available || 'nueva';
  const downloading = status.state === 'downloading';
  const ready = status.state === 'ready';
  const installing = status.state === 'installing';
  const pct = Math.max(0, Math.min(100, Number(status.progress) || 0));
  const hasDirectAsset = Boolean(status.downloadUrl);

  return (
    <div
      role="alertdialog"
      aria-modal="true"
      aria-labelledby="force-update-title"
      data-testid="force-update-gate"
      style={{
        background:
          'radial-gradient(ellipse 70% 55% at 50% 30%, color-mix(in srgb, var(--ot-accent) 12%, var(--ot-bg)) 0%, var(--ot-bg) 72%)',
      }}
      className={`fixed inset-x-0 ${isFullscreen ? 'top-0' : 'top-[36px]'} bottom-0 z-[9990] flex items-center justify-center px-6`}
    >
      <div
        ref={dialogRef}
        className="relative w-full max-w-[440px] rounded-[28px] border border-fg/[0.12] bg-surface/97 p-9 text-center shadow-[inset_0_1px_0_rgba(255,255,255,0.12),0_32px_90px_rgba(0,0,0,0.65)]"
      >
        {onDismiss && (
          <button
            type="button"
            onClick={onDismiss}
            aria-label="Cerrar"
            className="absolute right-4 top-4 flex h-9 w-9 items-center justify-center rounded-full text-fg/45 transition hover:bg-fg/10 hover:text-fg cursor-pointer"
          >
            <X className="h-4.5 w-4.5" />
          </button>
        )}
        <div className="mx-auto flex h-16 w-16 items-center justify-center rounded-[20px] border border-fg/[0.1] bg-fg/[0.06]">
          <OpenTvLogo className="h-8 w-auto text-fg" />
        </div>

        <h1 id="force-update-title" className="mt-5 font-display text-[26px] font-extrabold tracking-tight text-fg">
          Nueva versión disponible
        </h1>

        <div className="mt-3 inline-flex items-center gap-2 rounded-full border border-fg/[0.1] bg-fg/[0.05] px-3.5 py-1 text-[13px] font-semibold text-fg/75 tabular-nums">
          <span>v{currentVersion}</span>
          <ArrowRight className="h-3.5 w-3.5 text-fg/40" />
          <span style={{ color: 'var(--ot-accent)' }} className="font-bold">
            v{targetVer}
          </span>
        </div>

        <p className="mt-4 text-[14.5px] leading-relaxed text-fg/65">
          {onDismiss
            ? 'Instala la nueva versión para disfrutar de las últimas mejoras.'
            : 'Actualiza OpenTV para continuar con las últimas mejoras.'}
        </p>

        {(downloading || ready || installing) && (
          <div className="mt-6 space-y-2 text-left">
            <div className="flex items-center justify-between text-[13px] font-semibold text-fg/80">
              <span>
                {installing
                  ? 'Abriendo instalador…'
                  : ready
                    ? 'Listo para instalar'
                    : 'Descargando…'}
              </span>
              <span className="tabular-nums text-fg/70">
                {downloading && status.total
                  ? `${formatBytes(status.bytes || 0)} / ${formatBytes(status.total)} · ${pct}%`
                  : `${ready || installing ? 100 : pct}%`}
              </span>
            </div>
            <div className="h-2 w-full overflow-hidden rounded-full bg-fg/10">
              <div
                style={{ width: `${ready || installing ? 100 : Math.max(4, pct)}%`, backgroundColor: 'var(--ot-accent)' }}
                className="h-full rounded-full transition-[width] duration-200"
              />
            </div>
          </div>
        )}

        {status.error && (
          <div className="mt-4 rounded-xl border border-red-400/25 bg-red-500/10 px-4 py-2.5 text-left text-[13px] text-red-200">
            {status.error}
          </div>
        )}

        <div className="mt-7 flex flex-col gap-2.5">
          {ready ? (
            <button
              type="button"
              onClick={onInstall}
              style={{ backgroundColor: 'var(--ot-accent)', color: 'var(--ot-accent-ink)' }}
              className="inline-flex h-12 w-full items-center justify-center gap-2 rounded-2xl px-5 text-[15px] font-bold transition hover:opacity-95 cursor-pointer"
            >
              <Download className="h-4.5 w-4.5" />
              <span>Instalar ahora</span>
            </button>
          ) : hasDirectAsset ? (
            <button
              type="button"
              disabled={downloading || installing}
              onClick={onDownload}
              style={{ backgroundColor: 'var(--ot-accent)', color: 'var(--ot-accent-ink)' }}
              className="inline-flex h-12 w-full items-center justify-center gap-2 rounded-2xl px-5 text-[15px] font-bold transition hover:opacity-95 cursor-pointer disabled:opacity-60"
            >
              <Download className={`h-4.5 w-4.5 ${downloading ? 'animate-bounce' : ''}`} />
              <span>
                {installing
                  ? 'Abriendo instalador…'
                  : downloading
                    ? `Descargando (${pct}%)…`
                    : 'Actualizar ahora'}
              </span>
            </button>
          ) : (
            <button
              type="button"
              onClick={onOpenReleases}
              style={{ backgroundColor: 'var(--ot-accent)', color: 'var(--ot-accent-ink)' }}
              className="inline-flex h-12 w-full items-center justify-center gap-2 rounded-2xl px-5 text-[15px] font-bold transition hover:opacity-95 cursor-pointer"
            >
              <ExternalLink className="h-4.5 w-4.5" />
              <span>Descargar actualización</span>
            </button>
          )}

          {!downloading && !installing && (
            <button
              type="button"
              onClick={onRetryCheck}
              className="inline-flex h-10 w-full items-center justify-center gap-2 rounded-xl text-[13.5px] font-semibold text-fg/60 transition hover:bg-fg/[0.06] hover:text-fg cursor-pointer"
            >
              <RefreshCw className="h-3.5 w-3.5" />
              <span>Verificar de nuevo</span>
            </button>
          )}
        </div>
      </div>
    </div>
  );
};
