#!/usr/bin/env python3
"""Read-only, anonymous checks. Never follow redirects or send credentials over HTTP."""
import argparse
import http.client
import re
import socket
import ssl

BASE = "veteranclub.icu"
DOMAINS = (BASE, "junmaoclub.com", "junmaoclub.cn")
TLS = ssl.create_default_context()
LOCAL = False


def check(host, path, status, *, headers=None, redirect=None, asset=None, secure=True):
    domain = f"{host}.{BASE}" if host else BASE
    port = 443 if secure else 80
    conn = http.client.HTTPConnection(domain, port, timeout=10)
    try:
        if LOCAL:
            conn.sock = socket.create_connection(("127.0.0.1", port), timeout=10)
        else:
            conn.connect()
        if secure:
            conn.sock = TLS.wrap_socket(conn.sock, server_hostname=domain)
            if conn.sock.version() not in ("TLSv1.2", "TLSv1.3"):
                raise RuntimeError(f"Unexpected TLS version for {domain}")
        conn.request("GET", path, headers=headers or {})
        res = conn.getresponse()
        if res.status != status:
            raise RuntimeError(f"{domain}{path} returned {res.status}, expected {status}")
        if redirect and res.getheader("Location") != redirect:
            raise RuntimeError(f"Unexpected redirect from {domain}{path}")
        if not secure and not redirect and res.getheader("Location"):
            raise RuntimeError(f"Unexpected plaintext redirect from {domain}{path}")
        if secure and not res.getheader("Strict-Transport-Security"):
            raise RuntimeError(f"Missing HSTS on {domain}{path}")
        if secure and path.startswith("/api/"):
            policy = res.getheader("Cache-Control", "").lower()
            if "no-store" not in policy or "public" in policy or res.getheader("Content-Encoding"):
                raise RuntimeError(f"Unsafe caching or encoding on {domain}{path}")
        if asset:
            html = res.read(131072).decode()
            match = re.search(r'src="(/' + asset + r'/assets/[^"]+[.]js)"', html)
            if not match:
                raise RuntimeError(f"Missing {asset} entry point")
            return match.group(1)
    finally:
        conn.close()


def main():
    for name in ("www", "ops", "api", "notify"):
        check(name, "/api/v1/club", 403, secure=False)
        check(name, "/?check=1", 308, redirect=f"https://{name}.{BASE}/", secure=False)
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
    check("ops", "/admin/official", 200, asset="admin")
    check("ops", "/api/v1/admin/clubs", 401, headers={"X-Session-Audience": "staff"})
    check("ops", "/api/v1/wallet", 404)
    check("ops", "/api/v1/club", 403, headers={"X-Session-Audience": "user"})
    check("api", "/api/v1/catalog/games", 200,
          headers={"X-Session-Audience": "user", "X-Client-Type": "mini-program"})
    check("api", "/api/v1/auth/wechat/h5/callback", 404)
    check("api", "/api/v1/payments/wechat-virtual/push", 404)
    for host in ("www", "api"):
        check(host, "/api/v1/club", 403, headers={"X-Session-Audience": "staff"})
        for path in ("admin/dashboard", "admin/clubs", "auth/staff/login", "auth/sms/login/acceptance"):
            check(host, "/api/v1/" + path, 404)
    for host in ("api", "notify"):
        check(host, "/", 404)
        check(host, "/home/admin", 404)
    for host in ("www", "notify"):
        check(host, "/api/v1/payments/notify/wechat", 405)
        check(host, "/api/v1/payments/wechat-virtual/push", 400)
    for path in ("club", "admin/users", "payments/channels"):
        check("notify", "/api/v1/" + path, 404)
    print(f"{BASE} HTTPS, no-store and isolation passed for H5, staff, mini-program and WeChat notifications.")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--local", action="store_true", help="Target loopback while retaining SNI and certificate checks")
    parser.add_argument("--domain", choices=(*DOMAINS, "all"), default=BASE)
    args = parser.parse_args()
    LOCAL = args.local
    for BASE in DOMAINS if args.domain == "all" else (args.domain,):
        main()
