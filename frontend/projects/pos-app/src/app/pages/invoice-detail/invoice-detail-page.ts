import { ChangeDetectionStrategy, Component, OnInit, inject, input, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { ApiError, ErrorBanner, IfPermissionDirective, InrPipe, PageHeader, QtyPipe, StatusBadge, ToastService, uuid } from '@tre/platform';
import { firstValueFrom } from 'rxjs';
import { PosApi } from '../../api/pos-api';
import { InvoiceDetail, ReasonCode } from '../../api/models';
import { OverrideDialog, OverrideNeed } from '../../shared/override-dialog/override-dialog';
import { overrideNeed } from '../../shared/override';
import { Receipt } from '../../shared/receipt/receipt';

/** One invoice: lines, GST by rate, payments; reprint; same-day void with a supervisor's approval. */
@Component({
  selector: 'pos-invoice-detail-page',
  imports: [FormsModule, RouterLink, ErrorBanner, IfPermissionDirective, InrPipe, PageHeader, QtyPipe, StatusBadge, OverrideDialog, Receipt],
  templateUrl: './invoice-detail-page.html',
  styleUrl: './invoice-detail-page.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class InvoiceDetailPage implements OnInit {
  readonly id = input.required<string>();
  private readonly api = inject(PosApi);
  private readonly toast = inject(ToastService);

  protected readonly detail = signal<InvoiceDetail | null>(null);
  protected readonly error = signal<ApiError | null>(null);
  protected readonly need = signal<OverrideNeed | null>(null);
  protected readonly voidReasons = signal<ReasonCode[]>([]);
  protected readonly voiding = signal(false);
  protected voidReason = '';
  private voidKey = uuid();

  ngOnInit(): void {
    void this.load();
    void firstValueFrom(this.api.reasonCodes('VOID')).then((r) => {
      this.voidReasons.set(r);
      this.voidReason = r[0]?.code ?? '';
    }).catch(() => undefined);
  }

  protected async load(): Promise<void> {
    try {
      this.detail.set(await firstValueFrom(this.api.invoice(Number(this.id()))));
    } catch (e) {
      this.error.set(ApiError.from(e));
    }
  }

  protected print(): void {
    window.print();
  }

  protected async voidInvoice(token: string | null = null): Promise<void> {
    const d = this.detail();
    if (!d || !this.voidReason) {
      return;
    }
    this.voiding.set(true);
    this.error.set(null);
    try {
      this.detail.set(await firstValueFrom(this.api.voidInvoice(d.invoice.id, this.voidKey, this.voidReason, token)));
      this.toast.success(`Invoice ${d.invoice.invoiceNumber} voided. Give the money back by the same payment method.`);
    } catch (e) {
      const err = ApiError.from(e);
      const need = overrideNeed(err, null, 'VOID');
      if (need) {
        this.need.set(need);
      } else {
        this.error.set(err);
        this.voidKey = uuid();
      }
    } finally {
      this.voiding.set(false);
    }
  }

  protected onOverride(token: string): void {
    this.need.set(null);
    void this.voidInvoice(token);
  }
}
