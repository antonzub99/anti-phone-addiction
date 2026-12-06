"""Tests for the CLI: its protocol code against the vectors shared with the phone, and its commands.

Run from the repo root: make cli-test

Nothing here touches the real Keychain or config file: the commands run with both replaced.
"""

import contextlib
import importlib.machinery
import importlib.util
import io
import json
import os
import subprocess
import tempfile
import unittest
from unittest import mock

HERE = os.path.dirname(os.path.abspath(__file__))
_loader = importlib.machinery.SourceFileLoader("curfew", os.path.join(HERE, "curfew"))
_spec = importlib.util.spec_from_loader("curfew", _loader)
curfew = importlib.util.module_from_spec(_spec)
_loader.exec_module(curfew)

with open(os.path.join(HERE, "..", "testvectors", "unlock.json")) as f:
    VECTORS = json.load(f)


class ProtocolTest(unittest.TestCase):
    def test_vectors(self):
        for case in VECTORS["cases"]:
            secret, nonce = bytes.fromhex(case["secret"]), bytes.fromhex(case["nonce"])
            self.assertEqual(case["challenge"], curfew.challenge(nonce))
            self.assertEqual(case["response"], curfew.response(secret, nonce, case["minutes"]))
            self.assertEqual(nonce, curfew.b32decode(case["challenge"]))

    def test_pairing_uri(self):
        self.assertEqual(VECTORS["pairing"]["uri"], curfew.pairing_uri(bytes.fromhex(VECTORS["pairing"]["secret"])))

    def test_decode_forgives_typing(self):
        self.assertEqual(curfew.b32decode("04HMA-SW9NC"), curfew.b32decode("o4hma swgnc".replace("g", "9")))
        self.assertEqual(curfew.b32decode("1111"), curfew.b32decode("iLl1"))

    def test_decode_rejects_garbage(self):
        self.assertIsNone(curfew.b32decode("K7QM2-FXA9U"))  # U isn't in the alphabet
        self.assertIsNone(curfew.b32decode("ZZZZZ-ZZZZZ"))  # leftover bits set

    def test_minutes_range(self):
        with self.assertRaises(ValueError):
            curfew.response(bytes(32), bytes(6), 0)
        with self.assertRaises(ValueError):
            curfew.response(bytes(32), bytes(6), 1441)

    def test_decode_rejects_wrong_lengths(self):
        self.assertEqual(5, len(curfew.b32decode("00000-000")))  # valid base32, but not a 6-byte challenge
        self.assertEqual(b"", curfew.b32decode(" - "))


class CommandTest(unittest.TestCase):
    CASE = VECTORS["cases"][0]

    def setUp(self):
        # Any command that reaches for `security` or `qrencode` unasked fails the test.
        self.run_ = self.patch(curfew.subprocess, "run", side_effect=AssertionError("unexpected subprocess"))
        self.read = self.patch(curfew, "keychain_read", return_value=bytes.fromhex(self.CASE["secret"]))
        self.write = self.patch(curfew, "keychain_write")
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.config_path = os.path.join(tmp.name, "curfew", "config.json")
        self.patch(curfew, "CONFIG_PATH", self.config_path)

    def patch(self, target, name, *args, **kwargs):
        patcher = mock.patch.object(target, name, *args, **kwargs)
        self.addCleanup(patcher.stop)
        return patcher.start()

    def run_cli(self, *argv):
        """Returns (stdout, exit message or None)."""
        out = io.StringIO()
        with contextlib.redirect_stdout(out), contextlib.redirect_stderr(io.StringIO()):
            try:
                curfew.main(list(argv))
            except SystemExit as e:
                return out.getvalue(), str(e.code)
        return out.getvalue(), None

    def test_unlock_prints_the_response(self):
        out, error = self.run_cli("unlock", self.CASE["challenge"].lower(), "-m", str(self.CASE["minutes"]))
        self.assertIsNone(error)
        self.assertIn(self.CASE["response"], out)

    def test_unlock_uses_the_configured_default(self):
        self.assertEqual(("default-minutes = 90\n", None), self.run_cli("config", "set", "default-minutes", "90"))
        self.assertEqual(("90\n", None), self.run_cli("config", "get", "default-minutes"))
        out, _ = self.run_cli("unlock", "VTPVX-VR088")
        self.assertIn("90 minutes", out)

    def test_unlock_rejects_zero_minutes_instead_of_using_the_default(self):
        out, error = self.run_cli("unlock", self.CASE["challenge"], "-m", "0")
        self.assertEqual("", out)
        self.assertIn("between 1 and 1440", error)

    def test_unlock_rejects_a_bad_challenge(self):
        for challenge in ("K7QM2-FXA9U", "00000-000", "0058-K3VX-0800"):
            out, error = self.run_cli("unlock", challenge)
            self.assertEqual("", out)
            self.assertIn("isn't a challenge", error)

    def test_unlock_needs_pairing(self):
        self.read.return_value = None
        self.assertIn("curfew pair", self.run_cli("unlock", self.CASE["challenge"])[1])

    def test_a_damaged_config_falls_back_to_the_default(self):
        os.makedirs(os.path.dirname(self.config_path))
        for content in ("[1, 2]", '{"default-minutes": "soon"}', '{"default-minutes": 0}', "{not json"):
            with open(self.config_path, "w") as f:
                f.write(content)
            self.assertEqual(curfew.DEFAULT_MINUTES, curfew.default_minutes())

    def test_config_set_rejects_bad_values(self):
        for value in ("abc", "0", "1441", "1.5"):
            self.assertIn("between 1 and 1440", self.run_cli("config", "set", "default-minutes", value)[1])
        self.assertFalse(os.path.exists(self.config_path))

    def test_pair_refuses_to_replace_a_secret_without_force(self):
        self.assertIn("Already paired", self.run_cli("pair")[1])
        self.write.assert_not_called()

    def test_pair_without_qrencode_saves_nothing(self):
        self.patch(curfew.shutil, "which", return_value=None)
        for argv in (["pair", "--force"], ["pair"]):
            self.assertIn("qrencode", self.run_cli(*argv)[1])
            self.read.return_value = None
        self.write.assert_not_called()

    def test_pair_saves_the_secret_it_shows(self):
        self.read.return_value = None
        self.patch(curfew.shutil, "which", return_value="/usr/bin/qrencode")
        self.run_.side_effect = None
        self.assertIsNone(self.run_cli("pair")[1])
        (secret,), _ = self.write.call_args
        self.assertEqual(32, len(secret))
        self.assertEqual(curfew.pairing_uri(secret), self.run_.call_args.args[0][-1])


class KeychainTest(unittest.TestCase):
    def read(self, returncode, stdout="", stderr=""):
        result = subprocess.CompletedProcess([], returncode, stdout, stderr)
        with mock.patch.object(curfew.subprocess, "run", return_value=result):
            return curfew.keychain_read()

    def test_reads_the_secret(self):
        self.assertEqual(bytes(range(32)), self.read(0, bytes(range(32)).hex() + "\n"))

    def test_a_missing_item_means_not_paired(self):
        self.assertIsNone(self.read(curfew.KEYCHAIN_NOT_FOUND))

    def test_an_unreadable_keychain_is_not_mistaken_for_unpaired(self):
        # 51: user interaction not allowed (a locked Keychain over ssh, say).
        with self.assertRaises(SystemExit) as e:
            self.read(51, stderr="User interaction is not allowed.")
        self.assertIn("Couldn't read", str(e.exception.code))

    def test_a_foreign_item_is_refused(self):
        for stdout in ("hunter2", "00ff"):
            with self.assertRaises(SystemExit):
                self.read(0, stdout)


if __name__ == "__main__":
    unittest.main()
