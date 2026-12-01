import { inject } from '@angular/core';
import { CanMatchFn, Route, Router } from '@angular/router';
import { SessionService } from './session.service';

/**
 * Route data `permissions: string[]` = any of them opens the route. Without the permission the user goes to
 * /forbidden. The backend checks again on every call.
 */
export const permissionGuard: CanMatchFn = (route: Route) => {
  const session = inject(SessionService);
  const needed = (route.data?.['permissions'] as string[] | undefined) ?? [];
  return session.hasAny(needed) ? true : inject(Router).createUrlTree(['/forbidden']);
};
