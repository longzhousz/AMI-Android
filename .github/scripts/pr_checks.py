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


def successful_jobs(repo, platform, head, event):
    # Do not filter on success: an older green run must not hide a newer failure.
    query = f"event={event}&head_sha={head}&per_page=1"
    if event == "workflow_dispatch":
        query += "&branch=main"
    runs = api(f"repos/{repo}/actions/workflows/{platform}.yml/runs?{query}")
    if not runs["workflow_runs"]:
        return None
    run = runs["workflow_runs"][0]
    if (run["event"] != event or (event == "workflow_dispatch" and run["head_branch"] != "main")
            or run["path"] != f".github/workflows/{platform}.yml"
            or run["head_repository"]["full_name"] != repo or run["head_sha"] != head
            or run["status"] != "completed" or run["conclusion"] != "success"):
        return None

    attempt = f"repos/{repo}/actions/runs/{run['id']}/attempts/{run['run_attempt']}"
    jobs = api(f"{attempt}/jobs?per_page=100")["jobs"]
    passed = {job["name"]: job for job in jobs if job["conclusion"] == "success"}
    return run, passed


def verified_release(repo, commit, shards):
    result = successful_jobs(repo, "android", commit, "workflow_dispatch")
    if not result or shards < 1:
        return None
    run, passed = result
    # Smoke-only and device-only dispatches can be green without a full build.
    required = {"plan", "windows-bridge", "build"}
    for level in ("33", "37.0"):
        required.update({f"Device coverage (API {level})", f"preview-smoke ({level})"})
        required.update(f"Device tests (API {level}, shard {i})" for i in range(shards))
    if not required.issubset(passed):
        return None
    steps = {step["name"] for step in passed["build"]["steps"] if step["conclusion"] == "success"}
    if not {"Full checks and optimized builds", "Build and exercise the ADK assistant runtime"}.issubset(steps):
        return None
    return run["id"], run["run_attempt"]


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
    result = successful_jobs(repo, platform, head, "pull_request")
    if not result:
        return None
    run, passed = result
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


def reuse_summary(repo, commit, platform, tag):
    runs = f"https://github.com/{repo}/actions/runs"
    if tag:
        proof = verified_release(repo, commit, int(os.environ["DEVICE_TEST_SHARDS"]))
        if not proof:
            return None
        run_id, attempt = proof
        url = f"{runs}/{run_id}/attempts/{attempt}"
        return f"Reused [full Android checks]({url}) on main for tag commit `{commit}`."

    tree = subprocess.check_output(["git", "rev-parse", commit + "^{tree}"], text=True).strip()
    proof = verified_run(repo, commit, tree, platform)
    if not proof:
        return None
    number, run_id, attempt = proof
    url = f"{runs}/{run_id}/attempts/{attempt}"
    return f"Reused [PR #{number} checks]({url}) for identical Git tree `{tree}`. Packaging from main."


def main(platform):
    ref = os.environ["GITHUB_REF"]
    tag = platform == "android" and ref.startswith("refs/tags/android-v")
    if os.environ["GITHUB_EVENT_NAME"] != "push" or (not tag and ref != "refs/heads/main"):
        return
    try:
        message = reuse_summary(os.environ["GITHUB_REPOSITORY"], os.environ["GITHUB_SHA"], platform, tag)
    except (OSError, subprocess.SubprocessError, ValueError, KeyError, TypeError, AttributeError) as error:
        print(f"Cannot verify previous checks ({type(error).__name__}).")
        message = None
    if message:
        with Path(os.environ["GITHUB_OUTPUT"]).open("a", encoding="utf-8") as output:
            print("reuse=true", file=output)
    elif tag:
        message = "No verified full run for this commit. Running full checks."
    else:
        message = "No verified PR run for this tree. Running checks on main."
    print(message)
    with Path(os.environ["GITHUB_STEP_SUMMARY"]).open("a", encoding="utf-8") as summary:
        print(message, file=summary)


if __name__ == "__main__":
    main(sys.argv[1])
