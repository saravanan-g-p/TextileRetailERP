import { ChangeDetectionStrategy, Component, OnInit, computed, inject, input, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import { ApiError, ErrorBanner, LocationsService, PageHeader, QtyPipe, SessionService, StatusBadge, ToastService, TreDatePipe, TreDateTimePipe } from '@tre/platform';
import { Observable, firstValueFrom } from 'rxjs';
import { InventoryApi, TransferRequestDetail } from '../../api/inventory-api';

/**
 * A stock request. The supplying location approves line by line (0 refuses a line), which creates the transfer order;
 * the requester cannot approve their own request (segregation of duties, enforced by the service and the database).
 */
@Component({
  selector: 'inventory-transfer-request-page',
  imports: [FormsModule, RouterLink, ErrorBanner, PageHeader, QtyPipe, StatusBadge, TreDatePipe, TreDateTimePipe],
  templateUrl: './transfer-request-page.html',
  styleUrl: './transfer-request-page.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class TransferRequestPage implements OnInit {
  readonly id = input.required<string>();
  private readonly api = inject(InventoryApi);
  private readonly toast = inject(ToastService);
  private readonly router = inject(Router);
  protected readonly locations = inject(LocationsService);
  private readonly session = inject(SessionService);

  protected readonly detail = signal<TransferRequestDetail | null>(null);
  protected readonly error = signal<ApiError | null>(null);
  protected readonly busy = signal(false);
  protected approved: Record<number, number | null> = {};
  protected expectedArrivalDate = '';
  protected rejectReason = '';

  protected readonly canDecide = computed(() => {
    const d = this.detail();
    return !!d && d.request.status === 'SUBMITTED' && this.session.has('TRANSFER_APPROVE')
      && d.request.createdBy !== this.session.user()?.username;
  });
  protected readonly canCancel = computed(() => this.detail()?.request.status === 'SUBMITTED' && this.session.has('TRANSFER_REQUEST'));

  ngOnInit(): void {
    void this.locations.ensureLoaded();
    void this.load();
  }

  private async load(): Promise<void> {
    try {
      this.set(await firstValueFrom(this.api.request(Number(this.id()))));
    } catch (e) {
      this.error.set(ApiError.from(e));
    }
  }

  private set(d: TransferRequestDetail): void {
    this.detail.set(d);
    this.approved = Object.fromEntries(d.lines.map((l) => [l.id, l.approvedQty ?? l.requestedQty]));
  }

  private async act(call: (d: TransferRequestDetail) => Observable<TransferRequestDetail>, done: string): Promise<void> {
    const d = this.detail();
    if (!d || this.busy()) {
      return;
    }
    this.busy.set(true);
    this.error.set(null);
    try {
      this.set(await firstValueFrom(call(d)));
      this.toast.success(done);
    } catch (e) {
      this.error.set(ApiError.from(e));
    } finally {
      this.busy.set(false);
    }
  }

  protected approve(): Promise<void> {
    return this.act((d) => this.api.approveRequest(d.request.id, {
      version: d.request.version, expectedArrivalDate: this.expectedArrivalDate || null,
      lines: d.lines.map((l) => ({ lineId: l.id, approvedQty: this.approved[l.id] ?? 0 })),
    }), 'Approved. A transfer order was created for dispatch.');
  }

  protected reject(): Promise<void> {
    if (!this.rejectReason.trim()) {
      return Promise.resolve();
    }
    return this.act((d) => this.api.rejectRequest(d.request.id, d.request.version, this.rejectReason.trim()), 'Request rejected.');
  }

  protected cancel(): Promise<void> {
    return this.act((d) => this.api.cancelRequest(d.request.id, d.request.version), 'Request cancelled.');
  }

  protected openOrder(id: number): void {
    void this.router.navigate(['/inventory/transfers/orders', id]);
  }
}
