"""Browser-like login through the gateway BFF. Usage: login.py user password [newpassword]"""
import re, sys, requests
GW = "http://localhost:8080"

def login(user, password, new_password=None):
    s = requests.Session()
    s.trust_env = False
    r = s.get(GW + "/api/session/me")
    assert r.status_code == 401, r.status_code
    r = s.get(GW + "/oauth2/authorization/tre")           # -> identity authorize -> /login
    assert "/login" in r.url, r.url
    csrf = re.search(r'name="_csrf" value="([^"]+)"', r.text).group(1)
    r = s.post(r.url.split("?")[0], data={"username": user, "password": password, "_csrf": csrf})
    if "/password/change" in r.url:
        assert new_password, "password change required"
        csrf = re.search(r'name="_csrf" value="([^"]+)"', r.text).group(1)
        r = s.post(r.url.split("?")[0], data={"currentPassword": password, "newPassword": new_password,
                                "confirmPassword": new_password, "_csrf": csrf})
    if "/login" in r.url and "error" in r.url:
        raise SystemExit("LOGIN FAILED " + r.url)
    me = s.get(GW + "/api/session/me")
    assert me.status_code == 200, (me.status_code, me.text[:300], r.url)
    s.headers["X-XSRF-TOKEN"] = s.cookies.get("XSRF-TOKEN", domain="localhost.local") or s.cookies.get("XSRF-TOKEN")
    return s, me.json()

if __name__ == "__main__":
    s, me = login(*sys.argv[1:])
    print(me)
