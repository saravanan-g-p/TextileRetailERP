import { ApplicationConfig, inject, provideAppInitializer, provideBrowserGlobalErrorListeners } from '@angular/core';
import { provideRouter, withComponentInputBinding } from '@angular/router';
import { LocationsService, SessionService, provideTrePlatform } from '@tre/platform';
import ROUTES from './app.routes';

/**
 * Stand-alone bootstrap for developing this remote on its own (npm run start:purchase). In the product the shell loads
 * ./routes through Native Federation and this file is not used. The URL prefix /purchase matches the shell's.
 */
export const appConfig: ApplicationConfig = {
  providers: [
    provideBrowserGlobalErrorListeners(),
    provideTrePlatform(),
    provideRouter([{ path: '', pathMatch: 'full', redirectTo: 'purchase' }, { path: 'purchase', children: ROUTES }], withComponentInputBinding()),
    // inject() works only before the first await, so both services are taken up front.
    provideAppInitializer(async () => {
      const session = inject(SessionService);
      const locations = inject(LocationsService);
      await session.load();
      void locations.ensureLoaded();
    }),
  ],
};
