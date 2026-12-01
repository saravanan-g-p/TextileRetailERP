import {
  ChangeDetectionStrategy, Component, ElementRef, HostListener, OnInit, computed, effect, inject, signal, viewChild,
} from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { ApiError, ErrorBanner, InrPipe, ToastService, formatInr, subtractMoney, sumMoney, uuid } from '@tre/platform';
import { Observable, firstValueFrom } from 'rxjs';
import { PosApi } from '../../api/pos-api';
import { BillLine, BillView, Customer, InvoiceDetail } from '../../api/models';
import { OverrideDialog, OverrideNeed } from '../../shared/override-dialog/override-dialog';
import { overrideNeed } from '../../shared/override';
import { PosContext } from '../../shared/pos-context';
import { Receipt } from '../../shared/receipt/receipt';
import { TerminalPicker } from '../../shared/terminal-picker/terminal-picker';

interface TenderRow {
  methodCode: 'CASH' | 'CARD' | 'UPI' | 'CREDIT_NOTE';
  amount: number | null;
  referenceNo: string;
}

const BILL_KEY = 'tre.pos.billUuid';

/**
 * The billing counter. Keyboard first: the scan box keeps focus (barcode scanners type and press Enter), F2 returns to
 * it, F8 opens payment, Esc closes a panel. Every call is safe to repeat: the bill and each line have ids made here,
 * and the payment carries one idempotency key per attempt, so a network retry never bills or charges twice.
 */
@Component({
  selector: 'pos-bill-page',
  imports: [FormsModule, RouterLink, ErrorBanner, InrPipe, OverrideDialog, Receipt, TerminalPicker],
  templateUrl: './bill-page.html',
  styleUrl: './bill-page.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class BillPage implements OnInit {
  protected readonly ctx = inject(PosContext);
  private readonly api = inject(PosApi);
  private readonly toast = inject(ToastService);
  private readonly scanBox = viewChild<ElementRef<HTMLInputElement>>('scanInput');

  protected readonly billUuid = signal<string>(readBill() ?? uuid());
  protected readonly view = signal<BillView | null>(null);
  protected readonly busy = signal(false);
  protected readonly error = signal<ApiError | null>(null);
  protected readonly need = signal<OverrideNeed | null>(null);
  private retryWithToken: ((token: string) => Observable<BillView>) | null = null;

  protected scanCode = '';
  protected scanQty: number | null = 1;
  protected billDiscount: number | null = null;

  // customer
  protected readonly customerPanel = signal(false);
  protected customerQuery = '';
  protected newCustomerName = '';
  protected readonly customerHits = signal<Customer[] | null>(null);

  // payment
  protected readonly payPanel = signal(false);
  protected tenders: TenderRow[] = [];
  protected cashReceived: number | null = null;
  private payKey = uuid();
  protected readonly done = signal<InvoiceDetail | null>(null);

  protected readonly lines = computed(() => this.view()?.lines ?? []);
  protected readonly totals = computed(() => this.view()?.totals ?? null);
  protected readonly ready = computed(() => !!this.ctx.myShift());

  constructor() {
    effect(() => {
      // a bill belongs to one terminal; when the terminal changes, resume that terminal's draft or start fresh
      const t = this.ctx.terminalId();
      if (t !== null) {
        void this.resume(t);
      }
    });
  }

  ngOnInit(): void {
    this.focusScan();
  }

  @HostListener('window:keydown', ['$event'])
  protected onKey(e: KeyboardEvent): void {
    if (e.key === 'F2') {
      e.preventDefault();
      this.focusScan();
    } else if (e.key === 'F8') {
      e.preventDefault();
      this.openPay();
    } else if (e.key === 'Escape' && !this.need()) {
      this.payPanel.set(false);
      this.customerPanel.set(false);
      this.focusScan();
    }
  }

  protected async scan(): Promise<void> {
    const code = this.scanCode.trim();
    const terminalId = this.ctx.terminalId();
    if (!code || terminalId === null || this.busy()) {
      return;
    }
    const quantity = this.scanQty && this.scanQty > 0 ? this.scanQty : 1;
    const ok = await this.run(this.api.addLine(this.billUuid(), { lineUuid: uuid(), scannedCode: code, quantity, terminalId }));
    if (ok) {
      this.scanCode = '';
      this.scanQty = 1;
    }
    this.focusScan();
  }

  protected async changeQty(line: BillLine, value: string): Promise<void> {
    const q = Number(value);
    if (!q || q <= 0 || q === line.quantity) {
      return;
    }
    await this.run(this.api.changeQuantity(this.billUuid(), line.lineUuid, q));
  }

  protected async remove(line: BillLine): Promise<void> {
    await this.run(this.api.removeLine(this.billUuid(), line.lineUuid));
    this.focusScan();
  }

  protected async lineDiscount(line: BillLine, value: string): Promise<void> {
    const pct = Number(value);
    if (Number.isNaN(pct) || pct < 0 || pct > 100 || pct === line.lineDiscountPct) {
      return;
    }
    const call = (token: string | null) => this.api.discount(this.billUuid(), { lineUuid: line.lineUuid, percent: pct, overrideToken: token });
    await this.runWithOverride(call, pct, 'DISCOUNT');
  }

  protected async applyBillDiscount(): Promise<void> {
    const pct = this.billDiscount ?? 0;
    if (pct < 0 || pct > 100) {
      return;
    }
    const call = (token: string | null) => this.api.discount(this.billUuid(), { lineUuid: null, percent: pct, overrideToken: token });
    await this.runWithOverride(call, pct, 'DISCOUNT');
  }

  // ---------------------------------------------------------------- customer
  protected async findCustomer(): Promise<void> {
    const q = this.customerQuery.trim();
    if (!q) {
      return;
    }
    const byGstin = /^[0-9]{2}[A-Z0-9]{13}$/i.test(q);
    try {
      this.customerHits.set(await firstValueFrom(this.api.findCustomers(byGstin ? { gstin: q.toUpperCase() } : { mobile: q })));
    } catch (e) {
      this.error.set(ApiError.from(e));
    }
  }

  protected async createCustomer(): Promise<void> {
    const mobile = this.customerQuery.trim();
    if (!mobile) {
      return;
    }
    try {
      const c = await firstValueFrom(this.api.createCustomer({ mobile, name: this.newCustomerName.trim() || undefined, marketingConsent: false }));
      await this.attach(c);
    } catch (e) {
      this.error.set(ApiError.from(e));
    }
  }

  protected async attach(c: Customer | null): Promise<void> {
    if (!this.view()) {
      this.toast.info('Scan the first item, then attach the customer.');
      return;
    }
    if (await this.run(this.api.setCustomer(this.billUuid(), c?.id ?? null))) {
      this.customerPanel.set(false);
      this.customerHits.set(null);
      this.customerQuery = '';
      this.newCustomerName = '';
    }
  }

  // ---------------------------------------------------------------- payment
  protected openPay(): void {
    const t = this.totals();
    if (!t || this.lines().length === 0) {
      return;
    }
    this.tenders = [{ methodCode: 'CASH', amount: t.net, referenceNo: '' }];
    this.cashReceived = null;
    this.payKey = uuid();
    this.payPanel.set(true);
  }

  protected addTender(): void {
    const left = this.remaining();
    this.tenders = [...this.tenders, { methodCode: 'UPI', amount: left > 0 ? left : null, referenceNo: '' }];
  }

  protected removeTender(i: number): void {
    this.tenders = this.tenders.filter((_, j) => j !== i);
  }

  protected tendered(): number {
    return sumMoney(this.tenders.map((t) => t.amount ?? 0));
  }

  protected remaining(): number {
    return subtractMoney(this.totals()?.net ?? 0, this.tendered());
  }

  protected cashPart(): number {
    return sumMoney(this.tenders.filter((t) => t.methodCode === 'CASH').map((t) => t.amount ?? 0));
  }

  protected change(): number | null {
    return this.cashReceived === null ? null : subtractMoney(this.cashReceived, this.cashPart());
  }

  protected needsRef(t: TenderRow): boolean {
    return t.methodCode !== 'CASH';
  }

  protected canPay(): boolean {
    return this.remaining() === 0 && this.tenders.every((t) => (t.amount ?? 0) > 0 && (!this.needsRef(t) || t.referenceNo.trim()))
      && (this.change() === null || (this.change() ?? 0) >= 0);
  }

  protected async pay(): Promise<void> {
    const t = this.totals();
    if (!t || !this.canPay() || this.busy()) {
      return;
    }
    this.busy.set(true);
    this.error.set(null);
    try {
      const inv = await firstValueFrom(this.api.finalize(this.billUuid(), this.payKey, {
        tenders: this.tenders.map((x) => ({ methodCode: x.methodCode, amount: x.amount ?? 0, referenceNo: x.referenceNo.trim() || null })),
        expectedNetTotal: t.net,
        cashReceived: this.cashReceived,
      }));
      this.payPanel.set(false);
      this.done.set(inv);
      this.toast.success(`Invoice ${inv.invoice.invoiceNumber} posted.`);
      this.newBill(false);
    } catch (e) {
      const err = ApiError.from(e);
      this.error.set(err);
      // the payment was refused for a business reason: a new attempt is a new request
      if (err.status >= 400 && err.status < 500) {
        this.payKey = uuid();
      }
      if (err.code === 'SAL-409-TOTAL-CHANGED' || err.code === 'SAL-409-BILL-CHANGED') {
        await this.reload();
      }
    } finally {
      this.busy.set(false);
    }
  }

  protected print(): void {
    window.print();
  }

  protected async abandon(reason: string): Promise<void> {
    if (!this.view()) {
      return;
    }
    if (await this.run(this.api.abandon(this.billUuid(), reason))) {
      this.toast.info('Bill cancelled; its stock is released.');
      this.newBill(true);
    }
  }

  protected newBill(clearReceipt: boolean): void {
    this.billUuid.set(uuid());
    storeBill(null);
    this.view.set(null);
    this.billDiscount = null;
    this.error.set(null);
    if (clearReceipt) {
      this.done.set(null);
    }
    this.focusScan();
  }

  protected onOverride(token: string): void {
    const retry = this.retryWithToken;
    this.need.set(null);
    this.retryWithToken = null;
    if (retry) {
      void this.run(retry(token));
    }
  }

  protected cancelOverride(): void {
    this.need.set(null);
    this.retryWithToken = null;
    void this.reload();
    this.focusScan();
  }

  protected money(v: number): string {
    return formatInr(v);
  }

  // ---------------------------------------------------------------- helpers
  private async resume(terminalId: number): Promise<void> {
    try {
      const drafts = await firstValueFrom(this.api.openBills(terminalId));
      const stored = readBill();
      const mine = drafts.find((b) => b.billUuid === stored) ?? drafts[0];
      if (mine) {
        this.billUuid.set(mine.billUuid);
        storeBill(mine.billUuid);
        this.view.set(await firstValueFrom(this.api.bill(mine.billUuid)));
      } else {
        this.view.set(null);
      }
    } catch (e) {
      const err = ApiError.from(e);
      if (err.status !== 404) {
        this.error.set(err);
      }
    }
  }

  private async reload(): Promise<void> {
    if (!this.view()) {
      return;
    }
    try {
      this.view.set(await firstValueFrom(this.api.bill(this.billUuid())));
    } catch {
      /* keep what is shown */
    }
  }

  private async run(call: Observable<BillView>): Promise<boolean> {
    this.busy.set(true);
    this.error.set(null);
    try {
      const v = await firstValueFrom(call);
      this.view.set(v);
      storeBill(v.bill.billUuid);
      this.billDiscount = v.bill.billDiscountPct || null;
      return true;
    } catch (e) {
      this.error.set(ApiError.from(e));
      return false;
    } finally {
      this.busy.set(false);
    }
  }

  private async runWithOverride(call: (token: string | null) => Observable<BillView>, value: number, group: OverrideNeed['reasonGroup']): Promise<void> {
    this.busy.set(true);
    this.error.set(null);
    try {
      const v = await firstValueFrom(call(null));
      this.view.set(v);
    } catch (e) {
      const err = ApiError.from(e);
      const need = overrideNeed(err, value, group);
      if (need) {
        this.retryWithToken = (token) => call(token);
        this.need.set(need);
      } else {
        this.error.set(err);
        await this.reload();
      }
    } finally {
      this.busy.set(false);
    }
  }

  private focusScan(): void {
    queueMicrotask(() => this.scanBox()?.nativeElement.focus());
  }
}

function readBill(): string | null {
  try {
    return sessionStorage.getItem(BILL_KEY);
  } catch {
    return null;
  }
}

function storeBill(id: string | null): void {
  try {
    if (id) {
      sessionStorage.setItem(BILL_KEY, id);
    } else {
      sessionStorage.removeItem(BILL_KEY);
    }
  } catch {
    /* storage blocked */
  }
}
