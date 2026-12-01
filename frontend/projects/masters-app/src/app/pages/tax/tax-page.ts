import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ApiError, ErrorBanner, IfPermissionDirective, PageHeader, ToastService, TreDatePipe, todayInKolkata } from '@tre/platform';
import { firstValueFrom } from 'rxjs';
import { Hsn, MastersApi, TaxRuleSet } from '../../api/masters-api';

interface SlabDraft { minValue: number | null; maxValue: number | null; gstRate: number | null; cessRate: number | null }

/**
 * GST rates per HSN code, effective-dated. A rule set records the notification it comes from and who verified it
 * (BR-TAX-03); unverified sets are shown as such. Value slabs (e.g. apparel priced above or below a threshold) are
 * entered as rows; the system does not ship any rate as verified.
 */
@Component({
  selector: 'masters-tax-page',
  imports: [FormsModule, ErrorBanner, IfPermissionDirective, PageHeader, TreDatePipe],
  templateUrl: './tax-page.html',
  styleUrl: './tax-page.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class TaxPage implements OnInit {
  private readonly api = inject(MastersApi);
  private readonly toast = inject(ToastService);

  protected q = '';
  protected readonly codes = signal<Hsn[]>([]);
  protected readonly selected = signal<Hsn | null>(null);
  protected readonly sets = signal<TaxRuleSet[]>([]);
  protected readonly error = signal<ApiError | null>(null);
  protected readonly busy = signal(false);
  protected readonly editing = signal(false);

  protected newCode = '';
  protected newDescription = '';

  protected effectiveFrom = todayInKolkata();
  protected valueBasis: 'NONE' | 'PER_UNIT_TAXABLE_VALUE' = 'NONE';
  protected slabs: SlabDraft[] = [{ minValue: 0, maxValue: null, gstRate: null, cessRate: null }];
  protected notificationRef = '';
  protected verifiedBy = '';

  ngOnInit(): void {
    void this.search();
  }

  protected async search(): Promise<void> {
    try {
      this.codes.set(await firstValueFrom(this.api.hsn(this.q.trim() || null)));
    } catch (e) {
      this.error.set(ApiError.from(e));
    }
  }

  protected async open(h: Hsn): Promise<void> {
    this.selected.set(h);
    this.editing.set(false);
    try {
      this.sets.set(await firstValueFrom(this.api.taxRuleSets(h.code)));
    } catch (e) {
      this.error.set(ApiError.from(e));
    }
  }

  protected async createHsn(): Promise<void> {
    try {
      const h = await firstValueFrom(this.api.createHsn(this.newCode.trim(), this.newDescription.trim()));
      this.toast.success(`HSN ${h.code} added. Enter its GST rate next.`);
      this.newCode = '';
      this.newDescription = '';
      await this.search();
      await this.open(h);
      this.startEdit();
    } catch (e) {
      this.error.set(ApiError.from(e));
    }
  }

  protected startEdit(): void {
    this.effectiveFrom = todayInKolkata();
    this.valueBasis = 'NONE';
    this.slabs = [{ minValue: 0, maxValue: null, gstRate: null, cessRate: null }];
    this.notificationRef = '';
    this.verifiedBy = '';
    this.editing.set(true);
  }

  protected basisChanged(): void {
    if (this.valueBasis === 'NONE') {
      this.slabs = [this.slabs[0]];
      this.slabs[0].minValue = 0;
      this.slabs[0].maxValue = null;
    }
  }

  protected addSlab(): void {
    const last = this.slabs[this.slabs.length - 1];
    this.slabs = [...this.slabs, { minValue: last.maxValue, maxValue: null, gstRate: null, cessRate: null }];
  }

  protected removeSlab(i: number): void {
    this.slabs = this.slabs.filter((_, j) => j !== i);
  }

  protected complete(): boolean {
    return !!this.notificationRef.trim() && !!this.effectiveFrom
      && this.slabs.every((s) => s.minValue !== null && s.gstRate !== null && s.gstRate >= 0 && s.gstRate <= 100);
  }

  protected async save(): Promise<void> {
    const h = this.selected();
    if (!h || !this.complete()) {
      return;
    }
    this.busy.set(true);
    try {
      await firstValueFrom(this.api.replaceTaxRules(h.code, {
        effectiveFrom: this.effectiveFrom, valueBasis: this.valueBasis,
        slabs: this.slabs.map((s) => ({ minValue: s.minValue!, maxValue: s.maxValue, gstRate: s.gstRate!, cessRate: s.cessRate })),
        notificationRef: this.notificationRef.trim(), verifiedBy: this.verifiedBy.trim() || null,
      }));
      this.toast.success(`GST rules for ${h.code} saved from ${this.effectiveFrom}.`);
      this.editing.set(false);
      await this.open(h);
    } catch (e) {
      this.error.set(ApiError.from(e));
    } finally {
      this.busy.set(false);
    }
  }
}
