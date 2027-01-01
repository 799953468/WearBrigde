#!/usr/bin/env python3
"""Unit tests for WearBridge GitHub automation scripts (repo_bot.py & sync_labels.py)."""

from __future__ import annotations

import contextlib
import io
import json
import re
import sys
import tempfile
import unittest
from pathlib import Path
from typing import Any

SCRIPT_DIR = Path(__file__).resolve().parent
REPO_ROOT = SCRIPT_DIR.parent.parent
if str(SCRIPT_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPT_DIR))

import repo_bot  # noqa: E402
import sync_labels  # noqa: E402


class FakeGitHubClient(repo_bot.GitHubClient):
    """In-memory mock GitHub REST API client for deterministic end-to-end bot tests."""

    def __init__(
        self,
        repo: str = "799953468/WearBrigde",
        repo_labels: list[str] | None = None,
        pr_files: dict[int, list[dict[str, Any]]] | None = None,
        issues: dict[int, dict[str, Any]] | None = None,
        pulls: dict[int, dict[str, Any]] | None = None,
        run_artifacts: dict[int, list[dict[str, Any]]] | None = None,
        commit_check_runs: dict[str, list[dict[str, Any]]] | None = None,
        reject_duplicate_reason: bool = False,
    ) -> None:
        super().__init__(repo=repo, token="fake-token")
        self.repo_labels = repo_labels or [
            spec.name for spec in sync_labels.load_label_specs(REPO_ROOT / ".github/labels.json")
        ]
        self.pr_files = pr_files or {}
        self.issues = issues or {}
        self.pulls = pulls or {}
        self.run_artifacts = run_artifacts or {}
        self.commit_check_runs = commit_check_runs or {}
        self.reject_duplicate_reason = reject_duplicate_reason

        self.added_labels: list[tuple[int, list[str]]] = []
        self.removed_labels: list[tuple[int, str]] = []
        self.comments: dict[int, list[dict[str, Any]]] = {}
        self.reactions: list[tuple[int, str]] = []
        self.state_updates: list[tuple[int, str, str | None]] = []
        self.requested_reviewers: list[tuple[int, list[str]]] = []
        self.merged_prs: list[tuple[int, str, str]] = []
        self._next_comment_id = 100

    def get_repo_labels_map(self) -> dict[str, str]:
        return {name.casefold(): name for name in self.repo_labels}

    def get_issue(self, number: int) -> dict[str, Any]:
        return self.issues[number]

    def get_pull(self, number: int) -> dict[str, Any]:
        return self.pulls[number]

    def list_open_pulls(self, *, head: str | None = None) -> list[dict[str, Any]]:
        open_prs = [pr for pr in self.pulls.values() if pr.get("state", "open") == "open"]
        if not head:
            return open_prs
        owner, _, branch = head.partition(":")
        return [
            pr
            for pr in open_prs
            if str((pr.get("head") or {}).get("ref") or "") == branch
            and str((((pr.get("head") or {}).get("repo") or {}).get("owner") or {}).get("login") or "").casefold()
            == owner.casefold()
        ]

    def list_workflow_run_artifacts(self, run_id: int) -> list[dict[str, Any]]:
        return list(self.run_artifacts.get(run_id, []))

    def list_commit_check_runs(self, sha: str) -> list[dict[str, Any]]:
        return list(self.commit_check_runs.get(sha, []))

    def merge_pull_request(
        self,
        pr_number: int,
        *,
        head_sha: str,
        merge_method: str = "squash",
    ) -> tuple[bool, str]:
        self.merged_prs.append((pr_number, head_sha, merge_method))
        return True, "deadbeef1234567890"

    def list_pr_files(self, pr_number: int) -> list[dict[str, Any]]:
        return list(self.pr_files.get(pr_number, []))

    def add_labels(self, number: int, labels: list[str]) -> list[str]:
        unique = [lbl for lbl in dict.fromkeys(labels) if lbl]
        if unique:
            self.added_labels.append((number, unique))
        return unique

    def remove_label(self, number: int, label: str) -> None:
        self.removed_labels.append((number, label))

    def list_comments(self, number: int) -> list[dict[str, Any]]:
        return list(self.comments.get(number, []))

    def create_comment(self, number: int, body: str) -> dict[str, Any]:
        self._next_comment_id += 1
        comment = {"id": self._next_comment_id, "body": body}
        self.comments.setdefault(number, []).append(comment)
        return comment

    def update_comment(self, comment_id: int, body: str) -> dict[str, Any]:
        for items in self.comments.values():
            for item in items:
                if item["id"] == comment_id:
                    item["body"] = body
                    return item
        raise AssertionError(f"Comment {comment_id} not found")

    def add_comment_reaction(self, comment_id: int, reaction: str) -> None:
        self.reactions.append((comment_id, reaction))

    def update_issue_state(
        self,
        number: int,
        state: str,
        state_reason: str | None = None,
    ) -> None:
        if self.reject_duplicate_reason and state_reason == "duplicate":
            self.state_updates.append((number, state, "not_planned"))
            return
        self.state_updates.append((number, state, state_reason))

    def request_reviewers(self, pr_number: int, reviewers: list[str]) -> None:
        self.requested_reviewers.append((pr_number, list(reviewers)))


class LabelSyncTests(unittest.TestCase):
    def test_labels_json_valid_and_sync_plan(self) -> None:
        specs = sync_labels.load_label_specs(REPO_ROOT / ".github/labels.json")
        self.assertGreaterEqual(len(specs), 25)
        names = {s.name for s in specs}
        for required in (
            "bug",
            "enhancement",
            "compat",
            "needs-triage",
            "needs-more-info",
            "stale",
            "pinned",
            "area/health",
            "area/camera-recorder",
            "rom/coloros",
            "rom/hyperos",
            "size/XS",
            "size/XL",
        ):
            self.assertIn(required, names)

        existing = [
            {"name": "Bug", "color": "D73A4A", "description": "Old description"},
            {"name": "stale", "color": "cccccc", "description": "No recent activity / 长期无响应"},
            {"name": "custom-manual", "color": "112233", "description": "Keep by default"},
        ]
        plan = sync_labels.compute_sync_plan(specs, existing, prune=False)
        self.assertEqual(plan.to_delete, [])
        self.assertIn("stale", plan.unchanged)
        self.assertTrue(any(cur == "Bug" and sp.name == "bug" for cur, sp in plan.to_update))

        pruned_plan = sync_labels.compute_sync_plan(specs, existing, prune=True)
        self.assertEqual(pruned_plan.to_delete, ["custom-manual"])


class LanguageAndLabelInferenceTests(unittest.TestCase):
    def test_english_bug_in_bilingual_form_detected_as_en(self) -> None:
        body = """### WearBridge 版本 / WearBridge Version

v0.12.0-beta.1

### 手机型号与系统版本 / Phone Model & ROM Version

Pixel 9 Pro / Android 16

### 问题描述与复现步骤 / Description & Steps to Reproduce

SHM hook not working with European version of the app on the latest beta.

### 提交前确认 / Pre-submission Checklist

- [x] 已在 LSPosed 中勾选对应宿主应用包名，并重启了宿主应用或手机 / Enabled target host scopes in LSPosed and restarted host apps or device
"""
        self.assertEqual(
            repo_bot.detect_language("SHM hook not working with EU version", body),
            "en",
        )

    def test_chinese_bug_and_short_title_detected_as_zh(self) -> None:
        self.assertEqual(repo_bot.detect_language("Wearable 闪退", ""), "zh")
        self.assertEqual(
            repo_bot.detect_language("fix(apk): watch7plugin 缺少 BT 推送方法", "OnePlus 13"),
            "zh",
        )

    def test_coloros_issue_mentioning_mi_health_does_not_get_hyperos_label(self) -> None:
        body = """### 手机型号与系统版本 / Phone Model & ROM Version

OnePlus 13 / ColorOS 17 (Android 16)

### 问题描述与复现步骤 / Description & Steps to Reproduce

在 ColorOS 上没有安装小米运动健康，希望隐藏相关卡片并支持 ColorOS 录音机归档。
"""
        roms = repo_bot.infer_issue_roms("ColorOS 17 适配建议", body)
        self.assertEqual(roms, ["rom/coloros"])

    def test_free_text_mentioning_mi_health_does_not_trigger_hyperos(self) -> None:
        roms = repo_bot.infer_issue_roms(
            "Pixel 9 health sync question",
            "On Pixel 9 AOSP, 小米运动健康 is not installed so Health Connect would help.",
        )
        self.assertEqual(roms, ["rom/other"])

    def test_short_keyword_boundaries_prevent_false_positives(self) -> None:
        areas = repo_bot.infer_issue_areas(
            "Gradle build fails when requiring newer SDK",
            "GitHub Actions workflow failed during assembleDebug.",
        )
        self.assertIn("area/ci-build", areas)
        self.assertNotIn("area/ui", areas)

    def test_compat_form_dropdown_does_not_leak_other_roms(self) -> None:
        body = """### 适配类型 / Adaptation Type

手机 ROM 适配 (ColorOS / Pixel / OriginOS / Flyme 等)

### 手机型号与 ROM 版本 / Phone Model & ROM

vivo X200 Pro / OriginOS 5

### 现状、期望行为与诊断信息 / Current Behavior, Expected Behavior & Diagnostics

希望适配 OriginOS 后台保活跳转路径。
"""
        self.assertEqual(repo_bot.infer_issue_roms("OriginOS 5 保活适配", body), ["rom/other"])
        self.assertEqual(repo_bot.infer_issue_areas("OriginOS 5 保活适配", body), ["area/compat-platform"])


class IssueTriageWorkflowTests(unittest.TestCase):
    def test_bug_missing_logs_gets_needs_more_info_then_clears_on_edit(self) -> None:
        client = FakeGitHubClient()
        issue_missing_logs = {
            "number": 21,
            "title": "SHM hook not working on EU app",
            "body": """### WearBridge 版本 / WearBridge Version

v0.12.0-beta.1

### 手机型号与系统版本 / Phone Model & ROM Version

OnePlus 13 / ColorOS 16

### 手表型号与插件包名 / Watch Model & Plugin Package

com.samsung.wearable.watchuniteplugin (Galaxy Watch8 / Ultra)

### 涉及功能模块 / Affected Feature Area

三星生态解锁 (Wearable / SHM / SHealth / Pay)

### 问题描述与复现步骤 / Description & Steps to Reproduce

SHM still says region is unsupported after enabling the toggle and rebooting.

### LSPosed 日志或应用内诊断导出 / LSPosed Logs or Diagnostic Dump

_No response_
""",
            "user": {"login": "Dawid2849", "type": "User"},
            "author_association": "NONE",
            "labels": [{"name": "bug"}, {"name": "needs-triage"}],
        }

        repo_bot.handle_issue_triage(client, issue_missing_logs, action="opened")
        all_added = [lbl for _, batch in client.added_labels for lbl in batch]
        self.assertIn("area/unlock", all_added)
        self.assertNotIn("area/health", all_added)
        self.assertNotIn("area/compat-platform", all_added)
        self.assertIn("rom/coloros", all_added)
        self.assertIn("needs-more-info", all_added)
        self.assertEqual(len(client.comments[21]), 1)
        self.assertIn("Missing key details", client.comments[21][0]["body"])

        # User edits issue to add logs -> removes needs-more-info and updates same comment in-place
        issue_with_logs = dict(issue_missing_logs)
        issue_with_logs["labels"] = [
            {"name": "bug"},
            {"name": "needs-triage"},
            {"name": "area/unlock"},
            {"name": "rom/coloros"},
            {"name": "needs-more-info"},
        ]
        issue_with_logs["body"] = issue_missing_logs["body"].replace(
            "_No response_",
            "```\n[WearBridge] ShmRegionHook failed to match CSC method on 1.5.4\n```",
        )
        repo_bot.handle_issue_triage(client, issue_with_logs, action="edited")
        self.assertIn((21, "needs-more-info"), client.removed_labels)
        self.assertEqual(len(client.comments[21]), 1)
        self.assertIn("look present", client.comments[21][0]["body"])

    def test_author_reply_clears_needs_more_info(self) -> None:
        client = FakeGitHubClient()
        event = {
            "action": "created",
            "issue": {
                "number": 22,
                "title": "手表录音同步失败",
                "body": "没有日志",
                "user": {"login": "alice", "type": "User"},
                "labels": [{"name": "bug"}, {"name": "needs-more-info"}],
            },
            "comment": {
                "id": 501,
                "body": "补充 LSPosed 日志：[WearBridge] VoiceRecorderBridge error opening output dir",
                "user": {"login": "alice", "type": "User"},
                "author_association": "NONE",
            },
        }
        repo_bot.handle_issue_comment(client, event)
        self.assertIn((22, "needs-more-info"), client.removed_labels)
        self.assertIn((22, ["needs-triage"]), client.added_labels)
        self.assertIn((501, "eyes"), client.reactions)

    def test_maintainer_bug_skips_needs_more_info(self) -> None:
        client = FakeGitHubClient()
        issue = {
            "number": 23,
            "title": "fix(camera): track RFCOMM reconnect race",
            "body": "Internal tracking note.",
            "user": {"login": "799953468", "type": "User"},
            "author_association": "OWNER",
            "labels": [],
        }
        repo_bot.handle_issue_triage(client, issue, action="opened")
        all_added = [lbl for _, batch in client.added_labels for lbl in batch]
        self.assertIn("bug", all_added)
        self.assertIn("area/camera-recorder", all_added)
        self.assertNotIn("needs-more-info", all_added)
        self.assertNotIn("needs-triage", all_added)


class PullRequestBotTests(unittest.TestCase):
    def test_pr_triage_labels_size_reviewer_and_idempotent_update(self) -> None:
        files_small = [
            {
                "filename": "app/src/main/java/com/alfred/wearbridge/data/recorder/VoiceRecorderBridge.kt",
                "additions": 45,
                "deletions": 10,
            },
            {
                "filename": "app/src/main/resources/META-INF/xposed/scope.list",
                "additions": 1,
                "deletions": 0,
            },
            {
                "filename": "docs/screenshot.png",
                "additions": 5000,
                "deletions": 0,
            },
        ]
        client = FakeGitHubClient(pr_files={16: files_small})
        pr = {
            "number": 16,
            "title": "feat(coloros): losslessly remux watch .m4a recordings (#15)",
            "body": "Closes #15\n\nRemuxes m4a to ADTS aac for ColorOS.",
            "draft": False,
            "user": {"login": "Icarus-Alpha", "type": "User"},
            "labels": [],
            "requested_reviewers": [],
        }
        repo_bot.handle_pr_triage(client, pr, action="opened")

        added = [lbl for _, batch in client.added_labels for lbl in batch]
        self.assertIn("enhancement", added)
        self.assertIn("rom/coloros", added)
        self.assertIn("area/camera-recorder", added)
        self.assertIn("area/compat-platform", added)
        self.assertIn("size/S", added)  # PNG ignored -> 56 lines => size/S
        self.assertEqual(client.requested_reviewers, [(16, ["799953468"])])
        self.assertEqual(len(client.comments[16]), 1)
        self.assertIn("scope.list", client.comments[16][0]["body"])
        self.assertIn("#15", client.comments[16][0]["body"])

        # Synchronize with larger diff -> size/S removed, size/L added, same comment updated
        client.pr_files[16] = [
            {
                "filename": "app/src/main/java/com/alfred/wearbridge/data/recorder/VoiceRecorderBridge.kt",
                "additions": 420,
                "deletions": 30,
            },
            {
                "filename": "app/src/test/java/com/alfred/wearbridge/data/recorder/VoiceRecorderBridgeTest.kt",
                "additions": 100,
                "deletions": 0,
            },
        ]
        pr["labels"] = [{"name": lbl} for lbl in added]
        repo_bot.handle_pr_triage(client, pr, action="synchronize")
        self.assertIn((16, "size/S"), client.removed_labels)
        latest_added = client.added_labels[-1][1]
        self.assertIn("size/L", latest_added)
        self.assertEqual(len(client.comments[16]), 1)
        self.assertIn("size/L", client.comments[16][0]["body"])

    def test_pr_title_check_modes(self) -> None:
        buf = io.StringIO()
        with contextlib.redirect_stdout(buf):
            self.assertEqual(
                repo_bot.run_pr_title_check(
                    {"pull_request": {"title": "fix(apk): handle watch7plugin BT", "draft": False}}
                ),
                0,
            )
            self.assertEqual(
                repo_bot.run_pr_title_check({"pull_request": {"title": "Update stuff", "draft": False}}),
                1,
            )
            self.assertEqual(
                repo_bot.run_pr_title_check({"pull_request": {"title": "WIP: hacky draft", "draft": True}}),
                0,
            )
        output = buf.getvalue()
        self.assertIn("::error::", output)
        self.assertIn("::warning::", output)

    def test_workflow_run_fork_pr_apk_link_preservation_and_invalidation(self) -> None:
        head_sha = "a0f2daac3863d4d28b1519b30c048dbc4d7f6750"
        pr = {
            "number": 16,
            "state": "open",
            "title": "feat(coloros): losslessly remux watch .m4a recordings (#15)",
            "body": "Closes #15\n\n支持 ColorOS 录音机转文字",
            "draft": False,
            "user": {"login": "Icarus-Alpha", "type": "User"},
            "labels": [],
            "requested_reviewers": [],
            "head": {
                "ref": "feat/coloros-m4a-to-aac-adts",
                "sha": head_sha,
                "repo": {"owner": {"login": "Icarus-Alpha"}},
            },
        }
        files = [
            {
                "filename": "app/src/main/java/com/alfred/wearbridge/data/recorder/VoiceRecorderBridge.kt",
                "additions": 80,
                "deletions": 5,
            }
        ]
        client = FakeGitHubClient(
            pr_files={16: files},
            pulls={16: pr},
            run_artifacts={
                9001: [
                    {
                        "id": 777111,
                        "name": f"WearBridge-{head_sha}",
                        "size_in_bytes": 6501171,
                        "expired": False,
                    }
                ],
                9002: [
                    {
                        "id": 777222,
                        "name": f"reports-{head_sha}",
                        "size_in_bytes": 49152,
                        "expired": False,
                    }
                ],
            },
        )

        # 1. Fork PR workflow_run arrives BEFORE any summary comment exists (empty pull_requests[])
        wf_success = {
            "action": "completed",
            "workflow_run": {
                "id": 9001,
                "event": "pull_request",
                "conclusion": "success",
                "head_sha": head_sha,
                "head_branch": "feat/coloros-m4a-to-aac-adts",
                "head_repository": {"owner": {"login": "Icarus-Alpha"}},
                "html_url": "https://github.com/799953468/WearBrigde/actions/runs/9001",
                "pull_requests": [],
            },
        }
        repo_bot.dispatch_event(client, "workflow_run", wf_success)
        self.assertEqual(len(client.comments[16]), 1)
        body_after_ci = client.comments[16][0]["body"]
        self.assertIn(repo_bot.PR_SUMMARY_MARKER, body_after_ci)
        self.assertIn("https://github.com/799953468/WearBrigde/actions/runs/9001/artifacts/777111", body_after_ci)
        self.assertIn("6.2 MB", body_after_ci)

        # 2. PR title edited on SAME SHA -> preserves existing CI/APK download block
        pr["title"] = "feat(coloros): remux watch .m4a recordings to .aac (#15)"
        repo_bot.handle_pr_triage(client, pr, action="edited")
        self.assertEqual(len(client.comments[16]), 1)
        self.assertIn("artifacts/777111", client.comments[16][0]["body"])

        # 3. Failure run on SAME SHA updates CI block in-place with failure + reports link
        wf_fail = {
            "action": "completed",
            "workflow_run": {
                "id": 9002,
                "event": "pull_request",
                "conclusion": "failure",
                "head_sha": head_sha,
                "head_branch": "feat/coloros-m4a-to-aac-adts",
                "head_repository": {"owner": {"login": "Icarus-Alpha"}},
                "html_url": "https://github.com/799953468/WearBrigde/actions/runs/9002",
                "pull_requests": [],
            },
        }
        repo_bot.dispatch_event(client, "workflow_run", wf_fail)
        self.assertEqual(len(client.comments[16]), 1)
        self.assertIn("artifacts/777222", client.comments[16][0]["body"])
        self.assertNotIn("artifacts/777111", client.comments[16][0]["body"])

        # 4. New commit pushed (synchronize with new SHA) clears stale CI block
        pr["head"]["sha"] = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
        repo_bot.handle_pr_triage(client, pr, action="synchronize")
        self.assertEqual(len(client.comments[16]), 1)
        self.assertNotIn(repo_bot.CI_STATUS_START, client.comments[16][0]["body"])

    def test_workflow_run_ignores_push_and_cancelled_and_handles_docs_skip(self) -> None:
        sha = "1111222233334444555566667777888899990000"
        pr = {
            "number": 17,
            "state": "open",
            "title": "docs: update contributing guide",
            "body": "Docs only change",
            "draft": False,
            "user": {"login": "alice", "type": "User"},
            "labels": [],
            "requested_reviewers": [],
            "head": {"ref": "docs-update", "sha": sha, "repo": {"owner": {"login": "alice"}}},
        }
        client = FakeGitHubClient(
            pr_files={17: [{"filename": "CONTRIBUTING.md", "additions": 10, "deletions": 2}]},
            pulls={17: pr},
            run_artifacts={9100: []},
        )

        # Push event ignored
        repo_bot.dispatch_event(
            client,
            "workflow_run",
            {"action": "completed", "workflow_run": {"id": 9100, "event": "push", "conclusion": "success", "head_sha": sha}},
        )
        self.assertEqual(client.comments, {})

        # Cancelled PR run ignored
        repo_bot.dispatch_event(
            client,
            "workflow_run",
            {"action": "completed", "workflow_run": {"id": 9100, "event": "pull_request", "conclusion": "cancelled", "head_sha": sha}},
        )
        self.assertEqual(client.comments, {})

        # Success with no APK artifact renders skipped note cleanly
        repo_bot.dispatch_event(
            client,
            "workflow_run",
            {
                "action": "completed",
                "workflow_run": {
                    "id": 9100,
                    "event": "pull_request",
                    "conclusion": "success",
                    "head_sha": sha,
                    "head_branch": "docs-update",
                    "head_repository": {"owner": {"login": "alice"}},
                    "html_url": "https://github.com/799953468/WearBrigde/actions/runs/9100",
                    "pull_requests": [{"number": 17}],
                },
            },
        )
        self.assertEqual(len(client.comments[17]), 1)
        self.assertIn("APK build skipped", client.comments[17][0]["body"])


class SlashCommandTests(unittest.TestCase):
    def test_parse_ignores_code_blocks_and_quotes(self) -> None:
        body = """
> /close
```
/wontfix fake
```
/needs-info 请附带 DexKit 日志
/label "good first issue" area/compat-platform
"""
        cmds = repo_bot.parse_slash_commands(body)
        self.assertEqual(
            cmds,
            [
                repo_bot.SlashCommand("needs-info", "请附带 DexKit 日志"),
                repo_bot.SlashCommand("label", '"good first issue" area/compat-platform'),
            ],
        )

    def test_non_maintainer_slash_command_ignored(self) -> None:
        client = FakeGitHubClient()
        event = {
            "action": "created",
            "issue": {
                "number": 30,
                "title": "Some issue",
                "body": "body",
                "user": {"login": "outsider", "type": "User"},
                "labels": [],
            },
            "comment": {
                "id": 700,
                "body": "/wontfix nope",
                "user": {"login": "outsider", "type": "User"},
                "author_association": "NONE",
            },
        }
        repo_bot.handle_issue_comment(client, event)
        self.assertEqual(client.added_labels, [])
        self.assertEqual(client.state_updates, [])
        self.assertEqual(client.reactions, [])

    def test_maintainer_duplicate_and_label_validation(self) -> None:
        client = FakeGitHubClient(reject_duplicate_reason=True)
        dup_event = {
            "action": "created",
            "issue": {
                "number": 31,
                "title": "重复的适配请求",
                "body": "想要支持 watch7",
                "user": {"login": "user1", "type": "User"},
                "labels": [{"name": "needs-triage"}],
            },
            "comment": {
                "id": 701,
                "body": "/duplicate #11",
                "user": {"login": "799953468", "type": "User"},
                "author_association": "OWNER",
            },
        }
        repo_bot.handle_issue_comment(client, dup_event)
        self.assertIn((31, ["duplicate"]), client.added_labels)
        self.assertIn((31, "needs-triage"), client.removed_labels)
        self.assertIn((31, "closed", "not_planned"), client.state_updates)
        self.assertIn("#11", client.comments[31][0]["body"])
        self.assertIn((701, "rocket"), client.reactions)

        label_event = {
            "action": "created",
            "issue": {
                "number": 32,
                "title": "Add test",
                "body": "English issue",
                "user": {"login": "user2", "type": "User"},
                "labels": [{"name": "needs-triage"}],
            },
            "comment": {
                "id": 702,
                "body": '/label "Good First Issue", bug, typo-label',
                "user": {"login": "799953468", "type": "User"},
                "author_association": "OWNER",
            },
        }
        repo_bot.handle_issue_comment(client, label_event)
        self.assertIn((32, ["good first issue", "bug"]), client.added_labels)
        self.assertIn((32, "needs-triage"), client.removed_labels)
        self.assertIn("typo-label", client.comments[32][0]["body"])
        self.assertIn((702, "rocket"), client.reactions)

    def test_maintainer_lifecycle_and_triage_commands(self) -> None:
        issue_obj = {
            "number": 35,
            "title": "feat(health): export skin temperature trend",
            "body": "Please add trend export",
            "user": {"login": "contrib", "type": "User"},
            "author_association": "NONE",
            "labels": [],
        }
        client = FakeGitHubClient(issues={35: issue_obj})

        def send_cmd(cid: int, text: str) -> None:
            repo_bot.handle_issue_comment(
                client,
                {
                    "action": "created",
                    "issue": issue_obj,
                    "comment": {
                        "id": cid,
                        "body": text,
                        "user": {"login": "799953468", "type": "User"},
                        "author_association": "OWNER",
                    },
                },
            )

        send_cmd(801, "/pin\n/unlabel stale\n/triage\n/help")
        self.assertIn((35, ["pinned"]), client.added_labels)
        self.assertIn((35, "stale"), client.removed_labels)
        self.assertTrue(any("WearBridge Maintainer Bot Commands" in c["body"] for c in client.comments[35]))
        self.assertTrue(any(repo_bot.ISSUE_TRIAGE_MARKER in c["body"] for c in client.comments[35]))

        send_cmd(802, "/unpin\n/wontfix Out of scope\n/reopen\n/close completed Fixed in v0.12")
        self.assertIn((35, "pinned"), client.removed_labels)
        self.assertIn((35, ["wontfix"]), client.added_labels)
        self.assertIn((35, "closed", "not_planned"), client.state_updates)
        self.assertIn((35, "open", None), client.state_updates)
        self.assertIn((35, "closed", "completed"), client.state_updates)

    def test_maintainer_merge_command_gates_and_executes(self) -> None:
        sha = "a0f2daac3863d4d28b1519b30c048dbc4d7f6750"
        pr_obj = {
            "number": 16,
            "state": "open",
            "merged": False,
            "draft": False,
            "mergeable": True,
            "mergeable_state": "clean",
            "title": "feat(coloros): remux watch .m4a recordings to .aac (#15)",
            "body": "Closes #15",
            "user": {"login": "Icarus-Alpha", "type": "User"},
            "head": {"sha": sha},
        }
        client = FakeGitHubClient(
            pulls={16: pr_obj},
            commit_check_runs={
                sha: [
                    {"name": "Test & build", "status": "completed", "conclusion": "failure"},
                    {"name": "Maintainer Commands", "status": "in_progress", "conclusion": None},
                ]
            },
        )
        issue_payload = {
            "number": 16,
            "title": pr_obj["title"],
            "body": pr_obj["body"],
            "user": pr_obj["user"],
            "labels": [],
            "pull_request": {"url": "https://api.github.com/repos/799953468/WearBrigde/pulls/16"},
        }

        def send_merge(cid: int, body: str, assoc: str = "OWNER") -> None:
            repo_bot.handle_issue_comment(
                client,
                {
                    "action": "created",
                    "issue": issue_payload,
                    "comment": {
                        "id": cid,
                        "body": body,
                        "user": {"login": "799953468", "type": "User"},
                        "author_association": assoc,
                    },
                },
            )

        # Non-maintainer ignored
        send_merge(900, "/merge", assoc="NONE")
        self.assertEqual(client.merged_prs, [])
        self.assertEqual(client.reactions, [])

        # Failing CI blocks merge
        send_merge(901, "/merge")
        self.assertEqual(client.merged_prs, [])
        self.assertIn((901, "confused"), client.reactions)
        self.assertIn("Test & build", client.comments[16][-1]["body"])

        # Passing CI allows merge (and ignores self-check Maintainer Commands in_progress)
        client.commit_check_runs[sha] = [
            {"name": "Test & build", "status": "completed", "conclusion": "success"},
            {"name": "Bot & Config Tests", "status": "completed", "conclusion": "success"},
            {"name": "PR Title Check (Conventional Commits)", "status": "completed", "conclusion": "success"},
            {"name": "Maintainer Commands", "status": "in_progress", "conclusion": None},
        ]
        send_merge(902, "/merge squash")
        self.assertEqual(client.merged_prs, [(16, sha, "squash")])
        self.assertIn((902, "rocket"), client.reactions)
        self.assertIn("deadbee", client.comments[16][-1]["body"])

    def test_maintainer_merge_refuses_when_required_checks_missing_and_allows_skipped(self) -> None:
        sha = "b1c2d3e4f5a60718293a4b5c6d7e8f9012345678"
        pr_en = {
            "number": 24,
            "state": "open",
            "merged": False,
            "draft": False,
            "mergeable": True,
            "mergeable_state": "clean",
            "title": "docs(readme): clarify watchlink setup",
            "body": "English documentation update.",
            "user": {"login": "contrib", "type": "User"},
            "head": {"sha": sha},
        }
        pr_zh = {
            "number": 25,
            "state": "open",
            "merged": False,
            "draft": False,
            "mergeable": True,
            "mergeable_state": "clean",
            "title": "docs(readme): 补充 WatchLink 说明",
            "body": "中文文档更新。",
            "user": {"login": "contrib", "type": "User"},
            "head": {"sha": sha},
        }
        client = FakeGitHubClient(
            pulls={24: pr_en, 25: pr_zh},
            commit_check_runs={
                sha: [
                    {"name": "PR Title Check (Conventional Commits)", "status": "completed", "conclusion": "success"},
                    {"name": "Maintainer Commands", "status": "in_progress", "conclusion": None},
                ]
            },
        )

        def send_merge(pr_obj: dict[str, Any], cid: int) -> None:
            repo_bot.handle_issue_comment(
                client,
                {
                    "action": "created",
                    "issue": {
                        "number": pr_obj["number"],
                        "title": pr_obj["title"],
                        "body": pr_obj["body"],
                        "user": pr_obj["user"],
                        "labels": [],
                        "pull_request": {
                            "url": f"https://api.github.com/repos/799953468/WearBrigde/pulls/{pr_obj['number']}"
                        },
                    },
                    "comment": {
                        "id": cid,
                        "body": "/merge",
                        "user": {"login": "799953468", "type": "User"},
                        "author_association": "OWNER",
                    },
                },
            )

        # (a) Only PR Title Check completed; Test & build and Bot & Config Tests not registered yet
        send_merge(pr_en, 910)
        self.assertEqual(client.merged_prs, [])
        self.assertIn((910, "confused"), client.reactions)
        en_msg = client.comments[24][-1]["body"]
        self.assertIn("Missing required CI check", en_msg)
        self.assertIn("Test & build", en_msg)
        self.assertIn("Bot & Config Tests", en_msg)

        send_merge(pr_zh, 911)
        self.assertEqual(client.merged_prs, [])
        self.assertIn((911, "confused"), client.reactions)
        zh_msg = client.comments[25][-1]["body"]
        self.assertIn("缺少必需的 CI 检查项", zh_msg)
        self.assertIn("Test & build", zh_msg)
        self.assertIn("Bot & Config Tests", zh_msg)

        # (b) All required checks registered and completed (green or skipped) -> merge succeeds
        client.commit_check_runs[sha] = [
            {"name": "PR Title Check (Conventional Commits)", "status": "completed", "conclusion": "success"},
            {"name": "Bot & Config Tests", "status": "completed", "conclusion": "success"},
            {"name": "Test & build", "status": "completed", "conclusion": "skipped"},
            {"name": "Maintainer Commands", "status": "in_progress", "conclusion": None},
        ]
        send_merge(pr_en, 912)
        self.assertEqual(client.merged_prs, [(24, sha, "squash")])
        self.assertIn((912, "rocket"), client.reactions)

    def test_bot_comment_never_triggers_loop(self) -> None:
        client = FakeGitHubClient()
        event = {
            "action": "created",
            "issue": {
                "number": 33,
                "title": "Test",
                "body": "Body",
                "user": {"login": "user1", "type": "User"},
                "labels": [{"name": "needs-more-info"}],
            },
            "comment": {
                "id": 703,
                "body": "/close\nSome automated bot message with enough text",
                "user": {"login": "github-actions[bot]", "type": "Bot"},
                "author_association": "OWNER",
            },
        }
        repo_bot.handle_issue_comment(client, event)
        self.assertEqual(client.state_updates, [])
        self.assertEqual(client.removed_labels, [])


class WorkflowSecurityAndFormatTests(unittest.TestCase):
    def test_issue_pr_bot_workflow_fork_safety(self) -> None:
        wf_raw = (REPO_ROOT / ".github/workflows/issue-pr-bot.yml").read_text(encoding="utf-8")
        wf = "\n".join(line for line in wf_raw.splitlines() if not line.lstrip().startswith("#"))
        # Avoid pull_request_target (blocked by GitHub's default public-repo policy); use workflow_run instead
        self.assertNotIn("pull_request_target:", wf)
        self.assertIn("workflow_run:", wf)
        self.assertNotIn("pull_request.head", wf)
        # Only the issue_comment commands job may hold contents: write
        triage_part, commands_part = wf.split("  commands:", 1)
        self.assertNotIn("contents: write", triage_part)
        self.assertIn("contents: write", commands_part)
        # Must never shell-interpolate untrusted user strings
        for forbidden in (
            "github.event.issue.title",
            "github.event.issue.body",
            "github.event.pull_request.title",
            "github.event.pull_request.body",
            "github.event.comment.body",
        ):
            self.assertNotIn(forbidden, wf)

        title_wf = (REPO_ROOT / ".github/workflows/pr-title-check.yml").read_text(encoding="utf-8")
        self.assertIn("permissions: {}", title_wf)
        self.assertIn("pull_request:", title_wf)
        self.assertNotIn("pull_request_target:", title_wf)

    def test_workflow_run_pr_title_check_triages_even_on_bad_title(self) -> None:
        sha = "ccccdddd11112222333344445555666677778888"
        pr = {
            "number": 40,
            "state": "open",
            "title": "Bad non-conventional title",
            "body": "Body text",
            "draft": False,
            "user": {"login": "contrib", "type": "User"},
            "labels": [],
            "requested_reviewers": [],
            "head": {"ref": "patch-1", "sha": sha, "repo": {"owner": {"login": "contrib"}}},
        }
        client = FakeGitHubClient(
            pr_files={40: [{"filename": "README.md", "additions": 5, "deletions": 1}]},
            pulls={40: pr},
        )
        repo_bot.dispatch_event(
            client,
            "workflow_run",
            {
                "action": "completed",
                "workflow_run": {
                    "id": 9999,
                    "name": "PR Title Check",
                    "event": "pull_request",
                    "conclusion": "failure",
                    "head_sha": sha,
                    "head_branch": "patch-1",
                    "head_repository": {"owner": {"login": "contrib"}},
                    "pull_requests": [],
                },
            },
        )
        self.assertEqual(len(client.comments[40]), 1)
        self.assertIn("Please use `type(scope): summary`", client.comments[40][0]["body"])
        self.assertNotIn(repo_bot.CI_STATUS_START, client.comments[40][0]["body"])

    def test_yaml_files_parse_cleanly_if_pyyaml_available(self) -> None:
        try:
            import yaml  # type: ignore
        except ImportError:
            self.skipTest("PyYAML not installed in local Python")

        yaml_paths = [
            *sorted((REPO_ROOT / ".github").glob("*.yml")),
            *sorted((REPO_ROOT / ".github/ISSUE_TEMPLATE").glob("*.yml")),
            *sorted((REPO_ROOT / ".github/workflows").glob("*.yml")),
        ]
        for path in yaml_paths:
            with self.subTest(path=path.name):
                parsed = yaml.safe_load(path.read_text(encoding="utf-8"))
                self.assertIsInstance(parsed, dict)

    def test_governance_and_release_files_exist(self) -> None:
        for rel in (
            ".github/release.yml",
            ".github/dependabot.yml",
            ".github/CODEOWNERS",
            "SECURITY.md",
            "CONTRIBUTING.md",
        ):
            path = REPO_ROOT / rel
            self.assertTrue(path.is_file(), f"Missing {rel}")
            self.assertGreater(path.stat().st_size, 10, f"Empty {rel}")
        ci_text = (REPO_ROOT / ".github/workflows/ci.yml").read_text(encoding="utf-8")
        self.assertIn("bot-tests:", ci_text)
        self.assertIn("Detect Android build scope", ci_text)

    def test_cli_check_pr_title_entrypoint(self) -> None:
        payload = {"pull_request": {"title": "docs(bot): add automation guide", "draft": False}}
        with tempfile.NamedTemporaryFile("w", suffix=".json", delete=False, encoding="utf-8") as tmp:
            json.dump(payload, tmp)
            tmp_path = Path(tmp.name)
        try:
            with contextlib.redirect_stdout(io.StringIO()):
                rc = repo_bot.main(["--check-pr-title", "--event-path", str(tmp_path)])
            self.assertEqual(rc, 0)
        finally:
            tmp_path.unlink(missing_ok=True)


if __name__ == "__main__":
    unittest.main()
