import { Routes } from '@angular/router';
import { permissionGuard } from '@tre/platform';

const ORDER_VIEW = ['PURCHASE_PO_CREATE', 'PURCHASE_PO_APPROVE', 'PURCHASE_PO_CANCEL', 'PURCHASE_GRN_POST'];
const GRN_VIEW = ['PURCHASE_GRN_POST', 'PURCHASE_QC_POST', 'PURCHASE_PO_CREATE'];

const PURCHASE_ROUTES: Routes = [
  { path: '', pathMatch: 'full', redirectTo: 'orders' },
  {
    path: 'orders', title: 'Purchase orders · TRE', canMatch: [permissionGuard], data: { permissions: ORDER_VIEW },
    loadComponent: () => import('./pages/orders/orders-page').then((m) => m.OrdersPage),
  },
  {
    path: 'orders/new', title: 'New purchase order · TRE', canMatch: [permissionGuard], data: { permissions: ['PURCHASE_PO_CREATE'] },
    loadComponent: () => import('./pages/order-new/order-new-page').then((m) => m.OrderNewPage),
  },
  {
    path: 'orders/:id', title: 'Purchase order · TRE', canMatch: [permissionGuard], data: { permissions: ORDER_VIEW },
    loadComponent: () => import('./pages/order-detail/order-detail-page').then((m) => m.OrderDetailPage),
  },
  {
    path: 'approvals', title: 'Approvals · TRE', canMatch: [permissionGuard], data: { permissions: ['PURCHASE_PO_APPROVE'] },
    loadComponent: () => import('./pages/approvals/approvals-page').then((m) => m.ApprovalsPage),
  },
  {
    path: 'receipts', title: 'Goods receipts · TRE', canMatch: [permissionGuard], data: { permissions: GRN_VIEW },
    loadComponent: () => import('./pages/receipts/receipts-page').then((m) => m.ReceiptsPage),
  },
  {
    path: 'receipts/new', title: 'Receive goods · TRE', canMatch: [permissionGuard], data: { permissions: ['PURCHASE_GRN_POST'] },
    loadComponent: () => import('./pages/receipt-new/receipt-new-page').then((m) => m.ReceiptNewPage),
  },
  {
    path: 'receipts/:id', title: 'Goods receipt · TRE', canMatch: [permissionGuard], data: { permissions: GRN_VIEW },
    loadComponent: () => import('./pages/receipt-detail/receipt-detail-page').then((m) => m.ReceiptDetailPage),
  },
];

export default PURCHASE_ROUTES;
