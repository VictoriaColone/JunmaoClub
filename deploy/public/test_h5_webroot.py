import socket
import tempfile
import unittest
from contextlib import ExitStack
from pathlib import Path
from unittest.mock import patch

from deploy.public import h5_webroot as job


class RenewalTests(unittest.TestCase):
    ip = "192.0.2.42"

    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.dir = Path(tmp.name)
        self.proofs = self.dir / ".well-known/acme-challenge"
        self.proofs.mkdir(parents=True)
        self.host = job.HOSTS[0]
        self.conf = self.dir / (self.host + ".conf")
        self.conf.write_text("[renewalparams]\nauthenticator = manual\nmanual_auth_hook = "
                             + job.ONE_TIME_HOOK + "\n")
        patches = ExitStack()
        self.addCleanup(patches.close)
        patches.enter_context(patch.object(job, "RENEWALS", self.dir))
        patches.enter_context(patch.object(job, "WEBROOT", self.dir))
        self.run_cmd = patches.enter_context(patch.object(job.subprocess, "run"))
        self.resolve = patches.enter_context(patch.object(job.socket, "getaddrinfo"))
        self.resolve.return_value = [(0, 0, 0, "", (self.ip, 80))]
        self.connect = patches.enter_context(patch.object(job.http.client, "HTTPConnection"))
        self.response = self.connect.return_value.getresponse.return_value
        self.response.status = 200
        self.response.read.side_effect = lambda _: next(self.proofs.iterdir()).read_bytes()

    def test_paused_or_different_dns_is_inert(self):
        self.resolve.side_effect = socket.gaierror(socket.EAI_NONAME, "NXDOMAIN")
        self.assertIn("DNS", job.prepare(self.host, self.ip))
        self.resolve.side_effect = None
        self.resolve.return_value.append((0, 0, 0, "", ("192.0.2.8", 80)))
        self.assertIn("DNS", job.prepare(self.host, self.ip))
        self.connect.assert_not_called()
        self.run_cmd.assert_not_called()

    def test_block_page_redirect_or_wrong_proof_does_not_reconfigure(self):
        for status in [403, 302, 200]:
            self.response.status = status
            self.response.read.side_effect = None
            self.response.read.return_value = b"unexpected"
            self.assertIn("HTTP-01", job.prepare(self.host, self.ip))
        self.run_cmd.assert_not_called()
        self.assertFalse(list(self.proofs.iterdir()))

    def test_only_successful_host_changes_and_only_once(self):
        self.run_cmd.side_effect = lambda *a, **kw: self.conf.write_text("authenticator = webroot\n")
        self.assertIn("switched", job.prepare(self.host, self.ip))
        self.assertIn("already", job.prepare(self.host, self.ip))
        self.assertFalse(list(self.proofs.iterdir()))
        self.run_cmd.assert_called_once()
        cmd = self.run_cmd.call_args.args[0]
        self.assertEqual(cmd[cmd.index("--cert-name") + 1], self.host)
        self.assertIn("reconfigure", cmd)
        self.assertIn("http-01", cmd)
        self.assertNotIn(job.HOSTS[1], cmd)

    def test_read_error_removes_only_our_file_and_unexpected_auth_is_untouched(self):
        old = self.proofs / "existing"
        old.write_text("another ACME challenge")
        self.response.read.side_effect = TimeoutError
        with self.assertRaises(TimeoutError):
            job.prepare(self.host, self.ip)
        self.assertEqual(list(self.proofs.iterdir()), [old])
        self.conf.write_text("authenticator = manual\nmanual_auth_hook = /another-hook\n")
        with self.assertRaises(ValueError):
            job.prepare(self.host, self.ip)
        self.run_cmd.assert_not_called()
