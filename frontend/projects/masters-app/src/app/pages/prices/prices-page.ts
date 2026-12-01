import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import {
  ApiError, ErrorBanner, IfPermissionDirective, InrPipe, ItemPicker, ItemRef, LocationsService, PageHeader, SessionService, ToastService,
  TreDateTimePipe,
} from '@tre/platform';
import { firstValueFrom } from 'rxjs';
import { EffectivePrice, MastersApi, PriceItem } from '../../api/masters-api';

/**
 * Selling price per item: the organisation-wide price and branch overrides, effective-dated (a new price closes the
 * previous one). Prices are tax-inclusive; the catalog warns when a price falls in a GST value-slab gap (BR-TAX-09,
 * provisional rule pending CA confirmation).
 */
@Component({
  selector: 'masters-prices-page',
  imports: [FormsModule, ErrorBanner, IfPermissionDirective, InrPipe, ItemPicker, PageHeader, TreDateTimePipe],
  templateUrl: './prices-page.html',
  styleUrl: './prices-page.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class PricesPage {
  private readonly api = inject(MastersApi);
  private readonly toast = inject(ToastService);
  protected readonly locations = inject(LocationsService);
  protected readonly session = inject(SessionService);

  protected readonly item = signal<ItemRef | null>(null);
  protected readonly orgPrice = signal<EffectivePrice | null>(null);
  protected readonly branchPrice = signal<EffectivePrice | null>(null);
  protected readonly history = signal<PriceItem[]>([]);
  protected readonly error = signal<ApiError | null>(null);
  protected readonly warning = signal<string | null>(null);
  protected readonly busy = signal(false);

  protected viewLocationId: number | null = null;
  protected scopeLocationId = 0;
  protected sellingPrice: number | null = null;
  protected remnantPrice: number | null = null;
  protected effectiveFrom = '';
  protected reason = '';

  constructor() {
    void this.locations.ensureLoaded();
    this.viewLocationId = this.session.currentLocationId();
  }

  protected async pick(item: ItemRef): Promise<void> {
    this.item.set(item);
    this.warning.set(null);
    this.sellingPrice = null;
    this.remnantPrice = null;
    await this.refresh();
  }

  protected async refresh(): Promise<void> {
    const item = this.item();
    if (!item) {
      return;
    }
    this.error.set(null);
    try {
      const [org, hist] = await Promise.all([
        firstValueFrom(this.api.effectivePrices([item.variantId], 0)),
        firstValueFrom(this.api.priceHistory(item.variantId)),
      ]);
      this.orgPrice.set(org.prices[0] ?? null);
      this.history.set(hist);
      if (this.viewLocationId) {
        const br = await firstValueFrom(this.api.effectivePrices([item.variantId], this.viewLocationId));
        this.branchPrice.set(br.prices[0] ?? null);
      } else {
        this.branchPrice.set(null);
      }
    } catch (e) {
      this.error.set(ApiError.from(e));
    }
  }

  protected exceedsMrp(): boolean {
    const mrp = this.item()?.mrp;
    return !!mrp && !!this.sellingPrice && this.sellingPrice > mrp;
  }

  protected async save(): Promise<void> {
    const item = this.item();
    if (!item || !this.sellingPrice || this.exceedsMrp()) {
      return;
    }
    this.busy.set(true);
    this.error.set(null);
    try {
      // datetime-local is Indian time; the API takes UTC.
      const from = this.effectiveFrom ? new Date(this.effectiveFrom).toISOString().slice(0, 19) : null;
      const r = await firstValueFrom(this.api.setPrice({
        variantId: item.variantId, locationId: this.scopeLocationId, sellingPrice: this.sellingPrice,
        remnantPrice: item.trackingType === 'ROLL' ? this.remnantPrice : null, effectiveFrom: from, changeReason: this.reason.trim() || null,
      }));
      this.warning.set(r.gapWarning);
      this.toast.success(`Price saved for ${item.skuCode}.`);
      this.reason = '';
      await this.refresh();
    } catch (e) {
      this.error.set(ApiError.from(e));
    } finally {
      this.busy.set(false);
    }
  }
}
