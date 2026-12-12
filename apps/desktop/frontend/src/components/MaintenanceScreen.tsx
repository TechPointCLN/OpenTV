import React from 'react';
import { OpenTvLogo } from './CommonComponents';

/** Temporary production pause; the app content stays unreachable until the next release. */
export const MaintenanceScreen: React.FC = () => (
  <div className="flex h-screen w-screen flex-col items-center justify-center bg-page px-8 text-center text-fg">
    <OpenTvLogo className="h-14 w-14 text-fg/80" />
    <h1 className="mt-8 font-display text-[38px] font-extrabold tracking-[-0.03em]">
      OpenTV
    </h1>
    <h2 className="mt-7 text-[27px] font-bold">Estamos en mantenimiento</h2>
    <p className="mt-4 max-w-[620px] text-[16px] leading-7 text-fg/65">
      La aplicación dejó de funcionar temporalmente mientras corregimos varios problemas.
      <br />
      Volverá a estar disponible muy pronto. Gracias por tu paciencia.
    </p>
  </div>
);
