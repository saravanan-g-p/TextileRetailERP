import { ApplicationConfig, inject, provideAppInitializer, provideBrowserGlobalErrorListeners } from '@angular/core';
import { provideRouter, withComponentInputBinding } from '@angular/router';
import { LocationsService, SessionService, provideTrePlatform } from '@tre/platform';
import { routes } from './app.routes';

export const appConfig: ApplicationConfig = {
  providers: [
    provideBrowserGlobalErrorListeners(),
    provideTrePlatform(),
    provideRouter(routes, withComponentInputBinding()),
    // No screen renders before we know who is signed in; a 401 starts the login at the gateway.
    // inject() works only before the first await, so both services are taken up front.
    provideAppInitializer(async () => {
      const session = inject(SessionService);
      const locations = inject(LocationsService);
      await session.load();
      void locations.ensureLoaded();
    }),
  ],
};
