import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import {
  ApiError, CatalogLookupService, ErrorBanner, InrPipe, ItemPicker, ItemRef, LocationsService, Page, PageHeader, QtyPipe, SessionService,
  TreDateTimePipe,
} from '@tre/platform';
import { firstValueFrom } from 'rxjs';
import { BalanceRow, InventoryApi, ValuationRow, ZONES } from '../../api/inventory-api';

/** Stock on hand by location and zone (available = on hand - reserved by open POS bills and transfers), and its value at average cost. */
@Component({
  selector: 'inventory-stock-page',
  imports: [FormsModule, ErrorBanner, InrPipe, ItemPicker, PageHeader, QtyPipe, TreDateTimePipe],
  templateUrl: './stock-page.html',
  styleUrl: './stock-page.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class StockPage implements OnInit {
  private readonly api = inject(InventoryApi);
  protected readonly catalog = inject(CatalogLookupService);
  protected readonly locations = inject(LocationsService);
  private readonly session = inject(SessionService);

  protected readonly zones = ZONES;
  protected view: 'balances' | 'value' = 'balances';
  protected locationId: number | null = null;
  protected zone = '';
  protected includeZero = false;
  protected readonly item = signal<ItemRef | null>(null);
  protected readonly balances = signal<Page<BalanceRow> | null>(null);
  protected readonly valuation = signal<Page<ValuationRow> | null>(null);
  protected readonly error = signal<ApiError | null>(null);

  ngOnInit(): void {
    void this.locations.ensureLoaded();
    this.locationId = this.session.currentLocationId();
    void this.load(0);
  }

  protected pick(item: ItemRef): void {
    this.item.set(item);
    void this.load(0);
  }

  protected clearItem(): void {
    this.item.set(null);
    void this.load(0);
  }

  protected async load(p: number): Promise<void> {
    this.error.set(null);
    try {
      if (this.view === 'balances') {
        const page = await firstValueFrom(this.api.balances({
          locationId: this.locationId, variantId: this.item()?.variantId ?? null, zone: this.zone || null, includeZero: this.includeZero, page: p,
        }));
        await this.catalog.ensure(page.content.map((r) => r.variantId));
        this.balances.set(page);
      } else {
        const page = await firstValueFrom(this.api.valuation(this.locationId, p));
        await this.catalog.ensure(page.content.map((r) => r.variantId));
        this.valuation.set(page);
      }
    } catch (e) {
      this.error.set(ApiError.from(e));
    }
  }

  protected name(id: number): string {
    return this.catalog.get(id)?.productName ?? '';
  }
}
