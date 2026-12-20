#!/usr/bin/env python3
"""Sync WearBridge GitHub Releases and metadata to the official LSPosed Module Repository.

Target repository: Xposed-Modules-Repo/cn.com.nameidi.wearbridge

LSPosed Module Repository conventions (verified against Xposed-Modules-Repo/modules):
- Release tag:      <versionCode>-<versionName> (spaces replaced with '_')
- Release title:    <versionName>
- Prerelease flag:  Preserved from source release (prerelease=true -> LSPosed Beta channel,
                    never overrides stable Latest)
- APK validation:   package must match expected applicationId and contain valid
                    Xposed / libxposed metadata
- Metadata files:   SCOPE (from app/src/main/resources/META-INF/xposed/scope.list),
                    README.md (with relative LICENSE link rewritten to source repo),
                    SOURCE_URL
"""

from __future__ import annotations

import argparse
import base64
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
import zipfile
from dataclasses import dataclass
from pathlib import Path
from typing import Any


DEFAULT_SOURCE_REPO = "799953468/WearBrigde"
DEFAULT_TARGET_REPO = "Xposed-Modules-Repo/cn.com.nameidi.wearbridge"
DEFAULT_EXPECTED_PACKAGE = "cn.com.nameidi.wearbridge"
DEFAULT_SCOPE_FILE = "app/src/main/resources/META-INF/xposed/scope.list"
DEFAULT_README_FILE = "README.md"


@dataclass
class ApkMetadata:
    package_name: str
    version_code: str
    version_name: str
    is_valid_xposed: bool


class SyncError(RuntimeError):
    pass


def build_gh_env(token: str | None) -> dict[str, str]:
    env = os.environ.copy()
    if token:
        env["GH_TOKEN"] = token
        env["GITHUB_TOKEN"] = token
    return env


def run_gh(
    args: list[str],
    *,
    token: str | None = None,
    input_text: str | None = None,
    check: bool = True,
) -> subprocess.CompletedProcess[str]:
    cmd = ["gh", *args]
    proc = subprocess.run(
        cmd,
        input=input_text,
        text=True,
        capture_output=True,
        env=build_gh_env(token),
    )
    if check and proc.returncode != 0:
        raise SyncError(
            f"Command failed ({proc.returncode}): {' '.join(cmd)}\n"
            f"stdout: {proc.stdout.strip()}\n"
            f"stderr: {proc.stderr.strip()}"
        )
    return proc


def gh_api_json(
    endpoint: str,
    *,
    token: str | None = None,
    method: str = "GET",
    payload: dict[str, Any] | None = None,
    paginate: bool = False,
    allow_404: bool = False,
) -> Any:
    args = ["api", "--method", method]
    if paginate:
        args.append("--paginate")
        args.append("--slurp")
    args.append(endpoint)
    input_text = None
    if payload is not None:
        args.extend(["--input", "-"])
        input_text = json.dumps(payload)

    proc = run_gh(args, token=token, input_text=input_text, check=False)
    if proc.returncode != 0:
        if allow_404 and ("404" in proc.stderr or "Not Found" in proc.stderr):
            return None
        raise SyncError(
            f"GitHub API failed ({proc.returncode}) for {method} {endpoint}:\n"
            f"{proc.stderr.strip()}"
        )

    raw = proc.stdout.strip()
    if not raw:
        return None
    data = json.loads(raw)
    if paginate and isinstance(data, list):
        flattened: list[Any] = []
        for page in data:
            if isinstance(page, list):
                flattened.extend(page)
            else:
                flattened.append(page)
        return flattened
    return data


def version_sort_key(path: Path) -> tuple[int, ...]:
    parts = re.findall(r"\d+", path.parent.name)
    return tuple(int(p) for p in parts) if parts else (0,)


def find_aapt2() -> str:
    which = shutil.which("aapt2")
    if which:
        return which

    sdk_roots: list[Path] = []
    for env_key in ("ANDROID_HOME", "ANDROID_SDK_ROOT"):
        val = os.environ.get(env_key)
        if val:
            sdk_roots.append(Path(val))
    sdk_roots.extend(
        [
            Path.home() / "Library" / "Android" / "sdk",
            Path("/usr/local/lib/android/sdk"),
            Path.home() / "Android" / "Sdk",
        ]
    )

    candidates: list[Path] = []
    for root in sdk_roots:
        bt_dir = root / "build-tools"
        if bt_dir.is_dir():
            for aapt2 in bt_dir.glob("*/aapt2"):
                if aapt2.is_file() and os.access(aapt2, os.X_OK):
                    candidates.append(aapt2)

    if not candidates:
        raise SyncError(
            "Unable to locate 'aapt2'. Ensure Android SDK build-tools is installed "
            "or ANDROID_HOME/ANDROID_SDK_ROOT is set."
        )
    candidates.sort(key=version_sort_key)
    return str(candidates[-1])


def inspect_apk(apk_path: Path, aapt2_path: str) -> ApkMetadata:
    proc = subprocess.run(
        [aapt2_path, "dump", "badging", str(apk_path)],
        text=True,
        capture_output=True,
        check=False,
    )
    if proc.returncode != 0:
        raise SyncError(
            f"aapt2 failed to inspect {apk_path.name}: {proc.stderr.strip()}"
        )

    pkg_line = ""
    for line in proc.stdout.splitlines():
        if line.startswith("package:"):
            pkg_line = line
            break

    m_name = re.search(r"name='([^']+)'", pkg_line)
    m_code = re.search(r"versionCode='([^']+)'", pkg_line)
    m_ver = re.search(r"versionName='([^']+)'", pkg_line)
    if not (m_name and m_code and m_ver):
        raise SyncError(f"Failed to parse package metadata from aapt2 output: {pkg_line!r}")

    is_valid_xposed = False
    with zipfile.ZipFile(apk_path, "r") as zf:
        names = set(zf.namelist())
        if "assets/xposed_init" in names:
            is_valid_xposed = True
        elif (
            "META-INF/xposed/module.prop" in names
            and (
                "META-INF/xposed/java_init.list" in names
                or "META-INF/xposed/native_init.list" in names
            )
        ):
            prop_text = zf.read("META-INF/xposed/module.prop").decode("utf-8", errors="ignore")
            if "minApiVersion=" in prop_text and "targetApiVersion=" in prop_text:
                is_valid_xposed = True

    return ApkMetadata(
        package_name=m_name.group(1),
        version_code=m_code.group(1),
        version_name=m_ver.group(1),
        is_valid_xposed=is_valid_xposed,
    )


def render_scope_content(repo_root: Path) -> str | None:
    scope_file = repo_root / DEFAULT_SCOPE_FILE
    if not scope_file.is_file():
        return None
    lines = [
        line.strip()
        for line in scope_file.read_text(encoding="utf-8").splitlines()
        if line.strip() and not line.strip().startswith("#")
    ]
    return "\n".join(lines) + "\n"


def render_readme_content(repo_root: Path, source_repo: str, source_branch: str) -> str | None:
    readme_file = repo_root / DEFAULT_README_FILE
    if not readme_file.is_file():
        return None
    content = readme_file.read_text(encoding="utf-8")
    # Rewrite relative LICENSE links so they resolve on the LSPosed mirror repo
    license_url = f"https://github.com/{source_repo}/blob/{source_branch}/LICENSE"
    content = re.sub(r"\]\(LICENSE\)", f"]({license_url})", content)
    return content


def get_remote_file_text(
    target_repo: str,
    path: str,
    *,
    token: str | None,
) -> tuple[str | None, str | None]:
    data = gh_api_json(
        f"repos/{target_repo}/contents/{path}",
        token=token,
        allow_404=True,
    )
    if not data or "content" not in data:
        return None, None
    raw = base64.b64decode(data["content"]).decode("utf-8")
    return raw, data.get("sha")


def sync_metadata_files(
    *,
    repo_root: Path,
    source_repo: str,
    source_branch: str,
    target_repo: str,
    target_token: str | None,
    dry_run: bool,
) -> list[str]:
    desired: dict[str, str] = {}

    scope_text = render_scope_content(repo_root)
    if scope_text is not None:
        desired["SCOPE"] = scope_text

    readme_text = render_readme_content(repo_root, source_repo, source_branch)
    if readme_text is not None:
        desired["README.md"] = readme_text

    desired["SOURCE_URL"] = f"https://github.com/{source_repo}\n"

    changed_files: dict[str, str] = {}
    for filename, content in desired.items():
        current, _ = get_remote_file_text(target_repo, filename, token=target_token)
        if current != content:
            changed_files[filename] = content

    if not changed_files:
        print("[metadata] All metadata files (SCOPE, README.md, SOURCE_URL) are already up to date.")
        return []

    changed_list = sorted(changed_files.keys())
    if dry_run:
        print(f"[metadata] [dry-run] Would update: {', '.join(changed_list)}")
        return changed_list

    # Commit all metadata updates atomically on the target repo's default branch.
    repo_info = gh_api_json(f"repos/{target_repo}", token=target_token)
    default_branch = repo_info["default_branch"]
    ref_info = gh_api_json(
        f"repos/{target_repo}/git/ref/heads/{default_branch}",
        token=target_token,
    )
    parent_sha = ref_info["object"]["sha"]
    parent_commit = gh_api_json(
        f"repos/{target_repo}/git/commits/{parent_sha}",
        token=target_token,
    )
    base_tree_sha = parent_commit["tree"]["sha"]

    tree_entries = []
    for filename, content in changed_files.items():
        blob = gh_api_json(
            f"repos/{target_repo}/git/blobs",
            token=target_token,
            method="POST",
            payload={
                "content": content,
                "encoding": "utf-8",
            },
        )
        tree_entries.append(
            {
                "path": filename,
                "mode": "100644",
                "type": "blob",
                "sha": blob["sha"],
            }
        )

    new_tree = gh_api_json(
        f"repos/{target_repo}/git/trees",
        token=target_token,
        method="POST",
        payload={
            "base_tree": base_tree_sha,
            "tree": tree_entries,
        },
    )

    commit_msg = f"Sync metadata ({', '.join(changed_list)}) from {source_repo}"
    new_commit = gh_api_json(
        f"repos/{target_repo}/git/commits",
        token=target_token,
        method="POST",
        payload={
            "message": commit_msg,
            "tree": new_tree["sha"],
            "parents": [parent_sha],
        },
    )

    gh_api_json(
        f"repos/{target_repo}/git/refs/heads/{default_branch}",
        token=target_token,
        method="PATCH",
        payload={"sha": new_commit["sha"], "force": False},
    )

    print(
        f"[metadata] Updated {', '.join(changed_list)} on {target_repo}@{default_branch} "
        f"({new_commit['sha'][:7]})"
    )
    return changed_list


def pick_apk_asset(release: dict[str, Any]) -> dict[str, Any] | None:
    apks = [
        asset
        for asset in release.get("assets", [])
        if str(asset.get("name", "")).lower().endswith(".apk")
    ]
    if not apks:
        return None
    for asset in apks:
        if "debug" not in asset["name"].lower():
            return asset
    return apks[0]


def format_release_notes(source_release: dict[str, Any]) -> str:
    body = (source_release.get("body") or "").strip()
    html_url = (source_release.get("html_url") or "").strip()
    footer = f"完整说明与源码：{html_url}" if html_url else ""

    if not body:
        return footer
    if html_url and html_url in body:
        return body + "\n"
    if footer:
        return f"{body}\n\n{footer}\n"
    return body + "\n"


def sync_single_release(
    *,
    source_repo: str,
    target_repo: str,
    expected_package: str,
    source_release: dict[str, Any],
    existing_target_tags: set[str],
    latest_stable_published_at: str | None,
    aapt2_path: str,
    source_token: str | None,
    target_token: str | None,
    overwrite_existing: bool,
    dry_run: bool,
) -> tuple[str, str]:
    src_tag = source_release["tag_name"]
    if source_release.get("draft"):
        return ("skipped", f"{src_tag}: draft release")

    # Fast-path: if a target release with matching versionName suffix already exists
    # (e.g. "11-0.9.0" for "v0.9.0") and we are not overwriting, skip downloading the APK.
    inferred_ver = src_tag[1:] if src_tag.startswith("v") else src_tag
    if not overwrite_existing:
        suffix = f"-{inferred_ver.replace(' ', '_')}"
        for existing in existing_target_tags:
            if existing.endswith(suffix) and existing[: -len(suffix)].isdigit():
                return ("skipped", f"{src_tag} -> {existing}: already synced")

    asset = pick_apk_asset(source_release)
    if asset is None:
        return ("skipped", f"{src_tag}: no .apk asset attached")

    with tempfile.TemporaryDirectory(prefix="lsposed-sync-") as tmp_str:
        tmp_dir = Path(tmp_str)
        downloaded_path = tmp_dir / asset["name"]
        run_gh(
            [
                "release",
                "download",
                src_tag,
                "-R",
                source_repo,
                "-p",
                asset["name"],
                "-D",
                str(tmp_dir),
                "--clobber",
            ],
            token=source_token,
        )
        if not downloaded_path.is_file():
            raise SyncError(f"Expected downloaded APK at {downloaded_path}")

        meta = inspect_apk(downloaded_path, aapt2_path)
        if meta.package_name != expected_package:
            return (
                "skipped",
                f"{src_tag}: package '{meta.package_name}' != expected '{expected_package}'",
            )
        if not meta.is_valid_xposed:
            return ("skipped", f"{src_tag}: APK does not contain valid Xposed/libxposed metadata")

        target_tag = f"{meta.version_code}-{meta.version_name.replace(' ', '_')}"
        target_title = meta.version_name
        is_prerelease = bool(source_release.get("prerelease", False))

        # Match existing LSPosed repo naming convention: WearBridge-<versionName>.apk
        target_apk_name = f"WearBridge-{meta.version_name}.apk"
        target_apk_path = tmp_dir / target_apk_name
        if downloaded_path != target_apk_path:
            shutil.copy2(downloaded_path, target_apk_path)

        notes_text = format_release_notes(source_release)
        notes_file = tmp_dir / "notes.md"
        notes_file.write_text(notes_text, encoding="utf-8")

        already_exists = target_tag in existing_target_tags
        if already_exists and not overwrite_existing:
            return (
                "skipped",
                f"{src_tag} -> {target_tag}: already synced",
            )

        src_published = source_release.get("published_at") or source_release.get("created_at") or ""
        # Never let a prerelease or an older backfilled stable release displace a newer stable Latest.
        mark_latest = (not is_prerelease) and (
            not latest_stable_published_at or src_published >= latest_stable_published_at
        )

        if dry_run:
            action = "update" if already_exists else "create"
            return (
                "dry-run",
                f"{src_tag} -> {target_tag} ({action}, prerelease={is_prerelease}, latest={mark_latest}, apk={target_apk_name})",
            )

        if already_exists:
            run_gh(
                [
                    "release",
                    "upload",
                    target_tag,
                    str(target_apk_path),
                    "-R",
                    target_repo,
                    "--clobber",
                ],
                token=target_token,
            )
            edit_args = [
                "release",
                "edit",
                target_tag,
                "-R",
                target_repo,
                "--title",
                target_title,
                "--notes-file",
                str(notes_file),
                f"--prerelease={'true' if is_prerelease else 'false'}",
            ]
            if mark_latest:
                edit_args.append("--latest")
            elif is_prerelease:
                edit_args.append("--latest=false")
            run_gh(edit_args, token=target_token)
            return ("updated", f"{src_tag} -> {target_tag} (prerelease={is_prerelease})")

        create_args = [
            "release",
            "create",
            target_tag,
            str(target_apk_path),
            "-R",
            target_repo,
            "--title",
            target_title,
            "--notes-file",
            str(notes_file),
        ]
        if is_prerelease:
            create_args.extend(["--prerelease", "--latest=false"])
        else:
            create_args.append("--prerelease=false")
            if mark_latest:
                create_args.append("--latest")
            else:
                create_args.append("--latest=false")

        run_gh(create_args, token=target_token)
        existing_target_tags.add(target_tag)
        return ("created", f"{src_tag} -> {target_tag} (prerelease={is_prerelease})")


def write_step_summary(
    *,
    target_repo: str,
    metadata_updates: list[str],
    results: list[tuple[str, str]],
) -> None:
    summary_path = os.environ.get("GITHUB_STEP_SUMMARY")
    if not summary_path:
        return
    lines = [
        f"### LSPosed Module Repo Sync (`{target_repo}`)",
        "",
    ]
    if metadata_updates:
        lines.append(f"- **Metadata updated**: {', '.join(f'`{f}`' for f in metadata_updates)}")
    else:
        lines.append("- **Metadata**: up to date (or skipped)")
    lines.append("")
    lines.append("| Status | Detail |")
    lines.append("|---|---|")
    for status, detail in results:
        lines.append(f"| `{status}` | {detail} |")
    lines.append("")
    with open(summary_path, "a", encoding="utf-8") as fh:
        fh.write("\n".join(lines))


def parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--source-repo", default=DEFAULT_SOURCE_REPO)
    parser.add_argument("--target-repo", default=DEFAULT_TARGET_REPO)
    parser.add_argument("--expected-package", default=DEFAULT_EXPECTED_PACKAGE)
    parser.add_argument("--source-branch", default="master")
    parser.add_argument(
        "--tag",
        default="",
        help="Specific source release tag to sync (empty = sync all releases)",
    )
    parser.add_argument(
        "--repo-root",
        default=".",
        help="Path to local checkout of source repo for README.md and scope.list",
    )
    parser.add_argument(
        "--sync-metadata",
        action=argparse.BooleanOptionalAction,
        default=True,
        help="Sync SCOPE, README.md, and SOURCE_URL to the LSPosed repo",
    )
    parser.add_argument(
        "--overwrite-existing",
        action="store_true",
        default=False,
        help="Update release notes/metadata and re-upload APK if target tag already exists",
    )
    parser.add_argument(
        "--dry-run",
        action="store_true",
        default=False,
        help="Show planned changes without modifying the target repository",
    )
    return parser.parse_args()


def main() -> int:
    args = parse_args()
    source_token = os.environ.get("SOURCE_GH_TOKEN") or os.environ.get("GH_TOKEN") or None
    target_token = (
        os.environ.get("TARGET_GH_TOKEN")
        or os.environ.get("LSPOSED_REPO_TOKEN")
        or os.environ.get("GH_TOKEN")
        or None
    )

    aapt2_path = find_aapt2()
    print(f"[info] Using aapt2: {aapt2_path}")

    repo_root = Path(args.repo_root).resolve()
    metadata_updates: list[str] = []
    if args.sync_metadata:
        metadata_updates = sync_metadata_files(
            repo_root=repo_root,
            source_repo=args.source_repo,
            source_branch=args.source_branch,
            target_repo=args.target_repo,
            target_token=target_token,
            dry_run=args.dry_run,
        )

    target_releases = gh_api_json(
        f"repos/{args.target_repo}/releases?per_page=100",
        token=target_token,
        paginate=True,
    )
    existing_target_tags = {r["tag_name"] for r in (target_releases or [])}
    latest_stable_published_at = max(
        (
            (r.get("published_at") or r.get("created_at") or "")
            for r in (target_releases or [])
            if not r.get("prerelease") and not r.get("draft")
        ),
        default="",
    )

    tag = args.tag.strip()
    if tag:
        rel = gh_api_json(
            f"repos/{args.source_repo}/releases/tags/{tag}",
            token=source_token,
        )
        source_releases = [rel]
    else:
        all_releases = gh_api_json(
            f"repos/{args.source_repo}/releases?per_page=100",
            token=source_token,
            paginate=True,
        )
        # Sync oldest -> newest so GitHub published_at order matches release chronology
        source_releases = sorted(
            all_releases or [],
            key=lambda r: (r.get("published_at") or r.get("created_at") or ""),
        )

    results: list[tuple[str, str]] = []
    for rel in source_releases:
        status, detail = sync_single_release(
            source_repo=args.source_repo,
            target_repo=args.target_repo,
            expected_package=args.expected_package,
            source_release=rel,
            existing_target_tags=existing_target_tags,
            latest_stable_published_at=latest_stable_published_at or None,
            aapt2_path=aapt2_path,
            source_token=source_token,
            target_token=target_token,
            overwrite_existing=args.overwrite_existing,
            dry_run=args.dry_run,
        )
        print(f"[{status}] {detail}")
        results.append((status, detail))

    write_step_summary(
        target_repo=args.target_repo,
        metadata_updates=metadata_updates,
        results=results,
    )
    return 0


if __name__ == "__main__":
    try:
        sys.exit(main())
    except SyncError as exc:
        print(f"::error::{exc}", file=sys.stderr)
        sys.exit(1)
