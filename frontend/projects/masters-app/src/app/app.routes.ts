import { Routes } from '@angular/router';
import { permissionGuard } from '@tre/platform';

const MASTERS_ROUTES: Routes = [
  { path: '', pathMatch: 'full', redirectTo: 'products' },
  {
    path: 'products', title: 'Products · TRE', canMatch: [permissionGuard], data: { permissions: ['CATALOG_VIEW', 'CATALOG_PRODUCT_MANAGE'] },
    loadComponent: () => import('./pages/products/products-page').then((m) => m.ProductsPage),
  },
  {
    path: 'prices', title: 'Prices · TRE', canMatch: [permissionGuard], data: { permissions: ['CATALOG_VIEW', 'CATALOG_PRICE_MANAGE'] },
    loadComponent: () => import('./pages/prices/prices-page').then((m) => m.PricesPage),
  },
  {
    path: 'tax', title: 'Tax rules · TRE', canMatch: [permissionGuard], data: { permissions: ['CATALOG_VIEW', 'CATALOG_TAX_MANAGE'] },
    loadComponent: () => import('./pages/tax/tax-page').then((m) => m.TaxPage),
  },
  {
    path: 'vendors', title: 'Vendors · TRE', canMatch: [permissionGuard], data: { permissions: ['VENDOR_VIEW'] },
    loadComponent: () => import('./pages/vendors/vendors-page').then((m) => m.VendorsPage),
  },
];

export default MASTERS_ROUTES;
