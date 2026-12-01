"""sales-service end-to-end checks through the gateway, with real catalog, identity and inventory.
Needs the data left by t_org.py, t_catalog.py, t_purchase.py (TRE_E2E_REAL_INVENTORY=1) and t_inventory.py: B01 holds
blue M shirts (B01 price 2499), a saleable fabric roll (240/m) and a 0.5 m remnant roll (180/m); the L shirt has no
B01 price. Covers: terminal; shift open, cash movement, close with expected cash; customers; scanning with stock
reservations (pieces, roll cuts, remnant), quantity change, line removal; discounts within the role limit and with a
single-use supervisor override; finalize (idempotent) with GST, round-off and tenders; B2B inter-state invoice (IGST);
inventory issuing the stock from the invoice event; abandon releasing reservations; returns (refund with a manager's
cash approval, credit note), exchange paid by credit note, same-day void putting fabric back on its roll; database guards."""
import os, subprocess, time, uuid
from decimal import Decimal, ROUND_HALF_UP
import login

GW = login.GW
SAL = GW + "/api/sales/v1"
INV = GW + "/api/inventory/v1"
ORG = GW + "/api/organization/v1"
IDN = GW + "/api/identity/v1"
KAFKA = os.environ.get("TRE_E2E_KAFKA_HOME")
PW = os.environ["TRE_E2E_PURCHASE_PASSWORD"]
results = []


def check(name, cond, detail=""):
    results.append((name, bool(cond)))
    print(("PASS " if cond else "FAIL ") + name, "" if cond else str(detail)[:700])


def code(r):
    try:
        return r.json().get("code")
    except ValueError:
        return None


def user(admin, name, display, roles):
    r = admin.post(IDN + "/users", json={"username": name, "displayName": display, "temporaryPassword": "Temp-Sales-2026",
                                          "roleScopes": roles})
    assert r.status_code in (201, 409), r.text
    return login.login(name, "Temp-Sales-2026", PW)[0] if r.status_code == 201 else login.login(name, PW)[0]


def idem():
    return {"Idempotency-Key": str(uuid.uuid4())}


def u():
    return str(uuid.uuid4())


def sql(db, q):
    return subprocess.run(["mysql", "-uroot", "-N", db, "-e", q], capture_output=True, text=True)


def gstin(first14):
    chars = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ"
    s = 0
    for i, c in enumerate(first14):
        p = chars.index(c) * (1 if i % 2 == 0 else 2)
        s += p // 36 + p % 36
    return first14 + chars[(36 - s % 36) % 36]


def D(x):
    return Decimal(str(x))


def money(x):
    return x.quantize(Decimal("0.01"), rounding=ROUND_HALF_UP)


def override(s, sup, action, ref_type, ref_id, value, reason="CUSTOMER_GOODWILL"):
    body = {"supervisorUsername": sup, "supervisorPassword": PW, "action": action, "referenceType": ref_type,
            "referenceId": ref_id, "locationId": B01, "requestedValue": value, "reasonCode": reason}
    r = s.post(IDN + "/overrides", json=body)
    if r.status_code == 429:  # identity limits override attempts per terminal user per minute
        time.sleep(61)
        r = s.post(IDN + "/overrides", json=body)
    assert r.status_code in (200, 201), r.text
    return r.json()["overrideToken"]


def reservation(rid):
    return mgr.get(INV + f"/reservations/{rid}").json()


def wait(fn, cond, seconds=60):
    v = None
    for _ in range(seconds):
        v = fn()
        if cond(v):
            return v
        time.sleep(1)
    return v


admin, _ = login.login("admin", os.environ["TRE_E2E_ADMIN_PASSWORD"])
locs = {l["code"]: l for l in admin.get(ORG + "/locations").json()}
B01, CW = locs["B01"]["id"], locs["CW"]["id"]
since = "2026-04-01"
cashier = user(admin, "b01cash", "B01 Cashier", [{"roleCode": "CASHIER", "locationId": B01, "validFrom": since}])
mgr = user(admin, "b01mgr", "B01 Manager", [{"roleCode": "BRANCH_MANAGER", "locationId": B01, "validFrom": since}])
user(admin, "b01sup", "B01 Floor Supervisor", [{"roleCode": "FLOOR_SUPERVISOR", "locationId": B01, "validFrom": since}])
cashier2 = user(admin, "b01cash2", "B01 Cashier 2", [{"roleCode": "CASHIER", "locationId": B01, "validFrom": since}])
M = cashier.get(GW + "/api/catalog/v1/variants/lookup?barcode=SHRT-1001-M-BLU").json()["variantId"]
all_rolls = (mgr.get(INV + f"/rolls?locationId={B01}&status=ACTIVE").json()["content"]
             + mgr.get(INV + f"/rolls?locationId={B01}&status=REMNANT").json()["content"])
saleable = [r for r in all_rolls if r["zone"] == "SALEABLE"]
remnants = [r for r in all_rolls if r["zone"] == "REMNANT" and r["remainingLength"] == 0.5]
ROLL, REMNANT = saleable[0]["rollBarcode"], remnants[0]["rollBarcode"]
roll_before = saleable[0]["remainingLength"]


def avail(variant):
    return mgr.post(INV + "/availability", json={"locationId": B01, "variantIds": [variant]}).json()[0]["available"]


def onhand(variant):
    rows = mgr.get(INV + f"/balances?locationId={B01}&variantId={variant}&zone=SALEABLE&includeZero=true").json()["content"]
    return rows[0]["onHandQty"] if rows else 0


# t_inventory.py leaves test reservations at B01 until their TTL; release them so this run starts from free stock.
for rid in sql("tre_inventory", f"SELECT id FROM stock_reservation WHERE status='ACTIVE' AND location_id={B01}").stdout.split():
    cashier.post(INV + f"/reservations/{rid}/release", json={"reason": "E2E_CLEANUP"})
m_free, m_onhand = avail(M), onhand(M)
check("baseline: B01 has free M shirts, a saleable roll and a remnant", m_free >= 6 and roll_before > 5, (m_free, roll_before))

# ------------------------------------------------------------------ terminal and shift
r = admin.post(SAL + "/terminals", json={"code": "B01T01", "locationId": B01, "name": "Counter 1"})
check("admin registers a POS terminal at the branch", r.status_code in (201, 409), r.text)
check("terminals only at branches", code(admin.post(SAL + "/terminals", json={"code": "CWT01", "locationId": CW, "name": "x"}))
      == "SAL-422-TERMINAL-LOCATION")
check("cashier cannot register terminals", cashier.post(SAL + "/terminals", json={"code": "B01T09", "locationId": B01,
      "name": "x"}).status_code == 403)
T = [t for t in cashier.get(SAL + f"/terminals?locationId={B01}").json() if t["code"] == "B01T01"][0]["id"]
check("no billing before a shift is open", code(cashier.post(SAL + f"/bills/{u()}/lines", json={"lineUuid": u(),
      "scannedCode": "SHRT-1001-M-BLU", "quantity": 1, "terminalId": T})) == "SAL-422-NO-OPEN-SHIFT")
r = cashier.post(SAL + "/shifts", json={"terminalId": T, "openingFloat": 2000})
shift = r.json()
check("cashier opens a shift with a float", r.status_code == 201 and shift["shift"]["status"] == "OPEN"
      and shift["shift"]["shiftNumber"].startswith("B01/2627/H") and shift["expectedCashNow"] == 2000, r.text)
SH = shift["shift"]["id"]
check("second shift on the same terminal refused", code(cashier2.post(SAL + "/shifts", json={"terminalId": T, "openingFloat": 0}))
      == "SAL-409-SHIFT-OPEN")
check("another cashier cannot bill on this shift", code(cashier2.post(SAL + f"/bills/{u()}/lines", json={"lineUuid": u(),
      "scannedCode": "SHRT-1001-M-BLU", "quantity": 1, "terminalId": T})) == "SAL-403-SHIFT-OWNER")

# ------------------------------------------------------------------ bill 1: scanning
B1, L1 = u(), u()
r = cashier.post(SAL + f"/bills/{B1}/lines", json={"lineUuid": L1, "scannedCode": "SHRT-1001-M-BLU", "quantity": 2, "terminalId": T})
bill = r.json()
line = bill["lines"][0] if r.status_code == 200 else {}
check("first scan creates the bill at the branch price with a stock reservation", r.status_code == 200
      and bill["bill"]["status"] == "DRAFT" and line.get("unitPrice") == 2499 and line.get("reservationId")
      and avail(M) == m_free - 2, r.text)
r = cashier.post(SAL + f"/bills/{B1}/lines", json={"lineUuid": L1, "scannedCode": "SHRT-1001-M-BLU", "quantity": 2})
check("repeating a scan with the same line id adds nothing", r.status_code == 200 and len(r.json()["lines"]) == 1
      and avail(M) == m_free - 2, r.text)
check("item without a branch price is refused", code(cashier.post(SAL + f"/bills/{B1}/lines", json={"lineUuid": u(),
      "scannedCode": "SHRT-1001-L-BLU", "quantity": 1})) == "SAL-422-NO-PRICE")
check("unknown barcode refused", code(cashier.post(SAL + f"/bills/{B1}/lines", json={"lineUuid": u(),
      "scannedCode": "9999999999999", "quantity": 1})) == "SAL-422-UNKNOWN-CODE")
check("fabric must be billed from its roll", code(cashier.post(SAL + f"/bills/{B1}/lines", json={"lineUuid": u(),
      "scannedCode": "FAB-2001-WHT", "quantity": 1})) == "SAL-422-SCAN-ROLL")
check("shirts are sold in whole pieces", code(cashier.post(SAL + f"/bills/{B1}/lines", json={"lineUuid": u(),
      "scannedCode": "SHRT-1001-M-BLU", "quantity": 1.5})) == "SAL-422-QTY-DECIMALS")
check("fabric cut below the minimum refused", code(cashier.post(SAL + f"/bills/{B1}/lines", json={"lineUuid": u(),
      "scannedCode": ROLL, "quantity": 0.3})) == "SAL-422-MIN-CUT")
check("fabric cut off the 0.1 m step refused", code(cashier.post(SAL + f"/bills/{B1}/lines", json={"lineUuid": u(),
      "scannedCode": ROLL, "quantity": 2.55})) == "SAL-422-CUT-STEP")
L2, L3 = u(), u()
r = cashier.post(SAL + f"/bills/{B1}/lines", json={"lineUuid": L2, "scannedCode": ROLL.lower(), "quantity": 2.5})
check("fabric cut from the roll at 240/m", r.status_code == 200 and r.json()["lines"][-1]["unitPrice"] == 240
      and r.json()["lines"][-1]["rollBarcode"] == ROLL, r.text)
r = cashier.post(SAL + f"/bills/{B1}/lines", json={"lineUuid": L3, "scannedCode": REMNANT, "quantity": 0.5})
check("remnant sold whole at the remnant price, below the minimum cut", r.status_code == 200
      and r.json()["lines"][-1]["unitPrice"] == 180 and r.json()["lines"][-1]["remnant"] is True, r.text)
r = cashier.patch(SAL + f"/bills/{B1}/lines/{L1}", json={"quantity": 3})
res1 = r.json()["lines"][0]["reservationId"]
check("quantity change moves the reservation", r.status_code == 200 and r.json()["lines"][0]["quantity"] == 3
      and reservation(res1)["quantity"] == 3 and avail(M) == m_free - 3, r.text)
L4 = u()
r = cashier.post(SAL + f"/bills/{B1}/lines", json={"lineUuid": L4, "scannedCode": "2000000000015", "quantity": 1})
res4 = r.json()["lines"][-1]["reservationId"]
r = cashier.delete(SAL + f"/bills/{B1}/lines/{L4}")
check("removed line releases its reservation", r.status_code == 200 and len(r.json()["lines"]) == 3
      and reservation(res4)["status"] == "RELEASED" and avail(M) == m_free - 3, r.text)
check("another cashier cannot change the bill", code(cashier2.patch(SAL + f"/bills/{B1}/lines/{L1}", json={"quantity": 1}))
      == "SAL-403-BILL-OWNER")

# ------------------------------------------------------------------ discounts
r = cashier.post(SAL + f"/bills/{B1}/discount", json={"lineUuid": L1, "percent": 5})
check("cashier gives 5 % (own limit) without approval", r.status_code == 200 and r.json()["lines"][0]["lineDiscountPct"] == 5
      and r.json()["cashierDiscountLimitPct"] == 5, r.text)
r = cashier.post(SAL + f"/bills/{B1}/discount", json={"lineUuid": L1, "percent": 12})
check("12 % needs a supervisor (the error tells the POS what to request)", r.status_code == 403
      and code(r) == "SAL-403-DISCOUNT-LIMIT" and r.json().get("overrideAction") == "LINE_DISCOUNT"
      and r.json().get("referenceId") == L1, r.text)
tok = override(cashier, "b01sup", "LINE_DISCOUNT", "BILL_LINE", L1, 12)
r = cashier.post(SAL + f"/bills/{B1}/discount", json={"lineUuid": L1, "percent": 12, "overrideToken": tok})
check("floor supervisor approves 12 % (limit 15)", r.status_code == 200 and r.json()["lines"][0]["lineDiscountPct"] == 12
      and r.json()["lines"][0]["discountApproved"] is True, r.text)
check("an approval is single use", code(cashier.post(SAL + f"/bills/{B1}/discount", json={"lineUuid": L1, "percent": 12,
      "overrideToken": tok})) == "SAL-409-OVERRIDE-USED")
tok20 = override(cashier, "b01sup", "LINE_DISCOUNT", "BILL_LINE", L1, 20)
check("supervisor cannot approve above their own limit", code(cashier.post(SAL + f"/bills/{B1}/discount", json={
      "lineUuid": L1, "percent": 20, "overrideToken": tok20})) == "SAL-403-SUPERVISOR-LIMIT")
tokb = override(cashier, "b01mgr", "LINE_DISCOUNT", "BILL_LINE", L2, 20)
check("approval for another line cannot be used here", code(cashier.post(SAL + f"/bills/{B1}/discount", json={
      "lineUuid": L1, "percent": 20, "overrideToken": tokb})) == "SAL-403-OVERRIDE-MISMATCH")
check("a tampered token is refused", code(cashier.post(SAL + f"/bills/{B1}/discount", json={"lineUuid": L1, "percent": 20,
      "overrideToken": tokb[:-6] + "AAAAAA"})) == "SAL-403-OVERRIDE-INVALID")
r = cashier.post(SAL + f"/bills/{B1}/discount", json={"percent": 2})
view = r.json()
check("bill discount 2 % within the cashier limit", r.status_code == 200 and view["bill"]["billDiscountPct"] == 2, r.text)

# expected amounts, same rules as InvoiceCalculator
g = [money(D(3) * D(2499)), money(D("2.5") * D(240)), money(D("0.5") * D(180))]
ld = [money(g[0] * D(12) / 100), D("0.00"), D("0.00")]
after = [g[i] - ld[i] for i in range(3)]
bill_disc = money(sum(after) * D(2) / 100)
net_lines = sum(after) - bill_disc
round_off = net_lines.quantize(Decimal("1"), rounding=ROUND_HALF_UP) - net_lines
NET = net_lines + round_off
t = view["totals"]
check("bill totals: gross, discounts, round-off to the rupee", D(t["gross"]) == sum(g) and D(t["lineDiscount"]) == ld[0]
      and D(t["billDiscount"]) == bill_disc and D(t["roundOff"]) == round_off and D(t["net"]) == NET, (t, NET))
check("bill discount shares add up exactly", sum(D(l["billDiscountShare"]) for l in view["lines"]) == bill_disc)

# ------------------------------------------------------------------ finalize
pay = {"tenders": [{"methodCode": "CASH", "amount": 3000},
                   {"methodCode": "UPI", "amount": float(NET - 3000), "referenceNo": "UTR123456789"}],
       "expectedNetTotal": float(NET), "cashReceived": 3100}
check("finalize needs an Idempotency-Key", cashier.post(SAL + f"/bills/{B1}/finalize", json=pay).status_code == 400)
check("a total different from what the cashier saw is refused", code(cashier.post(SAL + f"/bills/{B1}/finalize",
      headers=idem(), json={**pay, "expectedNetTotal": float(NET + 1)})) == "SAL-409-TOTAL-CHANGED")
check("payments must add up to the total", code(cashier.post(SAL + f"/bills/{B1}/finalize", headers=idem(),
      json={**pay, "tenders": [{"methodCode": "CASH", "amount": 100}]})) == "SAL-422-TENDER-TOTAL")
check("UPI needs its reference (BR-POS-04)", code(cashier.post(SAL + f"/bills/{B1}/finalize", headers=idem(), json={**pay,
      "tenders": [{"methodCode": "CASH", "amount": 3000}, {"methodCode": "UPI", "amount": float(NET - 3000)}]}))
      == "SAL-422-TENDER-REFERENCE")
key = idem()
r = cashier.post(SAL + f"/bills/{B1}/finalize", headers=key, json=pay)
inv = r.json()
I1 = inv.get("invoice", {})
check("invoice posted: number, B2C intra-state, totals", r.status_code == 201 and I1["invoiceNumber"].startswith("B01/2627/S")
      and len(I1["invoiceNumber"]) <= 16 and I1["invoiceType"] == "B2C" and I1["supplyType"] == "INTRA_STATE"
      and D(I1["netTotal"]) == NET and I1["sellerGstin"] and I1["stockStatus"] == "PENDING", r.text)
check("change due from cash received", inv.get("changeDue") == 100, inv.get("changeDue"))
check("GST split CGST = SGST within a paisa, no IGST, header adds up", I1 and abs(D(I1["cgstTotal"]) - D(I1["sgstTotal"]))
      <= D("0.03") and D(I1["igstTotal"]) == 0 and D(I1["taxableTotal"]) + D(I1["cgstTotal"]) + D(I1["sgstTotal"])
      + D(I1["roundOff"]) == NET, I1)
check("tax summary by rate (shirt in the 5 % slab after discount, fabric 5 %)",
      [s["gstRate"] for s in inv.get("taxSummary", [])] == [5], inv.get("taxSummary"))
r2 = cashier.post(SAL + f"/bills/{B1}/finalize", headers=key, json=pay)
check("retried payment returns the same invoice", r2.status_code == 201 and r2.json()["invoice"]["id"] == I1["id"]
      and r2.headers.get("Idempotent-Replayed") == "true")
check("a posted bill cannot be changed", code(cashier.post(SAL + f"/bills/{B1}/lines", json={"lineUuid": u(),
      "scannedCode": "SHRT-1001-M-BLU", "quantity": 1})) == "SAL-409-BILL-NOT-DRAFT")
st = wait(lambda: cashier.get(SAL + f"/invoices/{I1['id']}").json()["invoice"]["stockStatus"], lambda s: s != "PENDING")
check("inventory issued the stock (stock status ISSUED)", st == "ISSUED", st)
check("M shirts left the shelf, reservation consumed", onhand(M) == m_onhand - 3 and reservation(res1)["status"] == "CONSUMED",
      (onhand(M), reservation(res1)))
rl = mgr.get(INV + f"/rolls/{ROLL}").json()
rm = mgr.get(INV + f"/rolls/{REMNANT}").json()
check("roll cut by 2.5 m and the remnant used up", abs(rl["remainingLength"] - (roll_before - 2.5)) < 1e-9
      and rm["status"] == "CLOSED", (rl, rm))
check("invoice found by number", cashier.get(SAL + "/invoices/by-number",
      params={"number": I1["invoiceNumber"]}).json()["invoice"]["id"] == I1["id"])

# ------------------------------------------------------------------ customers and a B2B inter-state invoice
mobile = "9" + str(int(time.time()))[-9:]
r = cashier.post(SAL + "/customers", json={"mobile": mobile, "name": "Regular Customer"})
check("cashier registers a customer by mobile", r.status_code == 201 and r.json()["mobile"] == "91" + mobile, r.text)
check("duplicate mobile refused", code(cashier.post(SAL + "/customers", json={"mobile": "+91 " + mobile}))
      == "SAL-409-CUSTOMER-MOBILE")
check("customer found by mobile", len(cashier.get(SAL + "/customers", params={"mobile": mobile}).json()) == 1)
good = gstin("29AAGCB" + str(int(time.time()))[-4:] + "C1Z")
bad = good[:-1] + ("0" if good[-1] != "0" else "1")
check("GSTIN with a wrong check digit refused", code(cashier.post(SAL + "/customers", json={"gstin": bad,
      "legalName": "x"})) == "SAL-422-GSTIN")
r = cashier.post(SAL + "/customers", json={"gstin": good, "legalName": "Bengaluru Boutique Pvt Ltd", "city": "Bengaluru"})
cust = r.json()
check("business customer from Karnataka (state taken from the GSTIN)", r.status_code == 201 and cust["stateCode"] == "29", r.text)
B2 = u()
cashier.post(SAL + f"/bills/{B2}/lines", json={"lineUuid": u(), "scannedCode": "SHRT-1001-M-BLU", "quantity": 1, "terminalId": T})
r = cashier.put(SAL + f"/bills/{B2}/customer", json={"customerId": cust["id"]})
net2 = D(r.json()["totals"]["net"])
check("customer attached, total 2499", r.status_code == 200 and net2 == 2499, r.text)
r = cashier.post(SAL + f"/bills/{B2}/finalize", headers=idem(), json={"tenders": [{"methodCode": "CARD",
      "amount": float(net2), "referenceNo": "APPR778899"}], "expectedNetTotal": float(net2)})
I2 = r.json().get("invoice", {})
taxable2 = money(D(2499) * 100 / 105)
check("B2B inter-state invoice charges IGST only", r.status_code == 201 and I2["invoiceType"] == "B2B"
      and I2["supplyType"] == "INTER_STATE" and I2["placeOfSupplyState"] == "29" and I2["customerGstin"] == good
      and D(I2["cgstTotal"]) == 0 and D(I2["taxableTotal"]) == taxable2 and D(I2["igstTotal"]) == D(2499) - taxable2, r.text)

# ------------------------------------------------------------------ abandon
B3 = u()
r = cashier.post(SAL + f"/bills/{B3}/lines", json={"lineUuid": u(), "scannedCode": "SHRT-1001-M-BLU", "quantity": 2, "terminalId": T})
res3 = r.json()["lines"][0]["reservationId"]
free_before = avail(M)
r = cashier.post(SAL + f"/bills/{B3}/abandon", json={"reason": "CUSTOMER_LEFT"})
check("bill abandoned", r.status_code == 200 and r.json()["bill"]["status"] == "ABANDONED", r.text)
st = wait(lambda: reservation(res3)["status"], lambda s: s != "ACTIVE", 45)
check("inventory released the abandoned bill's stock", st == "RELEASED" and avail(M) == free_before + 2, (st, avail(M)))

# ------------------------------------------------------------------ returns, credit notes, void
def zone_qty(variant, zone):
    rows = mgr.get(INV + f"/balances?locationId={B01}&variantId={variant}&zone={zone}&includeZero=true").json()["content"]
    return rows[0]["onHandQty"] if rows else 0


r = cashier.get(SAL + "/returns/returnable", params={"invoiceNumber": I1["invoiceNumber"]})
ret = r.json()
check("returnable lines of the first invoice", r.status_code == 200 and [l["returnableQty"] for l in ret["lines"]] == [3, 2.5, 0.5]
      and ret["lines"][1]["cutFabric"] and not ret["outsideWindow"] and ret["windowDays"] >= 1, r.text)
shirt_line, fabric_line = ret["lines"][0], ret["lines"][1]
one_shirt = money(D(shirt_line["netAmount"]) / 3)
base = {"terminalId": T, "invoiceId": I1["id"], "reasonCode": "SIZE_EXCHANGE"}
r = cashier.post(SAL + "/returns/quote", json={**base, "settlementMode": "REFUND",
                                               "lines": [{"invoiceLineId": shirt_line["invoiceLineId"], "quantity": 1, "condition": "RESALEABLE"}]})
check("quote: one shirt returns a third of what was paid for the line (BR-RET-05)", r.status_code == 200
      and D(r.json()["returnValue"]) == one_shirt and D(r.json()["cashRefundLimit"]) == 2000, (r.text, one_shirt))
check("cut fabric is not taken back as resaleable (BR-RET-04)", code(cashier.post(SAL + "/returns/quote", json={**base,
      "settlementMode": "CREDIT_NOTE", "lines": [{"invoiceLineId": fabric_line["invoiceLineId"], "quantity": 1,
                                                  "condition": "RESALEABLE"}]})) == "SAL-422-CUT-FABRIC")
check("cannot return more than was sold", code(cashier.post(SAL + "/returns/quote", json={**base, "settlementMode": "REFUND",
      "lines": [{"invoiceLineId": shirt_line["invoiceLineId"], "quantity": 4, "condition": "RESALEABLE"}]})) == "SAL-422-RETURN-QTY")
check("cashier lists returns of the branch", cashier.get(SAL + "/returns").status_code == 200)
refund = {**base, "settlementMode": "REFUND", "expectedValue": float(one_shirt),
          "lines": [{"invoiceLineId": shirt_line["invoiceLineId"], "quantity": 1, "condition": "RESALEABLE"}],
          "refunds": [{"methodCode": "CASH", "amount": float(one_shirt)}]}
r = cashier.post(SAL + "/returns", headers=idem(), json=refund)
check("cash refund above 2000 needs a branch manager (BR-RET-02)", r.status_code == 403 and code(r) == "SAL-403-CASH-REFUND-LIMIT"
      and r.json().get("overrideAction") == "CASH_REFUND_ABOVE_LIMIT", r.text)
r = cashier.post(IDN + "/overrides", json={"supervisorUsername": "b01sup", "supervisorPassword": PW, "action": "CASH_REFUND_ABOVE_LIMIT",
                                          "referenceType": "SALES_INVOICE", "referenceId": I1["invoiceNumber"], "locationId": B01,
                                          "requestedValue": float(one_shirt), "reasonCode": "CUSTOMER_GOODWILL"})
check("a floor supervisor cannot approve a large cash refund", r.status_code == 403, r.text)
tok = override(cashier, "b01mgr", "CASH_REFUND_ABOVE_LIMIT", "SALES_INVOICE", I1["invoiceNumber"], float(one_shirt))
key = idem()
r = cashier.post(SAL + "/returns", headers=key, json={**refund, "cashRefundOverrideToken": tok})
R1 = r.json()
check("return posted with the manager's approval: number, value, cash refund", r.status_code == 201
      and R1["salesReturn"]["returnNumber"].startswith("B01/2627/R") and D(R1["salesReturn"]["returnValue"]) == one_shirt
      and R1["refunds"][0]["methodCode"] == "CASH" and R1["creditNote"] is None and R1["lines"][0]["targetZone"] == "RETURNS", r.text)
check("return GST adds up and follows the invoice (CGST + SGST)", R1["salesReturn"] and D(R1["salesReturn"]["taxableTotal"])
      + D(R1["salesReturn"]["cgstTotal"]) + D(R1["salesReturn"]["sgstTotal"]) == one_shirt and D(R1["salesReturn"]["igstTotal"]) == 0)
r2 = cashier.post(SAL + "/returns", headers=key, json={**refund, "cashRefundOverrideToken": tok})
check("retried return gives the same return", r2.status_code == 201 and r2.json()["salesReturn"]["id"] == R1["salesReturn"]["id"])
returns_before = zone_qty(M, "RETURNS")
st = wait(lambda: cashier.get(SAL + f"/returns/{R1['salesReturn']['id']}").json()["salesReturn"]["stockStatus"], lambda x: x != "PENDING")
check("inventory received the shirt into RETURNS", st == "POSTED" and zone_qty(M, "RETURNS") >= 1, (st, returns_before))
inv1 = cashier.get(SAL + f"/invoices/{I1['id']}").json()
check("invoice is partially returned, line shows 1 returned", inv1["invoice"]["status"] == "PARTIALLY_RETURNED"
      and inv1["lines"][0]["returnedQty"] == 1, inv1["invoice"]["status"])

r = cashier.post(SAL + "/returns", headers=idem(), json={**base, "settlementMode": "CREDIT_NOTE",
      "lines": [{"invoiceLineId": shirt_line["invoiceLineId"], "quantity": 1, "condition": "DAMAGED"}]})
R2 = r.json()
cn = R2.get("creditNote") or {}
check("damaged shirt returned for a credit note valid 180 days", r.status_code == 201 and cn.get("creditNoteNumber", "")
      .startswith("B01/2627/C") and D(cn["issuedAmount"]) == one_shirt and cn["status"] == "ACTIVE"
      and R2["lines"][0]["targetZone"] == "DAMAGED", r.text)
st = wait(lambda: cashier.get(SAL + f"/returns/{R2['salesReturn']['id']}").json()["salesReturn"]["stockStatus"], lambda x: x != "PENDING")
check("inventory received it into DAMAGED", st == "POSTED" and zone_qty(M, "DAMAGED") >= 1, st)
check("credit note found by number at the counter", cashier.get(SAL + "/credit-notes/by-number",
      params={"number": cn.get("creditNoteNumber")}).json()["currentStatus"] == "ACTIVE")

B5 = u()
cashier.post(SAL + f"/bills/{B5}/lines", json={"lineUuid": u(), "scannedCode": "SHRT-1001-M-BLU", "quantity": 1, "terminalId": T})
rest = D(2499) - one_shirt
pay5 = {"tenders": [{"methodCode": "CREDIT_NOTE", "amount": float(one_shirt), "referenceNo": cn.get("creditNoteNumber")},
                    {"methodCode": "CASH", "amount": float(rest)}], "expectedNetTotal": 2499}
check("credit note cannot pay more than its balance", code(cashier.post(SAL + f"/bills/{B5}/finalize", headers=idem(),
      json={"tenders": [{"methodCode": "CREDIT_NOTE", "amount": 2499, "referenceNo": cn.get("creditNoteNumber")}],
            "expectedNetTotal": 2499})) == "SAL-422-CREDIT-NOTE-BALANCE")
r = cashier.post(SAL + f"/bills/{B5}/finalize", headers=idem(), json=pay5)
I5 = r.json().get("invoice", {})
note = cashier.get(SAL + "/credit-notes/by-number", params={"number": cn.get("creditNoteNumber")}).json()
check("exchange: credit note pays part of the next bill and is used up", r.status_code == 201
      and note["creditNote"]["balanceAmount"] == 0 and note["currentStatus"] == "FULLY_REDEEMED" and len(note["redemptions"]) == 1, r.text)
B5b = u()
cashier.post(SAL + f"/bills/{B5b}/lines", json={"lineUuid": u(), "scannedCode": "SHRT-1001-M-BLU", "quantity": 1, "terminalId": T})
check("a used credit note cannot pay again", code(cashier.post(SAL + f"/bills/{B5b}/finalize", headers=idem(),
      json={"tenders": [{"methodCode": "CREDIT_NOTE", "amount": 10, "referenceNo": cn.get("creditNoteNumber")},
                        {"methodCode": "CASH", "amount": 2489}]})) == "SAL-422-CREDIT-NOTE-FULLY_REDEEMED")
cashier.post(SAL + f"/bills/{B5b}/abandon", json={"reason": "CUSTOMER_LEFT"})

roll_mid = mgr.get(INV + f"/rolls/{ROLL}").json()["remainingLength"]
B6 = u()
cashier.post(SAL + f"/bills/{B6}/lines", json={"lineUuid": u(), "scannedCode": ROLL, "quantity": 1.0, "terminalId": T})
r = cashier.post(SAL + f"/bills/{B6}/finalize", headers=idem(), json={"tenders": [{"methodCode": "CASH", "amount": 240}],
                                                                     "expectedNetTotal": 240})
I6 = r.json().get("invoice", {})
st = wait(lambda: cashier.get(SAL + f"/invoices/{I6['id']}").json()["invoice"]["stockStatus"], lambda x: x != "PENDING")
check("fabric sale for the void test issued 1 m", st == "ISSUED"
      and abs(mgr.get(INV + f"/rolls/{ROLL}").json()["remainingLength"] - (roll_mid - 1)) < 1e-9, st)
r = cashier.post(SAL + f"/invoices/{I6['id']}/void", headers=idem(), json={"reasonCode": "WRONG_ITEM"})
check("void needs a supervisor's approval", r.status_code == 403 and code(r) == "SAL-403-VOID-APPROVAL"
      and r.json().get("overrideAction") == "INVOICE_VOID", r.text)
check("an invoice with returns cannot be voided", code(cashier.post(SAL + f"/invoices/{I1['id']}/void", headers=idem(),
      json={"reasonCode": "WRONG_ITEM"})) == "SAL-409-VOID-STATUS")
check("an invoice paid by credit note cannot be voided", code(cashier.post(SAL + f"/invoices/{I5['id']}/void", headers=idem(),
      json={"reasonCode": "WRONG_ITEM"})) == "SAL-422-VOID-CREDIT-NOTE")
tokv = override(cashier, "b01sup", "INVOICE_VOID", "SALES_INVOICE", I6["invoiceNumber"], None, "WRONG_ITEM")
r = cashier.post(SAL + f"/invoices/{I6['id']}/void", headers=idem(), json={"reasonCode": "WRONG_ITEM", "overrideToken": tokv})
check("same-day void with approval: invoice VOIDED, number kept", r.status_code == 200
      and r.json()["invoice"]["status"] == "VOIDED" and r.json()["invoice"]["invoiceNumber"] == I6["invoiceNumber"], r.text)
st = wait(lambda: cashier.get(SAL + f"/invoices/{I6['id']}").json()["invoice"]["stockStatus"], lambda x: x != "ISSUED")
check("inventory put the 1 m back on the roll (stock REVERSED)", st == "REVERSED"
      and abs(mgr.get(INV + f"/rolls/{ROLL}").json()["remainingLength"] - roll_mid) < 1e-9, st)
check("a voided invoice cannot be voided again", code(cashier.post(SAL + f"/invoices/{I6['id']}/void", headers=idem(),
      json={"reasonCode": "WRONG_ITEM", "overrideToken": tokv})) == "SAL-409-VOID-STATUS")

# ------------------------------------------------------------------ shift close
check("another cashier cannot move cash in this shift", code(cashier2.post(SAL + f"/shifts/{SH}/cash-movements",
      json={"movementType": "PAY_IN", "amount": 10})) == "SAL-403-SHIFT-OWNER")
check("pay-out needs a reason", code(cashier.post(SAL + f"/shifts/{SH}/cash-movements", json={"movementType": "PAY_OUT",
      "amount": 100})) == "SAL-422-CASH-REASON")
r = cashier.post(SAL + f"/shifts/{SH}/cash-movements", json={"movementType": "PAY_OUT", "amount": 150, "reasonCode": "PETTY_EXPENSE"})
check("cash paid out recorded", r.status_code == 201, r.text)
B4 = u()
cashier.post(SAL + f"/bills/{B4}/lines", json={"lineUuid": u(), "scannedCode": "SHRT-1001-M-BLU", "quantity": 1, "terminalId": T})
summ = cashier.get(SAL + f"/shifts/{SH}").json()
check("shift close blocked while a bill is open", code(cashier.post(SAL + f"/shifts/{SH}/close", json={"countedCash": 0,
      "version": summ["shift"]["version"]})) == "SAL-409-SHIFT-DRAFTS")
cashier.post(SAL + f"/bills/{B4}/abandon", json={"reason": "CANCELLED_BY_CASHIER"})
summ = cashier.get(SAL + f"/shifts/{SH}").json()
expected = float(D(2000) + D(3000) - one_shirt + rest - 150)
check("expected cash = float + cash sales - cash refund - pay-outs (card, UPI, credit note and voided sale excluded)",
      summ["expectedCashNow"] == expected and summ["invoiceCount"] == 3, (summ["expectedCashNow"], expected, summ["invoiceCount"]))
r = cashier.post(SAL + f"/shifts/{SH}/close", json={"countedCash": expected - 10, "version": summ["shift"]["version"],
                                                     "note": "short by 10"})
check("shift closed with a 10 rupee shortage", r.status_code == 200 and r.json()["shift"]["status"] == "CLOSED"
      and abs(r.json()["shift"]["cashVariance"] + 10) < 1e-9, r.text)

# ------------------------------------------------------------------ integrity
bad_rows = sql("tre_sales", """SELECT COUNT(*) FROM sales_invoice i WHERE i.net_total <> (SELECT SUM(amount) FROM tender t
  WHERE t.sales_invoice_id=i.id AND t.direction='RECEIPT') OR i.taxable_total <> (SELECT SUM(taxable_value)
  FROM sales_invoice_line l WHERE l.sales_invoice_id=i.id) OR i.net_total - i.round_off <> (SELECT SUM(net_amount)
  FROM sales_invoice_line l WHERE l.sales_invoice_id=i.id)""").stdout.strip()
check("every invoice: tenders = total and header = sum of lines", bad_rows == "0", bad_rows)
check("a posted invoice cannot be deleted (database guard)", "45000" in sql("tre_sales",
      f"DELETE FROM sales_invoice WHERE id={I1['id']}").stderr)
check("posted amounts cannot be edited (database guard)", "45000" in sql("tre_sales",
      f"UPDATE sales_invoice SET net_total=net_total+1 WHERE id={I1['id']}").stderr)
check("payments cannot be edited (database guard)", "45000" in sql("tre_sales",
      f"UPDATE tender SET amount=amount+1 WHERE sales_invoice_id={I1['id']}").stderr)
if KAFKA:
    out = subprocess.run([KAFKA + "/bin/kafka-console-consumer.sh", "--bootstrap-server", "localhost:9092", "--topic",
                          "tre.sales.invoice-posted.v1", "--from-beginning", "--timeout-ms", "8000"],
                         capture_output=True, text=True).stdout
    check("invoice-posted event in Kafka", I1["invoiceNumber"] in out)

print(f"\n{sum(ok for _, ok in results)}/{len(results)} checks passed")
raise SystemExit(0 if all(ok for _, ok in results) else 1)
