import { HttpClient } from '@angular/common/http';
import { Injectable, computed, inject, signal } from '@angular/core';
import { firstValueFrom } from 'rxjs';

export interface LocationRef {
  id: number;
  code: string;
  name: string;
  locationType: string;
  status: string;
}

/** Location names for pickers and labels, loaded once per page load. */
@Injectable({ providedIn: 'root' })
export class LocationsService {
  private readonly http = inject(HttpClient);
  private readonly list = signal<LocationRef[]>([]);
  private loading: Promise<void> | null = null;

  readonly all = this.list.asReadonly();
  readonly byId = computed(() => new Map(this.list().map((l) => [l.id, l])));

  ensureLoaded(): Promise<void> {
    this.loading ??= firstValueFrom(this.http.get<LocationRef[]>('/api/organization/v1/locations'))
      .then((rows) => this.list.set(rows))
      .catch(() => {
        this.loading = null;
      });
    return this.loading;
  }

  label(id: number | null | undefined): string {
    if (id === null || id === undefined) {
      return '';
    }
    const l = this.byId().get(id);
    return l ? `${l.code} · ${l.name}` : `#${id}`;
  }
}
