import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Page, params } from '@tre/platform';
import { Observable } from 'rxjs';

// ---------------------------------------------------------------- catalog (field names match catalog-service DTOs)
export interface ProductRow {
  id: number; code: string; name: string; description: string | null; categoryId: number; categoryCode: string;
  brandId: number | null; hsnCodeId: number; hsnCode: string; stockUomId: number; stockUom: string;
  trackingType: 'PIECE' | 'ROLL'; sourceType: string; sizeScaleId: number | null; mrpApplicable: boolean;
  minCutLength: number | null; cutIncrement: number | null; fabricWidthCm: number | null; composition: string | null;
  status: string; version: number;
}
export interface VariantView {
  variantId: number; skuCode: string; productId: number; productName: string; hsnCode: string; stockUom: string;
  trackingType: string; mrp: number | null; sizeCode: string | null; colorCode: string | null; colorName: string | null;
  variantStatus: string; productStatus: string; primaryBarcode: string | null; version: number; active: boolean;
}
export interface ProductDetail { product: ProductRow; variants: VariantView[] }
export interface Category { id: number; parentId: number | null; code: string; name: string; levelNo: number; path: string; productClass: string; defaultHsnId: number | null; qcRequired: boolean; active: boolean }
export interface Brand { id: number; code: string; name: string; ownBrand: boolean; active: boolean }
export interface SizeScale { id: number; code: string; name: string; sizes: { id: number; code: string; sortOrder: number }[] }
export interface Color { id: number; code: string; name: string; hexValue: string | null }
export interface Uom { id: number; code: string; name: string; decimalPlaces: number; active: boolean }
export interface Hsn { id: number; code: string; description: string }

export interface CreateProduct {
  code: string; name: string; description: string | null; categoryId: number; brandId: number | null; hsnCodeId: number;
  stockUomId: number; trackingType: 'PIECE' | 'ROLL'; sourceType: 'PURCHASED' | 'MANUFACTURED' | 'BOTH'; sizeScaleId: number | null;
  mrpApplicable: boolean; minCutLength: number | null; cutIncrement: number | null; fabricWidthCm: number | null; composition: string | null;
}
export interface NewVariant { sizeId: number | null; colorId: number | null; skuCode: string | null; mrp: number | null }

export interface PriceItem {
  id: number; variantId: number; locationId: number; sellingPrice: number; remnantPrice: number | null;
  effectiveFrom: string; effectiveTo: string | null; changeReason: string | null; createdBy: string; version: number;
}
export interface EffectivePrice {
  variantId: number; skuCode: string; mrp: number | null; sellingPrice: number | null; remnantPrice: number | null;
  priceItemId: number | null; branchOverride: boolean; effectiveFrom: string | null; status: string;
}
export interface EffectivePrices { locationId: number; at: string; taxInclusive: boolean; priceListCode: string; prices: EffectivePrice[] }

export interface TaxRuleRow {
  id: number; hsnCode: string; effectiveFrom: string; effectiveTo: string | null; valueBasis: string; slabMin: number;
  slabMax: number | null; gstRate: number; cessRate: number; notificationRef: string | null; verifiedBy: string | null; version: number;
}
export interface TaxRuleSet { hsnCode: string; effectiveFrom: string; effectiveTo: string | null; valueBasis: string; slabs: TaxRuleRow[]; verified: boolean }
export interface ReplaceTaxRules {
  effectiveFrom: string; valueBasis: 'NONE' | 'PER_UNIT_TAXABLE_VALUE';
  slabs: { minValue: number; maxValue: number | null; gstRate: number; cessRate: number | null }[];
  notificationRef: string; verifiedBy: string | null;
}

// ---------------------------------------------------------------- vendors (purchase-service)
export interface Vendor {
  id: number; code: string; legalName: string; tradeName: string | null; gstTreatment: string; gstin: string | null; pan: string | null;
  stateCode: string; addressLine1: string; addressLine2: string | null; city: string; pincode: string; phone: string | null;
  email: string | null; creditDays: number; pricesTaxInclusive: boolean; directDeliveryAllowed: boolean; status: string; version: number;
}
export interface Contact { id: number; name: string; designation: string | null; phone: string | null; email: string | null; isPrimary: boolean }
export interface BankAccount { id: number; accountHolder: string; bankName: string; ifsc: string; maskedNumber: string; verifiedBy: string | null; verifiedAt: string | null; active: boolean }
export interface VendorDetail { vendor: Vendor; contacts: Contact[]; directDeliveryLocationIds: number[]; bankAccounts: BankAccount[] }
export interface VendorRequest {
  code: string; legalName: string; tradeName: string | null; gstTreatment: string; gstin: string | null; pan: string | null; stateCode: string;
  addressLine1: string; addressLine2: string | null; city: string; pincode: string; phone: string | null; email: string | null;
  creditDays: number; pricesTaxInclusive: boolean; directDeliveryAllowed: boolean;
  contacts: { name: string; designation: string | null; phone: string | null; email: string | null; isPrimary: boolean }[];
  directDeliveryLocationIds: number[]; version: number | null;
}

@Injectable({ providedIn: 'root' })
export class MastersApi {
  private readonly http = inject(HttpClient);
  private readonly cat = '/api/catalog/v1';
  private readonly pur = '/api/purchase/v1';

  products(q: string, status: string, page: number): Observable<Page<ProductRow>> {
    return this.http.get<Page<ProductRow>>(`${this.cat}/products`, { params: params({ q, status, page, size: 50 }) });
  }
  product(id: number): Observable<ProductDetail> {
    return this.http.get<ProductDetail>(`${this.cat}/products/${id}`);
  }
  createProduct(body: CreateProduct): Observable<ProductDetail> {
    return this.http.post<ProductDetail>(`${this.cat}/products`, body);
  }
  productStatus(id: number, status: 'ACTIVE' | 'DISCONTINUED', version: number): Observable<ProductDetail> {
    return this.http.post<ProductDetail>(`${this.cat}/products/${id}/status`, { status, version });
  }
  addVariants(id: number, variants: NewVariant[]): Observable<ProductDetail> {
    return this.http.post<ProductDetail>(`${this.cat}/products/${id}/variants`, { variants });
  }
  categories(): Observable<Category[]> { return this.http.get<Category[]>(`${this.cat}/categories`); }
  brands(): Observable<Brand[]> { return this.http.get<Brand[]>(`${this.cat}/brands`); }
  sizeScales(): Observable<SizeScale[]> { return this.http.get<SizeScale[]>(`${this.cat}/size-scales`); }
  colors(): Observable<Color[]> { return this.http.get<Color[]>(`${this.cat}/colors`); }
  uoms(): Observable<Uom[]> { return this.http.get<Uom[]>(`${this.cat}/uoms`); }
  hsn(q: string | null): Observable<Hsn[]> { return this.http.get<Hsn[]>(`${this.cat}/hsn`, { params: params({ q }) }); }
  createHsn(code: string, description: string): Observable<Hsn> { return this.http.post<Hsn>(`${this.cat}/hsn`, { code, description }); }
  taxRuleSets(code: string): Observable<TaxRuleSet[]> { return this.http.get<TaxRuleSet[]>(`${this.cat}/hsn/${code}/tax-rules`); }
  replaceTaxRules(code: string, body: ReplaceTaxRules): Observable<TaxRuleSet> {
    return this.http.put<TaxRuleSet>(`${this.cat}/hsn/${code}/tax-rules`, body);
  }

  effectivePrices(variantIds: number[], locationId: number): Observable<EffectivePrices> {
    return this.http.get<EffectivePrices>(`${this.cat}/prices/effective`, { params: params({ variantIds: variantIds.join(','), locationId }) });
  }
  priceHistory(variantId: number): Observable<PriceItem[]> {
    return this.http.get<PriceItem[]>(`${this.cat}/prices/history`, { params: params({ variantId }) });
  }
  setPrice(body: { variantId: number; locationId: number; sellingPrice: number; remnantPrice: number | null; effectiveFrom: string | null; changeReason: string | null }):
    Observable<{ price: PriceItem; gapWarning: string | null }> {
    return this.http.put<{ price: PriceItem; gapWarning: string | null }>(`${this.cat}/prices`, body);
  }

  vendors(q: string, status: string, page: number): Observable<Page<Vendor>> {
    return this.http.get<Page<Vendor>>(`${this.pur}/vendors`, { params: params({ q, status, page, size: 50 }) });
  }
  vendor(id: number): Observable<VendorDetail> { return this.http.get<VendorDetail>(`${this.pur}/vendors/${id}`); }
  createVendor(body: VendorRequest): Observable<VendorDetail> { return this.http.post<VendorDetail>(`${this.pur}/vendors`, body); }
  vendorStatus(id: number, status: string, reason: string, version: number): Observable<Vendor> {
    return this.http.post<Vendor>(`${this.pur}/vendors/${id}/status`, { status, reason, version });
  }
}
