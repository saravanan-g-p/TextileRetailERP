import { ChangeDetectionStrategy, Component, OnInit, computed, inject, input, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import {
  ApiError, CatalogLookupService, ErrorBanner, InrPipe, LocationsService, PageHeader, QtyPipe, ReasonCode, ReasonCodesService,
  SessionService, StatusBadge, ToastService, TreDatePipe, TreDateTimePipe,
} from '@tre/platform';
import { Observable, firstValueFrom } from 'rxjs';
import { OrderDetail, PurchaseApi } from '../../api/purchase-api';

/** One purchase order: lines with GST, approval trail, and the actions the user's role allows in its current status. */
@Component({
  selector: 'purchase-order-detail-page',
  imports: [FormsModule, RouterLink, ErrorBanner, InrPipe, PageHeader, QtyPipe, StatusBadge, TreDatePipe, TreDateTimePipe],
  templateUrl: './order-detail-page.html',
  styleUrl: './order-detail-page.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class OrderDetailPage implements OnInit {
  readonly id = input.required<string>();
  private readonly api = inject(PurchaseApi);
  private readonly toast = inject(ToastService);
  private readonly router = inject(Router);
  private readonly reasons = inject(ReasonCodesService);
  protected readonly catalog = inject(CatalogLookupService);
  protected readonly locations = inject(LocationsService);
  protected readonly session = inject(SessionService);

  protected readonly detail = signal<OrderDetail | null>(null);
  protected readonly error = signal<ApiError | null>(null);
  protected readonly busy = signal(false);
  protected readonly cancelReasons = signal<ReasonCode[]>([]);
  protected comment = '';
  protected cancelReason = '';

  protected readonly status = computed(() => this.detail()?.order.status ?? '');
  protected readonly canSubmit = computed(() => this.status() === 'DRAFT' && this.session.has('PURCHASE_PO_CREATE'));
  protected readonly canDecide = computed(() => this.status() === 'PENDING_APPROVAL' && this.session.has('PURCHASE_PO_APPROVE'));
  protected readonly canCancel = computed(() => ['DRAFT', 'PENDING_APPROVAL', 'APPROVED'].includes(this.status())
    && this.session.hasAny(['PURCHASE_PO_CREATE', 'PURCHASE_PO_CANCEL']));
  protected readonly canReceive = computed(() => ['APPROVED', 'PARTIALLY_RECEIVED'].includes(this.status()) && this.session.has('PURCHASE_GRN_POST'));

  ngOnInit(): void {
    void this.locations.ensureLoaded();
    void this.reasons.group('PO_CANCEL').then((r) => this.cancelReasons.set(r)).catch(() => undefined);
    void this.load();
  }

  private async load(): Promise<void> {
    try {
      const d = await firstValueFrom(this.api.order(Number(this.id())));
      await this.catalog.ensure(d.lines.map((l) => l.variantId));
      this.detail.set(d);
    } catch (e) {
      this.error.set(ApiError.from(e));
    }
  }

  private async act(call: (d: OrderDetail) => Observable<OrderDetail>, done: string): Promise<void> {
    const d = this.detail();
    if (!d || this.busy()) {
      return;
    }
    this.busy.set(true);
    this.error.set(null);
    try {
      this.detail.set(await firstValueFrom(call(d)));
      this.comment = '';
      this.toast.success(done);
    } catch (e) {
      this.error.set(ApiError.from(e));
    } finally {
      this.busy.set(false);
    }
  }

  protected submit(): Promise<void> {
    return this.act((d) => this.api.submit(d.order.id, d.order.version, this.comment.trim() || null), 'Sent for approval.');
  }

  protected approve(): Promise<void> {
    return this.act((d) => this.api.approve(d.order.id, d.order.version, this.comment.trim() || null), 'Approved.');
  }

  protected reject(): Promise<void> {
    if (!this.comment.trim()) {
      this.toast.error('Give a reason for rejecting.');
      return Promise.resolve();
    }
    return this.act((d) => this.api.reject(d.order.id, d.order.version, this.comment.trim()), 'Rejected.');
  }

  protected cancel(): Promise<void> {
    if (!this.cancelReason) {
      return Promise.resolve();
    }
    return this.act((d) => this.api.cancel(d.order.id, d.order.version, this.cancelReason, this.comment.trim() || null), 'Order cancelled.');
  }

  protected receive(): void {
    void this.router.navigate(['/purchase/receipts/new'], { queryParams: { po: this.id() } });
  }
}
