import { ChangeDetectionStrategy, Component, OnInit, inject, input, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import {
  ApiError, CatalogLookupService, ErrorBanner, ItemRef, LocationsService, PageHeader, QtyPipe, todayInKolkata, uuid,
} from '@tre/platform';
import { firstValueFrom } from 'rxjs';
import { OrderDetail, OrderLine, PurchaseApi, RollInput } from '../../api/purchase-api';

interface RollDraft { vendorRollRef: string; labelledLength: number | null; measuredLength: number | null; widthCm: number | null; remarks: string }
interface ReceiveLine { line: OrderLine; item: ItemRef | undefined; open: number; qty: number | null; rolls: RollDraft[] }

/**
 * Receive goods against an approved purchase order. Piece goods are counted; roll fabric is entered roll by roll with
 * the labelled and measured length (each roll gets a barcode). Posting is idempotent: a retry after a network error
 * returns the same receipt instead of receiving twice.
 */
@Component({
  selector: 'purchase-receipt-new-page',
  imports: [FormsModule, RouterLink, ErrorBanner, PageHeader, QtyPipe],
  templateUrl: './receipt-new-page.html',
  styleUrl: './receipt-new-page.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class ReceiptNewPage implements OnInit {
  /** Purchase order id from ?po= */
  readonly po = input<string>();
  private readonly api = inject(PurchaseApi);
  private readonly router = inject(Router);
  private readonly catalog = inject(CatalogLookupService);
  protected readonly locations = inject(LocationsService);

  protected readonly order = signal<OrderDetail | null>(null);
  protected readonly lines = signal<ReceiveLine[]>([]);
  protected readonly error = signal<ApiError | null>(null);
  protected readonly busy = signal(false);
  private readonly idempotencyKey = uuid();

  protected receivedDate = todayInKolkata();
  protected vendorChallanNo = '';
  protected vendorChallanDate = '';
  protected vendorInvoiceNo = '';
  protected vehicleNo = '';

  async ngOnInit(): Promise<void> {
    void this.locations.ensureLoaded();
    const id = Number(this.po());
    if (!id) {
      this.error.set(new ApiError(0, 'CLIENT', 'Open an approved purchase order and choose Receive goods.', {}, [], null));
      return;
    }
    try {
      const d = await firstValueFrom(this.api.order(id));
      await this.catalog.ensure(d.lines.map((l) => l.variantId));
      this.order.set(d);
      this.lines.set(d.lines
        .filter((l) => l.status === 'OPEN' || l.status === 'PARTIALLY_RECEIVED')
        .map((l) => ({
          line: l, item: this.catalog.get(l.variantId), qty: null, rolls: [],
          open: Math.max(0, l.stockQty - l.receivedStockQty - l.shortClosedStockQty),
        })));
    } catch (e) {
      this.error.set(ApiError.from(e));
    }
  }

  protected isRoll(r: ReceiveLine): boolean {
    return r.item?.trackingType === 'ROLL';
  }

  protected addRoll(r: ReceiveLine): void {
    r.rolls = [...r.rolls, { vendorRollRef: '', labelledLength: null, measuredLength: null, widthCm: null, remarks: '' }];
    this.lines.update((ls) => [...ls]);
  }

  protected removeRoll(r: ReceiveLine, i: number): void {
    r.rolls = r.rolls.filter((_, j) => j !== i);
    this.lines.update((ls) => [...ls]);
  }

  protected rollTotal(r: ReceiveLine): number {
    return r.rolls.reduce((s, x) => s + (x.measuredLength ?? 0), 0);
  }

  private entered(r: ReceiveLine): boolean {
    return this.isRoll(r) ? r.rolls.length > 0 : (r.qty ?? 0) > 0;
  }

  protected ready(): boolean {
    const ls = this.lines().filter((r) => this.entered(r));
    return ls.length > 0 && ls.every((r) => !this.isRoll(r)
      || r.rolls.every((x) => (x.labelledLength ?? 0) > 0 && (x.measuredLength ?? 0) > 0));
  }

  protected async post(): Promise<void> {
    const d = this.order();
    if (!d || !this.ready() || this.busy()) {
      return;
    }
    this.busy.set(true);
    this.error.set(null);
    try {
      const g = await firstValueFrom(this.api.postGrn(this.idempotencyKey, {
        purchaseOrderId: d.order.id, locationId: d.order.shipToLocationId, receivedDate: this.receivedDate || null,
        vendorChallanNo: this.vendorChallanNo.trim() || null, vendorChallanDate: this.vendorChallanDate || null,
        vendorInvoiceNo: this.vendorInvoiceNo.trim() || null, vehicleNo: this.vehicleNo.trim() || null,
        lines: this.lines().filter((r) => this.entered(r)).map((r) => ({
          purchaseOrderLineId: r.line.id,
          receivedTxnQty: this.isRoll(r) ? null : r.qty,
          rolls: this.isRoll(r) ? r.rolls.map((x): RollInput => ({
            vendorRollRef: x.vendorRollRef.trim() || null, labelledLength: x.labelledLength!, measuredLength: x.measuredLength!,
            widthCm: x.widthCm, remarks: x.remarks.trim() || null,
          })) : null,
        })),
      }));
      void this.router.navigate(['/purchase/receipts', g.grn.id]);
    } catch (e) {
      this.error.set(ApiError.from(e));
    } finally {
      this.busy.set(false);
    }
  }
}
