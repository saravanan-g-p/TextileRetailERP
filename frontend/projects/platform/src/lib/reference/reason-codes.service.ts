import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { firstValueFrom } from 'rxjs';

export interface ReasonCode {
  id: number;
  reasonGroup: string;
  code: string;
  description: string;
  requiresText: boolean;
  active: boolean;
}

/** Mandatory reason lists (BR-APR-04), cached per group for the page's lifetime. */
@Injectable({ providedIn: 'root' })
export class ReasonCodesService {
  private readonly http = inject(HttpClient);
  private readonly cache = new Map<string, Promise<ReasonCode[]>>();

  group(group: string): Promise<ReasonCode[]> {
    let p = this.cache.get(group);
    if (!p) {
      p = firstValueFrom(this.http.get<ReasonCode[]>('/api/organization/v1/reason-codes', { params: { group } }));
      p.catch(() => this.cache.delete(group));
      this.cache.set(group, p);
    }
    return p;
  }
}
