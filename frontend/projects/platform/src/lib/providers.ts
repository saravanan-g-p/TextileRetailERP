import { provideHttpClient, withInterceptors, withXsrfConfiguration } from '@angular/common/http';
import { EnvironmentProviders, makeEnvironmentProviders } from '@angular/core';
import { correlationIdInterceptor, problemDetailsInterceptor } from './api/http';

/**
 * HTTP setup shared by the shell and every remote: same-origin calls through the gateway with the session cookie,
 * Angular's XSRF support (cookie XSRF-TOKEN -> header X-XSRF-TOKEN), correlation ids and Problem Details errors.
 */
export function provideTrePlatform(): EnvironmentProviders {
  return makeEnvironmentProviders([
    provideHttpClient(
      withXsrfConfiguration({ cookieName: 'XSRF-TOKEN', headerName: 'X-XSRF-TOKEN' }),
      withInterceptors([correlationIdInterceptor, problemDetailsInterceptor]),
    ),
  ]);
}
