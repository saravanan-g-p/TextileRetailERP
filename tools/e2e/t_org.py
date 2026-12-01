"""End-to-end checks for organization-service through the gateway (browser session + CSRF + token relay)."""
import os, login, datetime
from zoneinfo import ZoneInfo


def ist_today():
    """The business date is the date in India (the services use Asia/Kolkata), not the machine's UTC date."""
    return datetime.datetime.now(ZoneInfo("Asia/Kolkata")).date()

GW = login.GW + "/api/organization/v1"
results = []
def check(name, cond, detail=""):
    results.append((name, bool(cond))); print(("PASS " if cond else "FAIL ") + name, "" if cond else detail)

s, me = login.login("admin", os.environ["TRE_E2E_ADMIN_PASSWORD"])
today = ist_today().isoformat()

r = s.get(GW + "/organization"); check("org not set up -> 404", r.status_code == 404 and r.json()["code"] == "ORG-404-NOT-SET-UP", r.text)
org = {"code": "SKT", "legalName": "Sri Kumaran Textiles Private Limited", "tradeName": "Sri Kumaran Textiles", "pan": "AAPFU0939F",
       "addressLine1": "12 Car Street", "city": "Coimbatore", "stateCode": "33", "pincode": "641001", "email": "accounts@example.in"}
r = s.post(GW + "/organization", json=org); check("create org 201", r.status_code == 201, r.text)
r = s.post(GW + "/organization", json=org); check("second org -> 409 ORG-409-SINGLE", r.status_code == 409 and r.json()["code"] == "ORG-409-SINGLE", r.text)
r = s.post(GW + "/organization", json=dict(org, pan="bad")); check("invalid PAN -> 400", r.status_code == 400, r.text)
locs = s.get(GW + "/locations").json(); check("virtual TRN and DSC created", {l["code"] for l in locs} == {"TRN", "DSC"}, locs)

# GSTIN: 33 + PAN + 1Z + check char computed by our validator (unit-tested against the GSTN sample 27AAPFU0939F1ZV)
CH = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ"
def gstin(first14):
    total = 0
    for i, c in enumerate(first14):
        p = CH.index(c) * (1 if i % 2 == 0 else 2); total += p // 36 + p % 36
    return first14 + CH[(36 - total % 36) % 36]
g = gstin("33AAPFU0939F1Z")
r = s.post(GW + "/locations", json={"code": "HO", "name": "Head Office", "locationType": "HEAD_OFFICE", "addressLine1": "12 Car Street",
                                     "city": "Coimbatore", "pincode": "641001"})
check("location before GSTIN -> 422 ORG-422-NO-GSTIN", r.status_code == 422 and r.json()["code"] == "ORG-422-NO-GSTIN", r.text)
r = s.post(GW + "/gst-registrations", json={"gstin": g[:-1] + ("A" if g[-1] != "A" else "B"), "legalName": org["legalName"], "effectiveFrom": "2026-04-01"})
check("GSTIN bad check char -> 422", r.status_code == 422 and r.json()["code"] == "ORG-422-GSTIN-CHECK", r.text)
r = s.post(GW + "/gst-registrations", json={"gstin": gstin("33AAAAA0000A1Z"), "legalName": "x", "effectiveFrom": "2026-04-01"})
check("GSTIN other PAN -> 422", r.status_code == 422 and r.json()["code"] == "ORG-422-GSTIN-PAN", r.text)
r = s.post(GW + "/gst-registrations", json={"gstin": g, "legalName": org["legalName"], "effectiveFrom": "2026-04-01"})
check("add GSTIN 201", r.status_code == 201 and r.json()["stateCode"] == "33", r.text)
r = s.post(GW + "/gst-registrations", json={"gstin": gstin("33AAPFU0939F2Z"), "legalName": "x", "effectiveFrom": "2026-05-01"})
check("second overlapping GSTIN -> 422", r.status_code == 422 and r.json()["code"] == "ORG-422-SINGLE-GSTIN", r.text)

def mk(code, name, typ, city="Coimbatore", pin="641001"):
    return s.post(GW + "/locations", json={"code": code, "name": name, "locationType": typ, "addressLine1": "Main Road", "city": city,
                                            "pincode": pin, "openedOn": "2026-04-01"})
ho = mk("HO", "Head Office", "HEAD_OFFICE"); check("create HO", ho.status_code == 201 and ho.json()["stockHolding"] is False and ho.json()["gstin"] == g, ho.text)
check("second HO -> 422", mk("HO2", "HO 2", "HEAD_OFFICE").json().get("code") == "ORG-422-SINGLE-HO")
cw = mk("CW", "Central Warehouse", "CENTRAL_WAREHOUSE").json()
cmu = mk("CMU", "Garment Unit", "MANUFACTURING_UNIT", "Tiruppur", "641601").json()
b01 = mk("B01", "Gandhipuram Branch", "BRANCH").json()
b02 = mk("B02", "RS Puram Branch", "BRANCH").json()
check("dup code -> 409", mk("B01", "dup", "BRANCH").status_code == 409)
check("reserved code TRN -> 422", mk("TRN", "x", "BRANCH").json().get("code") == "ORG-422-LOCATION-CODE-RESERVED")
r = s.put(GW + f"/locations/{b01['id']}", json={"name": "Gandhipuram", "addressLine1": "100 Feet Road", "city": "Coimbatore",
                                                "pincode": "641012", "version": b01["version"]})
check("update location", r.status_code == 200 and r.json()["version"] == b01["version"] + 1, r.text)
r = s.put(GW + f"/locations/{b01['id']}", json={"name": "Stale", "addressLine1": "x", "city": "x", "pincode": "641012", "version": b01["version"]})
check("stale version -> 409 GEN-409-STALE", r.status_code == 409 and r.json()["code"] == "GEN-409-STALE", r.text)
r = s.post(GW + f"/locations/{ho.json()['id']}/status", json={"status": "INACTIVE", "reason": "test", "version": 0})
check("HO cannot be deactivated", r.json().get("code") == "ORG-422-HO-REQUIRED", r.text)

# Transfer routes (BR-TRF-01 policy)
def route(a, b): return s.get(GW + f"/transfer-routes/check?fromLocationId={a}&toLocationId={b}").json()
check("CW->B01 allowed", route(cw["id"], b01["id"])["allowed"] is True)
check("B01->B02 needs HO approval", route(b01["id"], b02["id"])["requiresHoApproval"] is True)
check("B01->CMU blocked", route(b01["id"], cmu["id"])["allowed"] is False)
r = s.put(GW + "/transfer-routes", json={"fromLocationId": cw["id"], "toLocationId": cmu["id"], "allowed": True, "requiresHoApproval": False,
                                         "expectedTransitDays": 1})
check("explicit route CW->CMU", r.status_code == 200 and r.json()["allowed"] and r.json()["source"] == "ROUTE", r.text)

# Financial year and periods
r = s.post(GW + "/financial-years", json={"startYear": 2026}); fy = r.json()
check("create FY 2026-27 with 12 periods", r.status_code == 201 and fy["year"]["fyCode"] == "2627" and len(fy["periods"]) == 12, r.text)
check("FY gap rejected", s.post(GW + "/financial-years", json={"startYear": 2028}).json().get("code") == "ORG-422-FY-SEQUENCE")
fid = fy["year"]["id"]
r = s.post(GW + f"/financial-years/{fid}/periods/2/close", json={"version": 0}); check("close out of order -> 422", r.json().get("code") == "ORG-422-PERIOD-ORDER", r.text)
r = s.post(GW + f"/financial-years/{fid}/periods/1/close", json={"version": 0}); check("close April", r.status_code == 200 and r.json()["periods"][0]["status"] == "CLOSED", r.text)
r = s.post(GW + f"/financial-years/{fid}/periods/9/close", json={"version": 0}); check("current month cannot close", r.json().get("code") in ("ORG-422-PERIOD-ORDER", "ORG-422-PERIOD-NOT-ENDED"), r.text)
r = s.get(GW + "/periods/status?date=2026-04-15").json(); check("April status closed", r["open"] is False and r["periodNo"] == 1, r)
r = s.get(GW + f"/periods/status?date={today}").json(); check("today open", r["open"] is True, r)
r = s.post(GW + f"/financial-years/{fid}/periods/1/reopen", json={"reason": "Late purchase invoice", "version": 1})
check("reopen April with reason", r.status_code == 200 and r.json()["periods"][0]["status"] == "OPEN", r.text)

# Settings: maker-checker
r = s.get(GW + "/settings/effective?key=tax.inclusive-slab-gap.policy").json()
check("BR-TAX-09 default HIGHER_RATE, provisional", r["value"] == "HIGHER_RATE" and r["source"] == "DEFAULT" and r["provisional"] is True, r)
r = s.get(GW + "/settings/effective?key=pos.discount.max-percent&role=CASHIER").json(); check("cashier discount default 5", r["value"] == 5, r)
r = s.post(GW + "/settings/values", json={"settingKey": "tax.inclusive-slab-gap.policy", "scopeType": "ORG", "value": "MIDDLE",
                                          "effectiveFrom": today, "changeReason": "x"})
check("gap policy rejects unknown value", r.json().get("code") == "ORG-422-SETTING-VALUE", r.text)
r = s.post(GW + "/settings/values", json={"settingKey": "return.window-days", "scopeType": "ORG", "value": 500, "effectiveFrom": today, "changeReason": "x"})
check("range check", r.json().get("code") == "ORG-422-SETTING-VALUE", r.text)
r = s.post(GW + "/settings/values", json={"settingKey": "return.window-days", "scopeType": "ORG", "value": 10,
                                          "effectiveFrom": "2026-01-01", "changeReason": "x"})
check("backdate rejected", r.json().get("code") == "ORG-422-SETTING-BACKDATE", r.text)
r = s.post(GW + "/settings/values", json={"settingKey": "return.window-days", "scopeType": "ORG", "value": 10, "effectiveFrom": today,
                                          "changeReason": "Festival season, longer returns"})
pending = r.json(); check("request change -> PENDING", r.status_code == 201 and pending["status"] == "PENDING", r.text)
r = s.post(GW + f"/settings/values/{pending['id']}/approve", json={"version": pending["version"]})
check("self-approval -> 403", r.status_code == 403 and r.json()["code"] == "ORG-403-SELF-APPROVAL", r.text)
check("effective still default 7", s.get(GW + "/settings/effective?key=return.window-days").json()["value"] == 7)

# Second administrator approves
idu = login.GW + "/api/identity/v1/users"
r = s.post(idu, json={"username": "admin2", "displayName": "Second Admin", "temporaryPassword": os.environ.get("TRE_E2E_TEMP_PASSWORD", "Temp-Second-2026"),
                      "roleScopes": [{"roleCode": "ADMIN", "validFrom": "2026-04-01"}]})
check("create admin2", r.status_code in (201, 409), r.text)
s2, me2 = login.login("admin2", os.environ.get("TRE_E2E_TEMP_PASSWORD", "Temp-Second-2026"), os.environ["TRE_E2E_ADMIN2_PASSWORD"])
r = s2.post(GW + f"/settings/values/{pending['id']}/approve", json={"version": pending["version"], "reason": "Agreed"})
check("admin2 approves", r.status_code == 200 and r.json()["status"] == "APPROVED" and r.json()["approvedBy"] == "admin2", r.text)
r = s.get(GW + "/settings/effective?key=return.window-days").json(); check("effective now 10", r["value"] == 10 and r["source"] == "VALUE", r)

# Approval rules (BR-APR-01)
def band(a): return s.get(GW + f"/approval-rules/resolve?documentType=PURCHASE_ORDER&amount={a}").json()["matched"]["approverRoleCode"]
check("50000 -> exec", band("50000.00") == "HO_PURCHASE_EXEC")
check("50000.01 -> manager", band("50000.01") == "HO_PURCHASE_MANAGER")
check("500001 -> director", band("500001") == "DIRECTOR")
r = s.put(GW + "/approval-rules/PURCHASE_ORDER", json={"effectiveFrom": today, "reason": "x", "bands": [
    {"ruleCode": "B1", "minAmount": 0, "maxAmount": 100000, "approverRoleCode": "HO_PURCHASE_EXEC"},
    {"ruleCode": "B2", "minAmount": 120000, "approverRoleCode": "DIRECTOR"}]})
check("gap in bands -> 422", r.json().get("code") == "ORG-422-RULE-BANDS", r.text)

# Reason codes
r = s.get(GW + "/reason-codes?group=VOID").json(); check("void reasons listed", len(r) == 4, r)

# Authorization: a cashier may read but not change
r = s.post(GW + "/admin/republish"); check("republish 202", r.status_code == 202 and r.json()["locations"] == 7, r.text)

print(f"\n{sum(ok for _, ok in results)}/{len(results)} checks passed")
raise SystemExit(0 if all(ok for _, ok in results) else 1)
