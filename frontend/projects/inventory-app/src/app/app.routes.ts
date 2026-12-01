import { Routes } from '@angular/router';
import { permissionGuard } from '@tre/platform';

const TRANSFER_VIEW = ['INVENTORY_VIEW', 'TRANSFER_REQUEST', 'TRANSFER_APPROVE', 'TRANSFER_DISPATCH', 'TRANSFER_RECEIVE', 'TRANSFER_DISCREPANCY_RESOLVE'];
const ADJUST_VIEW = ['INVENTORY_VIEW', 'INVENTORY_ADJUST_REQUEST', 'INVENTORY_ADJUST_APPROVE'];

const INVENTORY_ROUTES: Routes = [
  { path: '', pathMatch: 'full', redirectTo: 'stock' },
  {
    path: 'stock', title: 'Stock · TRE', canMatch: [permissionGuard], data: { permissions: ['INVENTORY_VIEW'] },
    loadComponent: () => import('./pages/stock/stock-page').then((m) => m.StockPage),
  },
  {
    path: 'rolls', title: 'Fabric rolls · TRE', canMatch: [permissionGuard], data: { permissions: ['INVENTORY_VIEW'] },
    loadComponent: () => import('./pages/rolls/rolls-page').then((m) => m.RollsPage),
  },
  {
    path: 'ledger', title: 'Stock ledger · TRE', canMatch: [permissionGuard], data: { permissions: ['INVENTORY_VIEW'] },
    loadComponent: () => import('./pages/ledger/ledger-page').then((m) => m.LedgerPage),
  },
  {
    path: 'transfers', title: 'Transfers · TRE', canMatch: [permissionGuard], data: { permissions: TRANSFER_VIEW },
    loadComponent: () => import('./pages/transfers/transfers-page').then((m) => m.TransfersPage),
  },
  {
    path: 'transfers/requests/:id', title: 'Stock request · TRE', canMatch: [permissionGuard], data: { permissions: TRANSFER_VIEW },
    loadComponent: () => import('./pages/transfer-request/transfer-request-page').then((m) => m.TransferRequestPage),
  },
  {
    path: 'transfers/orders/:id', title: 'Transfer order · TRE', canMatch: [permissionGuard], data: { permissions: TRANSFER_VIEW },
    loadComponent: () => import('./pages/transfer-order/transfer-order-page').then((m) => m.TransferOrderPage),
  },
  {
    path: 'transfers/dispatches/:id', title: 'Delivery challan · TRE', canMatch: [permissionGuard], data: { permissions: TRANSFER_VIEW },
    loadComponent: () => import('./pages/dispatch/dispatch-page').then((m) => m.DispatchPage),
  },
  {
    path: 'adjustments', title: 'Stock adjustments · TRE', canMatch: [permissionGuard], data: { permissions: ADJUST_VIEW },
    loadComponent: () => import('./pages/adjustments/adjustments-page').then((m) => m.AdjustmentsPage),
  },
];

export default INVENTORY_ROUTES;
