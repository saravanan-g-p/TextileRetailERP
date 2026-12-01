import { ChangeDetectionStrategy, Component, ElementRef, OnInit, inject, input, output, signal, viewChild } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { ApiError, ErrorBanner, SessionService, formatInr } from '@tre/platform';
import { firstValueFrom } from 'rxjs';
import { PosApi } from '../../api/pos-api';
import { ReasonCode } from '../../api/models';

/** What needs approval, as the API's 403 answer describes it. */
export interface OverrideNeed {
  action: string;
  referenceType: string;
  referenceId: string;
  value: number | null;
  message: string;
  reasonGroup: 'DISCOUNT' | 'VOID' | 'RETURN';
}

const ACTION_LABEL: Record<string, string> = {
  LINE_DISCOUNT: 'Line discount', BILL_DISCOUNT: 'Bill discount', INVOICE_VOID: 'Void invoice',
  RETURN_OUTSIDE_WINDOW: 'Return after the return window', CASH_REFUND_ABOVE_LIMIT: 'Cash refund above the limit',
  RETURN_WITHOUT_BILL: 'Return without bill',
};

/**
 * A supervisor signs in on the cashier's terminal to approve one action. The password goes straight to identity-service
 * and is never kept; the single-use token it returns is handed to the caller, which repeats its request with it.
 */
@Component({
  selector: 'pos-override-dialog',
  imports: [ReactiveFormsModule, ErrorBanner],
  templateUrl: './override-dialog.html',
  styleUrl: './override-dialog.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class OverrideDialog implements OnInit {
  readonly need = input.required<OverrideNeed>();
  readonly approved = output<string>();
  readonly cancelled = output<void>();

  private readonly api = inject(PosApi);
  private readonly session = inject(SessionService);
  private readonly first = viewChild<ElementRef<HTMLInputElement>>('user');

  protected readonly reasons = signal<ReasonCode[]>([]);
  protected readonly busy = signal(false);
  protected readonly error = signal<ApiError | null>(null);
  protected readonly form = new FormGroup({
    username: new FormControl('', { nonNullable: true, validators: [Validators.required] }),
    password: new FormControl('', { nonNullable: true, validators: [Validators.required] }),
    reasonCode: new FormControl('', { nonNullable: true, validators: [Validators.required] }),
  });

  ngOnInit(): void {
    void firstValueFrom(this.api.reasonCodes(this.need().reasonGroup))
      .then((r) => {
        this.reasons.set(r);
        if (r.length) {
          this.form.controls.reasonCode.setValue(r[0].code);
        }
      })
      .catch(() => this.reasons.set([{ code: 'OTHER', description: 'Other', requiresText: false }]));
    queueMicrotask(() => this.first()?.nativeElement.focus());
  }

  protected label(): string {
    return ACTION_LABEL[this.need().action] ?? this.need().action;
  }

  protected value(): string {
    const v = this.need().value;
    return v === null ? '' : this.need().action.endsWith('DISCOUNT') ? `${v}%` : `₹ ${formatInr(v)}`;
  }

  protected async submit(): Promise<void> {
    if (this.form.invalid || this.busy()) {
      this.form.markAllAsTouched();
      return;
    }
    const n = this.need();
    const loc = this.session.currentLocationId();
    if (loc === null) {
      return;
    }
    this.busy.set(true);
    this.error.set(null);
    try {
      const v = this.form.getRawValue();
      const r = await firstValueFrom(this.api.override({
        supervisorUsername: v.username.trim(), supervisorPassword: v.password, action: n.action, referenceType: n.referenceType,
        referenceId: n.referenceId, locationId: loc, requestedValue: n.value, reasonCode: v.reasonCode,
      }));
      this.form.controls.password.reset();
      this.approved.emit(r.overrideToken);
    } catch (e) {
      this.form.controls.password.reset();
      this.error.set(ApiError.from(e));
    } finally {
      this.busy.set(false);
    }
  }
}
