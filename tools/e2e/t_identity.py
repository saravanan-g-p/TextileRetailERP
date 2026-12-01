import os, login, json
s, me = login.login("admin", os.environ["TRE_E2E_ADMIN_PASSWORD"])
r = s.get(login.GW + "/api/identity/v1/users"); print("list", r.status_code, r.text[:200])
r = s.get(login.GW + "/api/identity/v1/roles"); print("roles", r.status_code, len(r.json()))
body = {"username": "cashier3.b01", "displayName": "Priya Cashier", "mobile": "9876543210", "temporaryPassword": "Temp-Pass-2026",
        "roleScopes": [{"roleCode": "CASHIER", "locationId": 4, "validFrom": "2026-04-01"}]}
r = s.post(login.GW + "/api/identity/v1/users", json=body); print("create", r.status_code, r.text[:400])
r2 = s.post(login.GW + "/api/identity/v1/users", json=body); print("dup", r2.status_code, r2.json().get("code"))
bad = dict(body, username="Bad User"); r3 = s.post(login.GW + "/api/identity/v1/users", json=bad); print("invalid", r3.status_code, r3.json().get("code"), r3.json().get("errors"))
s2 = login.requests.Session(); s2.cookies = s.cookies.copy(); r4 = s2.post(login.GW + "/api/identity/v1/users", json=body); print("no-csrf", r4.status_code)
r5 = s.post(login.GW + "/api/identity/v1/users", json=dict(body, username="sup.b01", roleScopes=[{"roleCode": "CASHIER", "validFrom": "2026-04-01"}])); print("scope-rule", r5.status_code, r5.json().get("code"))
