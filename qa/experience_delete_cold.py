#!/usr/bin/env python3
"""Save and delete named layouts through the installed Debug UI in an ephemeral QA user."""
import argparse
import json
import re
from pathlib import Path

from settings_task_recovery import Device, PACKAGE, wait_for


def open_manager(device):
    device.tap("设置")
    device.tap("我的体验")
    device.screen("编辑布局", "默认体验")


def save_from_default(device, name):
    device.tap("默认体验")
    device.tap("保存体验")
    device.screen("体验名称", "保存布局")
    device.shell("input", "text", name)
    device.tap("保存布局")
    device.screen("编辑布局", name, absent=("体验名称",))


def request_delete(device, name):
    bounds, = set(device.screen(name)[name])
    left, top, right, bottom = map(int, re.findall(r"\d+", bounds))
    x, y = (left + right) // 2, (top + bottom) // 2
    device.check_user()
    device.shell("input", "swipe", x, y, x, y, 750)
    device.tap(f"删除「{name}」")
    device.screen("删除", "取消", "删除后将切回默认体验。")


def document(device):
    device.check_user()
    path = f"/data/user/{device.user}/{PACKAGE}/no_backup/experiences.json"
    return json.loads(device.shell("run-as", PACKAGE, "--user", device.user, "cat", path))


def app_pid(device, uid):
    rows = device.shell("ps", "-A", "-n", "-o", "UID,PID,NAME").splitlines()
    for line in rows[1:]:
        owner, pid, name = line.split(maxsplit=2)
        if owner == str(uid) and name == PACKAGE:
            return int(pid)
    return None


def verify(device, report):
    original = device.current_user()
    if device.run("emu", "avd", "name").splitlines()[0] != "ami-ai-native-qa" or device.shell("getprop", "ro.build.version.sdk") != "36":
        raise RuntimeError("This fixture requires the dedicated API 36 AVD")
    created = device.shell("pm", "create-user", "--ephemeral", "AMI-Layout-Delete-QA")
    match = re.fullmatch(r"Success: created user id (\d+)", created)
    if not match:
        raise RuntimeError("Could not create an ephemeral QA user")
    user = int(match[1])
    if user <= 0 or user == original:
        raise RuntimeError("Expected a new secondary user")
    device.user = user
    try:
        device.shell("cmd", "package", "install-existing", "--user", user, PACKAGE)
        device.shell("am", "start-user", "-w", user)
        device.shell("settings", "--user", user, "put", "secure", "user_setup_complete", "1")
        device.shell("am", "switch-user", "-w", user)
        wait_for("synthetic user", lambda: device.current_user() == user)
        device.shell("input", "keyevent", "KEYCODE_WAKEUP")
        device.shell("wm", "dismiss-keyguard")
        device.launch(user)
        open_manager(device)
        keep, remove = "QA73Keep", "QA73Delete"
        save_from_default(device, keep)
        save_from_default(device, remove)
        before = document(device)
        assert [entry["name"] for entry in before["saved"]] == [keep, remove]
        assert before["activeId"] == before["saved"][1]["id"]
        request_delete(device, remove)
        device.tap("取消")
        device.screen("编辑布局", keep, remove)
        assert document(device) == before
        request_delete(device, remove)
        device.capture("confirm.png")
        device.tap("删除")
        device.screen("体验已删除", keep, absent=(remove,))
        after = document(device)
        assert after["activeId"] is None and after["saved"] == before["saved"][:1]

        packages = device.shell("pm", "list", "packages", "-U", "--user", user, PACKAGE)
        uid = int(re.search(r"package:" + re.escape(PACKAGE) + r" uid:(\d+)\b", packages)[1])
        old_pid = app_pid(device, uid)
        assert old_pid
        device.shell("am", "force-stop", "--user", user, PACKAGE)
        wait_for("old process exit", lambda: app_pid(device, uid) is None)
        device.launch(user)
        open_manager(device)
        device.screen("默认体验", keep, absent=(remove,))
        new_pid = app_pid(device, uid)
        assert new_pid and new_pid != old_pid and document(device) == after
        report.update(oldPid=old_pid, newPid=new_pid, cancelledWithoutChanges=True, activeAfterRestart="default",
                      savedAfterRestart=[keep], coldScreen=device.capture("cold.png"))
    finally:
        if device.current_user() == user:
            device.shell("am", "switch-user", "-w", original)
        wait_for("original Android user", lambda: device.current_user() == original)
        if f"UserInfo{{{user}:" in device.shell("pm", "list", "users"):
            device.shell("pm", "remove-user", user, check=False)
        wait_for("ephemeral user removal", lambda: f"UserInfo{{{user}:" not in device.shell("pm", "list", "users"))
        report["syntheticUserRemoved"] = True


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", required=True)
    parser.add_argument("--output", type=Path, default=Path("artifacts/panel-qa/cold-delete"))
    args = parser.parse_args()
    args.output.mkdir(parents=True, exist_ok=True)
    result = {"avd": "ami-ai-native-qa", "sdk": 36, "passed": False}
    try:
        verify(Device(args.serial, args.output), result)
        result["passed"] = True
    finally:
        (args.output / "report.json").write_text(json.dumps(result, indent=2) + "\n")
