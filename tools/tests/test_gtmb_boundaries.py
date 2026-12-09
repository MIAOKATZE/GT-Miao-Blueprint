from __future__ import annotations

import contextlib
import importlib.util
import io
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from unittest import mock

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
            out_ok, err_ok = io.StringIO(), io.StringIO()
            with contextlib.redirect_stdout(out_ok), contextlib.redirect_stderr(err_ok):
                rc_ok = VERIFIER.main(["--repo", str(repo)])
            self.assertEqual(rc_ok, 0)
            self.assertIn("GTMB_BOUNDARIES_OK", out_ok.getvalue())
            out, err = io.StringIO(), io.StringIO()
            with mock.patch.object(VERIFIER, "_find_codegt_tools", return_value=None):
                with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
                    rc = VERIFIER.main(["--repo", str(repo), "--with-mod-lint"])
            self.assertEqual(rc, 2)
            self.assertIn("[ERROR]", err.getvalue())
            self.assertNotIn("GTMB_BOUNDARIES_OK", out.getvalue())

    def test_with_mod_lint_propagates_nonzero_exit_without_ok(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            repo = Path(tmp) / "standalone"
            repo.mkdir()
            _seed_gtmb(repo)
            fake_lint = Path(tmp) / "fake_mod_lint.py"
            fake_lint.write_text("import sys\nsys.exit(3)\n", encoding="utf-8")
            out, err = io.StringIO(), io.StringIO()
            with mock.patch.object(VERIFIER, "_find_codegt_tools", return_value=fake_lint):
                with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
                    rc = VERIFIER.main(["--repo", str(repo), "--with-mod-lint"])
            self.assertEqual(rc, 3)
            self.assertNotIn("GTMB_BOUNDARIES_OK", out.getvalue())

    def test_with_mod_lint_succeeds_when_mod_lint_returns_zero(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            repo = Path(tmp) / "standalone"
            repo.mkdir()
            _seed_gtmb(repo)
            fake_lint = Path(tmp) / "fake_mod_lint.py"
            fake_lint.write_text("import sys\nsys.exit(0)\n", encoding="utf-8")
            out, err = io.StringIO(), io.StringIO()
            with mock.patch.object(VERIFIER, "_find_codegt_tools", return_value=fake_lint):
                with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
                    rc = VERIFIER.main(["--repo", str(repo), "--with-mod-lint"])
            self.assertEqual(rc, 0)
            self.assertIn("GTMB_BOUNDARIES_OK", out.getvalue())

    def test_git_ls_failure_with_git_dir_reports_error(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            repo = Path(tmp) / "broken_git"
            repo.mkdir()
            _seed_gtmb(repo)
            failed = subprocess.CompletedProcess(args=["git"], returncode=128, stdout="", stderr="fatal: bad index")
            with mock.patch.object(VERIFIER.subprocess, "run", return_value=failed):
                findings = VERIFIER.verify_gtmb_repo(repo)
            self.assertIn("git.ls_files_failed", {f.rule for f in findings})
            out, err = io.StringIO(), io.StringIO()
            with mock.patch.object(VERIFIER.subprocess, "run", return_value=failed):
                with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
                    rc = VERIFIER.main(["--repo", str(repo)])
            self.assertEqual(rc, 1)
            self.assertIn("[ERROR] git.ls_files_failed", err.getvalue())
            self.assertNotIn("GTMB_BOUNDARIES_OK", out.getvalue())

    def test_minimal_fixture_without_git_dir_still_passes(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            repo = Path(tmp) / "no_git"
            repo.mkdir()
            (repo / "gradle.properties").write_text(
                "RELEASE_VERSION = 1.0.16\nmodId = gtmb\nmiaokatzeCoreVersion = 1.0.4\n", encoding="utf-8"
            )
            for rel in VERIFIER.REQUIRED_LEGAL_FILES:
                fp = repo / rel
                fp.parent.mkdir(parents=True, exist_ok=True)
                fp.write_text("license\n", encoding="utf-8")
            self.assertEqual(VERIFIER.verify_gtmb_repo(repo), [])

    def test_with_mod_lint_tooltip_missing_copy_lint_returns_two(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            repo = Path(tmp) / "standalone"
            repo.mkdir()
            _seed_gtmb(repo)
            tip = repo / "src/main/resources/assets/gtmb/tooltip/authored_zh_CN.json"
            tip.parent.mkdir(parents=True, exist_ok=True)
            tip.write_text('{"gtmb.sample": ["正常提示"]}\n', encoding="utf-8")
            fake_lint = Path(tmp) / "fake_mod_lint.py"
            fake_lint.write_text("import sys\nsys.exit(0)\n", encoding="utf-8")
            out, err = io.StringIO(), io.StringIO()
            with mock.patch.object(VERIFIER, "_find_codegt_tools", return_value=fake_lint):
                with mock.patch.object(VERIFIER, "_find_player_copy_lint", return_value=None):
                    with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
                        rc = VERIFIER.main(["--repo", str(repo), "--with-mod-lint"])
            self.assertEqual(rc, 2)
            self.assertIn("[ERROR]", err.getvalue())
            self.assertIn("player_copy_lint.py", err.getvalue())
            self.assertNotIn("GTMB_BOUNDARIES_OK", out.getvalue())

    def test_with_mod_lint_tooltip_propagates_nonzero_exit_without_ok(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            repo = Path(tmp) / "standalone"
            repo.mkdir()
            _seed_gtmb(repo)
            tip = repo / "src/main/resources/assets/gtmb/tooltip/authored_zh_CN.json"
            tip.parent.mkdir(parents=True, exist_ok=True)
            tip.write_text('{"gtmb.sample": ["正常提示"]}\n', encoding="utf-8")
            fake_lint = Path(tmp) / "fake_mod_lint.py"
            fake_lint.write_text("import sys\nsys.exit(0)\n", encoding="utf-8")
            fake_copy = Path(tmp) / "fake_copy_lint.py"
            fake_copy.write_text("import sys\nsys.exit(4)\n", encoding="utf-8")
            out, err = io.StringIO(), io.StringIO()
            with mock.patch.object(VERIFIER, "_find_codegt_tools", return_value=fake_lint):
                with mock.patch.object(VERIFIER, "_find_player_copy_lint", return_value=fake_copy):
                    with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
                        rc = VERIFIER.main(["--repo", str(repo), "--with-mod-lint"])
            self.assertEqual(rc, 4)
            self.assertNotIn("GTMB_BOUNDARIES_OK", out.getvalue())

    def test_with_mod_lint_tooltip_passes_when_copy_lint_returns_zero(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            repo = Path(tmp) / "standalone"
            repo.mkdir()
            _seed_gtmb(repo)
            tip = repo / "src/main/resources/assets/gtmb/tooltip/authored_zh_CN.json"
            tip.parent.mkdir(parents=True, exist_ok=True)
            tip.write_text('{"gtmb.sample": ["正常提示"]}\n', encoding="utf-8")
            marker = Path(tmp) / "copy_args.txt"
            fake_lint = Path(tmp) / "fake_mod_lint.py"
            fake_lint.write_text("import sys\nsys.exit(0)\n", encoding="utf-8")
            fake_copy = Path(tmp) / "fake_copy_lint.py"
            fake_copy.write_text(
                f"import pathlib, sys\npathlib.Path({str(marker)!r}).write_text('\\n'.join(sys.argv[1:]), encoding='utf-8')\nsys.exit(0)\n",
                encoding="utf-8",
            )
            out, err = io.StringIO(), io.StringIO()
            with mock.patch.object(VERIFIER, "_find_codegt_tools", return_value=fake_lint):
                with mock.patch.object(VERIFIER, "_find_player_copy_lint", return_value=fake_copy):
                    with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
                        rc = VERIFIER.main(["--repo", str(repo), "--with-mod-lint"])
            self.assertEqual(rc, 0)
            self.assertIn("GTMB_BOUNDARIES_OK", out.getvalue())
            argv_lines = marker.read_text(encoding="utf-8").splitlines()
            self.assertEqual(argv_lines[:2], ["--carrier", "ui"])
            self.assertEqual(Path(argv_lines[2]).resolve(), tip.resolve())


if __name__ == "__main__":
    unittest.main()
