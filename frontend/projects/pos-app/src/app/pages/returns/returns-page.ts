import { ChangeDetectionStrategy, Component, OnInit, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ApiError, ErrorBanner, InrPipe, QtyPipe, StatusBadge, ToastService, TreDatePipe, uuid } from '@tre/platform';
import { firstValueFrom } from 'rxjs';
import { PosApi } from '../../api/pos-api';
import { ItemCondition, ReasonCode, ReturnDetail, ReturnQuote, ReturnRequest, ReturnableInvoice, SettlementMode } from '../../api/models';
import { OverrideDialog, OverrideNeed } from '../../shared/override-dialog/override-dialog';
import { overrideNeed } from '../../shared/override';
import { PosContext } from '../../shared/pos-context';
import { TerminalPicker } from '../../shared/terminal-picker/terminal-picker';

interface Pick {
  invoiceLineId: number;
  quantity: number | null;
  condition: ItemCondition;
}

/**
 * Customer return against an invoice: pick lines and quantities, see the value (quote), settle by refund or credit
 * note. Manager approvals (outside the window, large cash refund) come back as a 403 and are collected here, then the
 * same request is repeated with the token, under the same idempotency key.
 */
@Component({
  selector: 'pos-returns-page',
  imports: [FormsModule, ErrorBanner, InrPipe, QtyPipe, StatusBadge, TreDatePipe, OverrideDialog, TerminalPicker],
  templateUrl: './returns-page.html',
  styleUrl: './returns-page.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class ReturnsPage implements OnInit {
  protected readonly ctx = inject(PosContext);
  private readonly api = inject(PosApi);
  private readonly toast = inject(ToastService);

  protected invoiceNumber = '';
  protected readonly invoice = signal<ReturnableInvoice | null>(null);
  protected picks: Pick[] = [];
  protected settlementMode: SettlementMode = 'REFUND';
  protected refundMethod: 'CASH' | 'CARD' | 'UPI' = 'CASH';
  protected refundReference = '';
  protected reasonCode = '';
  protected readonly reasons = signal<ReasonCode[]>([]);
  protected readonly quote = signal<ReturnQuote | null>(null);
  protected readonly result = signal<ReturnDetail | null>(null);
  protected readonly busy = signal(false);
  protected readonly error = signal<ApiError | null>(null);
  protected readonly need = signal<OverrideNeed | null>(null);
  private key = uuid();
  private windowToken: string | null = null;
  private cashToken: string | null = null;

  protected readonly ready = computed(() => !!this.ctx.myShift());

  ngOnInit(): void {
    void firstValueFrom(this.api.reasonCodes('RETURN')).then((r) => {
      this.reasons.set(r);
      this.reasonCode ||= r[0]?.code ?? '';
    }).catch(() => this.reasons.set([]));
  }

  protected async find(): Promise<void> {
    const n = this.invoiceNumber.trim().toUpperCase();
    if (!n) {
      return;
    }
    this.reset();
    try {
      const inv = await firstValueFrom(this.api.returnable(n));
      this.invoice.set(inv);
      this.picks = inv.lines.map((l) => ({ invoiceLineId: l.invoiceLineId, quantity: null, condition: l.cutFabric ? 'DAMAGED' : 'RESALEABLE' }));
    } catch (e) {
      this.error.set(ApiError.from(e));
    }
  }

  protected request(): ReturnRequest | null {
    const inv = this.invoice();
    const terminalId = this.ctx.terminalId();
    const lines = this.picks.filter((p) => (p.quantity ?? 0) > 0).map((p) => ({ invoiceLineId: p.invoiceLineId, quantity: p.quantity ?? 0, condition: p.condition }));
    if (!inv || terminalId === null || lines.length === 0 || !this.reasonCode) {
      return null;
    }
    return { terminalId, invoiceId: inv.invoiceId, reasonCode: this.reasonCode, settlementMode: this.settlementMode, lines };
  }

  protected async calc(): Promise<void> {
    const r = this.request();
    if (!r) {
      return;
    }
    this.error.set(null);
    try {
      this.quote.set(await firstValueFrom(this.api.quoteReturn(r)));
      this.key = uuid();
      this.windowToken = null;
      this.cashToken = null;
    } catch (e) {
      this.quote.set(null);
      this.error.set(ApiError.from(e));
    }
  }

  protected async post(): Promise<void> {
    const r = this.request();
    const q = this.quote();
    if (!r || !q || this.busy()) {
      return;
    }
    const body: ReturnRequest = {
      ...r,
      expectedValue: q.returnValue,
      refunds: this.settlementMode === 'REFUND'
        ? [{ methodCode: this.refundMethod, amount: q.returnValue, referenceNo: this.refundReference.trim() || null }]
        : undefined,
      windowOverrideToken: this.windowToken ?? undefined,
      cashRefundOverrideToken: this.cashToken ?? undefined,
    };
    this.busy.set(true);
    this.error.set(null);
    try {
      const done = await firstValueFrom(this.api.postReturn(this.key, body));
      this.result.set(done);
      this.toast.success(`Return ${done.salesReturn.returnNumber} posted.`);
      void this.ctx.refreshShift();
    } catch (e) {
      const err = ApiError.from(e);
      const value = err.code === 'SAL-403-CASH-REFUND-LIMIT' ? q.returnValue : null;
      const need = overrideNeed(err, value, 'RETURN');
      if (need) {
        this.need.set(need);
      } else {
        this.error.set(err);
        if (err.status >= 400 && err.status < 500) {
          this.key = uuid();
        }
      }
    } finally {
      this.busy.set(false);
    }
  }

  protected onOverride(token: string): void {
    const n = this.need();
    this.need.set(null);
    if (n?.action === 'RETURN_OUTSIDE_WINDOW') {
      this.windowToken = token;
    } else if (n?.action === 'CASH_REFUND_ABOVE_LIMIT') {
      this.cashToken = token;
    }
    void this.post();
  }

  protected print(): void {
    window.print();
  }

  protected reset(): void {
    this.invoice.set(null);
    this.quote.set(null);
    this.result.set(null);
    this.error.set(null);
    this.picks = [];
    this.key = uuid();
    this.windowToken = null;
    this.cashToken = null;
  }

  protected touched(): void {
    this.quote.set(null);
  }
}
