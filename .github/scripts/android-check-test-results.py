"""Verify a full device run, one shard, or all shards from one Android version."""
import argparse
import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

root = Path(__file__).resolve().parents[2]
default_dir = root / "app/build/outputs/androidTest-results/connected/debug"


def expected_cases():
    # The suite uses one Kotlin test class per matching file and named @Test methods.
    expected = set()
    for path in (root / "app/src/androidTest").rglob("*.kt"):
        source = path.read_text()
        count = len(re.findall(r"@Test\b", source))
        if not count:
            continue
        package = re.search(r"^package ([\w.]+)", source, re.MULTILINE)
        methods = re.findall(r"@Test\b\s*(?:@\w+\s+)*fun\s+(\w+)\s*\(", source)
        if not package or len(set(methods)) != count:
            sys.exit(f"Cannot identify all {count} @Test methods in {path.name}")
        expected.update(f"{package[1]}.{path.stem}#{method}" for method in methods)
    return expected


def write_core_report(log, report):
    # adb can exit zero even when the runner crashed, failed a case or ran no tests.
    suite = ET.Element("testsuite", name="core")
    fields = {}
    running = None
    finished = False
    for line in log.read_text().splitlines():
        if line.startswith("INSTRUMENTATION_STATUS: "):
            key, _, value = line.removeprefix("INSTRUMENTATION_STATUS: ").partition("=")
            fields[key] = value
        elif line.startswith("INSTRUMENTATION_STATUS_CODE: "):
            status = line.split(": ", 1)[1]
            case = (fields.get("class"), fields.get("test"))
            if not finished and all(case) and status == "1" and running is None:
                running = case
            elif not finished and status == "0" and running == case:
                ET.SubElement(suite, "testcase", classname=case[0], name=case[1])
                running = None
            else:
                sys.exit(f"Unexpected instrumentation status {status} for {case}")
            fields.clear()
        elif line.startswith("INSTRUMENTATION_CODE:"):
            if finished or line != "INSTRUMENTATION_CODE: -1":
                sys.exit(f"Invalid instrumentation result: {line}")
            finished = True
        elif line.startswith(("INSTRUMENTATION_FAILED", "INSTRUMENTATION_ABORTED", "INSTRUMENTATION_RESULT: shortMsg=")):
            sys.exit("Instrumentation failed")
    if not finished or running or fields:
        sys.exit("Incomplete instrumentation output")
    suite.set("tests", str(len(suite)))
    ET.ElementTree(suite).write(report, encoding="utf-8", xml_declaration=True)


def read_cases(report):
    suite = ET.parse(report).getroot()
    tests = int(suite.get("tests", 0))
    failed = sum(int(suite.get(key, 0)) for key in ("failures", "errors", "skipped"))
    cases = list(suite.iter("testcase"))
    bad_cases = [c for c in cases if any(child.tag in ("failure", "error", "skipped") for child in c)]
    if tests < 1 or tests != len(cases) or failed or bad_cases:
        for case in bad_cases:
            print(f"{case.get('classname')}#{case.get('name')}", file=sys.stderr)
        sys.exit(f"Incomplete device validation: {report}: {tests} tests, {len(cases)} cases, {max(failed, len(bad_cases))} failed/skipped")
    names = {f"{case.attrib['classname']}#{case.attrib['name']}" for case in cases}
    if len(names) != tests:
        sys.exit(f"Duplicate device tests in {report}")
    print(f"Verified {report.parent.name}/{report.name}: {tests} tests, no failures/errors/skips")
    return names


def check_coverage(cases, core=False):
    if core:
        core_cases = Path(__file__).with_name("android-core-tests.txt").read_text().splitlines()
        expected = set(core_cases)
        if not expected or "" in expected or len(expected) != len(core_cases):
            sys.exit("The core test list must be nonempty and unique")
    else:
        expected = expected_cases()
    if expected != cases:
        sys.exit(f"Device coverage mismatch: missing {sorted(expected - cases)}, unexpected {sorted(cases - expected)}")
    print(f"All {len(cases)} {'core ' if core else ''}device tests ran exactly once.")


parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("report_dir", nargs="?", type=Path, default=default_dir)
parser.add_argument("--instrumentation", type=Path, help="Read the raw core run from am instrument -w -r")
mode = parser.add_mutually_exclusive_group()
mode.add_argument("--core", action="store_true", help="Verify the exact core test list")
mode.add_argument("--partial", action="store_true", help="Validate one shard before upload")
mode.add_argument("--shards", type=int, help="Combine this many separate artifact directories")
args = parser.parse_args()

if args.instrumentation:
    if not args.core:
        parser.error("--instrumentation requires --core")
    write_core_report(args.instrumentation, args.report_dir / "TEST-core.xml")

if args.shards is not None:
    reports = sorted(args.report_dir.glob("*/TEST-*.xml"))
    if args.shards < 1 or len(reports) != args.shards or len({r.parent for r in reports}) != args.shards:
        sys.exit(f"Expected one XML report per shard ({args.shards}), found {len(reports)} reports")
    seen = set()
    for report in reports:
        names = read_cases(report)
        if seen & names:
            sys.exit(f"Duplicate tests across shards: {sorted(seen & names)}")
        seen.update(names)
    check_coverage(seen)
else:
    reports = list(args.report_dir.glob("TEST-*.xml"))
    if not reports:
        sys.exit("No device test reports were produced")
    if (args.partial or args.core) and len(reports) != 1:
        sys.exit(f"Expected one XML report for this job, found {len(reports)}")
    for report in reports:
        names = read_cases(report)
        if not args.partial:
            check_coverage(names, core=args.core)
