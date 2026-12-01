import { ChangeDetectionStrategy, Component, OnInit, computed, inject, input, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import {
  ApiError, CatalogLookupService, ErrorBanner, InrPipe, LocationsService, PageHeader, QtyPipe, SessionService, StatusBadge, ToastService,
  TreDateTimePipe, uuid,
} from '@tre/platform';
import { firstValueFrom } from 'rxjs';
import { DispatchDetail, DispatchLine, InventoryApi } from '../../api/inventory-api';

interface ReceiveDraft { line: DispatchLine; good: number | null; damaged: number | null; excess: number | null }

/**
 * A delivery challan in transit, and its receipt at the destination. The receiver records good, damaged and excess
 * quantities per line; anything short, damaged or extra becomes a discrepancy for the controller to resolve.
 */
@Component({
  selector: 'inventory-dispatch-page',
  imports: [FormsModule, RouterLink, ErrorBanner, InrPipe, PageHeader, QtyPipe, StatusBadge, TreDateTimePipe],
  templateUrl: './dispatch-page.html',
  styleUrl: './dispatch-page.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class DispatchPage implements OnInit {
  readonly id = input.required<string>();
  private readonly api = inject(InventoryApi);
  private readonly toast = inject(ToastService);
  private readonly session = inject(SessionService);
  protected readonly catalog = inject(CatalogLookupService);
  protected readonly locations = inject(LocationsService);

  protected readonly detail = signal<DispatchDetail | null>(null);
  protected readonly drafts = signal<ReceiveDraft[]>([]);
  protected readonly error = signal<ApiError | null>(null);
  protected readonly busy = signal(false);
  protected remarks = '';
  private key = uuid();

  protected readonly canReceive = computed(() => this.detail()?.dispatch.status === 'IN_TRANSIT' && this.session.has('TRANSFER_RECEIVE'));

  ngOnInit(): void {
    void this.locations.ensureLoaded();
    void this.load();
  }

  private async load(): Promise<void> {
    try {
      const d = await firstValueFrom(this.api.dispatchDetail(Number(this.id())));
      await this.catalog.ensure(d.lines.map((l) => l.variantId));
      this.set(d);
    } catch (e) {
      this.error.set(ApiError.from(e));
    }
  }

  private set(d: DispatchDetail): void {
    this.detail.set(d);
    // Default: everything arrived in good condition; the receiver changes what differs.
    this.drafts.set(d.lines.map((line) => ({ line, good: line.quantity, damaged: 0, excess: 0 })));
  }

  protected short(r: ReceiveDraft): number {
    return Math.max(0, Math.round((r.line.quantity - (r.good ?? 0) - (r.damaged ?? 0)) * 1000) / 1000);
  }

  protected ready(): boolean {
    return this.drafts().every((r) => (r.good ?? -1) >= 0 && (r.damaged ?? 0) >= 0 && (r.excess ?? 0) >= 0
      && (r.good ?? 0) + (r.damaged ?? 0) <= r.line.quantity);
  }

  protected async receive(): Promise<void> {
    const d = this.detail();
    if (!d || !this.ready() || this.busy()) {
      return;
    }
    this.busy.set(true);
    this.error.set(null);
    try {
      const res = await firstValueFrom(this.api.receive(this.key, d.dispatch.id, {
        remarks: this.remarks.trim() || null,
        lines: this.drafts().map((r) => ({ dispatchLineId: r.line.id, receivedGoodQty: r.good ?? 0, receivedDamagedQty: r.damaged, excessQty: r.excess })),
      }));
      this.key = uuid();
      this.toast.success(res.dispatch.status === 'RECEIVED' ? 'Received in full.' : 'Received. Discrepancies were recorded for review.');
      this.set(res);
    } catch (e) {
      this.error.set(ApiError.from(e));
    } finally {
      this.busy.set(false);
    }
  }

  protected print(): void {
    window.print();
  }
}
