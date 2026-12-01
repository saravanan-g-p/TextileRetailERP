/** sales-service DTOs as the POS uses them. Amounts are JSON numbers with two decimals; quantities with three. */

export interface Terminal {
  id: number;
  code: string;
  locationId: number;
  name: string;
  receiptProfile: string | null;
  active: boolean;
}

export interface Shift {
  id: number;
  shiftNumber: string;
  terminalId: number;
  locationId: number;
  cashierUserId: string;
  businessDate: string;
  openedAt: string;
  openingFloat: number;
  closedAt: string | null;
  expectedCash: number | null;
  countedCash: number | null;
  cashVariance: number | null;
  closedBy: string | null;
  status: 'OPEN' | 'CLOSED';
  version: number;
}

export interface TenderTotal {
  methodCode: string;
  direction: 'RECEIPT' | 'REFUND';
  count: number;
  amount: number;
}

export interface CashMovement {
  id: number;
  shiftId: number;
  movementType: 'PAY_IN' | 'PAY_OUT' | 'BANK_DEPOSIT';
  amount: number;
  reference: string | null;
  reasonCode: string | null;
  recordedBy: string;
  recordedAt: string;
}

export interface ShiftSummary {
  shift: Shift;
  terminal: Terminal;
  invoiceCount: number;
  salesTotal: number;
  tenders: TenderTotal[];
  cashMovements: CashMovement[];
  expectedCashNow: number;
  openDraftBills: number;
}

export interface Customer {
  id: number;
  mobile: string | null;
  name: string | null;
  email: string | null;
  gstin: string | null;
  legalName: string | null;
  stateCode: string | null;
  city: string | null;
  version: number;
}

export interface Bill {
  id: number;
  billUuid: string;
  terminalId: number;
  shiftId: number;
  locationId: number;
  customerId: number | null;
  cashierUserId: string;
  billDiscountPct: number;
  status: 'DRAFT' | 'POSTED' | 'ABANDONED';
  startedAt: string;
  lastActivityAt: string;
  version: number;
}

export interface BillLine {
  lineUuid: string;
  lineNo: number;
  variantId: number;
  skuCode: string;
  description: string;
  hsnCode: string;
  scannedCode: string;
  rollBarcode: string | null;
  remnant: boolean;
  quantity: number;
  uomCode: string;
  unitMrp: number | null;
  unitPrice: number;
  lineDiscountPct: number;
  discountApproved: boolean;
  grossAmount: number;
  lineDiscountAmount: number;
  billDiscountShare: number;
  netAmount: number;
  reservationId: number | null;
}

export interface Totals {
  gross: number;
  lineDiscount: number;
  billDiscount: number;
  taxable: number;
  cgst: number;
  sgst: number;
  igst: number;
  cess: number;
  roundOff: number;
  net: number;
}

export interface BillView {
  bill: Bill;
  customer: Customer | null;
  lines: BillLine[];
  totals: Totals;
  cashierDiscountLimitPct: number;
}

export interface TenderInput {
  methodCode: string;
  amount: number;
  referenceNo?: string | null;
}

export interface Invoice {
  id: number;
  invoiceNumber: string;
  locationId: number;
  sellerGstin: string;
  terminalId: number;
  shiftId: number;
  invoiceDate: string;
  invoicedAt: string;
  invoiceType: 'B2C' | 'B2B';
  customerId: number | null;
  customerName: string | null;
  customerGstin: string | null;
  placeOfSupplyState: string;
  supplyType: 'INTRA_STATE' | 'INTER_STATE';
  grossAmount: number;
  lineDiscountTotal: number;
  billDiscountTotal: number;
  taxableTotal: number;
  cgstTotal: number;
  sgstTotal: number;
  igstTotal: number;
  cessTotal: number;
  roundOff: number;
  netTotal: number;
  status: string;
  stockStatus: string;
  cashierUserId: string;
  voidedAt: string | null;
  version: number;
}

export interface InvoiceLine {
  id: number;
  lineNo: number;
  variantId: number;
  skuCode: string;
  description: string;
  hsnCode: string;
  rollBarcode: string | null;
  uomCode: string;
  quantity: number;
  unitMrp: number | null;
  unitPrice: number;
  grossAmount: number;
  lineDiscountAmount: number;
  billDiscountShare: number;
  netAmount: number;
  taxableValue: number;
  gstRate: number;
  cgstAmount: number;
  sgstAmount: number;
  igstAmount: number;
  cessAmount: number;
  returnedQty: number;
}

export interface InvoiceTender {
  id: number;
  direction: string;
  methodCode: string;
  methodName: string;
  amount: number;
  referenceNo: string | null;
  recordedAt: string;
}

export interface TaxSummary {
  gstRate: number;
  taxableValue: number;
  cgst: number;
  sgst: number;
  igst: number;
  cess: number;
}

export interface InvoiceDetail {
  invoice: Invoice;
  sellerName: string | null;
  locationCode: string | null;
  lines: InvoiceLine[];
  tenders: InvoiceTender[];
  taxSummary: TaxSummary[];
  warnings: string[];
  changeDue: number | null;
}

export interface ReturnableLine {
  invoiceLineId: number;
  lineNo: number;
  skuCode: string;
  description: string;
  uomCode: string;
  cutFabric: boolean;
  quantity: number;
  returnedQty: number;
  returnableQty: number;
  unitPrice: number;
  netAmount: number;
}

export interface ReturnableInvoice {
  invoiceId: number;
  invoiceNumber: string;
  invoiceDate: string;
  locationId: number;
  status: string;
  stockStatus: string;
  customerId: number | null;
  customerName: string | null;
  netTotal: number;
  outsideWindow: boolean;
  windowDays: number;
  lines: ReturnableLine[];
}

export type ItemCondition = 'RESALEABLE' | 'DAMAGED' | 'VENDOR_DEFECT';
export type SettlementMode = 'REFUND' | 'CREDIT_NOTE' | 'EXCHANGE';

export interface ReturnRequest {
  terminalId: number;
  invoiceId: number;
  reasonCode: string;
  settlementMode: SettlementMode;
  lines: { invoiceLineId: number; quantity: number; condition: ItemCondition }[];
  refunds?: TenderInput[];
  expectedValue?: number;
  windowOverrideToken?: string;
  cashRefundOverrideToken?: string;
}

export interface ReturnQuote {
  returnValue: number;
  taxableTotal: number;
  cgstTotal: number;
  sgstTotal: number;
  igstTotal: number;
  cessTotal: number;
  outsideWindow: boolean;
  windowDays: number;
  cashRefundLimit: number;
}

export interface CreditNote {
  id: number;
  creditNoteNumber: string;
  locationId: number;
  customerId: number | null;
  salesReturnId: number;
  issuedAmount: number;
  balanceAmount: number;
  issuedAt: string;
  expiresOn: string;
  status: string;
}

export interface ReturnDetail {
  salesReturn: {
    id: number;
    returnNumber: string;
    locationId: number;
    originalInvoiceId: number | null;
    reasonCode: string;
    taxableTotal: number;
    cgstTotal: number;
    sgstTotal: number;
    igstTotal: number;
    cessTotal: number;
    returnValue: number;
    settlementMode: SettlementMode;
    stockStatus: string;
    createdAt: string;
  };
  originalInvoiceNumber: string | null;
  lines: { id: number; lineNo: number; quantity: number; itemCondition: ItemCondition; targetZone: string; lineValue: number }[];
  refunds: { id: number; methodCode: string; amount: number; referenceNo: string | null }[];
  creditNote: CreditNote | null;
}

export interface CreditNoteView {
  creditNote: CreditNote;
  currentStatus: string;
  redemptions: { id: number; salesInvoiceId: number; amount: number; redeemedAt: string }[];
}

export interface ReasonCode {
  code: string;
  description: string;
  requiresText: boolean;
}
