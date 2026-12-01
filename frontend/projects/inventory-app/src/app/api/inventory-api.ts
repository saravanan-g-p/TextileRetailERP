import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Page, idempotencyHeaders, params } from '@tre/platform';
import { Observable } from 'rxjs';

// Field names match inventory-service StockViews / TransferDtos / AdjustmentDtos.
/** Stock zones (BR-INV-04); goods in transit sit at the transit location, not in a zone. */
export const ZONES = ['SALEABLE', 'REMNANT', 'QC_HOLD', 'RETURNS', 'DAMAGED', 'REJECTED', 'DISCREPANCY', 'WIP'] as const;
/** Zones a user may adjust by hand (the API refuses the others). */
export const ADJUSTABLE_ZONES = ['SALEABLE', 'QC_HOLD', 'DAMAGED', 'REJECTED', 'RETURNS', 'REMNANT'] as const;

export interface BalanceRow {
  variantId: number; skuCode: string; stockUomCode: string; locationId: number; zone: string; onHandQty: number; reservedQty: number;
  availableQty: number; updatedAt: string;
}
export interface RollRow {
  id: number; rollBarcode: string; variantId: number; skuCode: string; parentRollId: number | null; sourceType: string; sourceDocId: number;
  locationId: number; zone: string; originalLength: number; remainingLength: number; reservedLength: number; availableLength: number;
  status: string; receivedAt: string;
}
export interface LedgerRow {
  id: number; movementType: string; variantId: number; rollId: number | null; quantity: number; stockUomCode: string; fromLocationId: number | null;
  fromZone: string | null; toLocationId: number | null; toZone: string | null; unitCost: number; totalValue: number; sourceService: string;
  sourceDocType: string; sourceDocId: number; sourceDocNumber: string; sourceLineId: number; businessDate: string; postedAt: string; actorId: string;
}
export interface ValuationRow { variantId: number; skuCode: string; locationId: number; zone: string; onHandQty: number; avgUnitCost: number; value: number }

export interface TransferRequest {
  id: number; requestNumber: string; requestingLocationId: number; supplyingLocationId: number; requiredByDate: string | null; status: string;
  remarks: string | null; submittedAt: string | null; decidedBy: string | null; decidedAt: string | null; rejectReason: string | null;
  createdBy: string; createdAt: string; version: number;
}
export interface TransferRequestLine { id: number; lineNo: number; variantId: number; skuCode: string; requestedQty: number; approvedQty: number | null; remarks: string | null }
export interface TransferRequestDetail { request: TransferRequest; lines: TransferRequestLine[]; transferOrderId: number | null }

export interface TransferOrder {
  id: number; transferNumber: string; transferRequestId: number | null; fromLocationId: number; toLocationId: number; transitLocationId: number;
  status: string; expectedArrivalDate: string | null; approvedBy: string | null; approvedAt: string | null; cancelledAt: string | null;
  cancelReasonCode: string | null; reconciledAt: string | null; createdBy: string; createdAt: string; version: number;
}
export interface TransferOrderLine {
  id: number; lineNo: number; variantId: number; skuCode: string; stockUomCode: string; trackingType: string; orderedQty: number;
  dispatchedQty: number; shortClosedQty: number;
}
export interface Dispatch {
  id: number; dispatchNumber: string; transferOrderId: number; dispatchedAt: string; dispatchedBy: string; vehicleNo: string | null;
  carrierName: string | null; packageCount: number | null; totalValue: number; status: string;
}
export interface TransferOrderDetail { order: TransferOrder; lines: TransferOrderLine[]; dispatches: Dispatch[] }
export interface DispatchLine { id: number; transferOrderLineId: number; variantId: number; skuCode: string; rollId: number | null; rollBarcode: string | null; quantity: number; unitCost: number }
export interface Receipt { id: number; receiptNumber: string; transferDispatchId: number; receivedAt: string; receivedBy: string; remarks: string | null }
export interface DispatchDetail { dispatch: Dispatch; order: TransferOrder; lines: DispatchLine[]; receipt: Receipt | null }
export interface Discrepancy {
  id: number; transferReceiptLineId: number; discrepancyType: string; quantity: number; valueAtCost: number; status: string;
  resolutionReasonCode: string | null; resolutionNote: string | null; recordedBy: string; recordedAt: string; resolvedBy: string | null;
  resolvedAt: string | null; version: number; variantId: number; rollId: number | null; transferOrderId: number; transferNumber: string;
  fromLocationId: number; toLocationId: number;
}

export interface Adjustment {
  id: number; adjustmentNumber: string; locationId: number; reasonCode: string; reasonText: string | null; status: string; netValue: number;
  requestedBy: string; approvedBy: string | null; approvedAt: string | null; postedAt: string | null; createdAt: string; version: number;
}
export interface AdjustmentLine {
  id: number; lineNo: number; variantId: number; skuCode: string; rollId: number | null; rollBarcode: string | null; zone: string;
  direction: 'IN' | 'OUT'; quantity: number; unitCost: number; lineValue: number;
}
export interface AdjustmentDetail { adjustment: Adjustment; lines: AdjustmentLine[]; grossValue: number }

@Injectable({ providedIn: 'root' })
export class InventoryApi {
  private readonly http = inject(HttpClient);
  private readonly base = '/api/inventory/v1';

  balances(f: { locationId: number | null; variantId: number | null; zone: string | null; includeZero: boolean; page: number }): Observable<Page<BalanceRow>> {
    return this.http.get<Page<BalanceRow>>(`${this.base}/balances`, { params: params({ ...f, size: 100 }) });
  }
  rolls(f: { locationId: number | null; variantId: number | null; status: string | null; page: number }): Observable<Page<RollRow>> {
    return this.http.get<Page<RollRow>>(`${this.base}/rolls`, { params: params({ ...f, size: 100 }) });
  }
  roll(barcode: string): Observable<RollRow> { return this.http.get<RollRow>(`${this.base}/rolls/${encodeURIComponent(barcode)}`); }
  ledger(f: { locationId: number | null; variantId: number | null; sourceDocType: string | null; from: string | null; to: string | null; page: number }): Observable<Page<LedgerRow>> {
    return this.http.get<Page<LedgerRow>>(`${this.base}/ledger`, { params: params({ ...f, size: 100 }) });
  }
  valuation(locationId: number | null, page: number): Observable<Page<ValuationRow>> {
    return this.http.get<Page<ValuationRow>>(`${this.base}/reports/stock-valuation`, { params: params({ locationId, page, size: 100 }) });
  }

  requests(f: { requestingLocationId?: number | null; supplyingLocationId?: number | null; status?: string | null; page: number }): Observable<Page<TransferRequest>> {
    return this.http.get<Page<TransferRequest>>(`${this.base}/transfer-requests`, { params: params({ ...f, size: 50 }) });
  }
  request(id: number): Observable<TransferRequestDetail> { return this.http.get<TransferRequestDetail>(`${this.base}/transfer-requests/${id}`); }
  createRequest(body: { requestingLocationId: number; supplyingLocationId: number | null; requiredByDate: string | null; remarks: string | null;
    lines: { variantId: number; quantity: number; remarks: string | null }[] }): Observable<TransferRequestDetail> {
    return this.http.post<TransferRequestDetail>(`${this.base}/transfer-requests`, body);
  }
  approveRequest(id: number, body: { version: number; lines: { lineId: number; approvedQty: number }[]; expectedArrivalDate: string | null }): Observable<TransferRequestDetail> {
    return this.http.post<TransferRequestDetail>(`${this.base}/transfer-requests/${id}/approve`, body);
  }
  rejectRequest(id: number, version: number, reason: string): Observable<TransferRequestDetail> {
    return this.http.post<TransferRequestDetail>(`${this.base}/transfer-requests/${id}/reject`, { version, reason });
  }
  cancelRequest(id: number, version: number): Observable<TransferRequestDetail> {
    return this.http.post<TransferRequestDetail>(`${this.base}/transfer-requests/${id}/cancel`, { version });
  }

  orders(f: { fromLocationId?: number | null; toLocationId?: number | null; status?: string | null; page: number }): Observable<Page<TransferOrder>> {
    return this.http.get<Page<TransferOrder>>(`${this.base}/transfer-orders`, { params: params({ ...f, size: 50 }) });
  }
  order(id: number): Observable<TransferOrderDetail> { return this.http.get<TransferOrderDetail>(`${this.base}/transfer-orders/${id}`); }
  dispatch(key: string, id: number, body: { version: number; lines: { transferOrderLineId: number; quantity: number | null; rollBarcodes: string[] | null }[];
    vehicleNo: string | null; carrierName: string | null; packageCount: number | null }): Observable<Dispatch> {
    return this.http.post<Dispatch>(`${this.base}/transfer-orders/${id}/dispatch`, body, { headers: idempotencyHeaders(key) });
  }
  dispatchDetail(id: number): Observable<DispatchDetail> { return this.http.get<DispatchDetail>(`${this.base}/transfer-dispatches/${id}`); }
  receive(key: string, id: number, body: { lines: { dispatchLineId: number; receivedGoodQty: number; receivedDamagedQty: number | null; excessQty: number | null }[];
    remarks: string | null }): Observable<DispatchDetail> {
    return this.http.post<DispatchDetail>(`${this.base}/transfer-dispatches/${id}/receive`, body, { headers: idempotencyHeaders(key) });
  }
  discrepancies(status: string | null, locationId: number | null): Observable<Discrepancy[]> {
    return this.http.get<Discrepancy[]>(`${this.base}/transfer-discrepancies`, { params: params({ status, locationId }) });
  }
  resolve(id: number, version: number, resolution: string, note: string): Observable<Discrepancy> {
    return this.http.post<Discrepancy>(`${this.base}/transfer-discrepancies/${id}/resolve`, { version, resolution, note });
  }

  adjustments(locationId: number | null, status: string | null, page: number): Observable<Page<Adjustment>> {
    return this.http.get<Page<Adjustment>>(`${this.base}/adjustments`, { params: params({ locationId, status, page, size: 50 }) });
  }
  adjustment(id: number): Observable<AdjustmentDetail> { return this.http.get<AdjustmentDetail>(`${this.base}/adjustments/${id}`); }
  createAdjustment(body: { locationId: number; reasonCode: string; reasonText: string | null;
    lines: { variantId: number; zone: string; direction: 'IN' | 'OUT'; quantity: number; unitCost: number | null; rollBarcode: string | null }[] }): Observable<AdjustmentDetail> {
    return this.http.post<AdjustmentDetail>(`${this.base}/adjustments`, body);
  }
  approveAdjustment(id: number, version: number, comment: string | null): Observable<AdjustmentDetail> {
    return this.http.post<AdjustmentDetail>(`${this.base}/adjustments/${id}/approve`, { version, comment });
  }
  rejectAdjustment(id: number, version: number, comment: string | null): Observable<AdjustmentDetail> {
    return this.http.post<AdjustmentDetail>(`${this.base}/adjustments/${id}/reject`, { version, comment });
  }
}
