import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { firstValueFrom } from 'rxjs';

/** What every back-office screen needs to show and use one sellable item (catalog VariantView, trimmed). */
export interface ItemRef {
  variantId: number;
  skuCode: string;
  productId: number;
  productCode: string;
  productName: string;
  categoryCode: string;
  hsnCode: string;
  stockUom: string;
  uomDecimals: number;
  trackingType: 'PIECE' | 'ROLL';
  mrp: number | null;
  sizeCode: string | null;
  colorName: string | null;
  primaryBarcode: string | null;
  active: boolean;
}

/**
 * Item lookup by barcode or SKU, and labels for variant ids returned by other services (which keep only ids).
 * Labels are cached for the page's lifetime; a catalog edit shows after a reload, which is acceptable for labels.
 */
@Injectable({ providedIn: 'root' })
export class CatalogLookupService {
  private readonly http = inject(HttpClient);
  private readonly cache = new Map<number, ItemRef>();

  async lookup(code: string): Promise<ItemRef> {
    const item = await firstValueFrom(this.http.get<ItemRef>('/api/catalog/v1/variants/lookup', { params: { barcode: code.trim() } }));
    this.cache.set(item.variantId, item);
    return item;
  }

  /** Loads the items not cached yet (500 per call, the API limit). */
  async ensure(ids: readonly number[]): Promise<void> {
    const missing = [...new Set(ids)].filter((id) => !this.cache.has(id));
    for (let i = 0; i < missing.length; i += 500) {
      const rows = await firstValueFrom(this.http.post<ItemRef[]>('/api/catalog/v1/variants/batch', { ids: missing.slice(i, i + 500) }));
      rows.forEach((r) => this.cache.set(r.variantId, r));
    }
  }

  get(id: number): ItemRef | undefined {
    return this.cache.get(id);
  }

  label(id: number): string {
    const r = this.cache.get(id);
    return r ? `${r.skuCode} · ${r.productName}` : `#${id}`;
  }
}
