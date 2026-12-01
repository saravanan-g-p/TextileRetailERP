"""catalog-service end-to-end checks through the gateway. Needs t_org.py data (locations, settings).
Tax rates used here are TEST DATA ONLY; real rates are entered and verified by the tax reviewer."""
import os, login, datetime
from zoneinfo import ZoneInfo


def ist_today():
    """The business date is the date in India (the services use Asia/Kolkata), not the machine's UTC date."""
    return datetime.datetime.now(ZoneInfo("Asia/Kolkata")).date()

API = login.GW + "/api/catalog/v1"
ORG = login.GW + "/api/organization/v1"
results = []
def check(name, cond, detail=""):
    results.append((name, bool(cond))); print(("PASS " if cond else "FAIL ") + name, "" if cond else detail)

admin, _ = login.login("admin", os.environ["TRE_E2E_ADMIN_PASSWORD"])
locs = {l["code"]: l for l in admin.get(ORG + "/locations").json()}
r = admin.post(login.GW + "/api/identity/v1/users", json={"username": "catmgr", "displayName": "Catalog Manager",
    "temporaryPassword": "Temp-Catalog-2026", "roleScopes": [{"roleCode": "CATALOG_MANAGER", "validFrom": "2026-04-01"},
                                                             {"roleCode": "PRICING_MANAGER", "validFrom": "2026-04-01"}]})
check("create catalog manager", r.status_code in (201, 409), r.text)
s, me = login.login("catmgr", "Temp-Catalog-2026", os.environ["TRE_E2E_CATMGR_PASSWORD"]) if r.status_code == 201 else \
        login.login("catmgr", os.environ["TRE_E2E_CATMGR_PASSWORD"])
check("admin cannot create products (403)", admin.post(API + "/brands", json={"code": "X1", "name": "x"}).status_code == 403)

hsn_shirt = s.post(API + "/hsn", json={"code": "6205", "description": "Men's or boys' shirts, woven"}).json()
hsn_fab = s.post(API + "/hsn", json={"code": "5208", "description": "Woven fabrics of cotton"}).json()
check("bad HSN rejected", s.post(API + "/hsn", json={"code": "62051", "description": "x"}).status_code == 400)
today = ist_today().isoformat()
r = s.put(API + "/hsn/6205/tax-rules", json={"effectiveFrom": today, "valueBasis": "PER_UNIT_TAXABLE_VALUE",
    "notificationRef": "TEST DATA - not verified", "slabs": [{"minValue": 0, "maxValue": 2500.00, "gstRate": 5},
                                                            {"minValue": 2600.00, "gstRate": 18}]})
check("slab hole rejected", r.status_code == 422 and r.json()["code"] == "CAT-422-TAX-SLABS", r.text)
r = s.put(API + "/hsn/6205/tax-rules", json={"effectiveFrom": today, "valueBasis": "PER_UNIT_TAXABLE_VALUE",
    "notificationRef": "TEST DATA - not verified", "slabs": [{"minValue": 0, "maxValue": 2500.00, "gstRate": 5},
                                                            {"minValue": 2500.01, "gstRate": 18}]})
check("slab rule set saved, flagged unverified", r.status_code == 200 and r.json()["verified"] is False, r.text)
r = s.put(API + "/hsn/5208/tax-rules", json={"effectiveFrom": today, "valueBasis": "NONE", "notificationRef": "TEST DATA",
    "verifiedBy": "Test reviewer", "slabs": [{"minValue": 0, "gstRate": 5}]})
check("flat rule set saved", r.status_code == 200 and r.json()["verified"] is True, r.text)
check("backdated rule rejected", s.put(API + "/hsn/5208/tax-rules", json={"effectiveFrom": "2026-01-01", "valueBasis": "NONE",
    "notificationRef": "x", "slabs": [{"minValue": 0, "gstRate": 5}]}).json().get("code") == "CAT-422-TAX-BACKDATE")

gar = s.post(API + "/categories", json={"code": "GARMENTS", "name": "Garments", "productClass": "READYMADE"}).json()
shirts = s.post(API + "/categories", json={"parentId": gar["id"], "code": "MEN-SHIRTS", "name": "Men's shirts", "productClass": "READYMADE",
                                           "defaultHsnId": hsn_shirt["id"]}).json()
check("child category path", shirts.get("path") == "GARMENTS/MEN-SHIRTS", shirts)
check("child class mismatch rejected", s.post(API + "/categories", json={"parentId": gar["id"], "code": "X-FAB", "name": "x",
                                       "productClass": "FABRIC"}).json().get("code") == "CAT-422-CATEGORY-CLASS")
fabc = s.post(API + "/categories", json={"code": "FABRICS", "name": "Fabrics", "productClass": "FABRIC", "defaultHsnId": hsn_fab["id"],
                                         "qcRequired": True}).json()
scale = s.post(API + "/size-scales", json={"code": "MEN-SHIRT-ALPHA", "name": "Men shirt S-XL", "sizes": ["S", "M", "L", "XL"]}).json()
blue = s.post(API + "/colors", json={"code": "BLU", "name": "Blue", "hexValue": "#1f4e9e"}).json()
white = s.post(API + "/colors", json={"code": "WHT", "name": "White"}).json()
uoms = {u["code"]: u for u in s.get(API + "/uoms").json()}
size = {z["code"]: z for z in scale["sizes"]}

r = s.post(API + "/products", json={"code": "SHRT-1001", "name": "Oxford cotton shirt", "categoryId": shirts["id"],
    "stockUomId": uoms["PCS"]["id"], "trackingType": "PIECE", "sourceType": "PURCHASED", "sizeScaleId": scale["id"]})
shirt = r.json(); check("create shirt (HSN from category)", r.status_code == 201 and shirt["product"]["hsnCode"] == "6205", r.text)
pid = shirt["product"]["id"]
check("activate without variants rejected", s.post(API + f"/products/{pid}/status", json={"status": "ACTIVE", "version": 0}).json().get("code") == "CAT-422-NO-VARIANTS")
r = s.post(API + f"/products/{pid}/variants", json={"variants": [
    {"sizeId": size["M"]["id"], "colorId": blue["id"], "mrp": 2999}, {"sizeId": size["L"]["id"], "colorId": blue["id"], "mrp": 2999}]})
vs = r.json()["variants"]; check("variants with SKU + EAN-13", r.status_code == 201 and vs[0]["skuCode"] == "SHRT-1001-M-BLU"
                                and len(vs[0]["primaryBarcode"]) == 13, r.text)
check("variant without MRP rejected", s.post(API + f"/products/{pid}/variants", json={"variants": [{"sizeId": size["S"]["id"]}]}).json().get("code") == "CAT-422-MRP-REQUIRED")
check("size required for sized product", s.post(API + f"/products/{pid}/variants", json={"variants": [{"mrp": 100}]}).json().get("code") == "CAT-422-SIZE-REQUIRED")
r = s.post(API + f"/products/{pid}/status", json={"status": "ACTIVE", "version": 0}); check("activate shirt", r.status_code == 200, r.text)

r = s.post(API + "/products", json={"code": "FAB-2001", "name": "Cotton poplin 58in", "categoryId": fabc["id"], "stockUomId": uoms["PCS"]["id"],
    "trackingType": "ROLL", "sourceType": "PURCHASED", "minCutLength": 0.5, "cutIncrement": 0.1})
check("roll in PCS rejected", r.json().get("code") == "CAT-422-ROLL-UOM", r.text)
r = s.post(API + "/products", json={"code": "FAB-2001", "name": "Cotton poplin 58in", "categoryId": fabc["id"], "stockUomId": uoms["MTR"]["id"],
    "trackingType": "ROLL", "sourceType": "PURCHASED", "minCutLength": 0.5, "cutIncrement": 0.1, "fabricWidthCm": 147.3, "composition": "100% cotton"})
fab = r.json(); check("create roll fabric", r.status_code == 201, r.text)
fv = s.post(API + f"/products/{fab['product']['id']}/variants", json={"variants": [{"colorId": white["id"], "mrp": 250}]}).json()["variants"][0]
s.post(API + f"/products/{fab['product']['id']}/status", json={"status": "ACTIVE", "version": 0})

v = vs[0]
r = s.get(API + f"/variants/lookup?barcode={v['primaryBarcode']}").json(); check("barcode lookup", r["skuCode"] == "SHRT-1001-M-BLU" and r["active"], r)
r = s.get(API + "/variants/lookup?barcode=shrt-1001-l-blu").json(); check("SKU lookup (case-insensitive)", r.get("skuCode") == "SHRT-1001-L-BLU", r)
check("bad EAN rejected", s.post(API + f"/variants/{v['variantId']}/barcodes", json={"barcode": "4006381333932", "barcodeType": "EAN13"}).json().get("code") == "CAT-422-EAN13")
r = s.post(API + f"/variants/{v['variantId']}/barcodes", json={"barcode": "4006381333931", "barcodeType": "EAN13"}); check("add vendor EAN", r.status_code == 200 and len(r.json()) == 2, r.text)
check("duplicate barcode 409", s.post(API + f"/variants/{vs[1]['variantId']}/barcodes", json={"barcode": "4006381333931", "barcodeType": "EAN13"}).status_code == 409)

r = s.put(API + "/prices", json={"variantId": v["variantId"], "sellingPrice": 3500}); check("price above MRP rejected", r.json().get("code") == "CAT-422-PRICE-ABOVE-MRP", r.text)
r = s.put(API + "/prices", json={"variantId": v["variantId"], "sellingPrice": 2700, "changeReason": "Launch"})
check("price in slab gap saved with warning", r.status_code == 200 and r.json()["gapWarning"] and "BR-TAX-09" in r.json()["gapWarning"], r.text)
r = s.put(API + "/prices", json={"variantId": v["variantId"], "locationId": locs["B01"]["id"], "sellingPrice": 2499})
check("branch override, no gap", r.status_code == 200 and r.json()["gapWarning"] is None, r.text)
check("override at CW rejected", s.put(API + "/prices", json={"variantId": v["variantId"], "locationId": locs["CW"]["id"], "sellingPrice": 2499}).json().get("code") == "CAT-422-PRICE-LOCATION")
s.put(API + "/prices", json={"variantId": fv["variantId"], "sellingPrice": 240, "remnantPrice": 180})
ids = f"{v['variantId']},{vs[1]['variantId']},{fv['variantId']}"
e1 = s.get(API + f"/prices/effective?variantIds={ids}&locationId={locs['B01']['id']}").json()["prices"]
e2 = s.get(API + f"/prices/effective?variantIds={ids}&locationId={locs['B02']['id']}").json()["prices"]
check("B01 sees override 2499", e1[0]["sellingPrice"] == 2499 and e1[0]["branchOverride"], e1)
check("B02 sees org price 2700", e2[0]["sellingPrice"] == 2700 and not e2[0]["branchOverride"], e2)
check("no price flagged", e1[1]["status"] == "NO_PRICE", e1)
r = s.put(API + f"/variants/{v['variantId']}", json={"mrp": 2600, "status": "ACTIVE", "version": 0})
check("MRP below live price rejected", r.json().get("code") == "CAT-422-MRP-BELOW-PRICE", r.text)

q = s.post(API + "/tax/quote", json={"locationId": locs["B01"]["id"], "lines": [
    {"lineRef": "1", "variantId": v["variantId"], "quantity": 1, "amount": 2700},
    {"lineRef": "2", "variantId": v["variantId"], "quantity": 1, "amount": 1169.10},
    {"lineRef": "3", "variantId": fv["variantId"], "quantity": 2.5, "amount": 600}]}).json()
l1, l2, l3 = q["lines"]
check("quote: gap line uses HIGHER_RATE 18%", l1["gstRate"] == 18 and l1["slabGapApplied"] and l1["taxableValue"] == 2288.14, l1)
check("quote: 1169.10 -> 1113.43 + 27.84 + 27.83", l2["taxableValue"] == 1113.43 and l2["cgstAmount"] == 27.84 and l2["sgstAmount"] == 27.83, l2)
check("quote: fabric flat 5%", l3["gstRate"] == 5 and l3["taxableValue"] == 571.43, l3)
check("quote header: intra-state, policy shown as provisional", q["supplyType"] == "INTRA_STATE" and q["gapPolicy"] == "HIGHER_RATE" and q["gapPolicyProvisional"], q)
r = s.post(API + "/tax/quote", json={"locationId": locs["B01"]["id"], "placeOfSupplyStateCode": "29", "lines": [
    {"lineRef": "1", "variantId": fv["variantId"], "quantity": 1, "amount": 105}]}).json()
check("inter-state -> IGST", r["supplyType"] == "INTER_STATE" and r["lines"][0]["igstAmount"] == 5.00, r)
r = s.get(API + "/products?q=SHRT").json(); check("search by code", r["totalElements"] == 1, r)
r = s.get(API + f"/products?q={v['primaryBarcode']}").json(); check("search by barcode", r["totalElements"] == 1, r)
r = s.get(API + f"/products?categoryId={gar['id']}").json(); check("search includes sub-categories", r["totalElements"] == 1, r)
print(f"\n{sum(ok for _, ok in results)}/{len(results)} checks passed")
raise SystemExit(0 if all(ok for _, ok in results) else 1)
