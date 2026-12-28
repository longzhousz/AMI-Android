"""Exercise the release path with local payloads and a simulated GitHub draft."""
import copy
import hashlib
import os
import unittest
from contextlib import chdir
from pathlib import Path
from tempfile import TemporaryDirectory
from unittest.mock import patch

import release_draft as release

REPO = "owner/ami"
TAG = "android-v0.9.2"
SHA = "a" * 40
APK = "AMI-Android-0.9.2.apk"
MSI = "AMI-Windows-x64-0.8.1.msi"
FILES = {APK: b"apk", MSI: b"msi"}
HASHES = {name: hashlib.sha256(data).hexdigest() for name, data in FILES.items()}


class ReleaseDraftTests(unittest.TestCase):
    def setUp(self):
        self.enterContext(chdir(self.enterContext(TemporaryDirectory())))
        Path("verified-release").mkdir()
        Path("windows").mkdir()
        Path("verified-release", APK).write_bytes(FILES[APK])
        Path("windows", MSI).write_bytes(FILES[MSI])
        Path("windows", MSI.replace(".msi", ".zip")).write_bytes(b"portable")
        Path("windows/SHA256SUMS.txt").write_bytes(f"{HASHES[MSI]}  {MSI}\r\n".encode())
        self.draft = {"draft": True, "tag_name": TAG, "target_commitish": SHA,
                      "assets": [], "body": "## 更新\n\n保留这段说明。"}
        self.files = {}
        self.enterContext(patch.dict(os.environ, APK_SHA256=HASHES[APK]))
        self.api = self.enterContext(patch.object(release, "gh_json", side_effect=self.github))
        self.cli = self.enterContext(patch("subprocess.run", side_effect=self.command))

    def github(self, *args, data=None):
        if args[:2] == ("release", "view"):
            return {"apiUrl": f"https://api.github.com/repos/{REPO}/releases/7"}
        if args[:3] == ("api", "--method", "PATCH"):
            self.assertEqual(list(data), ["body"])
            self.draft.update(data)
        if "/git/matching-refs/" in args[1]:
            return []
        if "/commits/" in args[1]:
            return {"sha": args[1].split("/")[-1]}
        return copy.deepcopy(self.draft)

    def command(self, cmd, check):
        self.assertTrue(check)
        if cmd[1:3] == ["attestation", "verify"]:
            self.assertEqual(Path(cmd[3]).name, MSI)
            self.assertIn(SHA, cmd)
            self.assertIn("refs/heads/main", cmd)
        elif cmd[1:3] == ["release", "upload"]:
            for name in cmd[4:]:
                path = Path(name)
                self.assertNotIn(path.name, self.files)
                self.files[path.name] = path.read_bytes()
                self.draft["assets"].append({"name": path.name, "id": len(self.files), "state": "uploaded",
                                             "digest": "sha256:" + release.sha256(path)})
        elif cmd[1:3] == ["release", "download"]:
            for name, content in self.files.items():
                Path(cmd[cmd.index("--dir") + 1], name).write_bytes(content)
        else:
            self.fail(f"Unexpected command: {cmd[:3]}")

    def test_uploads_only_installers_and_preserves_notes_on_retry(self):
        original = self.draft["body"]
        release.upload(REPO, SHA, TAG)
        self.assertEqual(self.files, FILES)
        self.assertTrue(self.draft["draft"])
        body = self.draft["body"]
        self.assertTrue(body.startswith(original))
        for name, digest in HASHES.items():
            self.assertIn(f"{digest}  {name}", body)
        self.assertNotIn(".zip", body)
        self.draft["body"] = body.replace(HASHES[MSI], "old") + "\n尾注"
        release.upload(REPO, SHA, TAG)
        self.assertEqual(self.draft["body"], body + "\n尾注")

    def test_refuses_public_mistargeted_or_unexpected_drafts_without_uploading(self):
        for change in ({"draft": False}, {"tag_name": "other"}, {"target_commitish": "other"},
                       {"assets": [{"name": "extra.zip"}]}, {"assets": [{"name": "SHA256SUMS.txt"}]},
                       {"assets": [{"name": APK, "state": "uploaded", "digest": None}]},
                       {"body": release.START}, {"body": release.END + release.START}):
            with self.subTest(change=change), patch.dict(self.draft, change), self.assertRaises(ValueError):
                release.upload(REPO, SHA, TAG)
        self.assertEqual(self.files, {})

    def test_tampered_local_or_downloaded_file_is_rejected(self):
        Path("windows", MSI).write_bytes(b"bad")
        with self.assertRaises(ValueError):
            release.upload(REPO, SHA, TAG)
        self.cli.assert_not_called()
        Path("windows", MSI).write_bytes(FILES[MSI])
        release.upload(REPO, SHA, TAG)
        self.files[MSI] = b"bad"
        with self.assertRaises(ValueError):
            release.upload(REPO, SHA, TAG)

    def test_requires_successful_main_packaging_runs_for_exact_commit(self):
        run = {"head_sha": SHA, "head_branch": "main", "event": "push", "head_repository": {"full_name": REPO},
               "status": "completed", "conclusion": "success"}
        android = dict(run, path=".github/workflows/music-preview.yml")
        windows = dict(run, path=".github/workflows/windows.yml")
        with patch.dict(os.environ, APK_RUN="1", WINDOWS_RUN="2"):
            self.api.side_effect = [android, windows]
            release.check_runs(REPO, SHA)
            for change in ({"path": android["path"]}, {"head_sha": "other"}, {"event": "pull_request"},
                           {"head_branch": "other"}, {"conclusion": "failure"}, {"head_repository": {"full_name": "fork"}}):
                self.api.side_effect = [android, dict(windows, **change)]
                with self.subTest(change=change), self.assertRaises(ValueError):
                    release.check_runs(REPO, SHA)


if __name__ == "__main__":
    unittest.main()
