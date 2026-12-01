import { ChangeDetectionStrategy, Component, OnInit, computed, inject, input, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import {
  ApiError, ErrorBanner, InrPipe, LocationsService, PageHeader, QtyPipe, SessionService, StatusBadge, ToastService, TreDatePipe, TreDateTimePipe, uuid,
} from '@tre/platform';
import { firstValueFrom } from 'rxjs';
import { InventoryApi, TransferOrderDetail, TransferOrderLine } from '../../api/inventory-api';

interface DispatchDraft { line: TransferOrderLine; quantity: number | null; rolls: string[]; scan: string }

/**
 * A transfer order and its dispatches. Dispatch moves stock from the source into the transit location under a
 * delivery challan; piece goods by quantity, fabric as whole scanned rolls. Posting is idempotent.
 */
@Component({
  selector: 'inventory-transfer-order-page',
  imports: [FormsModule, RouterLink, ErrorBanner, InrPipe, PageHeader, QtyPipe, StatusBadge, TreDatePipe, TreDateTimePipe],
  templateUrl: './transfer-order-page.html',
  styleUrl: './transfer-order-page.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class TransferOrderPage implements OnInit {
  readonly id = input.required<string>();
  private readonly api = inject(InventoryApi);
  private readonly toast = inject(ToastService);
  private readonly router = inject(Router);
  private readonly session = inject(SessionService);
  protected readonly locations = inject(LocationsService);

  protected readonly detail = signal<TransferOrderDetail | null>(null);
  protected readonly drafts = signal<DispatchDraft[]>([]);
  protected readonly error = signal<ApiError | null>(null);
  protected readonly busy = signal(false);
  protected vehicleNo = '';
  protected carrierName = '';
  protected packageCount: number | null = null;
  private key = uuid();

  protected readonly canDispatch = computed(() => ['APPROVED', 'PICKING', 'PARTIALLY_DISPATCHED'].includes(this.detail()?.order.status ?? '')
    && this.session.has('TRANSFER_DISPATCH'));

  ngOnInit(): void {
    void this.locations.ensureLoaded();
    void this.load();
  }

  private async load(): Promise<void> {
    try {
      this.set(await firstValueFrom(this.api.order(Number(this.id()))));
    } catch (e) {
      this.error.set(ApiError.from(e));
    }
  }

  private set(d: TransferOrderDetail): void {
    this.detail.set(d);
    this.drafts.set(d.lines.filter((l) => this.open(l) > 0).map((line) => ({ line, quantity: null, rolls: [], scan: '' })));
  }

  protected open(l: TransferOrderLine): number {
    return Math.max(0, l.orderedQty - l.dispatchedQty - l.shortClosedQty);
  }

  protected isRoll(d: DispatchDraft): boolean {
    return d.line.trackingType === 'ROLL';
  }

  protected addRoll(d: DispatchDraft): void {
    const code = d.scan.trim().toUpperCase();
    if (code && !d.rolls.includes(code)) {
      d.rolls = [...d.rolls, code];
    }
    d.scan = '';
    this.drafts.update((x) => [...x]);
  }

  protected removeRoll(d: DispatchDraft, code: string): void {
    d.rolls = d.rolls.filter((r) => r !== code);
    this.drafts.update((x) => [...x]);
  }

  private chosen(): DispatchDraft[] {
    return this.drafts().filter((d) => (this.isRoll(d) ? d.rolls.length > 0 : (d.quantity ?? 0) > 0));
  }

  protected ready(): boolean {
    return this.chosen().length > 0 && this.chosen().every((d) => this.isRoll(d) || (d.quantity ?? 0) <= this.open(d.line));
  }

  protected async dispatch(): Promise<void> {
    const o = this.detail();
    if (!o || !this.ready() || this.busy()) {
      return;
    }
    this.busy.set(true);
    this.error.set(null);
    try {
      const disp = await firstValueFrom(this.api.dispatch(this.key, o.order.id, {
        version: o.order.version, vehicleNo: this.vehicleNo.trim() || null, carrierName: this.carrierName.trim() || null, packageCount: this.packageCount,
        lines: this.chosen().map((d) => ({ transferOrderLineId: d.line.id, quantity: this.isRoll(d) ? null : d.quantity, rollBarcodes: this.isRoll(d) ? d.rolls : null })),
      }));
      this.toast.success(`Dispatched on challan ${disp.dispatchNumber}.`);
      this.key = uuid();
      void this.router.navigate(['/inventory/transfers/dispatches', disp.id]);
    } catch (e) {
      this.error.set(ApiError.from(e));
    } finally {
      this.busy.set(false);
    }
  }
}
