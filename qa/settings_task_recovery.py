"""Recover the original Android task from its account shortcut after real process death.

Requires the matching assembleDebug and assembleDebugAndroidTest APKs already installed
on the dedicated API 36 ami-ai-native-qa AVD. The script creates an ephemeral secondary
user, runs the existing paused-song seed, and restores the original user in cleanup.
Example: python3 qa/settings_task_recovery.py --serial emulator-5580
"""
import argparse
import json
from pathlib import Path
import re
import subprocess
import time
import xml.etree.ElementTree as ET

PACKAGE = "com.longzhousz.ami"
MAIN = PACKAGE + "/.MainActivity"
TEST_PACKAGE = PACKAGE + ".test"
RUNNER = TEST_PACKAGE + "/com.longzhousz.ami.RecoverySeedInstrumentation"
SONG = "AMI recovery fixture"
ALBUM = "未知专辑"
OPEN = "打开 AMI 对话"
ACCOUNTS = ("返回上一页", "网易云账号")
PANEL = ("我的体验", "收起助手")
SOURCE = {"album": ("返回曲库", ALBUM, SONG + "的更多操作"), "player": ("收起播放页", "播放队列", SONG)}


def wait_for(label, predicate, timeout=30):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        result = predicate()
        if result:
            return result
        time.sleep(.25)
    raise RuntimeError("Timed out: " + label)


class Device:
    def __init__(self, serial, evidence_dir):
        if not re.fullmatch(r"emulator-\d+", serial):
            raise ValueError("Specify the ami-ai-native-qa emulator serial")
        self.adb = ["adb", "-s", serial]
        self.user = None
        self.evidence_dir = evidence_dir

    def run(self, *args, check=True, timeout=45):
        proc = subprocess.run(self.adb + list(map(str, args)), capture_output=True, text=True, timeout=timeout)
        if check and proc.returncode:
            raise RuntimeError("ADB command failed: " + " ".join(map(str, args[:4])))
        return proc.stdout.strip()

    def shell(self, *args, check=True, timeout=45):
        return self.run("shell", *args, check=check, timeout=timeout)

    def current_user(self):
        return int(self.shell("am", "get-current-user"))

    def check_user(self):
        if not self.user or self.current_user() != self.user:
            raise RuntimeError("Synthetic user is not in the foreground")

    def launch(self, user):
        self.check_user()
        return self.shell("am", "start", "-W", "--user", user, "-a", "android.intent.action.MAIN",
                          "-c", "android.intent.category.LAUNCHER", "-f", "0x10200000", "-n", MAIN)

    def ui(self):
        self.check_user()
        output = self.run("exec-out", "uiautomator", "dump", "/dev/tty")
        begin, end = output.find("<hierarchy"), output.rfind("</hierarchy>")
        if begin < 0 or end < begin:
            return {}
        tree = ET.fromstring(output[begin:end + len("</hierarchy>")])
        nodes = {}
        for node in tree.iter("node"):
            if node.get("package") != PACKAGE:
                continue
            for key in ("text", "content-desc"):
                label = node.get(key)
                if label:
                    nodes.setdefault(label, []).append(node.get("bounds", ""))
        return nodes

    def screen(self, *required, absent=()):
        def match():
            nodes = self.ui()
            return nodes if all(name in nodes for name in required) and not any(name in nodes for name in absent) else None
        return wait_for("visible " + ", ".join(required), match)

    def tap(self, name):
        bounds = set(self.screen(name)[name])
        if len(bounds) != 1:
            raise RuntimeError("Ambiguous fixture control: " + name)
        match = re.fullmatch(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", bounds.pop())
        if not match:
            raise RuntimeError("Missing fixture control bounds: " + name)
        left, top, right, bottom = map(int, match.groups())
        self.check_user()
        self.shell("input", "tap", (left + right) // 2, (top + bottom) // 2)

    def back(self):
        self.check_user()
        self.shell("input", "keyevent", "KEYCODE_BACK")

    def capture(self, name):
        self.check_user()
        png = subprocess.check_output([*self.adb, "exec-out", "screencap", "-p"], timeout=20)
        if not png.startswith(b"\x89PNG\r\n\x1a\n"):
            raise RuntimeError("Missing screenshot at " + name)
        self.evidence_dir.mkdir(parents=True, exist_ok=True)
        (self.evidence_dir / name).write_bytes(png)
        return name


def _task_state(text, user, task=None):
    """Return the focused MainActivity task, or whether this task saved its STOPPED activity."""
    package, activity = MAIN.split("/")
    full = package + activity if activity.startswith(".") else activity
    components = {MAIN, f"{package}/{full}"}
    if full.startswith(package + "."):
        components.add(f"{package}/{full[len(package):]}")
    component = "(?:" + "|".join(re.escape(name) for name in components) + ")"
    record = rf"ActivityRecord\{{[^\n}}]*?\bu{user}\s+{component}\s+t(\d+)\b"
    if task is None:
        for label in ("topResumedActivity", "mResumedActivity", "Resumed"):
            entries = re.findall(rf"(?m)^[ \t]*{label}[ \t]*[:=][ \t]*(ActivityRecord\{{[^\n]*}})", text)
            if entries:
                matches = [re.match(record, entry) for entry in entries]
                tasks = {int(m[1]) for m in matches if m}
                return tasks.pop() if all(matches) and len(tasks) == 1 else None
        return None
    for header in re.finditer(r"(?m)^([ \t]*)(?:\* )?Hist\s+#\d+:[ \t]*(.*)$", text):
        match = re.match(record, header[2])
        if not match or int(match[1]) != task:
            continue
        indent = header[1] + "  "
        saved = stopped = False
        for line in text[header.end():].splitlines():
            if not line.strip():
                continue
            if not line.startswith(indent):
                break
            field = line[len(indent):]
            token = field.split(maxsplit=1)[0]
            saved |= token == "mHaveState=true"
            stopped |= token == "state=STOPPED"
        return saved and stopped
    return False


def _process_rows(device):
    lines = device.shell("ps", "-A", "-o", "UID,PID,NAME").splitlines()
    if not lines or lines[0].split() != ["UID", "PID", "NAME"]:
        raise RuntimeError("Missing Android process table")
    rows = {}
    for line in lines[1:]:
        uid, pid, name = line.split(maxsplit=2)
        rows[int(pid)] = (int(uid), name)
    if 1 not in rows:
        raise RuntimeError("Incomplete Android process table")
    return rows


def _try_for(seconds, predicate):
    end = time.monotonic() + seconds
    while True:
        result = predicate()
        if result or time.monotonic() >= end:
            return result
        time.sleep(0.25)


def reclaim_and_resume(device, user):
    user = int(user)
    if user <= 0 or device.shell("am", "get-current-user") != str(user):
        raise RuntimeError("A foreground synthetic secondary user is required")
    packages = device.shell("pm", "list", "packages", "-U", "--user", str(user), PACKAGE)
    match = re.search(rf"(?m)^package:{re.escape(PACKAGE)} uid:(\d+)$", packages)
    if not match or int(match[1]) // 100000 != user:
        raise RuntimeError("Cannot establish target package UID")
    uid = int(match[1])

    def current_pid():
        pids = [pid for pid, owner in _process_rows(device).items() if owner == (uid, PACKAGE)]
        if len(pids) > 1:
            raise RuntimeError("Ambiguous main process")
        return pids[0] if pids else None

    def state(task=None):
        return _task_state(device.shell("dumpsys", "activity", "-a", "activities"), user, task)

    task = wait_for("original focused task", state)
    old = wait_for("original main PID", current_pid)
    device.check_user()
    device.shell("input", "keyevent", "KEYCODE_HOME")
    wait_for("original activity stopped with saved state", lambda: state(task))

    def gone():
        return old not in _process_rows(device)

    device.shell("am", "kill", "--user", str(user), PACKAGE)
    method = "am kill"
    if not _try_for(4, gone):
        if current_pid() != old:
            raise RuntimeError("PID identity changed before targeted signal")
        device.shell("run-as", PACKAGE, "--user", str(user), "kill", "-9", str(old), check=False)
        method = "run-as"
        if not _try_for(2, gone):
            # AOSP su drops to the secondary user's full UID, even when Android
            # blocks run-as signals. Only the allocated userdebug AVD may use it.
            if (device.shell("getprop", "ro.kernel.qemu") != "1"
                    or device.shell("getprop", "ro.build.type") != "userdebug"
                    or device.shell("su", str(uid), "id", "-u", check=False) != str(uid)
                    or current_pid() != old):
                raise RuntimeError("Targeted userdebug signal unavailable")
            device.shell("su", str(uid), "kill", "-9", str(old))
            method = "userdebug su"
            wait_for("original PID disappeared", gone, timeout=8)

    resume = "task focus"
    device.check_user()
    device.shell("am", "task", "focus", str(task), check=False)
    if not _try_for(6, lambda: state() == task):
        device.launch(user)
        resume = "launcher"
        wait_for("original task focused after launcher", lambda: state() == task)

    def replacement():
        pid = current_pid()
        return pid if pid and pid != old and state() == task else None

    new = wait_for("replacement PID in the resumed original task", replacement)
    resumed_task = state()
    if resumed_task != task:
        raise RuntimeError("Focus left the original task after recreation")
    return {"task": task, "resumedTask": resumed_task,
            "oldPid": old, "oldPidGone": True, "newPid": new, "uid": uid, "savedWhileStopped": True,
            "killMethod": method, "resumeMethod": resume}


def check_route(device, source, routes):
    result = {"source": source}
    routes.append(result)
    device.tap(ALBUM if source == "album" else SONG)
    device.screen(*SOURCE[source], OPEN)
    result["sourceBeforeShortcut"] = device.capture(source + "-source-before.png")
    device.tap(OPEN)
    device.screen(*PANEL)
    receipt = device.shell("am", "broadcast", "--user", device.user, "--receiver-foreground",
                           "-a", PACKAGE + ".qa.OPEN_SETTINGS_FROM_ASSISTANT",
                           "-n", PACKAGE + "/.SettingsRecoveryShortcutReceiver", "--es", "source", source)
    if not re.search(r"Broadcast completed: result=1\b", receipt):
        raise RuntimeError(source + ": native login shortcut was not accepted")
    result["shortcutBroadcastResult"] = 1
    device.screen(*ACCOUNTS, absent=PANEL)
    result["accountsBefore"] = device.capture(source + "-accounts-before.png")
    result.update(reclaim_and_resume(device, device.user))
    device.screen(*ACCOUNTS, absent=PANEL)
    result["accountsRestored"] = True
    result["accountsAfter"] = device.capture(source + "-accounts-after.png")
    device.back()
    device.screen(*SOURCE[source], OPEN, absent=ACCOUNTS + PANEL)
    result["returnedToSource"] = True
    result["sourceAfterBack"] = device.capture(source + "-returned.png")
    # A second assistant visit must stay on the conversation without issuing another login request.
    device.tap(OPEN)
    device.screen(*PANEL, absent=ACCOUNTS)
    device.tap("收起助手")
    device.screen(*SOURCE[source], OPEN, absent=ACCOUNTS + PANEL)
    result["reopenedWithoutReplay"] = True


def run(device, report, sources):
    if (device.run("emu", "avd", "name").splitlines()[0] != "ami-ai-native-qa"
            or device.shell("getprop", "ro.kernel.qemu") != "1" or device.shell("getprop", "ro.build.version.sdk") != "36"):
        raise RuntimeError("Expected the dedicated ami-ai-native-qa API 36 emulator")
    original = device.current_user()
    if original != 0:
        raise RuntimeError("Start with user 0 active on the dedicated AVD")
    for package in (PACKAGE, TEST_PACKAGE):
        if not device.shell("pm", "path", "--user", original, package).startswith("package:"):
            raise RuntimeError("Install the matching Debug and Debug androidTest APKs on the dedicated AVD first")
    created = device.shell("pm", "create-user", "--ephemeral", "AMI-Settings-Recovery-QA")
    match = re.fullmatch(r"Success: created user id (\d+)", created)
    if not match:
        raise RuntimeError("Could not create an isolated ephemeral Android user")
    user = int(match[1])
    if user <= 0 or user == original:
        raise RuntimeError("Expected a new secondary Android user")
    device.user = user
    try:
        for package in (PACKAGE, TEST_PACKAGE):
            device.shell("cmd", "package", "install-existing", "--user", user, package)
        device.shell("am", "start-user", "-w", user)
        device.shell("settings", "--user", user, "put", "secure", "user_setup_complete", "1")
        device.shell("am", "switch-user", "-w", user)
        wait_for("synthetic user", lambda: device.current_user() == user)
        device.shell("input", "keyevent", "KEYCODE_WAKEUP")
        device.shell("wm", "dismiss-keyguard")
        seeded = device.shell("am", "instrument", "--user", user, "-w", "-r", "-e", "phase", "seed", RUNNER, timeout=150)
        marker = re.search(r"AMI_RECOVERY_OK phase=seed pid=(\d+)", seeded)
        if not marker:
            raise RuntimeError("Synthetic paused queue was not seeded")
        report["seedPid"] = int(marker[1])
        wait_for("seed process exited", lambda: report["seedPid"] not in _process_rows(device))
        device.launch(user)
        device.tap("设置")
        device.tap("AMI 助手")
        device.tap("显示助手按钮")
        device.screen(OPEN)
        device.tap("曲库")
        device.screen(ALBUM, SONG, OPEN)
        for source in sources:
            check_route(device, source, report["routes"])
            if source == "album" and "player" in sources:
                device.tap("返回曲库")
                device.screen(ALBUM, SONG, OPEN, absent=("返回曲库",))
    except Exception as error:
        # Preserve the failed checkpoint even if the emulator disconnects during cleanup.
        report["failedCheck"] = str(error)
        if device.current_user() == user:
            report["failureScreen"] = device.capture("failed-screen.png")
        raise
    finally:
        if device.current_user() == user:
            device.shell("am", "switch-user", "-w", original)
            wait_for("original Android user", lambda: device.current_user() == original)
        users = lambda: set(re.findall(r"UserInfo\{(\d+):", device.shell("pm", "list", "users")))
        if str(user) in users():
            device.shell("pm", "remove-user", user, check=False)
        wait_for("ephemeral user removal", lambda: str(user) not in users())
        report["syntheticUserRemoved"] = True


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", required=True)
    parser.add_argument("--source", choices=SOURCE, help="Run one origin (default: both)")
    parser.add_argument("--report", type=Path, default=Path("artifacts/settings-task-recovery/report.json"))
    args = parser.parse_args()
    report = {"avd": "ami-ai-native-qa", "sdk": 36, "passed": False, "routes": []}
    try:
        run(Device(args.serial, args.report.parent), report, [args.source] if args.source else SOURCE)
        report["passed"] = True
    except (RuntimeError, ValueError) as error:
        report.setdefault("failedCheck", str(error))
        raise
    finally:
        args.report.parent.mkdir(parents=True, exist_ok=True)
        args.report.write_text(json.dumps(report, indent=2) + "\n")
    print("Verified original task recovery from", ", ".join(r["source"] for r in report["routes"]), "in", args.report)


if __name__ == "__main__":
    main()
