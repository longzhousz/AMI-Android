"""The adb status sequence and exact allowlist must both pass, even on exit 0."""
import subprocess
import sys
import tempfile
from pathlib import Path

scripts = Path(__file__).parent
cases = (scripts / "android-core-tests.txt").read_text().splitlines()


def event(case, status):
    cls, method = case.split("#")
    return (f"INSTRUMENTATION_STATUS: class={cls}\n"
            f"INSTRUMENTATION_STATUS: test={method}\n"
            f"INSTRUMENTATION_STATUS_CODE: {status}\n")


def verify(label, contents, expected=False):
    with tempfile.TemporaryDirectory() as directory:
        path = Path(directory) / "instrumentation.txt"
        path.write_text(contents)
        result = subprocess.run(
            [sys.executable, scripts / "android-check-test-results.py", directory, "--core", "--instrumentation", path],
            capture_output=True, text=True,
        )
        if (result.returncode == 0) != expected or "Traceback" in result.stderr:
            sys.exit(f"{label}: unexpected result {result.returncode}: {result.stderr}")


runs = [event(case, 1) + event(case, 0) for case in cases]
passed = "".join(runs)
end = "INSTRUMENTATION_CODE: -1\n"
verify("complete", passed + end, True)
verify("empty", end)
verify("missing", "".join(runs[1:]) + end)
verify("duplicate", passed + runs[0] + end)
verify("unexpected", passed.replace(cases[0].split("#")[1], "unlistedMethod") + end)
verify("no finish", passed)
verify("aborted", passed + "INSTRUMENTATION_CODE: 0\n")
verify("crash", passed + "INSTRUMENTATION_RESULT: shortMsg=Process crashed.\n" + end)
verify("unpaired", passed + event(cases[0], 1) + end)
for code in (-1, -2, -3, -4):
    verify(f"failed or skipped ({code})", passed.replace("CODE: 0", f"CODE: {code}", 1) + end)
print("Core device report checks passed.")
