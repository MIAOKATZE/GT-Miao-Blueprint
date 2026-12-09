from __future__ import annotations

import importlib.util
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

VERIFIER_PATH = Path(__file__).resolve().parents[1] / "verify_gtmb_boundaries.py"
SPEC = importlib.util.spec_from_file_location("verify_gtmb_boundaries", VERIFIER_PATH)
VERIFIER = importlib.util.module_from_spec(SPEC)
assert SPEC and SPEC.loader
sys.modules["verify_gtmb_boundaries"] = VERIFIER
SPEC.loader.exec_module(VERIFIER)


def _seed_gtmb(root: Path) -> None:
    subprocess.run(["git", "-C", str(root), "init", "-q"], check=True, capture_output=True)
    (root / "gradle.properties").write_text(
        "RELEASE_VERSION = 1.0.16\nmodId = gtmb\nmiaokatzeCoreVersion = 1.0.4\n", encoding="utf-8"
    )
    for rel in VERIFIER.REQUIRED_LEGAL_FILES:
        fp = root / rel
        fp.parent.mkdir(parents=True, exist_ok=True)
        fp.write_text("license\n", encoding="utf-8")
    api = root / "src/main/java/com/miaokatze/gtmb/api/CleanApi.java"
    api.parent.mkdir(parents=True, exist_ok=True)
    api.write_text("package com.miaokatze.gtmb.api;\npublic final class CleanApi {}\n", encoding="utf-8")


class GtmbBoundariesTests(unittest.TestCase):
    def test_clean_gtmb_passes(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _seed_gtmb(root)
            self.assertEqual(VERIFIER.verify_gtmb_repo(root), [])

    def test_catches_api_client_import_and_internal_session_leak(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _seed_gtmb(root)
            bad = root / "src/main/java/com/miaokatze/gtmb/api/LeakyApi.java"
            bad.write_text(
                "package com.miaokatze.gtmb.api;\n"
                "import net.minecraft.client.Minecraft;\n"
                "public final class LeakyApi { Object x(HologramSession s) { return s; } }\n",
                encoding="utf-8",
            )
            rules = {f.rule for f in VERIFIER.verify_gtmb_repo(root)}
            self.assertIn("api.client_import", rules)
            self.assertIn("api.internal_type_leak", rules)

    def test_catches_followup_chronicle_and_stale_api_md(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _seed_gtmb(root)
            fmd = root / "tools/hologram/followup/v0111/COMPOSITE.md"
            fmd.parent.mkdir(parents=True, exist_ok=True)
            fmd.write_text("# old\n", encoding="utf-8")
            subprocess.run(["git", "-C", str(root), "add", str(fmd)], check=True, capture_output=True)
            (root / "API.md").write_text("# GTMB API (0.3.10)\nCore >= 0.2.5\n", encoding="utf-8")
            rules = {f.rule for f in VERIFIER.verify_gtmb_repo(root)}
            self.assertIn("docs.followup_chronicle", rules)
            self.assertIn("docs.stale_api_version", rules)

    def test_catches_core_version_drift_in_mod_annotation_and_readme(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _seed_gtmb(root)
            mod_java = root / "src/main/java/com/miaokatze/gtmb/main/GTMiaoBlueprint.java"
            mod_java.parent.mkdir(parents=True, exist_ok=True)
            mod_java.write_text('dependencies = "required-after:miaokatzecore@[1.0.3,)"\n', encoding="utf-8")
            (root / "README.md").write_text("必需依赖：MIAOKATZE Core 1.0.3 或更新版本\n", encoding="utf-8")
            rules = {f.rule for f in VERIFIER.verify_gtmb_repo(root)}
            self.assertIn("mod_annotation.core_version_drift", rules)
            self.assertIn("readme.core_version_drift", rules)

    def test_with_mod_lint_fails_when_shared_tools_missing(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            repo = Path(tmp) / "standalone"
            repo.mkdir()
            _seed_gtmb(repo)
            self.assertEqual(VERIFIER.main(["--repo", str(repo)]), 0)
            self.assertEqual(VERIFIER.main(["--repo", str(repo), "--with-mod-lint"]), 2)


if __name__ == "__main__":
    unittest.main()
