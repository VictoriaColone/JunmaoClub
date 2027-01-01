"""Offline Nginx + CRS integration test. No DNS, credentials, real backend or public listeners."""
from http.client import HTTPConnection
from http.server import BaseHTTPRequestHandler, HTTPServer
from pathlib import Path
from tempfile import TemporaryDirectory
from threading import Thread
import json
import re
import socket
import ssl
import subprocess
import time

from isolated import H5_NAMES, render


class Echo(BaseHTTPRequestHandler):
    def do_GET(self):
        self.rfile.read(int(self.headers.get("Content-Length", 0)))
        self.send_response(200)
        self.send_header("Cache-Control", "public")
        self.send_header("Content-Length", "0")
        for name in ("X-Real-IP", "X-Junmao-Origin", "X-Forwarded-For", "Ali-Real-Client-IP"):
            if name in self.headers:
                self.send_header(name, self.headers[name])
        self.end_headers()

    do_POST = do_PATCH = do_GET

    def log_message(self, *args):
        pass


def free_port():
    with socket.socket() as s:
        s.bind(("127.0.0.1", 0))
        return s.getsockname()[1]


def test_gateway(root, upstream):
    tls, plain = free_port(), free_port()
    assert tls != plain
    key, cert = root / "test.key", root / "test.pem"
    client, client_key = root / "client.pem", root / "client.key"
    subprocess.run(["openssl", "req", "-x509", "-newkey", "rsa:2048", "-nodes",
                    "-subj", "/CN=isolated-client", "-addext", "extendedKeyUsage=clientAuth",
                    "-days", "1", "-keyout", client_key, "-out", client], check=True, stderr=subprocess.DEVNULL)
    subprocess.run(["openssl", "req", "-x509", "-newkey", "rsa:2048", "-nodes",
                    "-subj", "/CN=*.veteranclub.test", "-addext", "subjectAltName=DNS:*.veteranclub.test,"
                    + ",".join("DNS:" + name for name in H5_NAMES),
                    "-days", "1", "-keyout", key, "-out", cert], check=True, stderr=subprocess.DEVNULL)
    direct, protected = H5_NAMES
    policy = render("/var/empty", upstream.server_port, waf=True,
                    h5_stages={direct: "site", protected: "site"}, mtls_hosts=[protected],
                    edge_hosts=["www.veteranclub.icu"], edge_networks=["1.1.1.1/32"])
    policy = policy.replace("veteranclub.icu", "veteranclub.test").replace("veteranclub[.]icu", "veteranclub[.]test")
    policy = policy.replace(f"/etc/nginx/junmao-esa/{protected}.client-ca.pem", str(client))
    # Only substitute a loopback test peer after the CIDR validator runs.
    policy = policy.replace("1.1.1.1/32", "127.0.0.3/32")
    policy = re.sub(r" *listen \[::\]:.*?;", "", policy)
    policy = policy.replace("listen 80", f"listen 127.0.0.1:{plain}")
    policy = policy.replace("listen 443", f"listen 127.0.0.1:{tls}")
    assert all(line.strip().startswith("listen 127.0.0.1:") for line in policy.splitlines()
               if line.strip().startswith("listen "))
    policy = re.sub(r"ssl_certificate .*?;", f"ssl_certificate {cert};", policy)
    policy = re.sub(r"ssl_certificate_key .*?;", f"ssl_certificate_key {key};", policy)
    policy = policy.replace("/var/log/nginx/", str(root) + "/")
    policy = policy.replace("include /etc/nginx/junmao-esa/token.map;", '"fixture-only" 1;')
    waf = Path(__file__).with_name("junmao-waf.conf").read_text()
    (root / "waf.conf").write_text(waf + '\nSecRule ARGS:json.sentinel "@streq deny" "id:210099,phase:2,deny,status:403,nolog"\n')
    policy = policy.replace("/etc/nginx/junmao-waf/main.conf", str(root / "waf.conf"))
    module = "/etc/nginx/junmao-waf/jm_modsecurity.so"
    (root / "nginx.conf").write_text(f"""load_module {module};
daemon off;
error_log {root}/stderr.log warn;
pid {root}/nginx.pid;
events {{}}
http {{
    client_body_temp_path {root}/body;
    proxy_temp_path {root}/proxy;
    {policy}
}}
""")
    trust = ssl.create_default_context(cafile=str(cert))
    authenticated = ssl.create_default_context(cafile=str(cert))
    authenticated.load_cert_chain(client, client_key)
    process = subprocess.Popen(["nginx", "-p", str(root), "-c", str(root / "nginx.conf")])
    def request(host, method, path, want, data=None, headers=None, peer="127.0.0.1", secure=True, mtls=False):
        domain = host if host in H5_NAMES else host + ".veteranclub.test"
        conn = HTTPConnection("127.0.0.1", tls if secure else plain, source_address=(peer, 0), timeout=5)
        try:
            conn.connect()
            if secure:
                conn.sock = (authenticated if mtls else trust).wrap_socket(conn.sock, server_hostname=domain)
            body = None if data is None else json.dumps(data, ensure_ascii=False).encode()
            conn.request(method, path, body, {"Host": domain, "Content-Type": "application/json",
                                              "Accept": "application/json", **(headers or {})})
            res = conn.getresponse()
            res.read()
            if want is not None and res.status != want:
                raise AssertionError((host, method, path.split("?")[0], want, res.status))
            if secure and path.startswith("/api/"):
                assert "no-store" in res.getheader("Cache-Control", "") and "public" not in res.getheader("Cache-Control", "")
            assert not res.getheader("X-Junmao-Origin") and not res.getheader("Ali-Real-Client-IP")
            assert not res.getheader("X-Forwarded-For")
            return res
        finally:
            conn.close()

    try:
        for _ in range(100):
            if process.poll() is not None:
                raise RuntimeError("isolated Nginx failed to start")
            try:
                with socket.create_connection(("127.0.0.1", plain), timeout=.1):
                    break
            except OSError:
                time.sleep(.05)
        request("www", "POST", "/api/v1/auth/password/login", 403, secure=False)
        assert request("www","GET","/?code=private-fixture",308,secure=False).getheader("Location") == "https://www.veteranclub.test/"
        spoof = {"X-Real-IP":"192.0.2.1", "Ali-Real-Client-IP":"192.0.2.2","X-Forwarded-For":"192.0.2.3"}
        request(protected, "GET", "/", 400, headers=spoof)
        for bad in ("", "1.2.3.4, 5.6.7.8", "invalid", "1.2.3.400"):
            request(protected, "GET", "/api/v1/club", 403, headers={"Ali-Real-Client-IP":bad}, mtls=True)
        for site in H5_NAMES:
            via_edge = site == protected
            headers = {**spoof, "Origin": "https://" + site}
            res = request(site, "GET", "/api/v1/club", 200, headers=headers, mtls=via_edge)
            assert res.getheader("X-Real-IP") == ("192.0.2.2" if via_edge else "127.0.0.1")
            request(site, "GET", "/api/v1/club", 403, headers={**spoof,"Origin":"https://www.veteranclub.test"}, mtls=via_edge)
            for path in ("/home/admin", "/api/v1/admin/users", "/api/v1/payments/notify/wechat"):
                request(site, "GET", path, 404, headers=headers, mtls=via_edge)
        request(protected, "GET", "/api/v1/club", 421, headers={**spoof,"Host":direct}, mtls=True)
        for host in ("www", "ops", "api"):
            res = request(host,"GET","/api/v1/club",200,headers=spoof)
            assert res.getheader("X-Real-IP") == "127.0.0.1"
            request(host,"POST","/api/v1/auth/logout",403,{"sentinel":"deny"})
        request("www","GET","/api/v1/club",403,headers=spoof,peer="127.0.0.2")
        request("www","GET","/api/v1/club",403,headers=spoof,peer="127.0.0.3")
        res = request("www","GET","/api/v1/club",200,headers={**spoof,"X-Junmao-Origin":"fixture-only"},peer="127.0.0.3")
        assert res.getheader("X-Real-IP") == "192.0.2.2"
        request("ops","POST","/api/v1/auth/staff/login",200,{"username":"fixture","password":"private-fixture"})
        request("ops","POST","/api/v1/admin/club-banners",200,
                {"cover":"data:image/jpeg;base64,"+"A"*100000,"activity":"data:image/jpeg;base64,"+"B"*400000})
        request("ops","GET","/api/v1/catalog/clubs/official/banners/ad_1/cover",200)
        request("ops","GET","/api/v1/catalog/clubs/official/banners/ad_1/activity",200)
        request("www","GET","/api/v1/admin/club-banners",404)
        request("ops","PATCH","/api/v1/admin/share",200,
                {"title":"fixture","expectedRevision":0,"cover":"data:image/jpeg;base64,"+"A"*150000})
        card = {"playCategory":"fixture","cover":"data:image/jpeg;base64,/9j/"+"A"*61436}
        request("ops","POST","/api/v1/admin/products",200,card)
        request("ops","PATCH","/api/v1/admin/products/item_1",200,card)
        request("ops","PATCH","/api/v1/admin/products/item_1",403,{**card,"sentinel":"deny"})
        request("ops","GET","/api/v1/admin/products/item_1/cover?v=1",200)
        for host in ("api","www"):
            request(host,"GET","/api/v1/catalog/products/item_1/cover?v=1",200)
            request(host,"GET","/api/v1/admin/products/item_1/cover?v=1",404)
        request("ops","GET","/api/v1/catalog/share/cover?v=1",200)
        request("api","GET","/api/v1/catalog/share",200)
        request("api","GET","/api/v1/catalog/share/cover?v=1",200)
        request("api","GET","/api/v1/admin/share",404)
        request("api","POST","/api/v1/orders/fixture/accept",200)
        request("www","POST","/api/v1/auth/logout",200)
        request("api","GET","/api/v1/players/events",200,headers={"Accept":"text/event-stream"})
        request("www","GET","/api/v1/players/events",200,headers={"Accept":"text/event-stream"})
        request("www","GET","/api/v1/catalog/escorts/fixture/voice",200,headers={"Accept":"audio/wav"})
        request("api","GET","/api/v1/club",200,headers={"Referer":"https://servicewechat.com/wx0000000000000001/1/page-frame.html"})
        request("www","POST","/api/v1/auth/phone/h5/token",200,{},headers={"Origin":"https://www.veteranclub.test"})
        patch = {"X-HTTP-Method-Override":"PATCH","X-Client-Type":"mini-program"}
        request("api","POST","/api/v1/account/profile",200,{"nickname":"队友","escort":{"voicePcm":"A"*400000}},
                headers=patch)
        request("api","POST","/api/v1/account/profile",403,{"sentinel":"deny"},headers=patch)
        request("api","POST","/api/v1/account/profile",403,{},headers={"X-HTTP-Method-Override":"PATCH"})
        request("api","POST","/api/v1/account/profile",200,{"nickname":"小队"},
                headers={"x-http-method-override":"PATCH","x-client-type":"mini-program"})
        request("api","POST","/api/v1/orders",403,{},headers=patch)
        # Real client field names, synthetic IDs, loopback echo upstream only.
        social = "/api/v1/account/social"
        follow = {"expectedUserId": "u_" + "a" * 32, "profileId": "p_" + "b" * 32}
        for host, client, peer in [("www", "h5", "127.0.0.3"), ("api", "mini-program", "127.0.0.6")]:
            headers = {"X-Session-Audience": "user", "X-Client-Type": client}
            if host == "www":
                headers["Origin"] = "https://www.veteranclub.test"
                headers["X-Junmao-Origin"] = "fixture-only"
            for state in (True, False):
                request(host, "POST", social, 200, {**follow, "following": state}, headers=headers, peer=peer)
            # CRS 930120 must still inspect values, adjacent keys and other paths.
            request(host, "POST", social, 403, {**follow, "profileId": "json.profileId"}, headers=headers, peer=peer)
            request(host, "POST", social, 403, {**follow, "profileExtra": "test"}, headers=headers, peer=peer)
            request(host, "POST", "/api/v1/auth/logout", 403, follow, headers=headers, peer=peer)
        request("www","PATCH","/api/v1/account/profile",200,{"nickname":"护航成员"})
        request("api","POST","/api/v1/orders",200,{"gameId":"delta","quantity":1})
        request("www","GET","/api/v1/auth/wechat/h5/callback?code=private-fixture&state=test",200)
        request("notify","POST","/api/v1/payments/notify/wechat",200,{"sentinel":"deny"})
        request("ops","GET","/api/v1/orders?query=%E9%98%9F%E5%8F%8B",200)
        limited = [request("api","POST","/api/v1/orders",None,{},peer="127.0.0.4").status for _ in range(22)]
        assert 200 in limited and 429 in limited and set(limited) <= {200,429}
    finally:
        process.terminate()
        process.wait(timeout=10)
    for log in root.glob("*.log"):
        assert b"private-fixture" not in log.read_bytes()
    print("Isolated Nginx passed: WAF JSON, independent H5, mTLS, client IP, ESA peer and token, rate limits, callbacks and privacy")


if __name__ == "__main__":
    with TemporaryDirectory() as folder, HTTPServer(("127.0.0.1", 0), Echo) as upstream:
        Thread(target=upstream.serve_forever, daemon=True).start()
        try:
            test_gateway(Path(folder), upstream)
        finally:
            upstream.shutdown()
