import { ChangeDetectionStrategy, Component, OnInit, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Router } from '@angular/router';
import { ApiError, ErrorBanner, ItemPicker, ItemRef, LocationsService, PageHeader, SessionService, formatInr } from '@tre/platform';
import { firstValueFrom } from 'rxjs';
import { PurchaseApi, VendorOption } from '../../api/purchase-api';

interface DraftLine { item: ItemRef; txnQty: number | null; unitPrice: number | null; discountPercent: number | null }

/**
 * New purchase order, saved as a draft. Prices are in the vendor's terms (with or without GST); the service computes
 * GST and totals and picks the approval band when the order is submitted.
 */
@Component({
  selector: 'purchase-order-new-page',
  imports: [FormsModule, ErrorBanner, ItemPicker, PageHeader],
  templateUrl: './order-new-page.html',
  styleUrl: './order-new-page.css',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class OrderNewPage implements OnInit {
  private readonly api = inject(PurchaseApi);
  protected readonly router = inject(Router);
  private readonly session = inject(SessionService);
  protected readonly locations = inject(LocationsService);

  protected vendorQuery = '';
  protected readonly vendors = signal<VendorOption[]>([]);
  protected vendorId: number | null = null;
  protected shipToLocationId: number | null = null;
  protected expectedDate = '';
  protected freightEstimate: number | null = null;
  protected remarks = '';
  protected readonly lines = signal<DraftLine[]>([]);
  protected readonly error = signal<ApiError | null>(null);
  protected readonly busy = signal(false);
  protected readonly stockLocations = computed(() => this.locations.all().filter((l) => l.locationType !== 'HEAD_OFFICE' && l.status === 'ACTIVE'));
  /** Before GST and discounts; the order shows the computed totals once saved. */
  protected readonly estimate = signal(0);

  ngOnInit(): void {
    void this.locations.ensureLoaded();
    void this.findVendors();
  }

  protected async findVendors(): Promise<void> {
    try {
      this.vendors.set((await firstValueFrom(this.api.vendors(this.vendorQuery.trim()))).content);
    } catch (e) {
      this.error.set(ApiError.from(e));
    }
  }

  protected add(item: ItemRef): void {
    if (this.lines().some((l) => l.item.variantId === item.variantId)) {
      this.error.set(null);
      return;
    }
    this.lines.update((ls) => [...ls, { item, txnQty: null, unitPrice: null, discountPercent: null }]);
  }

  protected remove(i: number): void {
    this.lines.update((ls) => ls.filter((_, j) => j !== i));
    this.recalc();
  }

  protected recalc(): void {
    this.estimate.set(this.lines().reduce((s, l) => s + (l.txnQty ?? 0) * (l.unitPrice ?? 0) * (1 - (l.discountPercent ?? 0) / 100), 0));
  }

  protected estimateText(): string {
    return formatInr(Math.round(this.estimate() * 100) / 100);
  }

  protected ready(): boolean {
    return !!this.vendorId && !!this.shipToLocationId && this.lines().length > 0
      && this.lines().every((l) => (l.txnQty ?? 0) > 0 && l.unitPrice !== null && l.unitPrice >= 0);
  }

  protected async save(): Promise<void> {
    if (!this.ready()) {
      return;
    }
    this.busy.set(true);
    this.error.set(null);
    try {
      const d = await firstValueFrom(this.api.createOrder({
        vendorId: this.vendorId!, orderingLocationId: this.session.user()?.defaultLocationId ?? null, shipToLocationId: this.shipToLocationId!,
        expectedDate: this.expectedDate || null, freightEstimate: this.freightEstimate, remarks: this.remarks.trim() || null,
        lines: this.lines().map((l) => ({ variantId: l.item.variantId, txnUomCode: null, txnQty: l.txnQty!, unitPrice: l.unitPrice!, discountPercent: l.discountPercent })),
        version: null,
      }));
      void this.router.navigate(['/purchase/orders', d.order.id]);
    } catch (e) {
      this.error.set(ApiError.from(e));
    } finally {
      this.busy.set(false);
    }
  }
}
