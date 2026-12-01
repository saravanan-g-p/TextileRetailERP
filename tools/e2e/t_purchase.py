"""purchase-service end-to-end checks through the gateway. Needs t_org.py and t_catalog.py data and an empty
tre_purchase schema. Inventory-service is simulated: the script publishes inventory.stock-received itself when
TRE_E2E_KAFKA_HOME points at a local Kafka install (otherwise the QC part is skipped).
Tax rates come from the TEST-ONLY catalog data created by t_catalog.py."""
import datetime, json, os, subprocess, time, uuid
import login
from zoneinfo import ZoneInfo


def ist_today():
    """The business date is the date in India (the services use Asia/Kolkata), not the machine's UTC date."""
    return datetime.datetime.now(ZoneInfo("Asia/Kolkata")).date()


GW = login.GW
API = GW + "/api/purchase/v1"
ORG = GW + "/api/organization/v1"
CAT = GW + "/api/catalog/v1"
KAFKA = os.environ.get("TRE_E2E_KAFKA_HOME")
# TRE_E2E_REAL_INVENTORY=1: inventory-service is running and answers GRN/QC events itself (no simulation).
REAL = os.environ.get("TRE_E2E_REAL_INVENTORY") == "1"
INV = GW + "/api/inventory/v1"
results = []


def check(name, cond, detail=""):
    results.append((name, bool(cond)))
    print(("PASS " if cond else "FAIL ") + name, "" if cond else str(detail)[:600])


def code(r):
    try:
        return r.json().get("code")
    except ValueError:
        return None


def gstin(first14):
    chars = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ"
    total = 0
    for i, ch in enumerate(first14):
        d = chars.index(ch) * (1 if i % 2 == 0 else 2)
        total += d // 36 + d % 36
    return first14 + chars[(36 - total % 36) % 36]


def user(admin, name, display, roles):
    pw = os.environ["TRE_E2E_PURCHASE_PASSWORD"]
    r = admin.post(GW + "/api/identity/v1/users", json={"username": name, "displayName": display,
        "temporaryPassword": "Temp-Purch-2026", "roleScopes": roles})
    assert r.status_code in (201, 409), r.text
    return login.login(name, "Temp-Purch-2026", pw)[0] if r.status_code == 201 else login.login(name, pw)[0]


def idem():
    return {"Idempotency-Key": str(uuid.uuid4())}


admin, _ = login.login("admin", os.environ["TRE_E2E_ADMIN_PASSWORD"])
locs = {l["code"]: l for l in admin.get(ORG + "/locations").json()}
CW, B01, HO = locs["CW"]["id"], locs["B01"]["id"], locs["HO"]["id"]
since = "2026-04-01"
pexec = user(admin, "pexec", "Purchase Executive", [{"roleCode": "HO_PURCHASE_EXEC", "validFrom": since}])
pmgr = user(admin, "pmgr", "Purchase Manager", [{"roleCode": "HO_PURCHASE_MANAGER", "validFrom": since}])
director = user(admin, "director1", "Director", [{"roleCode": "DIRECTOR", "validFrom": since}])
store = user(admin, "cwstore", "CW Store Keeper", [{"roleCode": "CW_STORE_KEEPER", "locationId": CW, "validFrom": since}])
catmgr, _ = login.login("catmgr", os.environ["TRE_E2E_CATMGR_PASSWORD"])
shirt_m = catmgr.get(CAT + "/variants/lookup?barcode=SHRT-1001-M-BLU").json()
shirt_l = catmgr.get(CAT + "/variants/lookup?barcode=SHRT-1001-L-BLU").json()
fabric = catmgr.get(CAT + "/products?q=FAB-2001").json()["content"][0]
fabric_v = catmgr.get(CAT + f"/products/{fabric['id']}").json()["variants"][0]

# ------------------------------------------------------------------ vendors
TN = gstin("33ABCDE1234F1Z")
MH = gstin("27PQRSX5678K1Z")
TN2 = gstin("33LMNOP4321Q1Z")
base = {"addressLine1": "12 Mill Road", "city": "Tiruppur", "pincode": "641601", "stateCode": "33"}
bad = TN[:-1] + ("A" if TN[-1] != "A" else "B")
check("GSTIN check character enforced", code(pexec.post(API + "/vendors", json={**base, "code": "V-BAD", "legalName": "x",
      "gstTreatment": "REGISTERED", "gstin": bad})) == "PUR-422-GSTIN")
check("GSTIN state must match vendor state", code(pexec.post(API + "/vendors", json={**base, "code": "V-BAD", "legalName": "x",
      "gstTreatment": "REGISTERED", "gstin": MH})) == "PUR-422-GSTIN-STATE")
check("unregistered vendor cannot have GSTIN", code(pexec.post(API + "/vendors", json={**base, "code": "V-BAD", "legalName": "x",
      "gstTreatment": "UNREGISTERED", "gstin": TN})) == "PUR-422-GSTIN-UNREGISTERED")
check("composition vendor needs GSTIN", code(pexec.post(API + "/vendors", json={**base, "code": "V-BAD", "legalName": "x",
      "gstTreatment": "COMPOSITION"})) == "PUR-422-GSTIN-REQUIRED")
r = pexec.post(API + "/vendors", json={**base, "code": "V-TNMILLS", "legalName": "Tamil Nadu Mills Pvt Ltd", "gstTreatment": "REGISTERED",
    "gstin": TN, "creditDays": 45, "contacts": [{"name": "R. Kumar", "phone": "9840012345", "isPrimary": True}]})
v_tn = r.json()
check("create registered vendor (PAN derived from GSTIN)", r.status_code == 201 and v_tn["vendor"]["pan"] == "ABCDE1234F"
      and len(v_tn["contacts"]) == 1, r.text)
check("duplicate vendor code 409", pexec.post(API + "/vendors", json={**base, "code": "V-TNMILLS", "legalName": "x",
      "gstTreatment": "UNREGISTERED"}).status_code == 409)
v_mh = pexec.post(API + "/vendors", json={**base, "stateCode": "27", "city": "Bhiwandi", "pincode": "421302", "code": "V-MHTEX",
    "legalName": "Maharashtra Textiles", "gstTreatment": "REGISTERED", "gstin": MH}).json()
v_un = pexec.post(API + "/vendors", json={**base, "code": "V-WEAVER", "legalName": "Local Handloom Weaver",
    "gstTreatment": "UNREGISTERED", "pricesTaxInclusive": True}).json()
check("unregistered vendor never 'tax inclusive'", v_un["vendor"]["pricesTaxInclusive"] is False, v_un)
v_inc = pexec.post(API + "/vendors", json={**base, "code": "V-INCL", "legalName": "Inclusive Price Traders",
    "gstTreatment": "REGISTERED", "gstin": TN2, "pricesTaxInclusive": True}).json()
r = pexec.get(API + "/vendors?q=tamil").json()
check("vendor search by name", r["totalElements"] == 1, r)
check("cashier-like user cannot see vendors", store.get(API + "/vendors").status_code == 403)

# ------------------------------------------------------------------ bank accounts
r = pexec.post(API + f"/vendors/{v_tn['vendor']['id']}/bank-accounts", json={"accountHolder": "Tamil Nadu Mills Pvt Ltd",
    "bankName": "State Bank of India", "ifsc": "SBIN0001234", "accountNumber": "123456789012"})
acct = r.json()
check("bank account stored masked", r.status_code == 201 and acct["maskedNumber"] == "XXXX9012", r.text)
check("bad IFSC rejected", pexec.post(API + f"/vendors/{v_tn['vendor']['id']}/bank-accounts", json={"accountHolder": "x",
      "bankName": "x", "ifsc": "SBIN1234567", "accountNumber": "123456789012"}).status_code == 400)
check("executive cannot reveal account number", pexec.post(API + f"/vendors/{v_tn['vendor']['id']}/bank-accounts/{acct['id']}/reveal").status_code == 403)
r = pmgr.post(API + f"/vendors/{v_tn['vendor']['id']}/bank-accounts/{acct['id']}/reveal")
check("manager reveals account number (audited)", r.status_code == 200 and r.json()["accountNumber"] == "123456789012", r.text)
r = pmgr.post(API + f"/vendors/{v_tn['vendor']['id']}/bank-accounts/{acct['id']}/verify")
check("different user verifies bank account", r.status_code == 200 and r.json()["verifiedBy"], r.text)
hexed = subprocess.run(["mysql", "-uroot", "-N", "-e", "SELECT HEX(account_number_enc) FROM tre_purchase.vendor_bank_account"],
                       capture_output=True, text=True).stdout
check("account number is not stored in clear", hexed and "123456789012".encode().hex().upper() not in hexed, hexed)

# ------------------------------------------------------------------ vendor items
r = pexec.put(API + f"/vendors/{v_tn['vendor']['id']}/items", json={"variantId": shirt_m["variantId"], "vendorItemCode": "TNM-OX-M",
    "purchaseUomCode": "PCS", "leadTimeDays": 10})
check("vendor item saved", r.status_code == 200 and r.json()["vendorItemCode"] == "TNM-OX-M", r.text)
check("roll fabric vendor item must use MTR", code(pexec.put(API + f"/vendors/{v_un['vendor']['id']}/items", json={
      "variantId": fabric_v["variantId"], "vendorItemCode": "W-1", "purchaseUomCode": "PCS"})) == "PUR-422-ROLL-UOM")
check("unknown purchase unit needs a conversion", code(pexec.put(API + f"/vendors/{v_tn['vendor']['id']}/items", json={
      "variantId": shirt_l["variantId"], "vendorItemCode": "TNM-OX-L", "purchaseUomCode": "BOX"})) == "PUR-422-UOM")

# ------------------------------------------------------------------ purchase orders
def po_body(vendor, ship_to, lines, **kw):
    return {"vendorId": vendor["vendor"]["id"], "shipToLocationId": ship_to, "lines": lines, **kw}


check("branch delivery needs direct-delivery approval", code(pexec.post(API + "/purchase-orders", json=po_body(v_tn, B01, [
      {"variantId": shirt_m["variantId"], "txnQty": 1, "unitPrice": 100}]))) == "PUR-422-SHIP-TO")
check("same item twice rejected", code(pexec.post(API + "/purchase-orders", json=po_body(v_tn, CW, [
      {"variantId": shirt_m["variantId"], "txnQty": 1, "unitPrice": 100}, {"variantId": shirt_m["variantId"], "txnQty": 2, "unitPrice": 100}]))) == "PUR-422-PO-DUPLICATE-ITEM")
check("whole pieces only", code(pexec.post(API + "/purchase-orders", json=po_body(v_tn, CW, [
      {"variantId": shirt_m["variantId"], "txnQty": 1.5, "unitPrice": 100}]))) == "PUR-422-PO-QTY-WHOLE")
check("store keeper cannot raise POs", store.post(API + "/purchase-orders", json=po_body(v_tn, CW, [
      {"variantId": shirt_m["variantId"], "txnQty": 1, "unitPrice": 100}])).status_code == 403)

# PO1: intra-state, 5 % and 18 % slabs, band 1
r = pexec.post(API + "/purchase-orders", json=po_body(v_tn, CW, [
    {"variantId": shirt_m["variantId"], "txnQty": 10, "unitPrice": 1000, "discountPercent": 10},
    {"variantId": shirt_l["variantId"], "txnQty": 5, "unitPrice": 3000}], freightEstimate=0, remarks="E2E PO1"))
po1 = r.json()
o = po1.get("order", {})
check("create PO draft numbered at HO", r.status_code == 201 and o["status"] == "DRAFT" and o["poNumber"].startswith("HO/2627/P"), r.text)
l1, l2 = po1["lines"]
check("line 1: 10 x 1000 - 10 % -> 9000 at 5 % CGST/SGST 225", l1["taxableValue"] == 9000 and l1["cgstAmount"] == 225
      and l1["sgstAmount"] == 225 and l1["vendorItemCode"] == "TNM-OX-M", l1)
check("line 2: 3000 per piece -> 18 % slab", l2["gstRate"] == 18 and l2["cgstAmount"] == 1350, l2)
check("PO totals and vendor credit days", o["grandTotal"] == 27150 and o["supplyType"] == "INTRA_STATE" and o["paymentTermsDays"] == 45, o)
check("stale update rejected", code(pexec.put(API + f"/purchase-orders/{o['id']}", json=po_body(v_tn, CW, [
      {"variantId": shirt_m["variantId"], "txnQty": 10, "unitPrice": 1000}], version=o["version"] + 1))) == "GEN-409-STALE")
r = pexec.put(API + f"/purchase-orders/{o['id']}", json=po_body(v_tn, CW, [
    {"variantId": shirt_m["variantId"], "txnQty": 10, "unitPrice": 1000, "discountPercent": 10},
    {"variantId": shirt_l["variantId"], "txnQty": 5, "unitPrice": 3000}], expectedDate=(ist_today() + datetime.timedelta(days=7)).isoformat(),
    remarks="E2E PO1 updated", version=o["version"]))
check("update draft", r.status_code == 200 and r.json()["order"]["remarks"] == "E2E PO1 updated", r.text)
o = r.json()["order"]
r = pexec.post(API + f"/purchase-orders/{o['id']}/submit", json={"version": o["version"], "comment": "please approve"})
po1 = r.json()
check("submit -> band 1, tolerance snapshot", r.status_code == 200 and po1["order"]["status"] == "PENDING_APPROVAL"
      and po1["approvals"][0]["ruleCode"] == "PO-BAND-1" and po1["approvals"][0]["requiredRole"] == "HO_PURCHASE_EXEC", r.text)
check("submitter cannot approve own PO", code(pexec.post(API + f"/purchase-orders/{o['id']}/approve",
      json={"version": po1["order"]["version"]})) == "PUR-403-SELF-APPROVAL")
check("store keeper cannot approve", store.post(API + f"/purchase-orders/{o['id']}/approve", json={"version": po1["order"]["version"]}).status_code == 403)
r = pmgr.post(API + f"/purchase-orders/{o['id']}/approve", json={"version": po1["order"]["version"], "comment": "ok"})
po1 = r.json()
check("higher band (manager) approves band 1", r.status_code == 200 and po1["order"]["status"] == "APPROVED"
      and po1["order"]["approvedBy"] == "pmgr" and po1["approvals"][0]["decision"] == "APPROVED", r.text)
items = pexec.get(API + f"/vendors/{v_tn['vendor']['id']}/items").json()
check("approval records last purchase price", items[0]["lastUnitPrice"] == 1000, items)

# PO2: inter-state, band 3 (director)
r = pexec.post(API + "/purchase-orders", json=po_body(v_mh, CW, [{"variantId": shirt_l["variantId"], "txnQty": 200, "unitPrice": 3000}]))
po2 = r.json()
check("inter-state PO -> IGST only", po2["order"]["supplyType"] == "INTER_STATE" and po2["order"]["igstTotal"] == 108000
      and po2["order"]["cgstTotal"] == 0, po2["order"])
po2 = pexec.post(API + f"/purchase-orders/{po2['order']['id']}/submit", json={"version": po2["order"]["version"]}).json()
check("708000 -> band 3 DIRECTOR", po2["approvals"][0]["ruleCode"] == "PO-BAND-3", po2["approvals"])
check("manager cannot approve band 3", code(pmgr.post(API + f"/purchase-orders/{po2['order']['id']}/approve",
      json={"version": po2["order"]["version"]})) == "PUR-403-APPROVAL-BAND")
inbox = director.get(API + "/purchase-orders/approvals/inbox").json()
check("director inbox shows band-3 order", any(i["purchaseOrderId"] == po2["order"]["id"] and i["canApprove"] for i in inbox), inbox)
r = director.post(API + f"/purchase-orders/{po2['order']['id']}/approve", json={"version": po2["order"]["version"]})
check("director approves band 3", r.status_code == 200 and r.json()["order"]["status"] == "APPROVED", r.text)

# PO3: band 2, reject and resubmit
po3 = pmgr.post(API + "/purchase-orders", json=po_body(v_tn, CW, [{"variantId": shirt_m["variantId"], "txnQty": 60, "unitPrice": 1000}])).json()
po3 = pmgr.post(API + f"/purchase-orders/{po3['order']['id']}/submit", json={"version": po3["order"]["version"]}).json()
check("63000 -> band 2", po3["approvals"][0]["ruleCode"] == "PO-BAND-2", po3["approvals"])
check("executive cannot approve band 2", code(pexec.post(API + f"/purchase-orders/{po3['order']['id']}/approve",
      json={"version": po3["order"]["version"]})) == "PUR-403-APPROVAL-BAND")
check("reject needs a comment", director.post(API + f"/purchase-orders/{po3['order']['id']}/reject",
      json={"version": po3["order"]["version"]}).status_code == 400)
r = director.post(API + f"/purchase-orders/{po3['order']['id']}/reject", json={"version": po3["order"]["version"], "comment": "Negotiate price"})
check("reject returns order to draft", r.json()["order"]["status"] == "DRAFT" and r.json()["approvals"][0]["decision"] == "REJECTED", r.text)
po3 = pmgr.post(API + f"/purchase-orders/{po3['order']['id']}/submit", json={"version": r.json()["order"]["version"]}).json()
r = director.post(API + f"/purchase-orders/{po3['order']['id']}/approve", json={"version": po3["order"]["version"]})
check("resubmitted order approved", r.status_code == 200 and r.json()["order"]["status"] == "APPROVED", r.text)

# PO4: tax-inclusive vendor with a price in the slab gap -> provisional BR-TAX-09 setting decides
r = pexec.post(API + "/purchase-orders", json=po_body(v_inc, CW, [{"variantId": shirt_m["variantId"], "txnQty": 1, "unitPrice": 2700}]))
po4 = r.json()
check("inclusive price in slab gap: setting decides rate, warning returned", po4["lines"][0]["gstRate"] == 18
      and po4["lines"][0]["taxableValue"] == 2288.14 and po4["gstWarnings"], po4)
r = pexec.post(API + f"/purchase-orders/{po4['order']['id']}/cancel", json={"version": po4["order"]["version"], "reasonCode": "PRICE_CHANGE"})
check("creator cancels own draft", r.json()["order"]["status"] == "CANCELLED" and r.json()["lines"][0]["status"] == "CANCELLED", r.text)

# PO5: unregistered weaver, roll fabric in metres, no GST, QC category
check("roll fabric ordered in MTR only", code(pexec.post(API + "/purchase-orders", json=po_body(v_un, CW, [
      {"variantId": fabric_v["variantId"], "txnUomCode": "PCS", "txnQty": 3, "unitPrice": 80}]))) == "PUR-422-ROLL-UOM")
po5 = pexec.post(API + "/purchase-orders", json=po_body(v_un, CW, [{"variantId": fabric_v["variantId"], "txnQty": 150, "unitPrice": 80}])).json()
check("unregistered vendor: no GST", po5["order"]["grandTotal"] == 12000 and po5["lines"][0]["gstRate"] == 0, po5["order"])
po5 = pexec.post(API + f"/purchase-orders/{po5['order']['id']}/submit", json={"version": po5["order"]["version"]}).json()
check("roll line carries the 2 % roll tolerance", po5["lines"][0]["overReceiptTolerancePct"] == 2, po5["lines"])
po5 = pmgr.post(API + f"/purchase-orders/{po5['order']['id']}/approve", json={"version": po5["order"]["version"]}).json()

# ------------------------------------------------------------------ goods receipts
p1 = po1["order"]["id"]
ln = {l["variantId"]: l["id"] for l in po1["lines"]}
check("approved PO: cancel needs the cancel permission",
      code(pexec.post(API + f"/purchase-orders/{p1}/cancel", json={"version": po1["order"]["version"], "reasonCode": "X1"})) == "PUR-403-PO-CANCEL")
check("GRN needs Idempotency-Key", store.post(API + "/grns", json={"purchaseOrderId": p1, "locationId": CW, "lines": [
      {"purchaseOrderLineId": ln[shirt_m["variantId"]], "receivedTxnQty": 1}]}).status_code == 400)
check("GRN outside the keeper's location 403", code(store.post(API + "/grns", headers=idem(), json={"purchaseOrderId": p1,
      "locationId": B01, "lines": [{"purchaseOrderLineId": ln[shirt_m["variantId"]], "receivedTxnQty": 1}]})) == "SEC-403-LOCATION")
check("over-receipt above 0 % tolerance rejected", code(store.post(API + "/grns", headers=idem(), json={"purchaseOrderId": p1,
      "locationId": CW, "lines": [{"purchaseOrderLineId": ln[shirt_m["variantId"]], "receivedTxnQty": 11}]})) == "PUR-422-OVER-RECEIPT")
check("future receipt date rejected", code(store.post(API + "/grns", headers=idem(), json={"purchaseOrderId": p1, "locationId": CW,
      "receivedDate": (ist_today() + datetime.timedelta(days=1)).isoformat(),
      "lines": [{"purchaseOrderLineId": ln[shirt_m["variantId"]], "receivedTxnQty": 1}]})) == "PUR-422-GRN-DATE")
key = idem()
body = {"purchaseOrderId": p1, "locationId": CW, "vendorChallanNo": "DC-881", "vehicleNo": "TN 39 AB 1234", "lines": [
    {"purchaseOrderLineId": ln[shirt_m["variantId"]], "receivedTxnQty": 10}, {"purchaseOrderLineId": ln[shirt_l["variantId"]], "receivedTxnQty": 4}]}
r = store.post(API + "/grns", headers=key, json=body)
grn1 = r.json()
check("GRN posted at CW", r.status_code == 201 and grn1["grn"]["status"] == "POSTED" and grn1["grn"]["stockStatus"] == "PENDING"
      and grn1["grn"]["grnNumber"].startswith("CW/2627/G") and grn1["grn"]["qcStatus"] == "NOT_REQUIRED", r.text)
check("unit cost per piece net of discount, excl. GST", grn1["lines"][0]["unitCost"] == 900 and grn1["lines"][0]["targetZone"] == "SALEABLE"
      and grn1["lines"][0]["acceptedStockQty"] == 10, grn1["lines"])
r2 = store.post(API + "/grns", headers=key, json=body)
check("same Idempotency-Key replays the same GRN", r2.status_code == 201 and r2.json()["grn"]["id"] == grn1["grn"]["id"]
      and r2.headers.get("Idempotent-Replayed") == "true", r2.headers)
po1 = pexec.get(API + f"/purchase-orders/{p1}").json()
check("PO partially received", po1["order"]["status"] == "PARTIALLY_RECEIVED" and po1["lines"][1]["receivedStockQty"] == 4, po1["order"])
check("PO with receipts cannot be cancelled", code(pmgr.post(API + f"/purchase-orders/{p1}/cancel",
      json={"version": po1["order"]["version"], "reasonCode": "VENDOR_DELAY"})) == "PUR-409-PO-STATUS")  # message points to short-close
r = pmgr.post(API + f"/purchase-orders/{p1}/short-close", json={"version": po1["order"]["version"], "reasonCode": "VENDOR_SHORT"})
check("short-close keeps received qty, closes balance", r.json()["order"]["status"] == "SHORT_CLOSED"
      and r.json()["lines"][1]["shortClosedStockQty"] == 1, r.text)
check("no receipt against a short-closed PO", code(store.post(API + "/grns", headers=idem(), json={**body, "lines": body["lines"][:1]})) == "PUR-409-PO-STATUS")

# fabric rolls
p5 = po5["order"]["id"]
fl = po5["lines"][0]["id"]
r = store.post(API + "/grns", headers=idem(), json={"purchaseOrderId": p5, "locationId": CW, "lines": [{"purchaseOrderLineId": fl, "rolls": [
    {"labelledLength": 50, "measuredLength": 48}, {"labelledLength": 50, "measuredLength": 50}]}]})
check("roll outside 2 % tolerance rejected", code(r) == "PUR-422-ROLL-TOLERANCE" and "roll 1" in r.json()["detail"], r.text)
check("roll line needs rolls", code(store.post(API + "/grns", headers=idem(), json={"purchaseOrderId": p5, "locationId": CW,
      "lines": [{"purchaseOrderLineId": fl, "receivedTxnQty": 100}]})) == "PUR-422-GRN-ROLLS")
r = store.post(API + "/grns", headers=idem(), json={"purchaseOrderId": p5, "locationId": CW, "lines": [{"purchaseOrderLineId": fl, "rolls": [
    {"vendorRollRef": "W-11", "labelledLength": 50, "measuredLength": 49.5, "widthCm": 147},
    {"vendorRollRef": "W-12", "labelledLength": 50, "measuredLength": 50.2, "widthCm": 147},
    {"vendorRollRef": "W-13", "labelledLength": 50, "measuredLength": 50.5, "widthCm": 147}]}]})
grn2 = r.json()
rolls = grn2.get("rolls", [])
check("roll GRN: measured total stocked, QC hold", r.status_code == 201 and grn2["lines"][0]["receivedStockQty"] == 150.2
      and grn2["lines"][0]["targetZone"] == "QC_HOLD" and grn2["grn"]["qcStatus"] == "PENDING", r.text)
check("roll barcodes RG + GRN id + seq", len(rolls) == 3 and rolls[0]["rollBarcode"] == "RG%08d001" % grn2["grn"]["id"], rolls)
g2 = grn2["grn"]["id"]
qc_full = [{"goodsReceiptLineId": grn2["lines"][0]["id"], "rollBarcode": rolls[0]["rollBarcode"], "inspectedQty": 49.5, "acceptedQty": 49.5, "rejectedQty": 0},
           {"goodsReceiptLineId": grn2["lines"][0]["id"], "rollBarcode": rolls[1]["rollBarcode"], "inspectedQty": 50.2, "acceptedQty": 50.2, "rejectedQty": 0},
           {"goodsReceiptLineId": grn2["lines"][0]["id"], "rollBarcode": rolls[2]["rollBarcode"], "inspectedQty": 50.5, "acceptedQty": 0, "rejectedQty": 50.5,
            "rejectReasonCode": "DAMAGED"}]
check("QC waits for inventory confirmation", code(store.post(API + f"/grns/{g2}/qc", headers=idem(), json={"lines": qc_full,
      "version": grn2["grn"]["version"]})) == "PUR-409-QC-STOCK-PENDING")

if KAFKA or REAL:
    def simulate(topic, payload):
        env = {"eventId": str(uuid.uuid4()), "eventType": topic.split(".", 1)[1].rsplit(".", 1)[0], "eventVersion": 1,
               "occurredAt": datetime.datetime.now(datetime.UTC).isoformat(), "producer": "e2e-inventory-simulator",
               "correlationId": None, "actorId": "system", "payload": payload}
        subprocess.run([KAFKA + "/bin/kafka-console-producer.sh", "--bootstrap-server", "localhost:9092", "--topic", topic],
                       input=json.dumps(env) + "\n", text=True, check=True, capture_output=True)

    def wait_status(gid, want, seconds=40):
        for _ in range(seconds):
            g = store.get(API + f"/grns/{gid}").json()["grn"]
            if g["stockStatus"] == want:
                return g
            time.sleep(1)
        return g

    if REAL:
        g = wait_status(grn1["grn"]["id"], "POSTED")
        check("real inventory posts GRN 1 and confirms it", g["stockStatus"] == "POSTED", g)
    else:
        simulate("tre.inventory.stock-receipt-rejected.v1", {"sourceType": "GRN", "sourceId": grn1["grn"]["id"], "reason": "Simulated: variant unknown"})
        g = wait_status(grn1["grn"]["id"], "FAILED")
        check("inventory rejection marks GRN FAILED with reason", g["stockStatus"] == "FAILED" and "Simulated" in g["stockError"], g)
        r = store.post(API + f"/grns/{grn1['grn']['id']}/resend-to-inventory")
        check("failed GRN can be re-sent", r.json()["grn"]["stockStatus"] == "PENDING", r.text)
        simulate("tre.inventory.stock-received.v1", {"sourceType": "GRN", "sourceId": grn1["grn"]["id"]})
        simulate("tre.inventory.stock-received.v1", {"sourceType": "GRN", "sourceId": g2})
    g = wait_status(g2, "POSTED")
    check("inventory confirmation marks GRN POSTED", g["stockStatus"] == "POSTED", g)
    check("partial roll rejection not allowed", code(store.post(API + f"/grns/{g2}/qc", headers=idem(), json={"version": g["version"],
          "lines": qc_full[:2] + [{**qc_full[2], "acceptedQty": 20.5, "rejectedQty": 30}]})) == "PUR-422-QC-ROLL-WHOLE")
    check("QC must cover every roll", code(store.post(API + f"/grns/{g2}/qc", headers=idem(), json={"version": g["version"],
          "lines": qc_full[:2]})) == "PUR-422-QC-INCOMPLETE")
    check("rejection needs a reason", code(store.post(API + f"/grns/{g2}/qc", headers=idem(), json={"version": g["version"],
          "lines": qc_full[:2] + [{**qc_full[2], "rejectReasonCode": None}]})) == "PUR-422-QC-REASON")
    r = store.post(API + f"/grns/{g2}/qc", headers=idem(), json={"version": g["version"], "lines": qc_full, "remarks": "Roll 3 stained"})
    qc = r.json()
    check("QC posted: 99.7 m accepted, 50.5 m rejected", r.status_code == 201 and qc["qcNumber"].startswith("CW/2627/Q")
          and qc["grn"]["grn"]["qcStatus"] == "COMPLETED" and qc["grn"]["lines"][0]["acceptedStockQty"] == 99.7
          and qc["grn"]["lines"][0]["rejectedStockQty"] == 50.5, r.text)

    if REAL:
        def bal(variant, zone):
            rows = store.get(INV + f"/balances?locationId={CW}&variantId={variant}&zone={zone}").json()["content"]
            return rows[0]["onHandQty"] if rows else 0
        ok = False
        for _ in range(30):
            if bal(fabric_v["variantId"], "SALEABLE") == 99.7:
                ok = True
                break
            time.sleep(1)
        check("inventory: GRN 1 stock in CW SALEABLE (10 M, 4 L)", bal(shirt_m["variantId"], "SALEABLE") == 10
              and bal(shirt_l["variantId"], "SALEABLE") == 4)
        check("inventory: QC moved 99.7 m to SALEABLE, 50.5 m to REJECTED", ok and bal(fabric_v["variantId"], "REJECTED") == 50.5
              and bal(fabric_v["variantId"], "QC_HOLD") == 0)
        rr = store.get(INV + f"/rolls/{rolls[2]['rollBarcode']}").json()
        check("inventory: rejected roll moved whole to REJECTED", rr.get("zone") == "REJECTED" and rr.get("remainingLength") == 50.5, rr)

    def topic_has(topic, needle):  # payloads pass through a MySQL JSON column, so spacing is normalised
        out = subprocess.run([KAFKA + "/bin/kafka-console-consumer.sh", "--bootstrap-server", "localhost:9092", "--topic", topic,
                              "--from-beginning", "--timeout-ms", "8000"], capture_output=True, text=True).stdout
        return needle in out

    time.sleep(3)
    if KAFKA:
        check("grn-posted event with rolls in Kafka", topic_has("tre.purchase.grn-posted.v1", rolls[0]["rollBarcode"]))
        check("qc-completed event in Kafka", topic_has("tre.purchase.qc-completed.v1", qc.get("qcNumber", "?")))
        check("po-changed snapshot in Kafka", topic_has("tre.purchase.po-changed.v1", '"SHORT_CLOSED"'))
else:
    print("SKIP inventory simulation and QC (set TRE_E2E_KAFKA_HOME)")

audit = subprocess.run(["mysql", "-uroot", "-N", "-e", "SELECT action, COUNT(*) FROM tre_purchase.audit_log GROUP BY action ORDER BY action"],
                       capture_output=True, text=True).stdout
check("audit trail written (PO, GRN, bank reveal)", all(a in audit for a in ("PO_APPROVED", "GRN_POSTED", "VENDOR_BANK_REVEALED")), audit)
r = store.get(API + "/grns?stockStatus=POSTED").json()
check("GRN search by stock status", r["totalElements"] >= 1, r)
print(f"\n{sum(ok for _, ok in results)}/{len(results)} checks passed")
raise SystemExit(0 if all(ok for _, ok in results) else 1)
