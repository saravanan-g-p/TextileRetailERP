import { ChangeDetectionStrategy, Component, OnInit, computed, inject, input, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import {
  ApiError, CatalogLookupService, ErrorBanner, InrPipe, LocationsService, PageHeader, QtyPipe, ReasonCode, ReasonCodesService,
  SessionService, StatusBadge, ToastService, TreDatePipe, TreDateTimePipe, uuid,
} from '@tre/platform';
import { firstValueFrom } from 'rxjs';
import { GrnDetail, GrnLine, PurchaseApi, QcLineInput, Roll } from '../../api/purchase-api';

/** One QC decision: a whole roll (accept or reject), or a piece line split into accepted and rejected. */
interface QcRow { line: GrnLine; roll: Roll | null; inspected: number; accepted: number | null; rejected: number | null; reason: string }

/**
 * A goods receipt: lines, rolls with their barcodes, stock posting state, and the QC inspection of lines held in QC.
 * QC is posted once for the whole receipt; accepted stock moves to SALEABLE and rejected to REJECTED.
 */
@Component({
  selector: 'purchase-receipt-detail-page',
  imports: [FormsModule, RouterLink, ErrorBanner, InrPipe, PageHeader, QtyPipe, StatusBadge, TreDatePipe, TreDateTimePipe],
  templateUrl: './receipt-detail-page.html',
  styleUrl: './receipt-detail-page.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class ReceiptDetailPage implements OnInit {
  readonly id = input.required<string>();
  private readonly api = inject(PurchaseApi);
  private readonly toast = inject(ToastService);
  private readonly reasons = inject(ReasonCodesService);
  private readonly session = inject(SessionService);
  protected readonly catalog = inject(CatalogLookupService);
  protected readonly locations = inject(LocationsService);

  protected readonly detail = signal<GrnDetail | null>(null);
  protected readonly error = signal<ApiError | null>(null);
  protected readonly busy = signal(false);
  protected readonly rejectReasons = signal<ReasonCode[]>([]);
  protected readonly qcRows = signal<QcRow[]>([]);
  protected qcRemarks = '';
  private qcKey = uuid();

  protected readonly qcOpen = computed(() => {
    const d = this.detail();
    return !!d && d.grn.qcStatus === 'PENDING' && d.grn.stockStatus === 'POSTED' && this.session.has('PURCHASE_QC_POST');
  });

  ngOnInit(): void {
    void this.locations.ensureLoaded();
    void this.reasons.group('QC_REJECT').then((r) => this.rejectReasons.set(r)).catch(() => undefined);
    void this.load();
  }

  protected async load(): Promise<void> {
    try {
      const d = await firstValueFrom(this.api.grn(Number(this.id())));
      await this.catalog.ensure(d.lines.map((l) => l.variantId));
      this.set(d);
    } catch (e) {
      this.error.set(ApiError.from(e));
    }
  }

  private set(d: GrnDetail): void {
    this.detail.set(d);
    const rows: QcRow[] = [];
    for (const line of d.lines.filter((l) => l.targetZone === 'QC_HOLD')) {
      const rolls = d.rolls.filter((r) => r.goodsReceiptLineId === line.id);
      if (rolls.length) {
        rolls.forEach((roll) => rows.push({ line, roll, inspected: roll.measuredLength, accepted: roll.measuredLength, rejected: 0, reason: '' }));
      } else {
        rows.push({ line, roll: null, inspected: line.receivedStockQty, accepted: line.receivedStockQty, rejected: 0, reason: '' });
      }
    }
    this.qcRows.set(rows);
  }

  protected rollsOf(line: GrnLine): Roll[] {
    return this.detail()?.rolls.filter((r) => r.goodsReceiptLineId === line.id) ?? [];
  }

  /** Rolls are accepted or rejected whole. */
  protected setRoll(row: QcRow, accept: boolean): void {
    row.accepted = accept ? row.inspected : 0;
    row.rejected = accept ? 0 : row.inspected;
    this.qcRows.update((r) => [...r]);
  }

  /** Piece lines: rejected follows from accepted. */
  protected acceptedChanged(row: QcRow): void {
    row.rejected = Math.max(0, Math.round((row.inspected - (row.accepted ?? 0)) * 1000) / 1000);
    this.qcRows.update((r) => [...r]);
  }

  protected qcValid(): boolean {
    return this.qcRows().every((r) => r.accepted !== null && r.accepted >= 0 && r.accepted <= r.inspected
      && ((r.rejected ?? 0) === 0 || !!r.reason));
  }

  protected async postQc(): Promise<void> {
    const d = this.detail();
    if (!d || !this.qcValid() || this.busy()) {
      return;
    }
    this.busy.set(true);
    this.error.set(null);
    try {
      const lines: QcLineInput[] = this.qcRows().map((r) => ({
        goodsReceiptLineId: r.line.id, rollBarcode: r.roll?.rollBarcode ?? null, inspectedQty: r.inspected,
        acceptedQty: r.accepted ?? 0, rejectedQty: r.rejected ?? 0, rejectReasonCode: (r.rejected ?? 0) > 0 ? r.reason : null,
      }));
      const res = await firstValueFrom(this.api.qc(this.qcKey, d.grn.id, { lines, remarks: this.qcRemarks.trim() || null, version: d.grn.version }));
      this.toast.success(`QC ${res.qcNumber} posted.`);
      this.qcKey = uuid();
      this.set(res.grn);
    } catch (e) {
      this.error.set(ApiError.from(e));
    } finally {
      this.busy.set(false);
    }
  }

  protected async resend(): Promise<void> {
    const d = this.detail();
    if (!d) {
      return;
    }
    try {
      this.set(await firstValueFrom(this.api.resend(d.grn.id)));
      this.toast.info('Sent to inventory again. Refresh in a few seconds.');
    } catch (e) {
      this.error.set(ApiError.from(e));
    }
  }
}
