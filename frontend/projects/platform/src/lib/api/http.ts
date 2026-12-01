import { HttpInterceptorFn, HttpParams } from '@angular/common/http';
import { inject } from '@angular/core';
import { catchError, throwError } from 'rxjs';
import { ApiError } from './api-error';
import { SessionService } from '../auth/session.service';

/** Every request carries a correlation id that the services log, so support can find a failed call. */
export const correlationIdInterceptor: HttpInterceptorFn = (req, next) =>
  next(req.headers.has('X-Correlation-Id') ? req : req.clone({ setHeaders: { 'X-Correlation-Id': uuid() } }));

/** Errors become ApiError; a 401 on an API call means the gateway session ended. */
export const problemDetailsInterceptor: HttpInterceptorFn = (req, next) => {
  const session = inject(SessionService);
  return next(req).pipe(
    catchError((e: unknown) => {
      const err = ApiError.from(e);
      if (err.status === 401 && req.url.startsWith('/api/') && !req.url.startsWith('/api/session/')) {
        session.expired();
      }
      return throwError(() => err);
    }),
  );
};

export function idempotencyHeaders(key: string): Record<string, string> {
  return { 'Idempotency-Key': key };
}

export function uuid(): string {
  return crypto.randomUUID();
}

/** Query parameters without null/undefined/empty values. */
export function params(values: Record<string, string | number | boolean | null | undefined>): HttpParams {
  let p = new HttpParams();
  for (const [k, v] of Object.entries(values)) {
    if (v !== null && v !== undefined && v !== '') {
      p = p.set(k, String(v));
    }
  }
  return p;
}

export interface Page<T> {
  content: T[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}
