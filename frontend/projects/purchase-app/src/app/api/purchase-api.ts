import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Page, idempotencyHeaders, params } from '@tre/platform';
import { Observable } from 'rxjs';

// Field names match purchase-service OrderDtos / ReceiptDtos / VendorDtos.
export interface PurchaseOrder {
  id: number; poNumber: string | null; fyCode: string | null; vendorId: number; orderingLocationId: number; shipToLocationId: number;
  poDate: string | null; expectedDate: string | null; status: string; revisionNo: number; supplyType: string; placeOfSupplyState: string;
  pricesTaxInclusive: boolean; grossTotal: number; discountTotal: number; taxableTotal: number; cgstTotal: number; sgstTotal: number;
  igstTotal: number; cessTotal: number; freightEstimate: number; grandTotal: number; paymentTermsDays: number; remarks: string | null;
  submittedAt: string | null; approvedAt: string | null; approvedBy: string | null; cancelledAt: string | null; cancelReasonCode: string | null;
  closedAt: string | null; createdBy: string; version: number;
}
export interface OrderLine {
  id: number; lineNo: number; variantId: number; vendorItemCode: string | null; hsnCode: string; txnUomCode: string; txnQty: number;
  conversionFactor: number; stockUomCode: string; stockQty: number; unitPrice: number; discountPercent: number; discountAmount: number;
  taxableValue: number; gstRate: number; cgstAmount: number; sgstAmount: number; igstAmount: number; cessAmount: number; lineTotal: number;
  overReceiptTolerancePct: number; receivedStockQty: number; overReceiptApprovedQty: number; shortClosedStockQty: number; status: string;
}
export interface Approval {
  id: number; revisionNo: number; stepNo: number; ruleCode: string; requiredRole: string; amount: number; requestedBy: string;
  requestedAt: string; decision: string | null; decidedBy: string | null; decidedAt: string | null; comment: string | null;
}
export interface OrderDetail { order: PurchaseOrder; vendorCode: string; vendorName: string; lines: OrderLine[]; approvals: Approval[]; gstWarnings: string[] }
export interface OrderRequest {
  vendorId: number; orderingLocationId: number | null; shipToLocationId: number; expectedDate: string | null; freightEstimate: number | null;
  remarks: string | null; lines: { variantId: number; txnUomCode: string | null; txnQty: number; unitPrice: number; discountPercent: number | null }[];
  version: number | null;
}
export interface InboxItem {
  approvalId: number; purchaseOrderId: number; poNumber: string | null; vendorName: string; amount: number; ruleCode: string;
  requiredRole: string; requestedBy: string; requestedAt: string; canApprove: boolean;
}

export interface Grn {
  id: number; grnNumber: string; fyCode: string; locationId: number; vendorId: number; purchaseOrderId: number; vendorChallanNo: string | null;
  vendorChallanDate: string | null; vendorInvoiceNo: string | null; vehicleNo: string | null; receivedDate: string; status: string;
  stockStatus: string; stockError: string | null; qcStatus: string; postedAt: string; postedBy: string; version: number;
}
export interface GrnLine {
  id: number; lineNo: number; purchaseOrderLineId: number; variantId: number; txnUomCode: string; receivedTxnQty: number; conversionFactor: number;
  stockUomCode: string; receivedStockQty: number; acceptedStockQty: number | null; rejectedStockQty: number | null; unitCost: number; targetZone: string;
}
export interface Roll {
  id: number; goodsReceiptLineId: number; rollSeq: number; rollBarcode: string; vendorRollRef: string | null; labelledLength: number;
  measuredLength: number; widthCm: number | null; remarks: string | null;
}
export interface GrnDetail { grn: Grn; poNumber: string; vendorName: string; lines: GrnLine[]; rolls: Roll[] }
export interface RollInput { vendorRollRef: string | null; labelledLength: number; measuredLength: number; widthCm: number | null; remarks: string | null }
export interface GrnRequest {
  purchaseOrderId: number; locationId: number; receivedDate: string | null; vendorChallanNo: string | null; vendorChallanDate: string | null;
  vendorInvoiceNo: string | null; vehicleNo: string | null;
  lines: { purchaseOrderLineId: number; receivedTxnQty: number | null; rolls: RollInput[] | null }[];
}
export interface QcLineInput { goodsReceiptLineId: number; rollBarcode: string | null; inspectedQty: number; acceptedQty: number; rejectedQty: number; rejectReasonCode: string | null }
export interface QcResult { qcInspectionId: number; qcNumber: string; grn: GrnDetail }

export interface VendorOption { id: number; code: string; legalName: string; status: string }

@Injectable({ providedIn: 'root' })
export class PurchaseApi {
  private readonly http = inject(HttpClient);
  private readonly base = '/api/purchase/v1';

  orders(f: { status?: string | null; vendorId?: number | null; shipToLocationId?: number | null; page: number }): Observable<Page<PurchaseOrder>> {
    return this.http.get<Page<PurchaseOrder>>(`${this.base}/purchase-orders`, { params: params({ ...f, size: 50 }) });
  }
  order(id: number): Observable<OrderDetail> { return this.http.get<OrderDetail>(`${this.base}/purchase-orders/${id}`); }
  createOrder(body: OrderRequest): Observable<OrderDetail> { return this.http.post<OrderDetail>(`${this.base}/purchase-orders`, body); }
  submit(id: number, version: number, comment: string | null): Observable<OrderDetail> {
    return this.http.post<OrderDetail>(`${this.base}/purchase-orders/${id}/submit`, { comment, version });
  }
  approve(id: number, version: number, comment: string | null): Observable<OrderDetail> {
    return this.http.post<OrderDetail>(`${this.base}/purchase-orders/${id}/approve`, { comment, version });
  }
  reject(id: number, version: number, comment: string): Observable<OrderDetail> {
    return this.http.post<OrderDetail>(`${this.base}/purchase-orders/${id}/reject`, { comment, version });
  }
  cancel(id: number, version: number, reasonCode: string, comment: string | null): Observable<OrderDetail> {
    return this.http.post<OrderDetail>(`${this.base}/purchase-orders/${id}/cancel`, { reasonCode, comment, version });
  }
  inbox(): Observable<InboxItem[]> { return this.http.get<InboxItem[]>(`${this.base}/purchase-orders/approvals/inbox`); }

  grns(f: { locationId?: number | null; purchaseOrderId?: number | null; stockStatus?: string | null; qcStatus?: string | null; page: number }): Observable<Page<Grn>> {
    return this.http.get<Page<Grn>>(`${this.base}/grns`, { params: params({ ...f, size: 50 }) });
  }
  grn(id: number): Observable<GrnDetail> { return this.http.get<GrnDetail>(`${this.base}/grns/${id}`); }
  postGrn(key: string, body: GrnRequest): Observable<GrnDetail> {
    return this.http.post<GrnDetail>(`${this.base}/grns`, body, { headers: idempotencyHeaders(key) });
  }
  resend(id: number): Observable<GrnDetail> { return this.http.post<GrnDetail>(`${this.base}/grns/${id}/resend-to-inventory`, {}); }
  qc(key: string, id: number, body: { lines: QcLineInput[]; remarks: string | null; version: number }): Observable<QcResult> {
    return this.http.post<QcResult>(`${this.base}/grns/${id}/qc`, body, { headers: idempotencyHeaders(key) });
  }

  vendors(q: string): Observable<Page<VendorOption>> {
    return this.http.get<Page<VendorOption>>(`${this.base}/vendors`, { params: params({ q, status: 'ACTIVE', size: 200 }) });
  }
}
