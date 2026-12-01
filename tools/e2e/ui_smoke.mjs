// Browser smoke test of the web UI through the gateway, run after the API suites (t_org .. t_sales) have created
// their users and data. It drives a real Chromium: sign-in at the identity service, the shell, every remote, a POS
// sale paid in cash, and checks that the page logged no errors and no CSP violations.
//
//   TRE_E2E_ADMIN_PASSWORD=... TRE_E2E_PURCHASE_PASSWORD=... node tools/e2e/ui_smoke.mjs
//
// Needs Playwright with Chromium (npm i -D playwright && npx playwright install chromium) and the stack on
// http://localhost:8080 (override with TRE_E2E_GATEWAY). Screenshots go to TRE_E2E_SHOTS (default ./ui-smoke-shots).
// TRE_E2E_INSECURE_TLS=1 accepts a self-signed certificate, for an https:// test gateway only.
import { mkdirSync } from 'node:fs';
import { join } from 'node:path';
import { chromium } from 'playwright';

const GW = process.env.TRE_E2E_GATEWAY ?? 'http://localhost:8080';
const SHOTS = process.env.TRE_E2E_SHOTS ?? 'ui-smoke-shots';
const INSECURE_TLS = process.env.TRE_E2E_INSECURE_TLS === '1';
// Each run sells one piece of this SKU at B01; t_sales leaves a few M shirts there. Point it at another piece-goods
// SKU with saleable stock at B01 when those run out.
const POS_SKU = process.env.TRE_E2E_POS_SKU ?? 'SHRT-1001-M-BLU';
const ADMIN_PW = need('TRE_E2E_ADMIN_PASSWORD');
const USER_PW = need('TRE_E2E_PURCHASE_PASSWORD'); // the API suites give b01cash, pexec and cwstore this password
mkdirSync(SHOTS, { recursive: true });

let passed = 0;
const failures = [];
function check(name, ok, detail = '') {
  if (ok) {
    passed++;
    console.log(`PASS ${name}`);
  } else {
    failures.push(name);
    console.log(`FAIL ${name} ${detail}`);
  }
}
function need(k) {
  if (!process.env[k]) {
    console.error(`Set ${k}.`);
    process.exit(2);
  }
  return process.env[k];
}

const browser = await chromium.launch();

/** One signed-in user in a fresh browser context; collects console errors and CSP reports. */
async function session(username, password) {
  const ctx = await browser.newContext({ viewport: { width: 1440, height: 900 }, ignoreHTTPSErrors: INSECURE_TLS });
  const page = await ctx.newPage();
  const problems = [];
  page.on('console', (m) => {
    if (m.type() === 'error') problems.push(m.text());
  });
  page.on('pageerror', (e) => problems.push(String(e)));
  await page.goto(GW + '/');
  await page.waitForURL(/\/login/, { timeout: 20000 });
  await page.fill('input[name=username]', username);
  await page.fill('input[name=password]', password);
  await Promise.all([page.waitForURL((u) => u.toString().startsWith(GW), { timeout: 20000 }), page.click('button[type=submit]')]);
  await page.waitForSelector('text=Sign out', { timeout: 20000 });
  return { ctx, page, problems };
}

/** Opens a route and waits for the remote to render its page header (or a known element). */
async function visit(page, path, ready) {
  await page.goto(GW + path);
  await page.waitForSelector(ready, { timeout: 20000 });
  // Let the page's first API calls settle.
  await page.waitForLoadState('networkidle');
}

function clean(problems, name) {
  // A 4xx that a page shows as a message is expected behaviour, not a script error.
  const real = problems.filter((p) => !/status of 4\d\d/.test(p));
  check(`${name}: no script errors or CSP violations`, real.length === 0, real.slice(0, 3).join(' | '));
  problems.length = 0;
}

try {
  // ---------------------------------------------------------------- administrator: shell and back-office remotes
  const admin = await session('admin', ADMIN_PW);
  check('admin signs in through the gateway and lands on the shell', await admin.page.isVisible('text=Sign out'));
  await visit(admin.page, '/admin/users', 'h1:has-text("Users")');
  check('admin: users list shows accounts', (await admin.page.locator('tbody tr').count()) >= 5);
  await visit(admin.page, '/admin/settings', 'h1:has-text("Settings")');
  check('admin: settings definitions load', (await admin.page.locator('text=return.window-days').count()) >= 1);
  await visit(admin.page, '/masters/products', 'h1:has-text("Products")');
  check('masters: products list shows the catalog', (await admin.page.locator('tbody tr.is-clickable').count()) >= 1);
  await admin.page.locator('tbody tr.is-clickable').first().click();
  await admin.page.waitForSelector('text=Variants (');
  check('masters: product detail shows variants', await admin.page.isVisible('text=Variants ('));
  await visit(admin.page, '/masters/vendors', 'h1:has-text("Vendors")');
  check('masters: vendors list loads', (await admin.page.locator('tbody tr.is-clickable').count()) >= 1);
  await visit(admin.page, '/inventory/stock', 'h1:has-text("Stock")');
  check('inventory: stock balances load', (await admin.page.locator('tbody tr').count()) >= 1);
  await visit(admin.page, '/inventory/ledger', 'h1:has-text("Stock ledger")');
  await admin.page.fill('#fr', '2026-01-01');
  await admin.page.click('button:has-text("Show")');
  await admin.page.waitForLoadState('networkidle');
  check('inventory: ledger shows movements', (await admin.page.locator('tbody tr td.tre-mono').count()) >= 1);
  await visit(admin.page, '/inventory/transfers', 'h1:has-text("Transfers")');
  check('inventory: transfers page loads', await admin.page.isVisible('role=tab[name="Requests"]'));
  await visit(admin.page, '/purchase/orders', 'text=You do not have access');
  check('admin without purchase rights is sent to the forbidden page', admin.page.url().endsWith('/forbidden'));
  await admin.page.screenshot({ path: join(SHOTS, '01-admin-forbidden.png') });
  clean(admin.problems, 'admin');
  await admin.ctx.close();

  // ---------------------------------------------------------------- purchase executive
  const pexec = await session('pexec', USER_PW);
  await visit(pexec.page, '/purchase/orders', 'h1:has-text("Purchase orders")');
  check('purchase: orders list shows the API suite orders', (await pexec.page.locator('tbody tr.is-clickable').count()) >= 1);
  await pexec.page.locator('tbody tr.is-clickable').first().click();
  await pexec.page.waitForSelector('text=Order total');
  check('purchase: order detail shows totals and lines', (await pexec.page.locator('table.tre-table tbody tr').count()) >= 1);
  await pexec.page.screenshot({ path: join(SHOTS, '02-purchase-order.png') });
  await visit(pexec.page, '/purchase/orders/new', 'h1:has-text("New purchase order")');
  check('purchase: new order form opens', await pexec.page.isVisible('#item-code'));
  clean(pexec.problems, 'purchase');
  await pexec.ctx.close();

  // ---------------------------------------------------------------- store keeper: receipts
  const store = await session('cwstore', USER_PW);
  await visit(store.page, '/purchase/receipts', 'h1:has-text("Goods receipts")');
  check('purchase: goods receipts list loads', (await store.page.locator('tbody tr.is-clickable').count()) >= 1);
  await store.page.locator('tbody tr.is-clickable').first().click();
  await store.page.waitForSelector('h1:has-text("Goods receipt")');
  check('purchase: receipt detail opens', await store.page.isVisible('text=Vendor challan'));
  clean(store.problems, 'store');
  await store.ctx.close();

  // ---------------------------------------------------------------- cashier: a cash sale on the POS
  const cash = await session('b01cash', USER_PW);
  const page = cash.page;
  await visit(page, '/pos/bill', 'text=Terminal');
  // The shell's location switcher is also a select, so pick the one that lists the terminal.
  const terminal = page.locator('select:has(option:has-text("B01T01"))');
  const value = await terminal.locator('option', { hasText: 'B01T01' }).getAttribute('value');
  await terminal.selectOption(value);
  await page.waitForLoadState('networkidle');
  if (await page.isVisible('a:has-text("Open shift")')) {
    await page.click('a:has-text("Open shift")');
    await page.waitForSelector('#of');
    await page.fill('#of', '1000');
    await page.click('button:has-text("Open shift")');
    await page.waitForSelector('text=Close shift', { timeout: 20000 });
    await visit(page, '/pos/bill', '#scan');
  }
  await page.waitForSelector('#scan:enabled', { timeout: 20000 }); // enabled only on the cashier's own open shift
  check('pos: cashier has an open shift on B01T01', await page.isEnabled('#scan'));
  await page.fill('#scan', POS_SKU);
  await page.press('#scan', 'Enter');
  // The SKU also appears in an error banner (for example when stock ran out), so look for it in the bill's table.
  const billLine = page.locator(`table tbody tr:has-text("${POS_SKU}")`);
  await billLine.first().waitFor({ timeout: 20000 }).catch(() => {});
  check('pos: scanned item is on the bill', (await billLine.count()) === 1,
    await page.locator('.tre-alert').allInnerTexts().then((t) => t.join(' | ')));
  await page.click('button.pay');
  await page.waitForSelector('#pay-title');
  await page.click('button:has-text("Complete sale")');
  await page.waitForSelector('button:has-text("Print receipt")', { timeout: 30000 });
  check('pos: cash sale completes and offers the receipt', true);
  await page.screenshot({ path: join(SHOTS, '03-pos-receipt.png'), fullPage: true });
  await visit(page, '/pos/invoices', 'h1');
  check('pos: invoice list shows today\'s invoices', (await page.locator('tbody tr').count()) >= 1);
  await visit(page, '/pos/returns', '#inv');
  await page.waitForSelector('#inv:enabled', { timeout: 20000 });
  check('pos: returns page opens on the cashier\'s shift', await page.isEnabled('#inv'));
  clean(cash.problems, 'pos');
  await page.click('text=Sign out');
  await page.waitForURL((u) => !u.toString().includes('/pos/'), { timeout: 20000 });
  check('sign-out leaves the application', true);
  await cash.ctx.close();
} catch (e) {
  failures.push(`aborted: ${e.message.split('\n')[0]}`);
  console.log(`FAIL aborted: ${e.message}`);
} finally {
  await browser.close();
}

console.log(`${passed}/${passed + failures.length} checks passed`);
process.exit(failures.length ? 1 : 0);
