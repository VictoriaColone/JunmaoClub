#!/usr/bin/env python3
"""Probe H5 entry hosts without following redirects. Run --local on the Nginx host before DNS."""
import argparse
import http.client
import socket
import ssl

if __package__:
    from .isolated import H5_NAMES
else:
    from isolated import H5_NAMES


TLS = ssl.create_default_context()
HOME = "https://www.veteranclub.icu/"


def probe(host, secure, path, status, *, local=False, method="GET"):
    if host not in H5_NAMES:
        raise ValueError("Unknown H5 entry")
    port = 443 if secure else 80
    conn = http.client.HTTPConnection(host, port, timeout=8)
    try:
        # Pin only the TCP peer. Use the actual hostname for SNI, certificate
        # verification and Host, even when no public DNS records are enabled.
        conn.sock = socket.create_connection(("127.0.0.1" if local else host, port), timeout=8)
        if secure:
            conn.sock = TLS.wrap_socket(conn.sock, server_hostname=host)
        conn.request(method, path)
        result = conn.getresponse()
        if result.status != status:
            raise RuntimeError(f"{host}:{port} {method} {path} returned {result.status}, expected {status}")
        location = HOME if status == 302 else None
        if result.getheader("Location") != location or result.getheader("Set-Cookie"):
            raise RuntimeError(f"Unexpected redirect or session from {host}:{port} {path}")
        if status == 302 and "no-store" not in result.getheader("Cache-Control", ""):
            raise RuntimeError(f"Missing no-store on {host}:{port} {path}")
    finally:
        conn.close()


def check_entry(host, local=False):
    for secure in (False, True):
        for path in ("/", "/?next=https://example.org/&code=test", "/mobile", "/mobile/",
                     "/mobile/index.html", "/index.html"):
            probe(host, secure, path, 302, local=local)
        probe(host, secure, "/", 302, local=local, method="HEAD")
        probe(host, secure, "/", 405, local=local, method="POST")
        for path in ("/home/admin", "/admin/", "/mobile/assets/not-found.js", "/api/v1/club",
                     "/api/v1/admin/dashboard", "/api/v1/payments/notify/wechat",
                     "/api/v1/payments/wechat-virtual/push"):
            probe(host, secure, path, 404, local=local)
    print(f"{host} ({'loopback' if local else 'public DNS'}): TLS, fixed H5 redirect and isolation passed")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--local", action="store_true", help="Target 127.0.0.1 on the production host")
    parser.add_argument("--host", choices=H5_NAMES, help="Test one entry when rollout is staggered")
    args = parser.parse_args()
    for name in (args.host,) if args.host else H5_NAMES:
        check_entry(name, args.local)
