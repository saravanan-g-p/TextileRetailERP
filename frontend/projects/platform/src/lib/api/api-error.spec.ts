import { HttpErrorResponse, HttpHeaders } from '@angular/common/http';
import { describe, expect, it } from 'vitest';
import { ApiError } from './api-error';

describe('ApiError', () => {
  it('reads the TRE problem details', () => {
    const e = ApiError.from(new HttpErrorResponse({
      status: 403,
      error: { code: 'SAL-403-VOID-APPROVAL', detail: 'A supervisor must approve.', overrideAction: 'INVOICE_VOID', correlationId: 'c-1' },
    }));
    expect(e.status).toBe(403);
    expect(e.code).toBe('SAL-403-VOID-APPROVAL');
    expect(e.detail).toBe('A supervisor must approve.');
    expect(e.prop('overrideAction')).toBe('INVOICE_VOID');
    expect(e.prop('missing')).toBeNull();
    expect(e.correlationId).toBe('c-1');
  });

  it('explains a network failure and keeps field errors', () => {
    expect(ApiError.from(new HttpErrorResponse({ status: 0 })).code).toBe('NETWORK');
    const v = ApiError.from(new HttpErrorResponse({
      status: 400, headers: new HttpHeaders({ 'X-Correlation-Id': 'h-2' }),
      error: { code: 'GEN-400-VALIDATION', detail: 'Invalid', errors: [{ field: 'qty', message: 'must be positive' }] },
    }));
    expect(v.fieldErrors).toEqual([{ field: 'qty', message: 'must be positive' }]);
    expect(v.correlationId).toBe('h-2');
  });

  it('wraps client errors', () => {
    expect(ApiError.from(new Error('boom')).code).toBe('CLIENT');
  });
});
