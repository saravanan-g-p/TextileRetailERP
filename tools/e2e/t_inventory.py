"""inventory-service end-to-end checks through the gateway.
Needs the data of t_org.py, t_catalog.py and t_purchase.py run with TRE_E2E_REAL_INVENTORY=1 (CW holds 10 M and 4 L
shirts and two saleable fabric rolls), and TRE_E2E_KAFKA_HOME (sales events are simulated until sales-service exists).
Covers: transfer request -> approval -> dispatch -> receipt with discrepancies -> resolution; reservations (create,
change, extend, release, expiry, roll cuts, 20 parallel reservations); POS sale issue incl. late issue, failed line and
remnant; bill-abandoned; adjustments with maker-checker and value limit; ledger = balance integrity."""
import concurrent.futures, datetime, json, os, subprocess, time, uuid
import login
from zoneinfo import ZoneInfo


def ist_today():
    """The business date is the date in India (the services use Asia/Kolkata), not the machine's UTC date."""
    return datetime.datetime.now(ZoneInfo("Asia/Kolkata")).date()


GW = login.GW
INV = GW + "/api/inventory/v1"
ORG = GW + "/api/organization/v1"
CAT = GW + "/api/catalog/v1"
KAFKA = os.environ["TRE_E2E_KAFKA_HOME"]
results = []


def check(name, cond, detail=""):
    results.append((name, bool(cond)))
    print(("PASS " if cond else "FAIL ") + name, "" if cond else str(detail)[:600])


def code(r):
    try:
        return r.json().get("code")
    except ValueError:
        return None


def user(admin, name, display, roles):
    pw = os.environ["TRE_E2E_PURCHASE_PASSWORD"]
    r = admin.post(GW + "/api/identity/v1/users", json={"username": name, "displayName": display,
        "temporaryPassword": "Temp-Invent-2026", "roleScopes": roles})
    assert r.status_code in (201, 409), r.text
    return login.login(name, "Temp-Invent-2026", pw)[0] if r.status_code == 201 else login.login(name, pw)[0]


def idem():
    return {"Idempotency-Key": str(uuid.uuid4())}


def publish(topic, payload):
    env = {"eventId": str(uuid.uuid4()), "eventType": topic.split(".", 1)[1].rsplit(".", 1)[0], "eventVersion": 1,
           "occurredAt": datetime.datetime.now(datetime.UTC).isoformat(), "producer": "e2e-sales-simulator",
           "correlationId": None, "actorId": "system", "payload": payload}
    subprocess.run([KAFKA + "/bin/kafka-console-producer.sh", "--bootstrap-server", "localhost:9092", "--topic", topic],
                   input=json.dumps(env) + "\n", text=True, check=True, capture_output=True)


def topic_has(topic, needle):
    out = subprocess.run([KAFKA + "/bin/kafka-console-consumer.sh", "--bootstrap-server", "localhost:9092", "--topic", topic,
                          "--from-beginning", "--timeout-ms", "8000"], capture_output=True, text=True).stdout
    return needle in out


def sql(q):
    return subprocess.run(["mysql", "-uroot", "-N", "tre_inventory", "-e", q], capture_output=True, text=True).stdout.strip()


admin, _ = login.login("admin", os.environ["TRE_E2E_ADMIN_PASSWORD"])
locs = {l["code"]: l for l in admin.get(ORG + "/locations").json()}
CW, B01, B02, HO, TRN, DSC = (locs[c]["id"] for c in ("CW", "B01", "B02", "HO", "TRN", "DSC"))
since = "2026-04-01"
store = user(admin, "cwstore", "CW Store Keeper", [{"roleCode": "CW_STORE_KEEPER", "locationId": CW, "validFrom": since}])
cwmgr = user(admin, "cwmgr", "CW Manager", [{"roleCode": "CW_MANAGER", "locationId": CW, "validFrom": since}])
b1mgr = user(admin, "b01mgr", "B01 Manager", [{"roleCode": "BRANCH_MANAGER", "locationId": B01, "validFrom": since}])
b1mgr2 = user(admin, "b01mgr2", "B01 Deputy Manager", [{"roleCode": "BRANCH_MANAGER", "locationId": B01, "validFrom": since}])
cashier = user(admin, "b01cash", "B01 Cashier", [{"roleCode": "CASHIER", "locationId": B01, "validFrom": since}])
invctl = user(admin, "invctl", "Inventory Controller", [{"roleCode": "INVENTORY_CONTROLLER", "validFrom": since}])
catmgr, _ = login.login("catmgr", os.environ["TRE_E2E_CATMGR_PASSWORD"])
M = catmgr.get(CAT + "/variants/lookup?barcode=SHRT-1001-M-BLU").json()["variantId"]
L = catmgr.get(CAT + "/variants/lookup?barcode=SHRT-1001-L-BLU").json()["variantId"]
fabric = catmgr.get(CAT + "/products?q=FAB-2001").json()["content"][0]
F = catmgr.get(CAT + f"/products/{fabric['id']}").json()["variants"][0]["variantId"]


def bal(s, loc, variant, zone="SALEABLE", field="onHandQty"):
    rows = s.get(INV + f"/balances?locationId={loc}&variantId={variant}&zone={zone}&includeZero=true").json()["content"]
    return rows[0][field] if rows else 0


def avail(s, loc, variant):
    return s.post(INV + "/availability", json={"locationId": loc, "variantIds": [variant]}).json()[0]["available"]


# ------------------------------------------------------------------ baseline from the purchase run
check("baseline: CW holds 10 M, 4 L, 99.7 m saleable fabric", bal(store, CW, M) == 10 and bal(store, CW, L) == 4
      and bal(store, CW, F) == 99.7, (bal(store, CW, M), bal(store, CW, L), bal(store, CW, F)))
rolls = store.get(INV + f"/rolls?locationId={CW}&variantId={F}&status=ACTIVE").json()["content"]
saleable_rolls = sorted([r for r in rolls if r["zone"] == "SALEABLE"], key=lambda r: r["id"])
R1, R2 = saleable_rolls[0]["rollBarcode"], saleable_rolls[1]["rollBarcode"]
check("two saleable rolls at CW", len(saleable_rolls) == 2 and saleable_rolls[0]["remainingLength"] == 49.5, rolls)
check("ledger is not visible to a cashier", cashier.get(INV + "/ledger").status_code == 403)
check("stock outside the user's location is refused", code(b1mgr.get(INV + f"/balances?locationId={CW}")) == "SEC-403-LOCATION")

# ------------------------------------------------------------------ transfer request -> order
r = b1mgr.post(INV + "/transfer-requests", json={"requestingLocationId": B01, "remarks": "Weekend stock", "lines": [
    {"variantId": M, "quantity": 6}, {"variantId": L, "quantity": 4}, {"variantId": F, "quantity": 100}]})
req = r.json()
check("branch raises a request to CW (default supplier)", r.status_code == 201 and req["request"]["status"] == "SUBMITTED"
      and req["request"]["supplyingLocationId"] == CW and req["request"]["requestNumber"].startswith("B01/2627/Q"), r.text)
check("pieces cannot be requested in decimals", code(b1mgr.post(INV + "/transfer-requests", json={"requestingLocationId": B01,
      "lines": [{"variantId": M, "quantity": 1.5}]})) == "INV-422-QTY-DECIMALS")
check("branch manager cannot approve", b1mgr.post(INV + f"/transfer-requests/{req['request']['id']}/approve",
      json={"version": 0, "lines": []}).status_code in (400, 403))
lid = {l["variantId"]: l["id"] for l in req["lines"]}
appr = {"version": req["request"]["version"], "lines": [{"lineId": lid[M], "approvedQty": 6}, {"lineId": lid[L], "approvedQty": 3},
        {"lineId": lid[F], "approvedQty": 99.7}]}
check("approval over the requested quantity refused", code(cwmgr.post(INV + f"/transfer-requests/{req['request']['id']}/approve",
      json={**appr, "lines": [{"lineId": lid[M], "approvedQty": 7}] + appr["lines"][1:]})) == "INV-422-APPROVE-OVER")
r = cwmgr.post(INV + f"/transfer-requests/{req['request']['id']}/approve", json=appr)
req = r.json()
check("CW manager approves partly -> transfer order", r.status_code == 200 and req["request"]["status"] == "PARTIALLY_APPROVED"
      and req["transferOrderId"], r.text)
order = cwmgr.get(INV + f"/transfer-orders/{req['transferOrderId']}").json()
TO = order["order"]["id"]
check("order CW -> B01 APPROVED via in-transit location", order["order"]["status"] == "APPROVED" and order["order"]["transitLocationId"] == TRN
      and order["order"]["transferNumber"].startswith("CW/2627/T") and len(order["lines"]) == 3, order)
ol = {l["variantId"]: l["id"] for l in order["lines"]}

# ------------------------------------------------------------------ dispatch
body = {"version": order["order"]["version"], "vehicleNo": "TN 39 CD 4321", "packageCount": 3, "lines": [
    {"transferOrderLineId": ol[M], "quantity": 6}, {"transferOrderLineId": ol[L], "quantity": 3},
    {"transferOrderLineId": ol[F], "rollBarcodes": [R1, R2]}]}
check("dispatch needs Idempotency-Key", store.post(INV + f"/transfer-orders/{TO}/dispatch", json=body).status_code == 400)
check("over-dispatch refused", code(store.post(INV + f"/transfer-orders/{TO}/dispatch", headers=idem(), json={**body, "lines": [
      {"transferOrderLineId": ol[M], "quantity": 7}]})) == "INV-422-TRANSFER-OVER")
check("roll fabric travels as whole rolls", code(store.post(INV + f"/transfer-orders/{TO}/dispatch", headers=idem(), json={**body, "lines": [
      {"transferOrderLineId": ol[F], "quantity": 10}]})) == "INV-422-ROLLS")
check("branch cannot dispatch", b1mgr.post(INV + f"/transfer-orders/{TO}/dispatch", headers=idem(), json=body).status_code == 403)
key = idem()
r = store.post(INV + f"/transfer-orders/{TO}/dispatch", headers=key, json=body)
disp = r.json()
check("dispatch posted (delivery challan) at cost", r.status_code == 201 and disp["dispatchNumber"].startswith("CW/2627/D")
      and disp["status"] == "IN_TRANSIT" and disp["totalValue"] == 6 * 900 + 3 * 3000 + 99.7 * 80, r.text)
r2 = store.post(INV + f"/transfer-orders/{TO}/dispatch", headers=key, json=body)
check("same key replays the dispatch", r2.status_code == 201 and r2.json()["id"] == disp["id"] and r2.headers.get("Idempotent-Replayed") == "true")
check("stock left CW and sits in transit", bal(store, CW, M) == 4 and bal(admin, TRN, M) == 6 and bal(admin, TRN, F) == 99.7,
      (bal(store, CW, M), bal(admin, TRN, M)))
check("order DISPATCHED", cwmgr.get(INV + f"/transfer-orders/{TO}").json()["order"]["status"] == "DISPATCHED")
check("rolls moved to in-transit", store.get(INV + f"/rolls/{R1}").status_code == 403
      and admin.get(INV + f"/rolls/{R1}").json()["locationId"] == TRN)

# ------------------------------------------------------------------ receipt with discrepancies
dd = b1mgr.get(INV + f"/transfer-dispatches/{disp['id']}").json()
dl = {(l["variantId"], l["rollBarcode"]): l["id"] for l in dd["lines"]}
recv = {"remarks": "1 M short, 1 L torn", "lines": [
    {"dispatchLineId": dl[(M, None)], "receivedGoodQty": 5}, {"dispatchLineId": dl[(L, None)], "receivedGoodQty": 2, "receivedDamagedQty": 1},
    {"dispatchLineId": dl[(F, R1)], "receivedGoodQty": 49.5}, {"dispatchLineId": dl[(F, R2)], "receivedGoodQty": 50.2}]}
check("receipt must cover every line", code(b1mgr.post(INV + f"/transfer-dispatches/{disp['id']}/receive", headers=idem(),
      json={**recv, "lines": recv["lines"][:2]})) == "INV-422-RECEIPT-INCOMPLETE")
check("a roll cannot be received in part", code(b1mgr.post(INV + f"/transfer-dispatches/{disp['id']}/receive", headers=idem(),
      json={**recv, "lines": recv["lines"][:2] + [{"dispatchLineId": dl[(F, R1)], "receivedGoodQty": 40}, recv["lines"][3]]})) == "INV-422-ROLL-WHOLE")
check("CW cannot receive for B01", cwmgr.post(INV + f"/transfer-dispatches/{disp['id']}/receive", headers=idem(), json=recv).status_code == 403)
r = b1mgr.post(INV + f"/transfer-dispatches/{disp['id']}/receive", headers=idem(), json=recv)
rc = r.json()
check("receipt posted with discrepancies", r.status_code == 201 and rc["dispatch"]["status"] == "RECEIVED_WITH_DISCREPANCY"
      and rc["receipt"]["receiptNumber"].startswith("B01/2627/R"), r.text)
check("second receipt of the same challan refused", code(b1mgr.post(INV + f"/transfer-dispatches/{disp['id']}/receive", headers=idem(),
      json=recv)) == "INV-409-DISPATCH-RECEIVED")
check("B01: 5 M + 2 L saleable, 1 L damaged, rolls 99.7 m", bal(b1mgr, B01, M) == 5 and bal(b1mgr, B01, L) == 2
      and bal(b1mgr, B01, L, "DAMAGED") == 1 and bal(b1mgr, B01, F) == 99.7)
check("short piece held in the discrepancy location", bal(admin, DSC, M, "DISCREPANCY") == 1 and bal(admin, TRN, M) == 0)
order = cwmgr.get(INV + f"/transfer-orders/{TO}").json()
check("order RECEIVED_WITH_DISCREPANCY", order["order"]["status"] == "RECEIVED_WITH_DISCREPANCY", order["order"])
disc = {d["discrepancyType"]: d for d in invctl.get(INV + "/transfer-discrepancies?status=OPEN").json() if d["transferOrderId"] == TO}
check("SHORT 1 M @ 900 and DAMAGED 1 L @ 3000 recorded", disc.get("SHORT", {}).get("valueAtCost") == 900
      and disc.get("DAMAGED", {}).get("valueAtCost") == 3000, disc)
check("receiver cannot resolve (permission)", b1mgr.post(INV + f"/transfer-discrepancies/{disc['SHORT']['id']}/resolve",
      json={"version": 0, "resolution": "WRITTEN_OFF", "note": "x"}).status_code == 403)
check("damaged goods cannot be 'found at source'", code(invctl.post(INV + f"/transfer-discrepancies/{disc['DAMAGED']['id']}/resolve",
      json={"version": disc["DAMAGED"]["version"], "resolution": "FOUND_AT_SOURCE", "note": "x"})) == "INV-422-RESOLUTION")
r = invctl.post(INV + f"/transfer-discrepancies/{disc['SHORT']['id']}/resolve",
                json={"version": disc["SHORT"]["version"], "resolution": "FOUND_AT_DESTINATION", "note": "Found under the counter"})
check("short found at destination -> B01 saleable", r.status_code == 200 and r.json()["status"] == "FOUND_AT_DESTINATION"
      and bal(b1mgr, B01, M) == 6 and bal(admin, DSC, M, "DISCREPANCY") == 0, r.text)
r = invctl.post(INV + f"/transfer-discrepancies/{disc['DAMAGED']['id']}/resolve",
                json={"version": disc["DAMAGED"]["version"], "resolution": "WRITTEN_OFF", "note": "Torn, not repairable"})
check("damaged written off", r.status_code == 200 and bal(b1mgr, B01, L, "DAMAGED") == 0, r.text)
order = cwmgr.get(INV + f"/transfer-orders/{TO}").json()
check("order RECONCILED, request FULFILLED", order["order"]["status"] == "RECONCILED"
      and b1mgr.get(INV + f"/transfer-requests/{req['request']['id']}").json()["request"]["status"] == "FULFILLED", order["order"])

# direct orders: route, cancel, excess
check("same source and destination refused", code(cwmgr.post(INV + "/transfer-orders", json={"fromLocationId": CW, "toLocationId": CW,
      "lines": [{"variantId": M, "quantity": 1}]})) == "INV-422-TRANSFER-SAME")
check("CW manager cannot order from a branch", cwmgr.post(INV + "/transfer-orders", json={"fromLocationId": B01, "toLocationId": B02,
      "lines": [{"variantId": M, "quantity": 1}]}).status_code == 403)
o2 = cwmgr.post(INV + "/transfer-orders", json={"fromLocationId": CW, "toLocationId": B01, "lines": [{"variantId": M, "quantity": 1}]}).json()
r = cwmgr.post(INV + f"/transfer-orders/{o2['order']['id']}/cancel", json={"version": o2["order"]["version"], "reasonCode": "NOT_NEEDED"})
check("undispatched order cancelled", r.status_code == 200 and r.json()["order"]["status"] == "CANCELLED", r.text)
o3 = cwmgr.post(INV + "/transfer-orders", json={"fromLocationId": CW, "toLocationId": B01, "lines": [{"variantId": M, "quantity": 2}]}).json()
d3 = store.post(INV + f"/transfer-orders/{o3['order']['id']}/dispatch", headers=idem(), json={"version": o3["order"]["version"],
                "lines": [{"transferOrderLineId": o3["lines"][0]["id"], "quantity": 2}]}).json()
d3l = b1mgr.get(INV + f"/transfer-dispatches/{d3['id']}").json()["lines"][0]["id"]
r = b1mgr.post(INV + f"/transfer-dispatches/{d3['id']}/receive", headers=idem(),
               json={"lines": [{"dispatchLineId": d3l, "receivedGoodQty": 2, "excessQty": 1}]})
check("excess taken from the source into destination DISCREPANCY", r.status_code == 201 and bal(store, CW, M) == 1
      and bal(b1mgr, B01, M, "DISCREPANCY") == 1 and bal(b1mgr, B01, M) == 8, r.text)
ex = [d for d in invctl.get(INV + "/transfer-discrepancies?status=OPEN").json() if d["transferOrderId"] == o3["order"]["id"]][0]
r = invctl.post(INV + f"/transfer-discrepancies/{ex['id']}/resolve", json={"version": ex["version"], "resolution": "ACCEPTED", "note": "Keep it"})
check("excess accepted into saleable", r.status_code == 200 and bal(b1mgr, B01, M) == 9 and bal(b1mgr, B01, M, "DISCREPANCY") == 0, r.text)
check("overdue list available", cwmgr.get(INV + "/transfer-orders/overdue").status_code == 200)

# ------------------------------------------------------------------ reservations
check("B01 availability 9 M", avail(cashier, B01, M) == 9)
rq = lambda ref, variant, qty, **kw: cashier.post(INV + "/reservations", json={"refType": "POS_BILL_LINE", "refId": ref,
                                                 "variantId": variant, "locationId": B01, "quantity": qty, **kw})
bill = "B" + uuid.uuid4().hex[:8]
check("cannot reserve more than available", code(rq(bill + "-0", M, 10)) == "INV-409-INSUFFICIENT")
r = rq(bill + "-1", M, 2)
res1 = r.json()
check("reservation created (20 min POS TTL)", r.status_code == 200 and res1["status"] == "ACTIVE" and avail(cashier, B01, M) == 7, r.text)
r = rq(bill + "-1", M, 3)
check("same line re-reserved: quantity changed, not duplicated", r.json()["id"] == res1["id"] and r.json()["quantity"] == 3
      and avail(cashier, B01, M) == 6, r.text)
check("cashier cannot reserve at CW", code(cashier.post(INV + "/reservations", json={"refType": "POS_BILL_LINE", "refId": bill + "-x",
      "variantId": M, "locationId": CW, "quantity": 1})) == "SEC-403-LOCATION")
check("fabric needs a roll", code(rq(bill + "-2", F, 2)) == "INV-422-ROLL-REQUIRED")
r = rq(bill + "-2", F, 49, rollBarcode=R1)
res2 = r.json()
check("cut reserved on roll R1", r.status_code == 200 and res2["rollBarcode"] == R1, r.text)
check("roll cannot be over-cut", code(rq(bill + "-3", F, 1, rollBarcode=R1)) == "INV-409-ROLL-SHORT")
r = cashier.post(INV + f"/reservations/{res1['id']}/extend", json={})
check("reservation extended", r.status_code == 200 and r.json()["expiresAt"] >= res1["expiresAt"], r.text)
r4 = rq(bill + "-4", L, 1).json()
r = cashier.post(INV + f"/reservations/{r4['id']}/release", json={"reason": "LINE_REMOVED"})
check("released line frees stock", r.json()["status"] == "RELEASED" and avail(cashier, B01, L) == 2, r.text)
check("release is repeatable", cashier.post(INV + f"/reservations/{r4['id']}/release", json={}).status_code == 200)
check("released reservation cannot be extended", code(cashier.post(INV + f"/reservations/{r4['id']}/extend", json={})) == "INV-409-RESERVATION-RELEASED")
r5 = rq(bill + "-5", L, 1, ttlSeconds=60).json()

# ------------------------------------------------------------------ POS sale (simulated sales.invoice-posted)
INVOICE = 900000 + int(time.time()) % 99999
sale = {"invoiceId": INVOICE, "invoiceNumber": f"B01/2627/S{INVOICE % 1000000:06d}", "locationId": B01,
        "businessDate": ist_today().isoformat(), "lines": [
            {"lineId": INVOICE * 10 + 1, "variantId": M, "stockQty": "3", "reservationId": res1["id"]},
            {"lineId": INVOICE * 10 + 2, "variantId": F, "stockQty": "49.000", "txnUom": "MTR", "txnQty": "49", "reservationId": res2["id"]},
            {"lineId": INVOICE * 10 + 3, "variantId": L, "stockQty": "1"},
            {"lineId": INVOICE * 10 + 4, "variantId": M, "stockQty": "10"}]}
publish("tre.sales.invoice-posted.v1", sale)
rows = []
for _ in range(40):
    rows = admin.get(INV + f"/ledger?sourceDocType=SALES_INVOICE&sourceDocId={INVOICE}").json()["content"]
    if len(rows) >= 4:
        break
    time.sleep(1)
types = sorted(r["movementType"] for r in rows)
check("sale issued 3 lines + remnant move", types == ["SALE_ISSUE", "SALE_ISSUE", "SALE_ISSUE", "ZONE_MOVE"], rows)
check("reservations consumed", cashier.get(INV + f"/reservations/{res1['id']}").json()["status"] == "CONSUMED"
      and cashier.get(INV + f"/reservations/{res2['id']}").json()["status"] == "CONSUMED")
check("B01 after sale: 6 M (9 - 3), reserved 0", bal(b1mgr, B01, M) == 6 and bal(b1mgr, B01, M, field="reservedQty") == 0)
roll1 = b1mgr.get(INV + f"/rolls/{R1}").json()
check("0.5 m left on R1 -> REMNANT zone (BR-FAB-04)", roll1["remainingLength"] == 0.5 and roll1["status"] == "REMNANT"
      and roll1["zone"] == "REMNANT" and bal(b1mgr, B01, F, "REMNANT") == 0.5 and bal(b1mgr, B01, F) == 50.2, roll1)
check("issue carries moving-average cost", any(r["movementType"] == "SALE_ISSUE" and r["unitCost"] == 900 and r["totalValue"] == 2700 for r in rows))
time.sleep(2)
check("stock-issued event (late issue flagged)", topic_has("tre.inventory.stock-issued.v1", '"lateIssue": true'))
check("sale-issue-failed lists the unavailable line, no negative stock",
      topic_has("tre.inventory.sale-issue-failed.v1", str(INVOICE * 10 + 4)) and bal(b1mgr, B01, M) >= 0)
publish("tre.sales.invoice-posted.v1", sale)  # sales re-sends with a new event id
time.sleep(6)
check("re-sent invoice does not issue twice", len(admin.get(INV + f"/ledger?sourceDocType=SALES_INVOICE&sourceDocId={INVOICE}").json()["content"]) == 4)

r8 = rq(bill + "-8", M, 1).json()
publish("tre.sales.bill-abandoned.v1", {"billId": 4242, "reservationIds": [r8["id"]]})
st = None
for _ in range(20):
    st = cashier.get(INV + f"/reservations/{r8['id']}").json()
    if st["status"] != "ACTIVE":
        break
    time.sleep(1)
check("bill-abandoned releases its reservations", st["status"] == "RELEASED" and st["releaseReason"] == "BILL_ABANDONED", st)

# ------------------------------------------------------------------ adjustments (BR-INV-06)
adj = lambda s, lines, reason="DAMAGE", text="Water damage": s.post(INV + "/adjustments", json={"locationId": B01, "reasonCode": reason,
                                                                    "reasonText": text, "lines": lines})
check("unknown reason refused", code(adj(b1mgr, [{"variantId": M, "zone": "SALEABLE", "direction": "OUT", "quantity": 1}], "LOST")) == "INV-422-REASON")
check("reason text required for DAMAGE", code(adj(b1mgr, [{"variantId": M, "zone": "SALEABLE", "direction": "OUT", "quantity": 1}], text=None))
      == "INV-422-REASON-TEXT")
check("roll fabric cannot be adjusted in", code(adj(b1mgr, [{"variantId": F, "zone": "SALEABLE", "direction": "IN", "quantity": 1,
      "rollBarcode": R2}], "MEASUREMENT", None)) == "INV-422-ROLL-IN")
r = adj(b1mgr, [{"variantId": M, "zone": "SALEABLE", "direction": "OUT", "quantity": 1}])
a1 = r.json()
check("adjustment raised for approval", r.status_code == 201 and a1["adjustment"]["status"] == "PENDING_APPROVAL"
      and a1["adjustment"]["netValue"] == -900, r.text)
check("requester cannot approve own adjustment", code(b1mgr.post(INV + f"/adjustments/{a1['adjustment']['id']}/approve",
      json={"version": a1["adjustment"]["version"]})) == "INV-403-SOD")
r = b1mgr2.post(INV + f"/adjustments/{a1['adjustment']['id']}/approve", json={"version": a1["adjustment"]["version"]})
check("second manager approves -> posted", r.status_code == 200 and r.json()["adjustment"]["status"] == "POSTED" and bal(b1mgr, B01, M) == 5, r.text)
a2 = adj(b1mgr, [{"variantId": M, "zone": "SALEABLE", "direction": "IN", "quantity": 5}], "DATA_CORRECTION", "Opening stock missed").json()
check("above Rs 2000 branch limit needs controller", code(b1mgr2.post(INV + f"/adjustments/{a2['adjustment']['id']}/approve",
      json={"version": a2["adjustment"]["version"]})) == "INV-403-ADJUST-LIMIT")
r = invctl.post(INV + f"/adjustments/{a2['adjustment']['id']}/approve", json={"version": a2["adjustment"]["version"]})
check("inventory controller approves the large adjustment", r.status_code == 200 and bal(b1mgr, B01, M) == 10, r.text)
a3 = adj(b1mgr, [{"variantId": L, "zone": "SALEABLE", "direction": "OUT", "quantity": 50}], "THEFT", "Count shortfall").json()
check("adjustment cannot create negative stock", code(invctl.post(INV + f"/adjustments/{a3['adjustment']['id']}/approve",
      json={"version": a3["adjustment"]["version"]})) == "INV-409-INSUFFICIENT"
      and b1mgr.get(INV + f"/adjustments/{a3['adjustment']['id']}").json()["adjustment"]["status"] == "PENDING_APPROVAL")
r = b1mgr2.post(INV + f"/adjustments/{a3['adjustment']['id']}/reject", json={"version": a3["adjustment"]["version"], "comment": "Recount first"})
check("adjustment rejected with comment", r.json()["adjustment"]["status"] == "REJECTED", r.text)

# ------------------------------------------------------------------ concurrency: 20 parallel single-unit reservations
free = avail(cashier, B01, M)
batch = "P" + uuid.uuid4().hex[:8]
with concurrent.futures.ThreadPoolExecutor(max_workers=20) as pool:
    outcomes = list(pool.map(lambda i: rq(f"{batch}-{i}", M, 1).status_code, range(20)))
check(f"20 parallel reservations for {free} free units: exactly {min(free, 20)} succeed", outcomes.count(200) == min(free, 20)
      and outcomes.count(409) == 20 - min(free, 20) and avail(cashier, B01, M) == max(free - 20, 0), outcomes)

# ------------------------------------------------------------------ expiry (60 s TTL, job every minute)
st = None
for _ in range(150):
    st = cashier.get(INV + f"/reservations/{r5['id']}").json()
    if st["status"] != "ACTIVE":
        break
    time.sleep(1)
check("expired reservation released by the job", st["status"] == "EXPIRED" and st["releaseReason"] == "TTL", st)

# ------------------------------------------------------------------ integrity and reports
drift = sql("""SELECT COUNT(*) FROM stock_balance b LEFT JOIN (
  SELECT variant_id, loc, zone, SUM(q) q FROM (
    SELECT variant_id, to_location_id loc, to_zone zone, quantity q FROM stock_ledger WHERE to_location_id IS NOT NULL
    UNION ALL SELECT variant_id, from_location_id, from_zone, -quantity FROM stock_ledger WHERE from_location_id IS NOT NULL) x
  GROUP BY variant_id, loc, zone) l ON l.variant_id=b.variant_id AND l.loc=b.location_id AND l.zone=b.zone
  WHERE b.on_hand_qty <> COALESCE(l.q, 0)""")
check("every balance equals the sum of its ledger rows", drift == "0", drift)
rdrift = sql("""SELECT COUNT(*) FROM stock_balance b LEFT JOIN (SELECT variant_id, location_id, zone, SUM(quantity) q FROM stock_reservation
  WHERE status='ACTIVE' GROUP BY variant_id, location_id, zone) r USING (variant_id, location_id, zone) WHERE b.reserved_qty <> COALESCE(r.q, 0)""")
check("reserved quantity equals the active reservations", rdrift == "0", rdrift)
roll_drift = sql("""SELECT COUNT(*) FROM fabric_roll f WHERE f.remaining_length <> (SELECT COALESCE(SUM(CASE WHEN movement_type IN
  ('GRN_RECEIPT') THEN quantity WHEN to_location_id IS NULL THEN -quantity ELSE 0 END),0) FROM stock_ledger s WHERE s.roll_id=f.id)""")
check("roll lengths are proven by the ledger", roll_drift == "0", roll_drift)
check("ledger rows cannot be changed", "ERROR" in subprocess.run(["mysql", "-uroot", "tre_inventory", "-e",
      "UPDATE stock_ledger SET quantity=quantity+1 WHERE id=1"], capture_output=True, text=True).stderr)
val = invctl.get(INV + f"/reports/stock-valuation?locationId={B01}").json()["content"]
check("valuation at moving average", any(v["variantId"] == M and v["value"] == round(v["onHandQty"] * 900, 2) for v in val), val)
check("transfer-dispatched event in Kafka", topic_has("tre.inventory.transfer-dispatched.v1", disp["dispatchNumber"]))

print(f"\n{sum(ok for _, ok in results)}/{len(results)} checks passed")
raise SystemExit(0 if all(ok for _, ok in results) else 1)
