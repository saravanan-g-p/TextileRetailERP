import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import {
  ApiError, CatalogLookupService, ErrorBanner, InrPipe, ItemPicker, ItemRef, LocationsService, Page, PageHeader, QtyPipe, SessionService,
  TreDatePipe, todayInKolkata,
} from '@tre/platform';
import { firstValueFrom } from 'rxjs';
import { InventoryApi, LedgerRow } from '../../api/inventory-api';

/** The stock ledger: every movement, insert-only, with the document that caused it. Corrections appear as reversals. */
@Component({
  selector: 'inventory-ledger-page',
  imports: [FormsModule, ErrorBanner, InrPipe, ItemPicker, PageHeader, QtyPipe, TreDatePipe],
  templateUrl: './ledger-page.html',
  styleUrl: './ledger-page.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class LedgerPage implements OnInit {
  private readonly api = inject(InventoryApi);
  protected readonly catalog = inject(CatalogLookupService);
  protected readonly locations = inject(LocationsService);
  private readonly session = inject(SessionService);

  protected locationId: number | null = null;
  protected docType = '';
  protected from = '';
  protected to = todayInKolkata();
  protected readonly item = signal<ItemRef | null>(null);
  protected readonly page = signal<Page<LedgerRow> | null>(null);
  protected readonly error = signal<ApiError | null>(null);
  protected readonly docTypes = ['GRN', 'QC', 'SALES_INVOICE', 'SALES_RETURN', 'SALES_INVOICE_VOID', 'TRANSFER_DISPATCH', 'TRANSFER_RECEIPT', 'TRANSFER_DISCREPANCY', 'STOCK_ADJUSTMENT', 'REVERSAL'];

  ngOnInit(): void {
    void this.locations.ensureLoaded();
    this.locationId = this.session.currentLocationId();
    const d = new Date(Date.now() - 6 * 86400000);
    this.from = new Intl.DateTimeFormat('en-CA', { timeZone: 'Asia/Kolkata' }).format(d);
    void this.load(0);
  }

  protected pick(i: ItemRef): void {
    this.item.set(i);
    void this.load(0);
  }

  protected clearItem(): void {
    this.item.set(null);
    void this.load(0);
  }

  protected async load(p: number): Promise<void> {
    this.error.set(null);
    try {
      const page = await firstValueFrom(this.api.ledger({
        locationId: this.locationId, variantId: this.item()?.variantId ?? null, sourceDocType: this.docType || null,
        from: this.from || null, to: this.to || null, page: p,
      }));
      await this.catalog.ensure(page.content.map((r) => r.variantId));
      this.page.set(page);
    } catch (e) {
      this.error.set(ApiError.from(e));
    }
  }

  protected where(loc: number | null, zone: string | null): string {
    return loc === null ? '' : `${this.locations.byId().get(loc)?.code ?? '#' + loc}${zone ? ' · ' + zone.toLowerCase() : ''}`;
  }
}
