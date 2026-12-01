import { HttpErrorResponse } from '@angular/common/http';

/** Problem Details (RFC 9457) from any TRE service, with the TRE error code and any extra properties. */
export class ApiError extends Error {
  constructor(
    readonly status: number,
    readonly code: string,
    readonly detail: string,
    readonly properties: Readonly<Record<string, unknown>>,
    readonly fieldErrors: ReadonlyArray<{ field: string; message: string }>,
    readonly correlationId: string | null,
  ) {
    super(detail);
    this.name = 'ApiError';
  }

  static from(error: unknown): ApiError {
    if (error instanceof ApiError) {
      return error;
    }
    if (error instanceof HttpErrorResponse) {
      const body = (typeof error.error === 'object' && error.error !== null ? error.error : {}) as Record<string, unknown>;
      const status = error.status;
      const code = typeof body['code'] === 'string' ? (body['code'] as string) : status === 0 ? 'NETWORK' : `HTTP-${status}`;
      const detail =
        typeof body['detail'] === 'string'
          ? (body['detail'] as string)
          : status === 0
            ? 'The server cannot be reached. Check the network and try again.'
            : status === 401
              ? 'Your session has ended. Sign in again.'
              : status === 403
                ? 'You do not have permission for this.'
                : 'Something went wrong. Try again, or give the reference to support.';
      const errors = Array.isArray(body['errors']) ? (body['errors'] as Array<{ field: string; message: string }>) : [];
      const correlationId = (body['correlationId'] as string | undefined) ?? error.headers?.get('X-Correlation-Id') ?? null;
      return new ApiError(status, code, detail, body, errors, correlationId);
    }
    return new ApiError(0, 'CLIENT', error instanceof Error ? error.message : String(error), {}, [], null);
  }

  /** Extra string property sent with the problem (e.g. overrideAction on a 403). */
  prop(name: string): string | null {
    const v = this.properties[name];
    return v === undefined || v === null ? null : String(v);
  }
}
