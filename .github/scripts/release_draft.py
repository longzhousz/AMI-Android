"""Stage the two verified installers in an existing draft. Never publish or delete assets."""
import hashlib
import json
import os
import re
import subprocess
import sys
from pathlib import Path
from tempfile import TemporaryDirectory

START = "<!-- ami-sha256:start -->"
END = "<!-- ami-sha256:end -->"


def gh_json(*args, data=None):
    result = subprocess.run(["gh", *args], check=True, stdout=subprocess.PIPE,
                            input=json.dumps(data).encode() if data is not None else None)
    return json.loads(result.stdout)


def check_runs(repo, commit):
    for key, workflow in (("APK_RUN", "music-preview"), ("WINDOWS_RUN", "windows")):
        run = gh_json("api", f"repos/{repo}/actions/runs/{os.environ[key]}")
        if (run["path"] != f".github/workflows/{workflow}.yml" or run["head_sha"] != commit
                or run["head_branch"] != "main" or run["head_repository"]["full_name"] != repo
                or run["event"] not in ("push", "workflow_dispatch")
                or run["status"] != "completed" or run["conclusion"] != "success"):
            raise ValueError(f"{workflow} must have succeeded on this main commit")


def checksum_notes(body, hashes):
    lines = "\n".join(f"{digest}  {name}" for name, digest in hashes.items())
    block = f"{START}\n### SHA-256\n\n```text\n{lines}\n```\n{END}"
    if START not in body and END not in body:
        return body + ("\n\n" if body else "") + block
    if body.count(START) != 1 or body.count(END) != 1 or body.index(START) > body.index(END):
        raise ValueError("Check the SHA-256 markers in the draft notes")
    return body.split(START)[0] + block + body.split(END)[1]


def sha256(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def installers(tag):
    version = tag.removeprefix("android-v").removesuffix("-preview")
    suffix = "-online-preview" if tag.endswith("-preview") else ""
    apk = Path("verified-release") / f"AMI-Android-{version}{suffix}.apk"
    packages = list(Path("windows").glob("*.msi"))
    if len(packages) != 1 or not re.fullmatch(r"AMI-Windows-x64-[0-9]+\.[0-9]+\.[0-9]+\.msi", packages[0].name):
        raise ValueError("Expected one versioned Windows installer")
    msi = packages[0]
    hashes = {file.name: sha256(file) for file in (apk, msi)}
    if hashes[apk.name] != os.environ["APK_SHA256"]:
        raise ValueError("Tested APK checksum mismatch")
    if f"{hashes[msi.name]}  {msi.name}" not in (msi.parent / "SHA256SUMS.txt").read_text().splitlines():
        raise ValueError("MSI checksum mismatch")
    return apk, msi, hashes


def check_draft(draft, tag, hashes):
    if not draft["draft"] or draft["tag_name"] != tag:
        raise ValueError("Only the requested draft can be updated")
    existing = {}
    for asset in draft["assets"]:
        name = asset["name"]
        if name not in hashes or name in existing:
            raise ValueError("Unexpected draft attachment. Inspect the draft before continuing")
        if asset["state"] != "uploaded" or asset.get("digest") != "sha256:" + hashes[name]:
            raise ValueError(f"GitHub asset digest missing or different for {name}")
        existing[name] = asset["id"]
    return existing


def upload(repo, commit, tag):
    apk, msi, hashes = installers(tag)
    # The APK already passed provenance and certificate checks before device tests.
    subprocess.run(["gh", "attestation", "verify", str(msi), "--repo", repo,
                    "--signer-workflow", f"{repo}/.github/workflows/windows.yml",
                    "--source-ref", "refs/heads/main", "--source-digest", commit,
                    "--deny-self-hosted-runners"], check=True)
    root = f"repos/{repo}"
    url = gh_json("release", "view", tag, "--json", "apiUrl")["apiUrl"]
    endpoint = f"{root}/releases/{int(url.rsplit('/', 1)[1])}"

    def read_draft():
        draft = gh_json("api", endpoint)
        assets = check_draft(draft, tag, hashes)
        # GitHub uses an existing tag in preference to target_commitish.
        refs = gh_json("api", f"{root}/git/matching-refs/tags/{tag}")
        ref = f"refs/tags/{tag}"
        target = ref if any(item["ref"] == ref for item in refs) else draft["target_commitish"]
        if gh_json("api", f"{root}/commits/{target}")["sha"] != commit:
            raise ValueError("Draft or existing tag targets a different commit")
        return draft["body"] or "", assets

    body, existing = read_draft()
    checksum_notes(body, hashes)  # Reject malformed notes before uploading anything.
    missing = [str(file) for file in (apk, msi) if file.name not in existing]
    if missing:
        subprocess.run(["gh", "release", "upload", tag, *missing], check=True)

    # Read the actual bytes back before recording the checksums. Never upload a glob.
    with TemporaryDirectory() as folder:
        subprocess.run(["gh", "release", "download", tag, "--dir", folder,
                        "--pattern", apk.name, "--pattern", msi.name], check=True)
        for name, expected in hashes.items():
            if sha256(Path(folder) / name) != expected:
                raise ValueError(f"Downloaded file differs from the checked build: {name}")

    body, uploaded = read_draft()
    if uploaded.keys() != hashes.keys():
        raise ValueError("Draft must contain both installers")
    notes = checksum_notes(body, hashes)
    if body != notes:
        updated = gh_json("api", "--method", "PATCH", endpoint, "--input", "-", data={"body": notes})
        if check_draft(updated, tag, hashes) != uploaded or updated["body"] != notes:
            raise ValueError("Draft contents changed during update")
    print("Verified the APK, MSI and SHA-256 section. Release remains a draft.")


if __name__ == "__main__":
    if os.environ["GITHUB_REF"] != "refs/heads/main" or os.environ["GITHUB_EVENT_NAME"] != "workflow_dispatch":
        raise SystemExit("Run the release workflow manually on main")
    repository, source = os.environ["GITHUB_REPOSITORY"], os.environ["GITHUB_SHA"]
    if sys.argv[1:] == ["check-runs"]:
        check_runs(repository, source)
    elif sys.argv[1:] == ["upload"]:
        upload(repository, source, os.environ["RELEASE_TAG"])
    else:
        raise SystemExit("Expected check-runs or upload")
