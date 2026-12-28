"""Exercise GitHub metadata checks without downloading any artifacts."""
import os
import subprocess
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

import pr_checks

REPO = "owner/ami"
MERGE = "a" * 40
HEAD = "b" * 40
TESTED = "c" * 40
TREE = "d" * 40


def records(platform):
    repo = {"full_name": REPO}
    pr = {"number": 12, "merged_at": "now", "merge_commit_sha": MERGE,
          "base": {"ref": "main", "repo": repo}, "head": {"sha": HEAD, "repo": repo}}
    run = {"id": 123, "run_attempt": 2, "event": "pull_request", "head_sha": HEAD,
           "path": f".github/workflows/{platform}.yml", "head_repository": repo,
           "status": "completed", "conclusion": "success"}
    steps = [f"Checkout PR 12 into main at {TESTED}"]
    if platform == "windows":
        steps.extend(pr_checks.WINDOWS_TESTS)
    jobs = [{"name": name, "conclusion": "success",
             "steps": [{"name": step, "conclusion": "success"} for step in steps]}
            for name in pr_checks.REQUIRED[platform]]
    tested = {"tree": {"sha": TREE}, "parents": [{"sha": "base"}, {"sha": HEAD}]}
    return [[pr], {"workflow_runs": [run]}, {"jobs": jobs}, tested]


class ReuseChecks(unittest.TestCase):
    def check(self, platform, responses):
        with patch.object(pr_checks, "api", side_effect=responses) as api:
            proof = pr_checks.verified_run(REPO, MERGE, TREE, platform)
            if proof:
                self.assertIn("/attempts/2/jobs", api.call_args_list[2].args[0])
                self.assertTrue(api.call_args.args[0].endswith("/git/commits/" + TESTED))
            return proof

    def test_identical_tree_with_different_commits(self):
        for platform in ("android", "windows"):
            self.assertEqual(self.check(platform, records(platform)), (12, 123, 2))

    def test_direct_push_changed_tree_wrong_pr_or_incomplete_checks(self):
        for field in ("direct", "fork", "other_merge", "newer_failure", "wrong_head", "tree",
                      "parent", "wrong_pr", "skipped", "missing"):
            with self.subTest(field=field):
                prs, runs, jobs, tested = data = records("android")
                run = runs["workflow_runs"][0]
                build = next(job for job in jobs["jobs"] if job["name"] == "build")
                if field == "direct":
                    prs.clear()
                elif field == "fork":
                    prs[0]["head"]["repo"] = {"full_name": "other/ami"}
                elif field == "other_merge":
                    prs[0]["merge_commit_sha"] = HEAD
                elif field == "newer_failure":
                    runs["workflow_runs"].insert(0, dict(run, conclusion="failure"))
                elif field == "wrong_head":
                    run["head_sha"] = TESTED
                elif field == "tree":
                    tested["tree"]["sha"] = "changed"
                elif field == "parent":
                    tested["parents"][1]["sha"] = MERGE
                elif field == "wrong_pr":
                    build["steps"][0]["name"] = f"Checkout PR 13 into main at {TESTED}"
                elif field == "skipped":
                    next(j for j in jobs["jobs"] if "API 33" in j["name"])["conclusion"] = "skipped"
                elif field == "missing":
                    jobs["jobs"].remove(build)
                self.assertIsNone(self.check("android", data))

    def test_windows_requires_actual_tests(self):
        data = records("windows")
        data[2]["jobs"][0]["steps"][1]["conclusion"] = "skipped"
        self.assertIsNone(self.check("windows", data))

    def test_api_failure_keeps_checks_enabled(self):
        for ref in ("refs/heads/main", "refs/tags/android-v1.2.3"):
            with self.subTest(ref=ref), tempfile.TemporaryDirectory() as directory:
                output = Path(directory) / "output"
                with patch.dict(os.environ, GITHUB_EVENT_NAME="push", GITHUB_REF=ref, DEVICE_TEST_SHARDS="7",
                                GITHUB_SHA=MERGE, GITHUB_REPOSITORY=REPO, GITHUB_OUTPUT=str(output),
                                GITHUB_STEP_SUMMARY=str(Path(directory) / "summary")), \
                        patch("subprocess.check_output", return_value=TREE), \
                        patch.object(pr_checks, "api", side_effect=subprocess.TimeoutExpired("gh", 10)):
                    pr_checks.main("android")
                self.assertFalse(output.exists())


class ReleaseChecks(unittest.TestCase):
    def setUp(self):
        self.run_info = {"id": 42, "run_attempt": 2, "event": "workflow_dispatch", "head_sha": MERGE,
                         "path": ".github/workflows/android.yml", "head_repository": {"full_name": REPO},
                         "head_branch": "main", "status": "completed", "conclusion": "success"}
        names = ["plan", "windows-bridge", "build"]
        for level in ("33", "37.0"):
            names.extend([f"Device coverage (API {level})", f"preview-smoke ({level})"])
            names.extend(f"Device tests (API {level}, shard {i})" for i in range(7))
        self.jobs = [{"name": name, "conclusion": "success"} for name in names]
        self.jobs[2]["steps"] = [
            {"name": "Full checks and optimized builds", "conclusion": "success"},
            {"name": "Build and exercise the ADK assistant runtime", "conclusion": "success"},
        ]

    def test_manual_release_never_reuses_checks(self):
        with patch.dict(os.environ, GITHUB_EVENT_NAME="workflow_dispatch", GITHUB_REF="refs/heads/main"), \
                patch.object(pr_checks, "api") as api:
            pr_checks.main("android")
            api.assert_not_called()

    def test_tag_reuses_latest_full_attempt(self):
        data = [{"workflow_runs": [self.run_info]}, {"jobs": self.jobs}]
        with tempfile.TemporaryDirectory() as directory:
            output, summary = Path(directory) / "output", Path(directory) / "summary"
            with patch.dict(os.environ, GITHUB_EVENT_NAME="push", GITHUB_REF="refs/tags/android-v1.2.3",
                            GITHUB_SHA=MERGE, GITHUB_REPOSITORY=REPO, DEVICE_TEST_SHARDS="7",
                            GITHUB_OUTPUT=str(output), GITHUB_STEP_SUMMARY=str(summary)), \
                    patch.object(pr_checks, "api", side_effect=data) as api:
                pr_checks.main("android")
            self.assertEqual(output.read_text().strip(), "reuse=true")
            self.assertIn("/runs/42/attempts/2", summary.read_text())
            query = api.call_args_list[0].args[0]
            for param in ("event=workflow_dispatch", "branch=main", "head_sha=" + MERGE):
                self.assertIn(param, query)
            self.assertIn("/attempts/2/jobs", api.call_args.args[0])

    def test_wrong_source_and_newer_failure_prevent_reuse(self):
        for change in ({"head_sha": HEAD}, {"head_branch": "other"}, {"event": "push"},
                       {"path": ".github/workflows/windows.yml"}, {"head_repository": {"full_name": "fork/ami"}},
                       {"status": "in_progress"}, {"conclusion": "failure"}):
            runs = [dict(self.run_info, **change), self.run_info]
            with self.subTest(change=change), patch.object(pr_checks, "api", return_value={"workflow_runs": runs}):
                self.assertIsNone(pr_checks.verified_release(REPO, MERGE, 7))

    def test_partial_dispatch_cannot_replace_full_checks(self):
        for required in self.jobs + self.jobs[2]["steps"]:
            with self.subTest(name=required["name"]), patch.dict(required, conclusion="skipped"), \
                    patch.object(pr_checks, "api", side_effect=[{"workflow_runs": [self.run_info]}, {"jobs": self.jobs}]):
                self.assertIsNone(pr_checks.verified_release(REPO, MERGE, 7))


if __name__ == "__main__":
    unittest.main()
