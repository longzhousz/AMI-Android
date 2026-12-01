"""Run the AMI comparison suite and return only its fixed instrumentation report."""

import json
import os
import re
import subprocess
import sys


RUNNER = "com.longzhousz.ami.assistanttest.test/com.longzhousz.ami.AssistantHarnessInstrumentation"
REPORT = "INSTRUMENTATION_RESULT: ami_harness_report="


def run_suite():
    serial = os.environ.get("AMI_HARNESS_EMULATOR", "")
    runtime = os.environ.get("AMI_HARNESS_RUNTIME", "")
    mode = os.environ.get("AMI_HARNESS_MODE", "offline")
    case = os.environ.get("AMI_HARNESS_CASE")
    repeats = os.environ.get("AMI_HARNESS_REPEATS", "1")
    if not re.fullmatch(r"emulator-[0-9]+", serial):
        raise ValueError("Set AMI_HARNESS_EMULATOR to the dedicated emulator serial.")
    if runtime not in {"kotlin", "adk"} or mode not in {"offline", "live"}:
        raise ValueError("Select the installed runtime and either offline or live mode.")
    if case is not None and not re.fullmatch(r"[a-z][a-z0-9_]{0,63}", case):
        raise ValueError("Select a fixed AMI_HARNESS_CASE identifier.")
    if not re.fullmatch(r"[1-9]|1[0-9]|2[01]", repeats) or (repeats != "1" and (case is None or mode != "offline")):
        raise ValueError("Repeat 1–21 times and select an offline case for repeated samples.")
    selection = [] if case is None else ["-e", "harnessCase", case, "-e", "harnessRepeats", repeats]

    try:
        result = subprocess.run(
            [
                "adb", "-s", serial, "shell", "am", "instrument", "-w", "-r",
                "-e", "harnessMode", mode,
                "-e", "harnessRuntime", runtime,
                *selection,
                RUNNER,
            ],
            capture_output=True,
            encoding="utf-8",
            timeout=600,
            check=False,
        )
    except subprocess.TimeoutExpired:
        raise ValueError("Dedicated emulator instrumentation timed out.") from None
    except (OSError, UnicodeError):
        raise ValueError("Unable to run the dedicated emulator instrumentation.") from None

    reports = [line[len(REPORT):] for line in result.stdout.splitlines() if line.startswith(REPORT)]
    if result.returncode != 0 or len(reports) != 1:
        raise ValueError("Instrumentation did not return a single AMI comparison report.")
    try:
        report = json.loads(reports[0])
    except json.JSONDecodeError:
        raise ValueError("Instrumentation returned an invalid comparison report.") from None
    if not isinstance(report, dict) or (report.get("schema"), report.get("runtime"), report.get("mode")) != (1, runtime, mode):
        raise ValueError("Instrumentation report schema, runtime, or mode did not match.")
    if case is not None:
        cases = report.get("cases")
        if not isinstance(cases, list) or len(cases) != int(repeats) or any(not isinstance(row, dict) or row.get("case") != case for row in cases):
            raise ValueError("Instrumentation report case or repetition count did not match.")
    return report


def main():
    if sys.argv[1:2] != ["assistant-harness"]:
        sys.exit("Pass assistant-harness as the suite selector.")
    try:
        print(json.dumps(run_suite(), separators=(",", ":")))
    except ValueError as error:
        sys.exit(str(error))


if __name__ == "__main__":
    main()
