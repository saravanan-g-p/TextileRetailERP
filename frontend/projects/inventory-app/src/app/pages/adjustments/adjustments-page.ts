import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import {
  ApiError, ErrorBanner, IfPermissionDirective, InrPipe, ItemPicker, ItemRef, LocationsService, Page, PageHeader, QtyPipe, ReasonCode,
  ReasonCodesService, SessionService, StatusBadge, ToastService, TreDateTimePipe,
} from '@tre/platform';
import { firstValueFrom } from 'rxjs';
import { ADJUSTABLE_ZONES, Adjustment, AdjustmentDetail, InventoryApi } from '../../api/inventory-api';

interface DraftLine { item: ItemRef; zone: string; direction: 'IN' | 'OUT'; quantity: number | null; unitCost: number | null; rollBarcode: string }

/**
 * Stock adjustments: requested with a mandatory reason, posted only after a different user approves (maker-checker).
 * OUT lines are valued at average cost; IN lines may carry a unit cost (otherwise average cost is used).
 */
@Component({
  selector: 'inventory-adjustments-page',
  imports: [FormsModule, ErrorBanner, IfPermissionDirective, InrPipe, ItemPicker, PageHeader, QtyPipe, StatusBadge, TreDateTimePipe],
  templateUrl: './adjustments-page.html',
  styleUrl: './adjustments-page.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class AdjustmentsPage implements OnInit {
  private readonly api = inject(InventoryApi);
  private readonly toast = inject(ToastService);
  private readonly reasons = inject(ReasonCodesService);
  protected readonly session = inject(SessionService);
  protected readonly locations = inject(LocationsService);

  protected readonly zones = ADJUSTABLE_ZONES;
  protected status = 'PENDING_APPROVAL';
  protected readonly page = signal<Page<Adjustment> | null>(null);
  protected readonly detail = signal<AdjustmentDetail | null>(null);
  protected readonly reasonCodes = signal<ReasonCode[]>([]);
  protected readonly error = signal<ApiError | null>(null);
  protected readonly busy = signal(false);
  protected readonly creating = signal(false);
  protected comment = '';

  protected locationId: number | null = null;
  protected reasonCode = '';
  protected reasonText = '';
  protected readonly lines = signal<DraftLine[]>([]);

  ngOnInit(): void {
    void this.locations.ensureLoaded();
    this.locationId = this.session.currentLocationId();
    void this.reasons.group('ADJUSTMENT').then((r) => this.reasonCodes.set(r)).catch(() => undefined);
    void this.load(0);
  }

  protected async load(p: number): Promise<void> {
    try {
      this.page.set(await firstValueFrom(this.api.adjustments(null, this.status || null, p)));
    } catch (e) {
      this.error.set(ApiError.from(e));
    }
  }

  protected async open(a: Adjustment): Promise<void> {
    try {
      this.detail.set(await firstValueFrom(this.api.adjustment(a.id)));
      this.comment = '';
    } catch (e) {
      this.error.set(ApiError.from(e));
    }
  }

  protected add(item: ItemRef): void {
    this.lines.update((ls) => [...ls, { item, zone: 'SALEABLE', direction: 'OUT', quantity: null, unitCost: null, rollBarcode: '' }]);
  }

  protected remove(i: number): void {
    this.lines.update((ls) => ls.filter((_, j) => j !== i));
  }

  protected ready(): boolean {
    const needsText = this.reasonCodes().find((r) => r.code === this.reasonCode)?.requiresText ?? false;
    return !!this.locationId && !!this.reasonCode && (!needsText || !!this.reasonText.trim()) && this.lines().length > 0
      && this.lines().every((l) => (l.quantity ?? 0) > 0 && (l.item.trackingType !== 'ROLL' || !!l.rollBarcode.trim()));
  }

  protected async create(): Promise<void> {
    if (!this.ready() || this.busy()) {
      return;
    }
    this.busy.set(true);
    this.error.set(null);
    try {
      const d = await firstValueFrom(this.api.createAdjustment({
        locationId: this.locationId!, reasonCode: this.reasonCode, reasonText: this.reasonText.trim() || null,
        lines: this.lines().map((l) => ({
          variantId: l.item.variantId, zone: l.zone, direction: l.direction, quantity: l.quantity!,
          unitCost: l.direction === 'IN' ? l.unitCost : null, rollBarcode: l.rollBarcode.trim() || null,
        })),
      }));
      this.toast.success(`Adjustment ${d.adjustment.adjustmentNumber} sent for approval.`);
      this.lines.set([]);
      this.reasonText = '';
      this.creating.set(false);
      this.detail.set(d);
      await this.load(0);
    } catch (e) {
      this.error.set(ApiError.from(e));
    } finally {
      this.busy.set(false);
    }
  }

  protected async decide(approve: boolean): Promise<void> {
    const d = this.detail();
    if (!d || this.busy()) {
      return;
    }
    this.busy.set(true);
    this.error.set(null);
    try {
      const c = this.comment.trim() || null;
      const res = await firstValueFrom(approve ? this.api.approveAdjustment(d.adjustment.id, d.adjustment.version, c)
        : this.api.rejectAdjustment(d.adjustment.id, d.adjustment.version, c));
      this.detail.set(res);
      this.toast.success(approve ? 'Approved and posted to stock.' : 'Rejected.');
      await this.load(this.page()?.page ?? 0);
    } catch (e) {
      this.error.set(ApiError.from(e));
    } finally {
      this.busy.set(false);
    }
  }
}
