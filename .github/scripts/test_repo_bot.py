#!/usr/bin/env python3
"""Unit tests for WearBridge GitHub automation scripts (repo_bot.py & sync_labels.py)."""

from __future__ import annotations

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
        reject_duplicate_reason: bool = False,
    ) -> None:
        super().__init__(repo=repo, token="fake-token")
        self.repo_labels = repo_labels or [
            spec.name for spec in sync_labels.load_label_specs(REPO_ROOT / ".github/labels.json")
        ]
        self.pr_files = pr_files or {}
        self.issues = issues or {}
        self.pulls = pulls or {}
        self.reject_duplicate_reason = reject_duplicate_reason

        self.added_labels: list[tuple[int, list[str]]] = []
        self.removed_labels: list[tuple[int, str]] = []
        self.comments: dict[int, list[dict[str, Any]]] = {}
        self.reactions: list[tuple[int, str]] = []
        self.state_updates: list[tuple[int, str, str | None]] = []
        self.requested_reviewers: list[tuple[int, list[str]]] = []
        self._next_comment_id = 100

    def get_repo_labels_map(self) -> dict[str, str]:
        return {name.casefold(): name for name in self.repo_labels}

    def get_issue(self, number: int) -> dict[str, Any]:
        return self.issues[number]

    def get_pull(self, number: int) -> dict[str, Any]:
        return self.pulls[number]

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
        self.assertEqual(
            repo_bot.run_pr_title_check({"pull_request": {"title": "fix(apk): handle watch7plugin BT", "draft": False}}),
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
        wf = (REPO_ROOT / ".github/workflows/issue-pr-bot.yml").read_text(encoding="utf-8")
        self.assertIn("pull_request_target:", wf)
        # Must checkout default_branch, never PR head
        self.assertNotIn("pull_request.head", wf)
        # Must never shell-interpolate untrusted user strings
        for forbidden in (
            "github.event.issue.title",
            "github.event.issue.body",
            "github.event.pull_request.title",
            "github.event.pull_request.body",
            "github.event.comment.body",
        ):
            self.assertNotIn(forbidden, wf)

    def test_yaml_files_parse_cleanly_if_pyyaml_available(self) -> None:
        try:
            import yaml  # type: ignore
        except ImportError:
            self.skipTest("PyYAML not installed in local Python")

        yaml_paths = [
            *sorted((REPO_ROOT / ".github/ISSUE_TEMPLATE").glob("*.yml")),
            REPO_ROOT / ".github/workflows/issue-pr-bot.yml",
            REPO_ROOT / ".github/workflows/sync-labels.yml",
            REPO_ROOT / ".github/workflows/stale.yml",
        ]
        for path in yaml_paths:
            with self.subTest(path=path.name):
                parsed = yaml.safe_load(path.read_text(encoding="utf-8"))
                self.assertIsInstance(parsed, dict)

    def test_cli_check_pr_title_entrypoint(self) -> None:
        payload = {"pull_request": {"title": "docs(bot): add automation guide", "draft": False}}
        with tempfile.NamedTemporaryFile("w", suffix=".json", delete=False, encoding="utf-8") as tmp:
            json.dump(payload, tmp)
            tmp_path = Path(tmp.name)
        try:
            rc = repo_bot.main(["--check-pr-title", "--event-path", str(tmp_path)])
            self.assertEqual(rc, 0)
        finally:
            tmp_path.unlink(missing_ok=True)


if __name__ == "__main__":
    unittest.main()
