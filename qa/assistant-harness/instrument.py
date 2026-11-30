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
    if not re.fullmatch(r"emulator-[0-9]+", serial):
        raise ValueError("Set AMI_HARNESS_EMULATOR to the dedicated emulator serial.")
    if runtime not in {"kotlin", "adk"} or mode not in {"offline", "live"}:
        raise ValueError("Select the installed runtime and either offline or live mode.")

    try:
        result = subprocess.run(
            [
                "adb", "-s", serial, "shell", "am", "instrument", "-w", "-r",
                "-e", "harnessMode", mode,
                "-e", "harnessRuntime", runtime,
                RUNNER,
            ],
            capture_output=True,
            encoding="utf-8",
            timeout=600,
            check=False,
        )
    except (OSError, subprocess.TimeoutExpired, UnicodeError):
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
