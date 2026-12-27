"""Reuse only successful checks of the same Git tree. Never consume PR artifacts."""
import json
import os
import re
import subprocess
import sys
from pathlib import Path

REQUIRED = {
    "android": {"plan", "windows-bridge", "build", "lint", "device-apks",
                "Device tests (API 33, core)", "Device tests (API 37.0, core)"},
    "windows": {"desktop"},
}
WINDOWS_TESTS = {
    "Shared and desktop tests",
    "Build an earlier MSI version for an in-place upgrade test",
    "Test installed runtime and audio, archive and checksum",
}


def api(path):
    result = subprocess.run(["gh", "api", path], capture_output=True, check=True, timeout=10)
    return json.loads(result.stdout)


def verified_run(repo, commit, tree, platform):
    root = f"repos/{repo}"
    matches = [pr for pr in api(f"{root}/commits/{commit}/pulls")
               if pr["merged_at"] and pr["merge_commit_sha"] == commit
               and pr["base"]["ref"] == "main"
               and pr["base"]["repo"]["full_name"] == pr["head"]["repo"]["full_name"] == repo]
    if len(matches) != 1:
        return None
    pr = matches[0]
    head = pr["head"]["sha"]
    # Do not filter on success: an older green run must not hide a newer failure.
    runs = api(f"{root}/actions/workflows/{platform}.yml/runs?event=pull_request&head_sha={head}&per_page=1")
    if not runs["workflow_runs"]:
        return None
    run = runs["workflow_runs"][0]
    if (run["event"] != "pull_request" or run["path"] != f".github/workflows/{platform}.yml"
            or run["head_repository"]["full_name"] != repo or run["head_sha"] != head
            or run["status"] != "completed" or run["conclusion"] != "success"):
        return None

    attempt = f"{root}/actions/runs/{run['id']}/attempts/{run['run_attempt']}"
    jobs = api(f"{attempt}/jobs?per_page=100")["jobs"]
    passed = {job["name"]: job for job in jobs if job["conclusion"] == "success"}
    if not REQUIRED[platform].issubset(passed):
        return None

    # A pull_request checks out GitHub's temporary merge, not run.head_sha.
    # The checkout step records github.sha before any project code runs.
    job = passed["build" if platform == "android" else "desktop"]
    marker = re.compile(rf"Checkout PR {pr['number']} into main at ([0-9a-f]{{40}})")
    steps = [step["name"] for step in job["steps"] if step["conclusion"] == "success"]
    if platform == "windows" and not WINDOWS_TESTS.issubset(steps):
        return None
    sources = [match[1] for name in steps if (match := marker.fullmatch(name))]
    if len(sources) != 1:
        return None
    tested = api(f"{root}/git/commits/{sources[0]}")
    if (tested["tree"]["sha"] != tree or len(tested["parents"]) != 2
            or tested["parents"][1]["sha"] != head):
        return None
    return pr["number"], run["id"], run["run_attempt"]


def main(platform):
    if os.environ["GITHUB_EVENT_NAME"] != "push" or os.environ["GITHUB_REF"] != "refs/heads/main":
        return
    repo = os.environ["GITHUB_REPOSITORY"]
    try:
        commit = os.environ["GITHUB_SHA"]
        tree = subprocess.check_output(["git", "rev-parse", commit + "^{tree}"], text=True).strip()
        proof = verified_run(repo, commit, tree, platform)
    except (OSError, subprocess.SubprocessError, ValueError, KeyError, TypeError, AttributeError) as error:
        print(f"Cannot verify PR checks ({type(error).__name__}). Running checks on main.")
        proof = None
    if proof:
        number, run_id, attempt = proof
        url = f"https://github.com/{repo}/actions/runs/{run_id}/attempts/{attempt}"
        message = f"Reused [PR #{number} checks]({url}) for identical Git tree `{tree}`. Packaging from main."
        with Path(os.environ["GITHUB_OUTPUT"]).open("a", encoding="utf-8") as output:
            print("reuse=true", file=output)
    else:
        message = "No verified PR run for this tree. Running checks on main."
    print(message)
    with Path(os.environ["GITHUB_STEP_SUMMARY"]).open("a", encoding="utf-8") as summary:
        print(message, file=summary)


if __name__ == "__main__":
    main(sys.argv[1])
