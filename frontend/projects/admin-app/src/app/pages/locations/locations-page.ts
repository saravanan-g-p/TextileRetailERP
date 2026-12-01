import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { ApiError, Column, DataTable, ErrorBanner, PageHeader } from '@tre/platform';
import { firstValueFrom } from 'rxjs';
import { AdminApi, Location } from '../../api/admin-api';

@Component({
  selector: 'admin-locations-page',
  imports: [DataTable, ErrorBanner, PageHeader],
  templateUrl: './locations-page.html',
  styleUrl: './locations-page.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class LocationsPage implements OnInit {
  private readonly api = inject(AdminApi);
  protected readonly rows = signal<Location[]>([]);
  protected readonly loading = signal(true);
  protected readonly error = signal<ApiError | null>(null);
  protected readonly columns: Column<Location>[] = [
    { key: 'code', label: 'Code', type: 'mono' },
    { key: 'name', label: 'Name' },
    { key: 'locationType', label: 'Type', value: (l) => l.locationType.replaceAll('_', ' ').toLowerCase() },
    { key: 'city', label: 'City' },
    { key: 'gstin', label: 'GSTIN', type: 'mono' },
    { key: 'stockHolding', label: 'Holds stock', type: 'bool' },
    { key: 'status', label: 'Status', type: 'status' },
  ];

  async ngOnInit(): Promise<void> {
    try {
      this.rows.set(await firstValueFrom(this.api.locations()));
    } catch (e) {
      this.error.set(ApiError.from(e));
    } finally {
      this.loading.set(false);
    }
  }
}
