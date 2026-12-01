/** Areas of the application. A link is shown when the user has any of its permissions. */
export interface NavLink {
  label: string;
  path: string;
  permissions: string[];
}

export interface NavArea {
  key: string;
  label: string;
  description: string;
  permissions: string[];
  links: NavLink[];
}

const POS = ['POS_BILL', 'POS_RETURN', 'POS_SHIFT_MANAGE'];
const MASTERS = ['CATALOG_VIEW', 'CATALOG_PRODUCT_MANAGE', 'CATALOG_PRICE_MANAGE', 'CATALOG_TAX_MANAGE', 'VENDOR_VIEW'];
const PURCHASE = ['PURCHASE_PO_CREATE', 'PURCHASE_PO_APPROVE', 'PURCHASE_GRN_POST', 'PURCHASE_QC_POST'];
const TRANSFERS = ['TRANSFER_REQUEST', 'TRANSFER_APPROVE', 'TRANSFER_DISPATCH', 'TRANSFER_RECEIVE', 'TRANSFER_DISCREPANCY_RESOLVE'];
const INVENTORY = ['INVENTORY_VIEW', 'INVENTORY_ADJUST_REQUEST', 'INVENTORY_ADJUST_APPROVE', ...TRANSFERS];
const ADMIN = ['ADMIN_USER_MANAGE', 'ADMIN_LOCATION_MANAGE', 'ADMIN_SETTINGS_MANAGE'];

export const NAV: NavArea[] = [
  {
    key: 'pos', label: 'Point of sale', description: 'Billing, returns, credit notes and the cash drawer', permissions: POS,
    links: [
      { label: 'Billing', path: '/pos/bill', permissions: ['POS_BILL'] },
      { label: 'Returns', path: '/pos/returns', permissions: ['POS_RETURN'] },
      { label: 'Invoices', path: '/pos/invoices', permissions: ['POS_BILL', 'POS_RETURN'] },
      { label: 'Shift', path: '/pos/shift', permissions: ['POS_SHIFT_MANAGE'] },
    ],
  },
  {
    key: 'inventory', label: 'Inventory', description: 'Stock by zone, fabric rolls, ledger, transfers and adjustments', permissions: INVENTORY,
    links: [
      { label: 'Stock', path: '/inventory/stock', permissions: ['INVENTORY_VIEW'] },
      { label: 'Fabric rolls', path: '/inventory/rolls', permissions: ['INVENTORY_VIEW'] },
      { label: 'Ledger', path: '/inventory/ledger', permissions: ['INVENTORY_VIEW'] },
      { label: 'Transfers', path: '/inventory/transfers', permissions: ['INVENTORY_VIEW', ...TRANSFERS] },
      { label: 'Adjustments', path: '/inventory/adjustments', permissions: ['INVENTORY_VIEW', 'INVENTORY_ADJUST_REQUEST', 'INVENTORY_ADJUST_APPROVE'] },
    ],
  },
  {
    key: 'purchase', label: 'Purchase', description: 'Purchase orders, approvals and goods receipts', permissions: PURCHASE,
    links: [
      { label: 'Purchase orders', path: '/purchase/orders', permissions: PURCHASE },
      { label: 'Approvals', path: '/purchase/approvals', permissions: ['PURCHASE_PO_APPROVE'] },
      { label: 'Goods receipts', path: '/purchase/receipts', permissions: ['PURCHASE_GRN_POST', 'PURCHASE_QC_POST'] },
    ],
  },
  {
    key: 'masters', label: 'Masters', description: 'Products, prices, tax rules and vendors', permissions: MASTERS,
    links: [
      { label: 'Products', path: '/masters/products', permissions: ['CATALOG_VIEW', 'CATALOG_PRODUCT_MANAGE'] },
      { label: 'Prices', path: '/masters/prices', permissions: ['CATALOG_VIEW', 'CATALOG_PRICE_MANAGE'] },
      { label: 'Tax rules', path: '/masters/tax', permissions: ['CATALOG_VIEW', 'CATALOG_TAX_MANAGE'] },
      { label: 'Vendors', path: '/masters/vendors', permissions: ['VENDOR_VIEW'] },
    ],
  },
  {
    key: 'admin', label: 'Administration', description: 'Users and roles, locations and settings', permissions: ADMIN,
    links: [
      { label: 'Users', path: '/admin/users', permissions: ['ADMIN_USER_MANAGE'] },
      { label: 'Locations', path: '/admin/locations', permissions: ADMIN },
      { label: 'Settings', path: '/admin/settings', permissions: ['ADMIN_SETTINGS_MANAGE'] },
    ],
  },
];
