"""Tests for the CLI's protocol code, against the vectors shared with the phone.

Run from the repo root: python3 -m unittest discover -s cli
"""

import importlib.machinery
import importlib.util
import json
import os
import unittest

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


if __name__ == "__main__":
    unittest.main()
