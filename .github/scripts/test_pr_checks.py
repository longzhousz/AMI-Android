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
        with tempfile.TemporaryDirectory() as directory:
            output = Path(directory) / "output"
            with patch.dict(os.environ, GITHUB_EVENT_NAME="push", GITHUB_REF="refs/heads/main",
                            GITHUB_SHA=MERGE, GITHUB_REPOSITORY=REPO, GITHUB_OUTPUT=str(output),
                            GITHUB_STEP_SUMMARY=str(Path(directory) / "summary")), \
                    patch("subprocess.check_output", return_value=TREE), \
                    patch.object(pr_checks, "api", side_effect=subprocess.TimeoutExpired("gh", 10)):
                pr_checks.main("android")
            self.assertFalse(output.exists())


if __name__ == "__main__":
    unittest.main()
