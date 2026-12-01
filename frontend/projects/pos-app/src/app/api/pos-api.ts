import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Page, idempotencyHeaders, params } from '@tre/platform';
import { Observable } from 'rxjs';
import {
  BillView, CreditNoteView, Customer, InvoiceDetail, Invoice, ReasonCode, ReturnDetail, ReturnQuote, ReturnRequest,
  ReturnableInvoice, ShiftSummary, TenderInput, Terminal, CashMovement, Bill,
} from './models';

const SAL = '/api/sales/v1';

/** Thin typed client for sales-service through the gateway. Every write that can be retried carries its own key. */
@Injectable({ providedIn: 'root' })
export class PosApi {
  private readonly http = inject(HttpClient);

  terminals(locationId: number): Observable<Terminal[]> {
    return this.http.get<Terminal[]>(`${SAL}/terminals`, { params: params({ locationId }) });
  }

  currentShift(terminalId: number): Observable<ShiftSummary> {
    return this.http.get<ShiftSummary>(`${SAL}/shifts/current`, { params: params({ terminalId }) });
  }

  shift(id: number): Observable<ShiftSummary> {
    return this.http.get<ShiftSummary>(`${SAL}/shifts/${id}`);
  }

  openShift(terminalId: number, openingFloat: number): Observable<ShiftSummary> {
    return this.http.post<ShiftSummary>(`${SAL}/shifts`, { terminalId, openingFloat });
  }

  cashMovement(shiftId: number, body: { movementType: string; amount: number; reference?: string; reasonCode?: string }): Observable<CashMovement> {
    return this.http.post<CashMovement>(`${SAL}/shifts/${shiftId}/cash-movements`, body);
  }

  closeShift(shiftId: number, countedCash: number, version: number, note: string | null): Observable<ShiftSummary> {
    return this.http.post<ShiftSummary>(`${SAL}/shifts/${shiftId}/close`, { countedCash, version, note });
  }

  openBills(terminalId: number): Observable<Bill[]> {
    return this.http.get<Bill[]>(`${SAL}/bills`, { params: params({ terminalId }) });
  }

  bill(billUuid: string): Observable<BillView> {
    return this.http.get<BillView>(`${SAL}/bills/${billUuid}`);
  }

  addLine(billUuid: string, body: { lineUuid: string; scannedCode: string; quantity: number; terminalId: number; customerId?: number | null }): Observable<BillView> {
    return this.http.post<BillView>(`${SAL}/bills/${billUuid}/lines`, body);
  }

  changeQuantity(billUuid: string, lineUuid: string, quantity: number): Observable<BillView> {
    return this.http.patch<BillView>(`${SAL}/bills/${billUuid}/lines/${lineUuid}`, { quantity });
  }

  removeLine(billUuid: string, lineUuid: string): Observable<BillView> {
    return this.http.delete<BillView>(`${SAL}/bills/${billUuid}/lines/${lineUuid}`);
  }

  discount(billUuid: string, body: { lineUuid?: string | null; percent: number; overrideToken?: string | null }): Observable<BillView> {
    return this.http.post<BillView>(`${SAL}/bills/${billUuid}/discount`, body);
  }

  setCustomer(billUuid: string, customerId: number | null): Observable<BillView> {
    return this.http.put<BillView>(`${SAL}/bills/${billUuid}/customer`, { customerId });
  }

  abandon(billUuid: string, reason: string): Observable<BillView> {
    return this.http.post<BillView>(`${SAL}/bills/${billUuid}/abandon`, { reason });
  }

  finalize(billUuid: string, key: string, body: { tenders: TenderInput[]; expectedNetTotal: number; cashReceived?: number | null }): Observable<InvoiceDetail> {
    return this.http.post<InvoiceDetail>(`${SAL}/bills/${billUuid}/finalize`, body, { headers: idempotencyHeaders(key) });
  }

  findCustomers(query: { mobile?: string; gstin?: string }): Observable<Customer[]> {
    return this.http.get<Customer[]>(`${SAL}/customers`, { params: params(query) });
  }

  createCustomer(body: { mobile?: string; name?: string; gstin?: string; legalName?: string; city?: string; marketingConsent?: boolean }): Observable<Customer> {
    return this.http.post<Customer>(`${SAL}/customers`, body);
  }

  invoices(query: { locationId: number | null; from?: string; to?: string; shiftId?: number; page?: number; size?: number }): Observable<Page<Invoice>> {
    return this.http.get<Page<Invoice>>(`${SAL}/invoices`, { params: params(query) });
  }

  invoice(id: number): Observable<InvoiceDetail> {
    return this.http.get<InvoiceDetail>(`${SAL}/invoices/${id}`);
  }

  voidInvoice(id: number, key: string, reasonCode: string, overrideToken: string | null): Observable<InvoiceDetail> {
    return this.http.post<InvoiceDetail>(`${SAL}/invoices/${id}/void`, { reasonCode, overrideToken }, { headers: idempotencyHeaders(key) });
  }

  returnable(invoiceNumber: string): Observable<ReturnableInvoice> {
    return this.http.get<ReturnableInvoice>(`${SAL}/returns/returnable`, { params: params({ invoiceNumber }) });
  }

  quoteReturn(body: ReturnRequest): Observable<ReturnQuote> {
    return this.http.post<ReturnQuote>(`${SAL}/returns/quote`, body);
  }

  postReturn(key: string, body: ReturnRequest): Observable<ReturnDetail> {
    return this.http.post<ReturnDetail>(`${SAL}/returns`, body, { headers: idempotencyHeaders(key) });
  }

  creditNote(number: string): Observable<CreditNoteView> {
    return this.http.get<CreditNoteView>(`${SAL}/credit-notes/by-number`, { params: params({ number }) });
  }

  reasonCodes(group: string): Observable<ReasonCode[]> {
    return this.http.get<ReasonCode[]>('/api/organization/v1/reason-codes', { params: params({ group }) });
  }

  /** A supervisor signs in on this terminal to approve one action; the token is single use and expires in minutes. */
  override(body: {
    supervisorUsername: string; supervisorPassword: string; action: string; referenceType: string; referenceId: string;
    locationId: number; requestedValue: number | null; reasonCode: string;
  }): Observable<{ overrideToken: string }> {
    return this.http.post<{ overrideToken: string }>('/api/identity/v1/overrides', body);
  }
}
