"""Offline tests for release and administration safeguards. No credentials or network."""
from contextlib import redirect_stdout
from io import StringIO
import json
from pathlib import Path
import sys
import unittest
from unittest.mock import patch

import github_ops as ops
import release_draft as draft


class ReleaseChecks(unittest.TestCase):
    gradle = "versionName '1.2.3'\nversionCode 42"
    section = f"## [1.2.3](https://github.com/{ops.REPO}/releases/tag/v1.2.3) · date\n\n### 分类\n- 本次修正\n"

    def test_notes_exclude_unreleased_and_history(self):
        log = "## 未发布\n- 尚未发布\n" + self.section + "\n## [1.2.2](link)\n- 旧版本"
        self.assertEqual(("42", False, "### 分类\n- 本次修正"), draft.notes_for("v1.2.3", self.gradle, log))
        rc = self.section.replace("1.2.3", "1.2.3-rc.2")
        self.assertTrue(draft.notes_for("v1.2.3-rc.2", self.gradle, rc)[1])

    def test_invalid_versions_and_ambiguous_notes_fail_closed(self):
        for tag in ("v1.2", "v1.2.3-rc.0", "v1.2.3\n", "v1.2.3;echo", "v1.2.4", "--help"):
            with self.subTest(tag=tag), self.assertRaises(ValueError):
                draft.notes_for(tag, self.gradle, self.section)
        for log in ("", self.section * 2, self.section.splitlines()[0]):
            with self.assertRaises(ValueError):
                draft.notes_for("v1.2.3", self.gradle, log)
        with self.assertRaises(ValueError):
            draft.notes_for("v1.2.3", self.gradle * 2, self.section)
        with self.assertRaises(ValueError):
            draft.notes_for("v1.2.3", self.gradle + "\n" + self.gradle, self.section)

    def test_only_latest_success_for_same_main_commit_counts(self):
        ok = dict(head_sha="abc", head_branch="main", event="push", id=3,
                  head_repository={"full_name": ops.REPO}, status="completed", conclusion="success")
        for change in (dict(head_sha="other"), dict(head_branch="temp"), dict(event="pull_request"),
                       dict(head_repository=None), dict(head_repository={"full_name": "fork/test"})):
            with self.subTest(change=change), self.assertRaises(ValueError):
                draft.select_run([{**ok, **change}], "abc")
        for change in (dict(status="in_progress"), dict(conclusion="failure"), dict(conclusion="cancelled")):
            with self.subTest(change=change), self.assertRaises(ValueError):
                draft.select_run([{**ok, "id": 4, **change}, ok], "abc")
        self.assertEqual(5, draft.select_run([ok, {**ok, "event": "workflow_dispatch", "id": 5}], "abc"))

    def test_wrong_package_or_debug_build_is_rejected(self):
        with patch.object(draft, "Path") as paths, patch.dict(draft.os.environ, ANDROID_HOME="/sdk"):
            paths.return_value.__truediv__.return_value.glob.return_value = ["aapt"]
            apk = paths.return_value
            apk.name = draft.APK
            apk.is_symlink.return_value = False
            expected = "package: name='lab.ns2.browser' versionCode='42' versionName='1.2.3'"
            for text in (expected.replace("42", "43"), expected.replace("ns2", "other"),
                         expected + "\napplication-debuggable"):
                with patch.object(draft.subprocess, "check_output", return_value=text), self.assertRaises(ValueError):
                    draft.verify_apk(apk, "1.2.3", "42")


class RepositoryChecks(unittest.TestCase):
    def test_plans_are_offline_and_wrong_destination_is_rejected(self):
        with patch.object(ops, "gh") as gh, patch.object(ops.subprocess, "check_output") as git:
            for command in (["labels"], ["project"], ["milestone", "--version", "v1.2.3"]):
                with patch.object(sys, "argv", ["ops", *command]), redirect_stdout(StringIO()):
                    ops.main()
            with patch.object(sys, "argv", ["ops", "labels", "--apply", "someone/else"]), self.assertRaises(SystemExit):
                with patch.object(sys, "stderr", StringIO()):
                    ops.main()
            gh.assert_not_called()
            git.assert_not_called()

    def test_apply_is_additive_and_respects_closed_milestones(self):
        repo = {"full_name": ops.REPO, "permissions": {"admin": True}}
        existing = [{"name": key.upper()} for key in ops.LABELS if key != "P1"]
        with patch.object(ops, "gh", return_value=repo), patch.object(ops, "create") as create, \
                patch.object(ops.subprocess, "check_output", return_value=f"https://github.com/{ops.REPO}.git"), \
                patch.dict(ops.os.environ, GH_HOST="github.com"), redirect_stdout(StringIO()):
            with patch.object(sys, "argv", ["ops", "labels", "--apply", ops.REPO]), \
                    patch.object(ops, "rows", return_value=existing):
                ops.main()
            self.assertEqual(1, create.call_count)
            self.assertEqual("P1", create.call_args.kwargs["name"])
            with patch.object(sys, "argv", ["ops", "milestone", "--version", "v1.2.3", "--apply", ops.REPO]), \
                    patch.object(ops, "rows", return_value=[{"title": "1.2.3", "state": "closed"}]):
                ops.main()
            self.assertEqual(1, create.call_count)

    def test_existing_board_is_never_reconfigured(self):
        listing = {"projects": [{"title": ops.TITLE}], "totalCount": 1}
        with patch.object(ops, "gh", return_value=listing) as client, self.assertRaises(SystemExit):
            ops.create_project()
        self.assertEqual(1, client.call_count)

    def test_new_board_preserves_ids_for_default_automation(self):
        options = [{"name": name, "id": str(i)} for i, name in enumerate(["Todo", "In Progress", "Done"])]
        fields = {"fields": [{"name": "Status", "id": "status", "options": options}]}
        answers = [{"projects": [], "totalCount": 0}, {"number": 9}, fields, {}, {}]
        with patch.object(ops, "gh", side_effect=answers) as client, patch.object(ops.subprocess, "run") as link, \
                redirect_stdout(StringIO()):
            ops.create_project()
        update = client.call_args_list[3].kwargs["data"]["variables"]["input"]["singleSelectOptions"]
        self.assertEqual(ops.STATUS, [o["name"] for o in update])
        self.assertEqual(["0", "1", "2"], [update[i]["id"] for i in (1, 2, 5)])
        self.assertIn(ops.REPO, link.call_args.args[0])

    def test_counts_apks_without_drafts_source_or_hashes(self):
        assets = [{"name": name, "download_count": n} for name, n in
                  [("PaperFerry-v1.2.3.apk", 3), ("archive-1.apk", 2), ("source.zip", 99), ("SHA256SUMS.txt", 9)]]
        item = dict(tag_name="v1.2.3", assets=assets, draft=False, prerelease=False)
        with redirect_stdout(StringIO()) as output:
            ops.print_downloads([item, dict(item, draft=True)])
        self.assertIn("v1.2.3\t3\t2\t正式", output.getvalue())
        self.assertTrue(output.getvalue().strip().endswith(" 5"))

    def test_ruleset_is_staged_and_has_no_second_reviewer_requirement(self):
        root = Path(__file__).absolute().parents[1]
        spec = json.loads((root / ".github/main-ruleset.json").read_text(encoding="utf-8"))
        self.assertEqual("disabled", spec["enforcement"])
        rules = {r["type"]: r.get("parameters") for r in spec["rules"]}
        self.assertIn("deletion", rules)
        self.assertIn("non_fast_forward", rules)
        self.assertEqual(0, rules["pull_request"]["required_approving_review_count"])
        checks = rules["required_status_checks"]["required_status_checks"]
        self.assertEqual([{"context": "verify", "integration_id": 15368}], checks)


if __name__ == "__main__":
    unittest.main()
