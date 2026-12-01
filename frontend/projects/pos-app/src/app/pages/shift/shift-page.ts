import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ApiError, ErrorBanner, InrPipe, PageHeader, StatusBadge, ToastService, TreDateTimePipe, subtractMoney } from '@tre/platform';
import { firstValueFrom } from 'rxjs';
import { PosApi } from '../../api/pos-api';
import { ShiftSummary } from '../../api/models';
import { PosContext } from '../../shared/pos-context';
import { TerminalPicker } from '../../shared/terminal-picker/terminal-picker';

/** Open the drawer with a float, record pay-ins/pay-outs, close with the counted cash (variance is stored). */
@Component({
  selector: 'pos-shift-page',
  imports: [FormsModule, ErrorBanner, InrPipe, PageHeader, StatusBadge, TreDateTimePipe, TerminalPicker],
  templateUrl: './shift-page.html',
  styleUrl: './shift-page.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class ShiftPage {
  protected readonly ctx = inject(PosContext);
  private readonly api = inject(PosApi);
  private readonly toast = inject(ToastService);

  protected openingFloat: number | null = null;
  protected moveType: 'PAY_IN' | 'PAY_OUT' | 'BANK_DEPOSIT' = 'PAY_OUT';
  protected moveAmount: number | null = null;
  protected moveReason = '';
  protected moveRef = '';
  protected counted: number | null = null;
  protected note = '';
  protected readonly busy = signal(false);
  protected readonly error = signal<ApiError | null>(null);
  protected readonly closed = signal<ShiftSummary | null>(null);

  protected async open(): Promise<void> {
    const t = this.ctx.terminalId();
    if (t === null || this.openingFloat === null) {
      return;
    }
    await this.act(async () => {
      this.ctx.shift.set(await firstValueFrom(this.api.openShift(t, this.openingFloat ?? 0)));
      this.closed.set(null);
      this.toast.success('Shift opened.');
    });
  }

  protected async move(s: ShiftSummary): Promise<void> {
    if (!this.moveAmount) {
      return;
    }
    await this.act(async () => {
      await firstValueFrom(this.api.cashMovement(s.shift.id, {
        movementType: this.moveType, amount: this.moveAmount ?? 0, reference: this.moveRef.trim() || undefined,
        reasonCode: this.moveReason.trim() || undefined,
      }));
      this.moveAmount = null;
      this.moveRef = '';
      this.moveReason = '';
      await this.ctx.refreshShift();
      this.toast.success('Cash movement recorded.');
    });
  }

  protected async close(s: ShiftSummary): Promise<void> {
    if (this.counted === null) {
      return;
    }
    await this.act(async () => {
      const done = await firstValueFrom(this.api.closeShift(s.shift.id, this.counted ?? 0, s.shift.version, this.note.trim() || null));
      this.closed.set(done);
      this.ctx.shift.set(null);
      this.counted = null;
      this.note = '';
      this.toast.success('Shift closed.');
    });
  }

  protected variance(s: ShiftSummary): number | null {
    return this.counted === null ? null : subtractMoney(this.counted, s.expectedCashNow);
  }

  private async act(fn: () => Promise<void>): Promise<void> {
    this.busy.set(true);
    this.error.set(null);
    try {
      await fn();
    } catch (e) {
      this.error.set(ApiError.from(e));
      await this.ctx.refreshShift();
    } finally {
      this.busy.set(false);
    }
  }
}
