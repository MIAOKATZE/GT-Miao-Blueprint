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
import warnings
import zipfile

VERIFIER_PATH = Path(__file__).resolve().parents[1] / "verify_gtmb_boundaries.py"
SPEC = importlib.util.spec_from_file_location("verify_gtmb_boundaries", VERIFIER_PATH)
VERIFIER = importlib.util.module_from_spec(SPEC)
assert SPEC and SPEC.loader
sys.modules["verify_gtmb_boundaries"] = VERIFIER
SPEC.loader.exec_module(VERIFIER)


def _seed_gtmb(root: Path, *, git: bool = True) -> None:
    if git:
        subprocess.run(["git", "-C", str(root), "init", "-q"], check=True, capture_output=True)
    mod = root / "src/main/java/com/miaokatze/gtmb/main/GTMiaoBlueprint.java"
    mod.parent.mkdir(parents=True, exist_ok=True)
    mod.write_text('dependencies = "required-after:miaokatzecore@[1.0.4,)"\n', encoding="utf-8")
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

    def test_missing_mod_entry_is_not_a_clean_standalone_checkout(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _seed_gtmb(root, git=False)
            (root / "src/main/java/com/miaokatze/gtmb/main/GTMiaoBlueprint.java").unlink()
            self.assertEqual([f.rule for f in VERIFIER.verify_gtmb_repo(root)], ["mod_annotation.missing_mod_file"])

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
            with mock.patch.object(VERIFIER, "_find_codegt_tool", return_value=None):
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
            tools = Path(tmp) / "tools"
            tools.mkdir()
            fake_lint = tools / "mod_lint.py"
            fake_lint.write_text("import sys\nsys.exit(3)\n", encoding="utf-8")
            out, err = io.StringIO(), io.StringIO()
            with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
                rc = VERIFIER.main(["--repo", str(repo), "--with-mod-lint"])
            self.assertEqual(rc, 3)
            self.assertNotIn("GTMB_BOUNDARIES_OK", out.getvalue())

    def test_with_mod_lint_succeeds_when_mod_lint_returns_zero(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            repo = Path(tmp) / "standalone"
            repo.mkdir()
            _seed_gtmb(repo)
            tools = Path(tmp) / "tools"
            tools.mkdir()
            fake_lint = tools / "mod_lint.py"
            fake_lint.write_text("import sys\nsys.exit(0)\n", encoding="utf-8")
            out, err = io.StringIO(), io.StringIO()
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
            _seed_gtmb(repo, git=False)
            self.assertFalse((repo / ".git").exists())
            self.assertEqual(VERIFIER.verify_gtmb_repo(repo), [])

    def test_with_mod_lint_tooltip_missing_copy_lint_returns_two(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            repo = Path(tmp) / "standalone"
            repo.mkdir()
            _seed_gtmb(repo)
            tip = repo / "src/main/resources/assets/gtmb/tooltip/authored_zh_CN.json"
            tip.parent.mkdir(parents=True, exist_ok=True)
            tip.write_text('{"gtmb.sample": ["正常提示"]}\n', encoding="utf-8")
            tools = Path(tmp) / "tools"
            tools.mkdir()
            fake_lint = tools / "mod_lint.py"
            fake_lint.write_text("import sys\nsys.exit(0)\n", encoding="utf-8")
            out, err = io.StringIO(), io.StringIO()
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
            tools = Path(tmp) / "tools"
            tools.mkdir()
            fake_lint = tools / "mod_lint.py"
            fake_lint.write_text("import sys\nsys.exit(0)\n", encoding="utf-8")
            fake_copy = tools / "player_copy_lint.py"
            fake_copy.write_text("import sys\nsys.exit(4)\n", encoding="utf-8")
            out, err = io.StringIO(), io.StringIO()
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
            tools = Path(tmp) / "tools"
            tools.mkdir()
            fake_lint = tools / "mod_lint.py"
            fake_lint.write_text("import sys\nsys.exit(0)\n", encoding="utf-8")
            fake_copy = tools / "player_copy_lint.py"
            fake_copy.write_text(
                f"import pathlib, sys\npathlib.Path({str(marker)!r}).write_text('\\n'.join(sys.argv[1:]), encoding='utf-8')\nsys.exit(0)\n",
                encoding="utf-8",
            )
            out, err = io.StringIO(), io.StringIO()
            with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
                rc = VERIFIER.main(["--repo", str(repo), "--with-mod-lint"])
            self.assertEqual(rc, 0)
            self.assertIn("GTMB_BOUNDARIES_OK", out.getvalue())
            argv_lines = marker.read_text(encoding="utf-8").splitlines()
            self.assertEqual(argv_lines[:2], ["--carrier", "ui"])
            self.assertEqual(Path(argv_lines[2]).resolve(), tip.resolve())

    def test_catches_api_client_fqn_leak_and_ignores_comments(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _seed_gtmb(root)
            commented = root / "src/main/java/com/miaokatze/gtmb/api/CommentedApi.java"
            commented.write_text(
                "package com.miaokatze.gtmb.api;\n"
                "// Never touch net.minecraft.client.Minecraft or org.lwjgl.opengl.GL11\n"
                "/* Also safe in block comment: org.lwjgl.input.Keyboard */\n"
                "public final class CommentedApi {}\n",
                encoding="utf-8",
            )
            self.assertEqual(VERIFIER.verify_gtmb_repo(root), [])

            fqn_cli = root / "src/main/java/com/miaokatze/gtmb/api/FqnClientApi.java"
            fqn_cli.write_text(
                "package com.miaokatze.gtmb.api;\n"
                "public final class FqnClientApi { Object mc() { return net.minecraft.client.Minecraft.getMinecraft(); } }\n",
                encoding="utf-8",
            )
            fqn_gl = root / "src/main/java/com/miaokatze/gtmb/api/FqnGlApi.java"
            fqn_gl.write_text(
                "package com.miaokatze.gtmb.api;\n"
                "public final class FqnGlApi { void draw() { org.lwjgl.opengl.GL11.glPushMatrix(); } }\n",
                encoding="utf-8",
            )
            findings = [f for f in VERIFIER.verify_gtmb_repo(root) if f.rule == "api.client_fqn_leak"]
            self.assertEqual(len(findings), 2)
            self.assertEqual(
                {f.path for f in findings},
                {
                    "src/main/java/com/miaokatze/gtmb/api/FqnClientApi.java",
                    "src/main/java/com/miaokatze/gtmb/api/FqnGlApi.java",
                },
            )

    def test_catches_orphan_assets_and_allows_manifest_properties(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _seed_gtmb(root)
            assets = root / "src/main/resources/assets/gtmb"
            ok_props = assets / "tutorial/manifest.properties"
            ok_props.parent.mkdir(parents=True, exist_ok=True)
            ok_props.write_text("version=1\n", encoding="utf-8")
            self.assertEqual(VERIFIER.verify_gtmb_repo(root), [])

            orphans = [
                "textures/gui/editor/icons/manifest.json",
                "textures/gui/editor/kraft/native-style-manifest.json",
                "textures/gui/editor/atlas/editor-icons.png",
                "tutorial/portable-conversion.json",
            ]
            for rel in orphans:
                fp = assets / rel
                fp.parent.mkdir(parents=True, exist_ok=True)
                fp.write_bytes(b"{}")
            findings = [f for f in VERIFIER.verify_gtmb_repo(root) if f.rule == "assets.orphan_file"]
            self.assertEqual(
                {f.path for f in findings},
                {f"src/main/resources/assets/gtmb/{rel}" for rel in orphans},
            )

    def test_ordinary_jar_does_not_need_a_companion(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _seed_gtmb(root)
            jar = root / "gtmb.jar"
            with zipfile.ZipFile(jar, "w") as zf:
                zf.writestr("META-INF/MANIFEST.MF", "Miaokatze-Source-Dirty: false\r\n"
                            + "Miaokatze-Source-Commit: " + "b" * 40 + "\r\n\r\n")
                zf.writestr(VERIFIER.MOD_ENTRY, b"gtmb")
            with contextlib.redirect_stdout(io.StringIO()):
                self.assertEqual(0, VERIFIER.main(["--repo", tmp, "--verify-jar", str(jar), "--require-clean"]))

    def test_legacy_entry_and_copied_instructions_are_rejected(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _seed_gtmb(root)
            (root / "src/testlab").mkdir()
            (root / "dependencies.gradle").write_text("testImplementation('core:1.0:testlab-dev')")
            (root / "src/main/Legacy.java").write_text('String flag = "gtmb.hologram.cutNativeClient";')
            findings = VERIFIER.verify_gtmb_repo(root)
            self.assertEqual({"legacy.runner", "legacy.hook"}, {f.rule for f in findings})
            self.assertEqual(2, sum(f.rule == "legacy.hook" for f in findings))
            jar = root / "gtmb.jar"
            self.assertEqual(["jar.invalid_archive"], [f.rule for f in VERIFIER.verify_jar(jar)])
            with zipfile.ZipFile(jar, "w") as zf:
                zf.writestr("META-INF/MANIFEST.MF", b"Miaokatze-Testlab-Variant: true\r\n\r\n")
                zf.writestr("com/miaokatze/gtmb/testlab/Probe.class", b"legacy")
                zf.writestr("Hologram.class", b"gtmb.hologram.previewCaptureWitness")
                zf.writestr("ClientSmoke$Nested.class", b"legacy")
            findings = VERIFIER.verify_jar(jar, require_clean=True)
            self.assertEqual(4, sum(f.rule == "jar.legacy" for f in findings))
            self.assertEqual({"jar.legacy", "jar.source_dirty", "jar.entry", "jar.source_commit"},
                             {f.rule for f in findings})

    def test_dirty_or_ambiguous_jar_is_never_a_clean_candidate(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            jar = Path(tmp) / "gtmb.jar"
            with zipfile.ZipFile(jar, "w") as zf:
                zf.writestr("META-INF/MANIFEST.MF", b"Miaokatze-Source-Dirty: true\r\n\r\n")
                zf.writestr(VERIFIER.MOD_ENTRY, b"gtmb")
                with warnings.catch_warnings():
                    warnings.simplefilter("ignore", UserWarning)
                    zf.writestr(VERIFIER.MOD_ENTRY, b"other")
            self.assertEqual({"jar.duplicate", "jar.source_dirty", "jar.source_commit"},
                             {f.rule for f in VERIFIER.verify_jar(jar, require_clean=True)})


if __name__ == "__main__":
    unittest.main()
