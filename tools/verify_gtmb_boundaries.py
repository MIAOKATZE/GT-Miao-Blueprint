#!/usr/bin/env python3
"""Executable architecture and hygiene verifier for GT-Miao-Blueprint (GTMB).

Mechanically enforces boundaries previously buried in ENGINE.md / API.md / AGENTS.md:
1. Public com.miaokatze.gtmb.api.* classes never import net.minecraft.client.*,
   org.lwjgl.*, or expose internal HologramSession/HologramWorkspace/HologramEditState.
2. gradle.properties declares RELEASE_VERSION, modId=gtmb, and miaokatzeCoreVersion.
3. Legal license files remain intact.
4. No tracked markdown chronicles under tools/hologram/followup/**.
5. API.md (when present) does not hardcode obsolete 0.2.x / 0.3.10 / RC-2 versions.
"""
from __future__ import annotations

import argparse
from dataclasses import dataclass
import fnmatch
import hashlib
from pathlib import Path
import re
import subprocess
import sys
import zipfile

CLIENT_IMPORT_RE = re.compile(r"^\s*import\s+(?:static\s+)?(net\.minecraft\.client\.|org\.lwjgl\.)", re.MULTILINE)
CLIENT_FQN_RE = re.compile(r"\b(net\.minecraft\.client\.|org\.lwjgl\.)")
INTERNAL_LEAK_RE = re.compile(r"\b(HologramSession|HologramWorkspace|HologramEditState)\b")
STALE_API_DOC_RE = re.compile(r"\b0\.2\.\d+\b|0\.3\.10|RC-?2|5\.09\.54\.205")
TESTLAB_CLASS_PREFIX = "com/miaokatze/gtmb/testlab/"
TESTLAB_MANIFEST_ATTRS = (
    "Miaokatze-Testlab-Variant",
    "FMLCorePlugin",
)
TESTLAB_MANIFEST_PREFIXES = (
    "miaokatze-testlab",
    "testlab-",
)
REQUIRED_LEGAL_FILES = (
    "LICENSE",
    "AGPL-ADDITIONAL-TERMS.md",
    "ASSET-LICENSE.md",
    "NOTICE.md",
    "LICENSES/CC-BY-NC-ND-4.0.txt",
)


@dataclass(frozen=True)
class GtmbFinding:
    rule: str
    path: str
    message: str


def _git_ls(repo: Path, *paths: str) -> tuple[list[str], str | None]:
    if not (repo / ".git").exists():
        return [], None
    proc = subprocess.run(
        ["git", "-c", "core.quotepath=false", "-C", str(repo), "ls-files", *paths],
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
    )
    if proc.returncode != 0:
        detail = (proc.stderr or proc.stdout).strip() or f"exit code {proc.returncode}"
        return [], f"git ls-files failed (exit {proc.returncode}): {detail}"
    return [ln.strip() for ln in proc.stdout.splitlines() if ln.strip()], None


def verify_gtmb_repo(repo: Path, *, allow_followup_md: bool = False) -> list[GtmbFinding]:
    repo = repo.resolve()
    findings: list[GtmbFinding] = []

    # 1. Gradle properties & legal files
    props_file = repo / "gradle.properties"
    core_ver = ""
    if not props_file.is_file():
        findings.append(GtmbFinding("gradle.missing_properties", "gradle.properties", "Missing gradle.properties"))
    else:
        props = props_file.read_text(encoding="utf-8", errors="replace")
        if not re.search(r"^\s*RELEASE_VERSION\s*=\s*\S+", props, re.MULTILINE):
            findings.append(GtmbFinding("gradle.missing_release_version", "gradle.properties", "RELEASE_VERSION missing"))
        if not re.search(r"^\s*modId\s*=\s*gtmb\b", props, re.MULTILINE):
            findings.append(GtmbFinding("gradle.wrong_mod_id", "gradle.properties", "modId must be gtmb"))
        m_core = re.search(r"^\s*miaokatzeCoreVersion\s*=\s*(\S+)", props, re.MULTILINE)
        if not m_core:
            findings.append(
                GtmbFinding("gradle.missing_core_version", "gradle.properties", "miaokatzeCoreVersion missing")
            )
        else:
            core_ver = m_core.group(1)

    if core_ver:
        mod_java_rel = "src/main/java/com/miaokatze/gtmb/main/GTMiaoBlueprint.java"
        mod_java = repo / mod_java_rel
        if not mod_java.is_file():
            findings.append(
                GtmbFinding("mod_annotation.missing_mod_file", mod_java_rel, "Missing GTMiaoBlueprint.java")
            )
        else:
            mod_src = mod_java.read_text(encoding="utf-8", errors="replace")
            m_dep = re.search(r"required-after:miaokatzecore@\[([^,\]]+),", mod_src)
            if not m_dep:
                findings.append(
                    GtmbFinding(
                        "mod_annotation.missing_core_dep",
                        mod_java_rel,
                        "@Mod dependencies missing required-after:miaokatzecore@[X,)",
                    )
                )
            elif m_dep.group(1) != core_ver:
                findings.append(
                    GtmbFinding(
                        "mod_annotation.core_version_drift",
                        mod_java_rel,
                        f"@Mod miaokatzecore min '{m_dep.group(1)}' != gradle.properties miaokatzeCoreVersion '{core_ver}'",
                    )
                )
        readme = repo / "README.md"
        if readme.is_file():
            r_text = readme.read_text(encoding="utf-8", errors="replace")
            rm_vers = re.findall(
                r"(?:\[MIAOKATZE Core\]\([^)]+\)\s*\|\s*|MIAOKATZE Core\s+|Core\s+)(\d+\.\d+\.\d+)",
                r_text,
            )
            if not rm_vers:
                findings.append(
                    GtmbFinding(
                        "readme.missing_core_version",
                        "README.md",
                        "README.md missing MIAOKATZE Core version reference",
                    )
                )
            else:
                for ver in sorted(set(rm_vers)):
                    if ver != core_ver:
                        findings.append(
                            GtmbFinding(
                                "readme.core_version_drift",
                                "README.md",
                                f"README.md states MIAOKATZE Core {ver}, but gradle.properties declares {core_ver}",
                            )
                        )

    for rel in REQUIRED_LEGAL_FILES:
        if not (repo / rel).is_file():
            findings.append(GtmbFinding("legal.missing_file", rel, f"Required legal file missing: {rel}"))

    # 2. Public api/* boundary check
    api_dir = repo / "src" / "main" / "java" / "com" / "miaokatze" / "gtmb" / "api"
    if api_dir.is_dir():
        for fp in sorted(api_dir.rglob("*.java")):
            rel = fp.relative_to(repo).as_posix()
            src = fp.read_text(encoding="utf-8", errors="replace")
            m_cli = CLIENT_IMPORT_RE.search(src)
            if m_cli:
                findings.append(
                    GtmbFinding("api.client_import", rel, f"Public GTMB api class imports client/GL: {m_cli.group(1)}")
                )
            # Strip comments before checking internal type & client/GL FQN leakage
            code_no_comments = re.sub(r"/\*.*?\*/", "", src, flags=re.S)
            code_no_comments = re.sub(r"//.*", "", code_no_comments)
            code_no_imports = re.sub(r"^\s*import\s+[^;]+;", "", code_no_comments, flags=re.MULTILINE)
            m_fqn = CLIENT_FQN_RE.search(code_no_imports)
            if m_fqn:
                findings.append(
                    GtmbFinding(
                        "api.client_fqn_leak",
                        rel,
                        f"Public GTMB api class references client/GL FQN: {m_fqn.group(1)}",
                    )
                )
            m_leak = INTERNAL_LEAK_RE.search(code_no_comments)
            if m_leak:
                findings.append(
                    GtmbFinding(
                        "api.internal_type_leak",
                        rel,
                        f"Public GTMB api class exposes internal type: {m_leak.group(1)}",
                    )
                )

    # 2b. Orphan asset check under src/main/resources/assets/gtmb/
    assets_dir = repo / "src" / "main" / "resources" / "assets" / "gtmb"
    if assets_dir.is_dir():
        for fp in sorted(assets_dir.rglob("*")):
            if not fp.is_file():
                continue
            rel_asset = fp.relative_to(assets_dir).as_posix()
            name_lower = fp.name.lower()
            if (
                fnmatch.fnmatch(name_lower, "manifest*.json")
                or fnmatch.fnmatch(name_lower, "*style-manifest*.json")
                or rel_asset.startswith("textures/gui/editor/atlas/")
                or rel_asset == "tutorial/portable-conversion.json"
            ):
                findings.append(
                    GtmbFinding(
                        "assets.orphan_file",
                        fp.relative_to(repo).as_posix(),
                        f"Orphan asset should not remain in resources: {rel_asset}",
                    )
                )

    # 3. No tracked chronicle markdown under tools/hologram/followup/
    if not allow_followup_md:
        tracked_followup, git_err = _git_ls(repo, "tools/hologram/followup")
        if git_err:
            findings.append(GtmbFinding("git.ls_files_failed", "tools/hologram/followup", git_err))
        else:
            followup_mds = [r for r in tracked_followup if r.lower().endswith(".md")]
            for rel in followup_mds:
                findings.append(
                    GtmbFinding(
                        "docs.followup_chronicle",
                        rel,
                        "Tracked followup chronicle markdown should be pruned (use Git commits + CodeGT-Knowledge)",
                    )
                )

    # 4. API.md stale version check (when present)
    api_md = repo / "API.md"
    if api_md.is_file():
        text = api_md.read_text(encoding="utf-8", errors="replace")
        m_stale = STALE_API_DOC_RE.search(text)
        if m_stale:
            findings.append(
                GtmbFinding(
                    "docs.stale_api_version",
                    "API.md",
                    f"API.md hardcodes obsolete version/baseline '{m_stale.group(0)}'; defer versions to gradle.properties",
                )
            )

    return findings


def _parse_jar_manifest(zf: zipfile.ZipFile) -> dict[str, str]:
    try:
        raw = zf.read("META-INF/MANIFEST.MF").decode("utf-8", errors="replace")
    except KeyError:
        return {}
    unfolded: list[str] = []
    for line in raw.splitlines():
        if line.startswith(" ") and unfolded:
            unfolded[-1] += line[1:]
        else:
            unfolded.append(line)
    attrs: dict[str, str] = {}
    for line in unfolded:
        if not line.strip():
            break
        if ":" in line:
            key, value = line.split(":", 1)
            attrs[key.strip()] = value.strip()
    return attrs


def _is_testlab_manifest_attr(key: str) -> bool:
    lower = key.lower()
    return (
        any(lower == attr.lower() for attr in TESTLAB_MANIFEST_ATTRS)
        or lower.startswith(TESTLAB_MANIFEST_PREFIXES)
    )


def _collect_testlab_class_stems(repo: Path | None) -> set[str]:
    if repo is None:
        return set()
    testlab_src = repo / "src" / "testlab" / "java"
    if not testlab_src.is_dir():
        return set()
    return {fp.relative_to(testlab_src).with_suffix("").as_posix() for fp in testlab_src.rglob("*.java")}


def _is_testlab_class(entry_name: str, testlab_stems: set[str]) -> bool:
    if entry_name.startswith(TESTLAB_CLASS_PREFIX):
        return True
    if not entry_name.endswith(".class"):
        return False
    top_level = entry_name[:-6].split("$", 1)[0]
    return top_level in testlab_stems


def verify_jar_pair(
    normal_jar: Path,
    testlab_jar: Path,
    *,
    repo: Path | None = None,
    require_clean: bool = False,
) -> list[GtmbFinding]:
    findings: list[GtmbFinding] = []
    for label, jar_path in (("normal", normal_jar), ("testlab", testlab_jar)):
        if not jar_path.is_file():
            findings.append(GtmbFinding("jar.missing_file", str(jar_path), f"Missing {label} jar: {jar_path}"))
    if findings:
        return findings

    testlab_stems = _collect_testlab_class_stems(repo)

    try:
        with zipfile.ZipFile(normal_jar, "r") as nzf, zipfile.ZipFile(testlab_jar, "r") as tzf:
            normal_manifest = _parse_jar_manifest(nzf)
            testlab_manifest = _parse_jar_manifest(tzf)

            normal_classes: dict[str, str] = {}
            for info in nzf.infolist():
                if info.is_dir():
                    continue
                name = info.filename
                if _is_testlab_class(name, testlab_stems):
                    findings.append(
                        GtmbFinding(
                            "jar.normal_contains_testlab_class",
                            f"{normal_jar.name}!{name}",
                            "Normal jar must not contain TestLab-only classes",
                        )
                    )
                elif name.endswith(".class"):
                    normal_classes[name] = hashlib.sha256(nzf.read(name)).hexdigest()

            for attr in sorted(normal_manifest):
                if _is_testlab_manifest_attr(attr):
                    findings.append(
                        GtmbFinding(
                            "jar.normal_has_testlab_manifest",
                            f"{normal_jar.name}!META-INF/MANIFEST.MF",
                            f"Normal jar manifest must not declare TestLab attribute '{attr}'",
                        )
                    )

            testlab_classes: dict[str, str] = {}
            for info in tzf.infolist():
                if info.is_dir():
                    continue
                name = info.filename
                if name.endswith(".class"):
                    testlab_classes[name] = hashlib.sha256(tzf.read(name)).hexdigest()

            for name, digest in sorted(normal_classes.items()):
                other = testlab_classes.get(name)
                if other is None:
                    findings.append(
                        GtmbFinding(
                            "jar.missing_shared_class",
                            f"{testlab_jar.name}!{name}",
                            "Shared production class from normal jar is missing in testlab jar",
                        )
                    )
                elif other != digest:
                    findings.append(
                        GtmbFinding(
                            "jar.shared_class_mismatch",
                            name,
                            f"Shared production class SHA-256 differs between normal ({digest[:12]}) and testlab ({other[:12]})",
                        )
                    )

            for name in sorted(set(testlab_classes) - set(normal_classes)):
                if not _is_testlab_class(name, testlab_stems):
                    findings.append(
                        GtmbFinding(
                            "jar.extra_non_testlab_class",
                            f"{testlab_jar.name}!{name}",
                            "Testlab jar contains non-testlab production class absent from normal jar",
                        )
                    )

            if require_clean:
                for label, jar_path, manifest in (
                    ("normal", normal_jar, normal_manifest),
                    ("testlab", testlab_jar, testlab_manifest),
                ):
                    dirty_val = manifest.get("Miaokatze-Source-Dirty")
                    if dirty_val is None or dirty_val.lower() != "false":
                        findings.append(
                            GtmbFinding(
                                "jar.source_dirty",
                                f"{jar_path.name}!META-INF/MANIFEST.MF",
                                f"{label} jar requires Miaokatze-Source-Dirty=false, got {dirty_val!r}",
                            )
                        )
    except zipfile.BadZipFile as exc:
        findings.append(GtmbFinding("jar.invalid_archive", f"{normal_jar} / {testlab_jar}", f"Invalid JAR archive: {exc}"))

    return findings


def _find_codegt_tool(repo: Path, filename: str) -> Path | None:
    for parent in repo.parents:
        candidate = parent / "tools" / filename
        if candidate.is_file():
            return candidate
    return None


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Verify GTMB public API boundaries and doc hygiene")
    parser.add_argument("--repo", default=str(Path(__file__).resolve().parents[1]), help="GTMB repo root")
    parser.add_argument("--allow-followup-md", action="store_true")
    parser.add_argument("--with-mod-lint", action="store_true", help="Also invoke sibling CodeGT tools/mod_lint.py")
    parser.add_argument(
        "--verify-jars",
        nargs=2,
        metavar=("NORMAL_JAR", "TESTLAB_JAR"),
        help="Verify byte-identical shared production classes and TestLab isolation across normal & testlab jars",
    )
    parser.add_argument(
        "--require-clean",
        action="store_true",
        help="Require Miaokatze-Source-Dirty=false in both jars verified by --verify-jars",
    )
    args = parser.parse_args(argv)
    if args.require_clean and not args.verify_jars:
        parser.error("--require-clean requires --verify-jars")

    repo = Path(args.repo).resolve()
    findings = verify_gtmb_repo(repo, allow_followup_md=args.allow_followup_md)
    if args.verify_jars:
        findings.extend(
            verify_jar_pair(
                Path(args.verify_jars[0]),
                Path(args.verify_jars[1]),
                repo=repo,
                require_clean=args.require_clean,
            )
        )
    if findings:
        for f in findings:
            print(f"[ERROR] {f.rule} {f.path}: {f.message}", file=sys.stderr)
        return 1

    if args.with_mod_lint:
        mod_lint = _find_codegt_tool(repo, "mod_lint.py")
        if mod_lint is None:
            print("[ERROR] --with-mod-lint requested, but sibling CodeGT tools/mod_lint.py was not found", file=sys.stderr)
            return 2
        proc = subprocess.run(
            [sys.executable, "-B", "-X", "utf8", str(mod_lint), "--repo", str(repo), "--check-lang-copy"]
        )
        if proc.returncode != 0:
            return proc.returncode
        tooltip_dir = repo / "src" / "main" / "resources" / "assets" / "gtmb" / "tooltip"
        tooltip_files = sorted(p for p in tooltip_dir.glob("*.json") if p.is_file()) if tooltip_dir.is_dir() else []
        if tooltip_files:
            copy_lint = _find_codegt_tool(repo, "player_copy_lint.py")
            if copy_lint is None:
                print(
                    "[ERROR] --with-mod-lint found tooltip JSON files, but sibling CodeGT tools/player_copy_lint.py was not found",
                    file=sys.stderr,
                )
                return 2
            copy_proc = subprocess.run(
                [sys.executable, "-B", "-X", "utf8", str(copy_lint), "--carrier", "ui", *(str(p) for p in tooltip_files)]
            )
            if copy_proc.returncode != 0:
                return copy_proc.returncode
    print("GTMB_BOUNDARIES_OK")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
