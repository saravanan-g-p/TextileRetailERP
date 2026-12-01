import { Routes } from '@angular/router';
import { permissionGuard } from '@tre/platform';

/** POS routes, mounted by the shell under /pos (and by this app's own dev bootstrap). */
const POS_ROUTES: Routes = [
  { path: '', pathMatch: 'full', redirectTo: 'bill' },
  {
    path: 'bill', title: 'Billing · TRE', canMatch: [permissionGuard], data: { permissions: ['POS_BILL'] },
    loadComponent: () => import('./pages/bill/bill-page').then((m) => m.BillPage),
  },
  {
    path: 'returns', title: 'Returns · TRE', canMatch: [permissionGuard], data: { permissions: ['POS_RETURN'] },
    loadComponent: () => import('./pages/returns/returns-page').then((m) => m.ReturnsPage),
  },
  {
    path: 'invoices', title: 'Invoices · TRE', canMatch: [permissionGuard], data: { permissions: ['POS_BILL', 'POS_RETURN'] },
    loadComponent: () => import('./pages/invoices/invoices-page').then((m) => m.InvoicesPage),
  },
  {
    path: 'invoices/:id', title: 'Invoice · TRE', canMatch: [permissionGuard], data: { permissions: ['POS_BILL', 'POS_RETURN'] },
    loadComponent: () => import('./pages/invoice-detail/invoice-detail-page').then((m) => m.InvoiceDetailPage),
  },
  {
    path: 'shift', title: 'Shift · TRE', canMatch: [permissionGuard], data: { permissions: ['POS_SHIFT_MANAGE'] },
    loadComponent: () => import('./pages/shift/shift-page').then((m) => m.ShiftPage),
  },
];

export default POS_ROUTES;
