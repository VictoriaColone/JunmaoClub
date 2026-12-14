#!/usr/bin/env python3
"""Read-only, anonymous smoke checks for the deployed HTTPS hosts. Redirects are never followed."""
import http.client
import re
import ssl

BASE = "veteranclub.icu"
TLS = ssl.create_default_context()


def check(host, path, status, *, headers=None, redirect=None, asset=None):
    domain = f"{host}.{BASE}" if host else BASE
    conn = http.client.HTTPSConnection(domain, timeout=10, context=TLS)
    try:
        conn.request("GET", path, headers=headers or {})
        res = conn.getresponse()
        if res.status != status:
            raise RuntimeError(f"{domain}{path} returned {res.status}, expected {status}")
        if redirect and res.getheader("Location") != redirect:
            raise RuntimeError(f"Unexpected redirect from {domain}{path}")
        if asset:
            html = res.read(131072).decode()
            match = re.search(r'src="(/' + asset + r'/assets/[^"]+[.]js)"', html)
            if not match:
                raise RuntimeError(f"Missing {asset} entry point")
            return match.group(1)
    finally:
        conn.close()


def main():
    check("", "/", 302, redirect=f"https://www.{BASE}/?entry=www")
    check("www", "/home/admin?from=legacy", 302, redirect=f"https://ops.{BASE}/")
    for host, other, asset, audience in [("www", "ops", "mobile", "user"), ("ops", "www", "admin", "staff")]:
        path = check(host, "/", 200, asset=asset)
        check(host, path, 200)
        check(other, path, 404)
        headers = {"X-Session-Audience": audience, "Origin": f"https://{host}.{BASE}"}
        check(host, "/api/v1/club", 200, headers=headers)
        check(host, "/api/v1/club", 403, headers={**headers, "Origin": f"https://{other}.{BASE}"})
        check(host, "/api/v1/auth/session", 401, headers=headers)
    check("ops", "/api/v1/admin/dashboard", 401, headers={"X-Session-Audience": "staff"})
    check("ops", "/api/v1/wallet", 404)
    check("ops", "/api/v1/club", 403, headers={"X-Session-Audience": "user"})
    check("api", "/api/v1/catalog/games", 200,
          headers={"X-Session-Audience": "user", "X-Client-Type": "mini-program"})
    check("api", "/api/v1/auth/wechat/h5/callback", 404)
    check("api", "/api/v1/payments/wechat-virtual/push", 404)
    for host in ("www", "api"):
        check(host, "/api/v1/club", 403, headers={"X-Session-Audience": "staff"})
        for path in ("admin/dashboard", "auth/staff/login", "auth/sms/login/acceptance"):
            check(host, "/api/v1/" + path, 404)
    for host in ("api", "notify"):
        check(host, "/", 404)
        check(host, "/home/admin", 404)
    for host in ("www", "notify"):
        check(host, "/api/v1/payments/notify/wechat", 405)
        check(host, "/api/v1/payments/wechat-virtual/push", 400)
    for path in ("club", "admin/users", "payments/channels"):
        check("notify", "/api/v1/" + path, 404)
    print("HTTPS isolation checks passed for H5, staff, mini-program and WeChat notifications.")


if __name__ == "__main__":
    main()
