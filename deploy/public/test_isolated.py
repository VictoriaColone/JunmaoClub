import re
import unittest

from deploy.public.isolated import H5_NAMES, render


def blocks(site, **stages):
    text = render("/srv/junmao/web", h5_stages=stages)
    return [block for block in re.findall(r"\nserver \{\n(.*?)\n\}", text, re.S)
            if f"server_name {site};" in block]


class ReservedHostTests(unittest.TestCase):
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
            self.assertIn(f"https://{site}$request_uri", http)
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


if __name__ == "__main__":
    unittest.main()
