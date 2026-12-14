"""The actual files and lease are verified again inside the registered client JVM."""
import hashlib
import importlib.util
import os
from pathlib import Path
import tempfile
from types import SimpleNamespace
import unittest
from unittest.mock import patch


def load():
    spec = importlib.util.spec_from_file_location("gtmb_test_profile", Path(__file__).parents[1] / "testlab/profile.py")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


class GiantProfile(unittest.TestCase):
    def test_fail_closed_without_pair(self):
        p = load()
        with patch.dict(os.environ, {"GTMB_GIANT_JSON": "", "GTMB_GIANT_CELLS": ""}):
            with self.assertRaises(ValueError):
                p.client_details(p.GIANT_CASE)
            self.assertEqual(p.CLIENT_JVM, p.BASE_CLIENT_JVM)

    def test_pair_and_no_leak_to_next_launch(self):
        p = load()
        with tempfile.TemporaryDirectory() as root:
            src = Path(root) / "local_01234567-0123-4567-89ab-0123456789ab.json"
            src.write_bytes(b"one")
            with patch.dict(os.environ, {"GTMB_GIANT_JSON": str(src), "GTMB_GIANT_CELLS": "4242", "GTMB_GIANT_NATIVE": ""}):
                with self.assertRaises(FileNotFoundError):
                    p.client_details(p.GIANT_CASE)
                src.with_suffix(".png").write_bytes(b"two")
                # Legacy rows have an upgrade modal and cannot be timed as an Edit.
                with self.assertRaises(ValueError):
                    p.client_details(p.GIANT_CASE)
                native = src.with_name("converted.gtnb")
                os.environ["GTMB_GIANT_NATIVE"] = str(native)
                native.write_bytes(b"three")
                with self.assertRaises(FileNotFoundError):
                    p.client_details(p.GIANT_CASE)
                native.with_suffix(".png").write_bytes(b"four")
                profile = p.client_details(p.GIANT_CASE)
                self.assertTrue(profile["ownedIntegrated"])
                self.assertEqual("miaotest.host.GtmbGiantEditController", profile["controller"])
                flags = " ".join(p.CLIENT_JVM)
                for value in (b"one", b"two", b"three", b"four"):
                    self.assertIn(hashlib.sha256(value).hexdigest(), flags)
                self.assertIn("fixture.cells=4242", flags)
                self.assertNotIn(str(src), flags)
                self.assertNotIn(str(native), flags)
                self.assertIn("packedAuthoring=false", flags)
                p.client_details("client-ui")
                self.assertEqual(p.CLIENT_JVM, p.BASE_CLIENT_JVM)

    def test_client_mode_rejects_all_fail_closed(self):
        p = load()
        blockers = []
        selected = p.client_mode(SimpleNamespace(case="all"), {}, False, blockers)
        self.assertIsNone(selected)
        self.assertNotEqual(selected, "client-ui")
        self.assertTrue(blockers)
        self.assertIn("Native client profiles:", blockers[0])

        ok_blockers = []
        self.assertEqual(p.client_mode(SimpleNamespace(case="client-ui"), {}, False, ok_blockers), "client-ui")
        self.assertEqual(ok_blockers, [])
