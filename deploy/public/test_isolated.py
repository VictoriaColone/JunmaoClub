import re
import unittest
from pathlib import Path
from unittest.mock import patch

from deploy.public.check_h5_entry import check_site
from deploy.public.isolated import H5_NAMES, render


def blocks(site, **stages):
    text = render("/srv/junmao/web", h5_stages=stages)
    return [block for block in re.findall(r"\nserver \{\n(.*?)\n\}", text, re.S)
            if f"server_name {site};" in block]


class ReservedHostTests(unittest.TestCase):
    def test_club_list_has_exact_location_in_other_gateway_templates(self):
        deploy = Path(__file__).resolve().parents[1]
        for name, upstream in (
            ("public/setup-public.py", "http://junmao_backend/v1/admin/clubs"),
            ("nginx.conf", "http://club_api/v1/admin/clubs"),
            ("acceptance/nginx.conf", "http://127.0.0.1:8091/v1/admin/clubs"),
            ("acceptance/enable-private-https.py", "http://127.0.0.1:8088"),
        ):
            with self.subTest(template=name):
                config = (deploy / name).read_text()
                exact = re.search(r"location = /api/v1/admin/clubs \{+([^}]+)\}", config)
                self.assertIsNotNone(exact)
                self.assertIn(f"proxy_pass {upstream};", exact.group(1))
                self.assertIn("location ^~ /api/v1/admin/clubs/ {", config)

    def test_official_admin_and_staff_club_applications_are_ops_only(self):
        text = render("/srv/junmao/web")
        path = "location = /admin/official "
        self.assertIn(path, "".join(blocks("ops.veteranclub.icu")))
        for label in ("api", "notify", "www"):
            self.assertNotIn(path, "".join(blocks(f"{label}.veteranclub.icu")))
        self.assertNotIn("applications|club-applications|", text)
        self.assertEqual(text.count("~^POST:/api/v1/auth/staff/club-applications(/status)?$ 1;"), 1)
        self.assertNotIn("~^/api/v1/auth/(staff", text)


    def test_staff_wechat_has_separate_desktop_and_mobile_routes(self):
        conf = render("/srv/junmao/web", extra_domains=("junmaoclub.com", "junmaoclub.cn"))
        self.assertIn("~^GET:/api/v1/auth/staff/wechat/status$ 1;", conf)
        self.assertIn("~^POST:/api/v1/auth/staff/wechat/(start|poll|cancel|bind|pair|unbind)$ 1;", conf)
        self.assertIn("~^/api/v1/(auth/(phone|wechat)/h5|payments/wechat)(/|$) 0;", conf)
        self.assertIn('~^/mobile/static/staff-wechat/ "private, no-store";', conf)
        for domain in ("veteranclub.icu", "junmaoclub.com", "junmaoclub.cn"):
            for host, route in (("ops", "staff"), ("www", "user"), ("api", "mini")):
                block = next(b for b in re.findall(r"\nserver \{\n(.*?)\n\}", conf, re.S)
                             if f"server_name {host}.{domain};" in b and "listen 443 ssl;" in b)
                self.assertIn(f"if ($jm_{route}_route = 0)", block)
                self.assertEqual("location ^~ /mobile/static/" in block, host == "www")

    def test_independent_site_check_requires_a_local_asset_and_correct_filing(self):
        host = H5_NAMES[0]
        html = '<script src="/mobile/assets/index-test.js"></script>'
        with patch("deploy.public.check_h5_entry.probe") as probe, patch("builtins.print"):
            probe.side_effect = lambda _, __, path, *args, **kwargs: {
                "/": html, "/api/v1/club": '{"data":{"icpBeian":"fixture"}}'
            }.get(path)
            check_site(host, "fixture", local=True)
            self.assertTrue(all(c.args[0] == host and c.kwargs["local"] for c in probe.call_args_list))
            with self.assertRaisesRegex(RuntimeError, "Incorrect filing"):
                check_site(host, "wrong", local=True)
            html = '<script src="https://www.veteranclub.icu/mobile/assets/index-test.js"></script>'
            with self.assertRaisesRegex(RuntimeError, "same-origin"):
                check_site(host, "fixture", local=True)

    def test_pending_names_do_not_need_a_certificate_or_serve_any_content(self):
        self.assertEqual(set(H5_NAMES), {"www.junmaoclub.com", "www.junmaoclub.cn"})
        for site in H5_NAMES:
            http, tls = blocks(site)
            self.assertIn("return 444;", http)
            self.assertIn("ssl_reject_handshake on;", tls)
            for text in (http, tls):
                self.assertNotRegex(text, r"ssl_certificate|proxy_pass|root |https://|acme-challenge")

    def test_preparation_stages_never_proxy(self):
        for site in H5_NAMES:
            http, tls = blocks(site, **{site: "certificate"})
            self.assertIn("/.well-known/acme-challenge/", http)
            self.assertIn("ssl_reject_handshake on;", tls)
            self.assertNotIn("proxy_pass", http + tls)
            http, tls = blocks(site, **{site: "verify"})
            self.assertIn(f"/etc/letsencrypt/live/{site}/fullchain.pem", tls)
            self.assertIn(f"/junmao-wechat-verification/{site};", tls)
            self.assertNotRegex(http + tls, r"proxy_pass|/mobile/|/admin/")

    def test_activation_is_explicit_and_user_only(self):
        for site, other in (H5_NAMES, H5_NAMES[::-1]):
            choice = {site: "site"}
            self.assertEqual(blocks(other), blocks(other, **choice))
            for original in ("ops", "api", "notify"):
                host = original + ".veteranclub.icu"
                self.assertEqual(blocks(host), blocks(host, **choice))
            http, tls = blocks(site, **choice)
            self.assertIn("https://$host$jm_redirect_path", http)
            self.assertNotIn("$request_uri", http)
            self.assertIn("/mobile/index.html", tls)
            self.assertIn("X-Session-Audience user;", tls)
            self.assertIn("https://" + site.replace(".", "[.]"), tls)
            self.assertNotRegex(tls, r"home/admin|/admin/|/notify/wechat|wechat-virtual/push|veteranclub[.]icu")

    def test_entry_is_temporary_and_forwards_only_the_h5_shell(self):
        for site, other in (H5_NAMES, H5_NAMES[::-1]):
            choice = {site: "entry", other: "verify"}
            http, tls = blocks(site, **choice)
            self.assertIn("/.well-known/acme-challenge/", http)
            self.assertIn(f"/live/{site}/fullchain.pem", tls)
            for text in (http, tls):
                self.assertIn(f"/junmao-wechat-verification/{site};", text)
                self.assertIn('add_header Cache-Control "no-store" always;', text)
                self.assertIn("return 302 https://www.veteranclub.icu/;", text)
                self.assertIn("return 405;", text)
                self.assertIn("location / { return 404; }", text)
                self.assertNotRegex(text, r"proxy_pass|\$args|\$request_uri|\$http_host|return 30[18]")
            self.assertEqual(blocks(other, **choice), blocks(other, **{other: "verify"}))

    def test_entry_leaves_all_existing_hosts_unchanged(self):
        choice = {h: "entry" for h in H5_NAMES}
        for host in ("veteranclub.icu", "www.veteranclub.icu", "api.veteranclub.icu",
                     "notify.veteranclub.icu", "ops.veteranclub.icu"):
            self.assertTrue(blocks(host))
            self.assertEqual(blocks(host, **choice), blocks(host))

    def test_unknown_or_misspelled_hosts_fail_closed(self):
        for stages in ({"*.junmaoclub.com": "site"}, {"junmaoclub.cn": "site"},
                       {"www.junmaoclub.cn": "unknown"}):
            with self.assertRaises(ValueError):
                render("/srv/junmao/web", h5_stages=stages)


class SecurityPolicyTests(unittest.TestCase):
    def test_private_origin_certificate_is_opt_in_per_h5_host(self):
        direct, edge = H5_NAMES
        stages = {direct: "site", edge: "site"}
        default = render("/srv/junmao/web", h5_stages=stages)
        self.assertNotIn("ssl_verify_client", default)
        conf = render("/srv/junmao/web", h5_stages=stages, mtls_hosts=[edge])
        self.assertEqual(conf.count("ssl_verify_client on;"), 1)
        self.assertNotIn("set_real_ip_from", conf)
        for block in re.findall(r"\nserver \{\n(.*?)\n\}", conf, re.S):
            if f"server_name {edge};" in block and "listen 443 ssl;" in block:
                self.assertIn(f"/etc/nginx/junmao-esa/{edge}.client-ca.pem", block)
                self.assertIn('if ($jm_cert_ip = "") { return 403; }', block)
                self.assertIn('ssl_session_cache off;', block)
                self.assertNotIn("shared:JunmaoTLS", block)
                self.assertIn("limit_req zone=jm_cert_browser", block)
                self.assertIn("proxy_set_header X-Real-IP $jm_cert_ip;", block)
            else:
                self.assertNotIn("ssl_verify_client", block)
                self.assertNotIn("$jm_cert_ip", block)
        for host in (edge, "*.veteranclub.icu", "ops.veteranclub.icu", "notify.veteranclub.icu"):
            with self.assertRaises(ValueError):
                render("/srv/junmao/web", h5_stages={edge: "entry"}, mtls_hosts=[host])
        with self.assertRaises(ValueError):
            render("/srv/junmao/web", h5_stages=stages, edge_hosts=[edge],
                   edge_networks=["1.1.1.1/32"], mtls_hosts=[edge])

    def test_esa_only_trusts_the_connected_peer_for_enabled_hosts(self):
        hosts = ["www.veteranclub.icu", "ops.veteranclub.icu"]
        conf = render("/srv/junmao/web", waf=True, edge_hosts=hosts,
                      edge_networks=["1.1.1.1/32", "2606:4700::/32"])
        self.assertIn("geo $realip_remote_addr $jm_peer", conf)
        self.assertIn('include /etc/nginx/junmao-esa/token.map;', conf)
        self.assertIn('"edge:1" 1;', conf)
        self.assertNotIn('"edge:0" 1;', conf)
        self.assertIn("default 0;", conf)
        self.assertEqual(conf.count("real_ip_header Ali-Real-Client-IP;"), 2)
        for block in re.findall(r"\nserver \{\n(.*?)\n\}", conf, re.S):
            guarded = any(f"server_name {host};" in block for host in hosts)
            self.assertEqual("if ($jm_allow_origin = 0)" in block, guarded)
            self.assertEqual("set_real_ip_from 1.1.1.1/32;" in block, guarded)
            if "proxy_pass " in block:
                self.assertIn('proxy_set_header X-Junmao-Origin "";', block)
        for bad in ([], [""], ["*"], ["0.0.0.0/0"], ["::/0"], ["127.0.0.1"], ["10.0.0.0/8"],
                    ["1.1.1.1; return 200;"], ["example.org"], ["192.168.1.1"]):
            with self.subTest(bad=bad), self.assertRaises(ValueError):
                render("/srv/junmao/web", edge_hosts=hosts, edge_networks=bad)
        for bad in ([], ["*.veteranclub.icu"], list(H5_NAMES)):
            with self.assertRaises(ValueError):
                render("/srv/junmao/web", edge_hosts=bad, edge_networks=["1.1.1.1/32"])

    def test_tls_policy_on_default_server_and_plain_http(self):
        conf = render("/srv/junmao/web")
        default_tls = conf.split("listen 443 ssl default_server;")[1].split("\n}")[0]
        self.assertIn("ssl_protocols TLSv1.2 TLSv1.3;", default_tls)
        self.assertIn("ssl_reject_handshake on;", default_tls)
        self.assertNotIn("return 308 https://$host$request_uri", conf)
        self.assertIn("location ~* ^/api(/|$) { return 403; }", conf)
        self.assertIn("return 308 https://$host$jm_redirect_path;", conf)

    def test_api_limits_privacy_and_waf_are_inherited_without_caching_callbacks(self):
        conf = render("/srv/junmao/web")
        self.assertEqual(conf, render("/srv/junmao/web", waf=True))
        self.assertNotIn("modsecurity", render("/srv/junmao/web", waf=False))
        self.assertEqual(conf.count("modsecurity_rules_file "), 1)
        self.assertIn('~^/api(/|$) "private, no-store";', conf)
        self.assertIn("limit_conn_status 429;", conf)
        self.assertNotIn("$request_uri", conf.split("log_format jm_origin")[1].split(";")[0])
        self.assertEqual(conf.count("limit_conn jm_streams 24;"), 2)
        locations = re.findall(r"    location (?:=|\^~) (/api/v1/\S*) \{(.*?)\n    \}", conf, re.S)
        self.assertEqual(len(locations), 18)
        share = [location for url, location in locations if url == "/api/v1/admin/share"]
        self.assertEqual(len(share), 1)
        self.assertIn("limit_req zone=jm_ops ", share[0])
        self.assertIn("client_max_body_size 768k;", share[0])
        self.assertIn("proxy_pass http://jm_service/v1/admin/share;", share[0])
        self.assertIn("~^GET:/api/v1/catalog/share/cover$ 1;", conf)
        banner = [location for url, location in locations if url == "/api/v1/admin/club-banners"]
        self.assertEqual(len(banner), 1)
        self.assertIn("limit_req zone=jm_ops ", banner[0])
        self.assertIn("client_max_body_size 768k;", banner[0])
        self.assertIn("client_body_buffer_size 768k;", banner[0])
        self.assertIn("proxy_pass http://jm_service/v1/admin/club-banners;", banner[0])
        # An exact location suppresses Nginx's automatic trailing-slash redirect for the club list.
        self.assertIn("location = /api/v1/admin/clubs {", conf)
        club_list = [location for url, location in locations if url == "/api/v1/admin/clubs"]
        self.assertEqual(len(club_list), 1)
        self.assertIn("proxy_pass http://jm_service/v1/admin/clubs;", club_list[0])
        self.assertIn("limit_req zone=jm_ops ", club_list[0])
        self.assertIn("proxy_set_header X-Session-Audience staff;", club_list[0])
        for path in ("/api/v1/auth/staff/club-applications", "/api/v1/admin/clubs/"):
            payout = [location for url, location in locations if url == path]
            self.assertEqual(len(payout), 1)
            self.assertIn("client_max_body_size 128k;", payout[0])
            self.assertIn("client_body_buffer_size 128k;", payout[0])
            self.assertIn("limit_req zone=jm_ops ", payout[0])
        for url, location in locations:
            self.assertIn("proxy_cache off;", location)
            self.assertIn("proxy_hide_header Cache-Control;", location)
            self.assertIn("gzip off;", location)
            self.assertIn("proxy_set_header X-Real-IP $remote_addr;", location)
            self.assertIn('proxy_set_header X-Forwarded-For "";', location)
            if url.startswith("/api/v1/payments/"):
                self.assertIn("limit_req zone=jm_notice ", location)
                self.assertNotIn("modsecurity on;", location)
                self.assertNotIn("jm_write", location)
            else:
                self.assertIn("modsecurity on;", location)
                self.assertIn("limit_req zone=jm_write ", location)
                self.assertIn("limit_req zone=jm_login ", location)

    def test_extra_domains_render_full_suite_without_duplicate_reserved_hosts(self):
        conf = render("/srv/junmao/web", extra_domains=("junmaoclub.com", "junmaoclub.cn"))
        for d in ("veteranclub.icu", "junmaoclub.com", "junmaoclub.cn"):
            for prefix in ("", "www.", "ops.", "api.", "notify."):
                self.assertIn(f"server_name {prefix}{d};", conf)
        self.assertEqual(conf.count("server_name www.junmaoclub.com;"), 1)
        self.assertEqual(conf.count("server_name www.junmaoclub.cn;"), 1)
        self.assertIn("ssl_certificate /etc/letsencrypt/live/junmaoclub.com/fullchain.pem;", conf)
        self.assertIn("ssl_certificate /etc/letsencrypt/live/junmaoclub.cn/fullchain.pem;", conf)

    def test_full_sites_have_the_same_routes_and_security_policy(self):
        domains = ("veteranclub.icu", "junmaoclub.com", "junmaoclub.cn")
        conf = render("/srv/junmao/web", extra_domains=domains[1:])
        blocks = re.findall(r"\nserver \{\n(.*?)\n\}", conf, re.S)

        def site_policy(domain):
            site = [b for b in blocks if f"server_name {domain} " in b or
                    any(f"server_name {prefix}{domain};" in b for prefix in ("", "www.", "ops.", "api.", "notify."))]
            self.assertEqual(len(site), 6)
            policy = "\n".join(site).replace(domain.replace(".", "[.]"), "HOST_RE").replace(domain, "HOST")
            return re.sub(r"/etc/letsencrypt/live/[^/]+/", "/etc/letsencrypt/live/CERT/", policy)

        primary = site_policy(domains[0])
        for path in ("notify/wechat", "wechat-virtual/push"):
            self.assertEqual(primary.count(f"location = /api/v1/payments/{path} {{"), 2)
        for domain in domains[1:]:
            with self.subTest(domain=domain):
                self.assertEqual(site_policy(domain), primary)


if __name__ == "__main__":
    unittest.main()
