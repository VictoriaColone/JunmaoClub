#!/usr/bin/env python3
"""Switch the two pre-issued H5 certificates to HTTP-01 when their DNS is live."""
import argparse
import http.client
import ipaddress
from pathlib import Path
import re
import secrets
import socket
import subprocess
import sys


HOSTS = ("www.junmaoclub.com", "www.junmaoclub.cn")
RENEWALS = Path("/etc/letsencrypt/renewal")
WEBROOT = Path("/var/www/junmao-acme")
ONE_TIME_HOOK = "/opt/junmao-production/ops-20261214-h5-dns01/dns-once"


def points_here(host, address):
    try:
        answers = socket.getaddrinfo(host, 80, type=socket.SOCK_STREAM)
    except socket.gaierror as exc:
        if exc.errno in (socket.EAI_NONAME, getattr(socket, "EAI_NODATA", None)):
            return False
        raise
    return {entry[4][0] for entry in answers} == {address}


def http_ready(host, address):
    # Pin the destination and require the exact proof. A provider's block page,
    # redirect, default virtual host or a stale CDN response cannot pass.
    token = secrets.token_urlsafe(24)
    path = f"/.well-known/acme-challenge/{token}"
    file = WEBROOT / path.lstrip("/")
    proof = secrets.token_bytes(32)
    conn = http.client.HTTPConnection(address, 80, timeout=8)
    with file.open("xb") as tmp:
        try:
            tmp.write(proof)
            tmp.flush()
            file.chmod(0o644)
            conn.request("GET", path, headers={"Host": host})
            response = conn.getresponse()
            return response.status == 200 and response.read(len(proof) + 1) == proof
        finally:
            file.unlink(missing_ok=True)
            conn.close()


def renewer(host):
    # Certbot uses ConfigObj with nested sections. Only inspect these two
    # options and let Certbot handle all changes to the lineage.
    conf = (RENEWALS / (host + ".conf")).read_text()
    params = dict(re.findall(r"^(authenticator|manual_auth_hook) *= *([^\r\n]+)$", conf, re.M))
    if params.get("authenticator") == "webroot":
        return "webroot"
    if params == {"authenticator": "manual", "manual_auth_hook": ONE_TIME_HOOK}:
        return "manual"
    raise ValueError("unexpected renewal configuration, leaving it untouched")


def prepare(host, address):
    if renewer(host) == "webroot":
        return "webroot already configured"
    if not points_here(host, address):
        return "waiting for DNS"
    if not http_ready(host, address):
        return "waiting for public HTTP-01"
    # Reconfigure saves options only after a successful staging renewal.
    subprocess.run([
        "/usr/bin/certbot", "reconfigure", "--non-interactive", "--cert-name", host,
        "--authenticator", "webroot", "--webroot-path", str(WEBROOT),
        "--preferred-challenges", "http-01",
    ], check=True, timeout=300)
    if renewer(host) != "webroot":
        raise ValueError("webroot setting was not saved")
    return "verified and switched to webroot"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--address", type=ipaddress.IPv4Address, required=True)
    address = str(parser.parse_args().address)
    failed = False
    for host in HOSTS:
        try:
            print(host, prepare(host, address), flush=True)
        except (ValueError, OSError, http.client.HTTPException, subprocess.SubprocessError) as exc:
            print(host, exc, file=sys.stderr)
            failed = True
    return int(failed)


if __name__ == "__main__":
    sys.exit(main())
