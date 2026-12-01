import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ApiError, CatalogLookupService, ErrorBanner, LocationsService, Page, PageHeader, QtyPipe, SessionService, StatusBadge, TreDateTimePipe } from '@tre/platform';
import { firstValueFrom } from 'rxjs';
import { InventoryApi, RollRow } from '../../api/inventory-api';

/** Fabric rolls with remaining length. A roll cut below the minimum sale length becomes a REMNANT; an empty roll is CLOSED. */
@Component({
  selector: 'inventory-rolls-page',
  imports: [FormsModule, ErrorBanner, PageHeader, QtyPipe, StatusBadge, TreDateTimePipe],
  templateUrl: './rolls-page.html',
  styleUrl: './rolls-page.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class RollsPage implements OnInit {
  private readonly api = inject(InventoryApi);
  protected readonly catalog = inject(CatalogLookupService);
  protected readonly locations = inject(LocationsService);
  private readonly session = inject(SessionService);

  protected locationId: number | null = null;
  protected status = 'ACTIVE';
  protected barcode = '';
  protected readonly page = signal<Page<RollRow> | null>(null);
  protected readonly found = signal<RollRow | null>(null);
  protected readonly error = signal<ApiError | null>(null);

  ngOnInit(): void {
    void this.locations.ensureLoaded();
    this.locationId = this.session.currentLocationId();
    void this.load(0);
  }

  protected async load(p: number): Promise<void> {
    this.error.set(null);
    try {
      const page = await firstValueFrom(this.api.rolls({ locationId: this.locationId, variantId: null, status: this.status || null, page: p }));
      await this.catalog.ensure(page.content.map((r) => r.variantId));
      this.page.set(page);
    } catch (e) {
      this.error.set(ApiError.from(e));
    }
  }

  protected async find(): Promise<void> {
    const b = this.barcode.trim();
    if (!b) {
      return;
    }
    this.error.set(null);
    try {
      const r = await firstValueFrom(this.api.roll(b));
      await this.catalog.ensure([r.variantId]);
      this.found.set(r);
    } catch (e) {
      this.found.set(null);
      this.error.set(ApiError.from(e));
    }
  }
}
