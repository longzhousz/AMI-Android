"""Recompute A01/A02 percentiles from the fixed, offline replay groups."""

import json
from pathlib import Path
import sys


def metrics(row):
    first, selection = row["firstResultUs"]
    search_input, selection_input = row["settledUs"]
    values = {
        "searchReadyUs": first,
        "searchInputUs": search_input,
        "selectionReceiptUs": selection,
        "selectionInputUs": selection_input,
        "queueAdoptedUs": row["playAdoptedUs"],
        "positionProgressUs": row["playProgressUs"],
    }
    if any(type(value) is not int or value < 0 for value in values.values()):
        raise ValueError("An expected timing sample is missing.")
    if first > search_input or selection > selection_input or values["queueAdoptedUs"] > values["positionProgressUs"]:
        raise ValueError("A timing sample is out of order.")
    return values


def read_group(path):
    report = json.loads(Path(path).read_text(encoding="utf-8"))
    if (report.get("schema"), report.get("runtime"), report.get("mode")) != (1, "kotlin", "offline"):
        raise ValueError("Expected a Kotlin offline harness report.")
    rows = report["cases"]
    if not 2 <= len(rows) <= 21 or report["total"] != len(rows) or report["passed"] != len(rows):
        raise ValueError("Expected one first repetition and 1–20 passing warm repetitions.")
    if any(report[key] != 0 for key in ("failed", "skipped", "timedOut", "duplicateExecutions")):
        raise ValueError("A group contains failures, skips, timeouts or duplicate executions.")
    if any(
        row["case"] != "search_then_select"
        or row["status"] != "passed"
        or row["mediaStarted"] is not True
        or row["nativePlaySubmissions"] != 1
        or row["duplicateExecutions"] != 0
        for row in rows
    ):
        raise ValueError("A search-to-play repetition lacks semantic or playback evidence.")
    return [metrics(row) for row in rows]


def percentiles(rows):
    result = {}
    for metric in rows[0]:
        data = sorted(row[metric] for row in rows)
        p50 = data[(len(data) * 50 + 99) // 100 - 1]
        p95 = data[(len(data) * 95 + 99) // 100 - 1]
        result[metric] = {"p50": p50, "p95": p95}
    return result


def main(paths):
    if not paths:
        sys.exit("Pass offline search_then_select group files in their run order.")
    groups = []
    for index, path in enumerate(paths, start=1):
        try:
            group = read_group(path)
        except (OSError, KeyError, AttributeError, TypeError, ValueError):
            sys.exit(f"Group {index} is invalid. Inspect its fixed report before comparing timings.")
        if groups and len(group) != len(groups[0]):
            sys.exit(f"Group {index} has a different repetition count.")
        groups.append(group)
    first = [group[0] for group in groups]
    warm = [row for group in groups for row in group[1:]]
    print(json.dumps({
        "case": "search_then_select",
        "unit": "us",
        "first": {"count": len(first), "metrics": percentiles(first), "samples": first},
        "warm": {"count": len(warm), "metrics": percentiles(warm), "byGroup": [percentiles(group[1:]) for group in groups]},
    }, indent=2))


if __name__ == "__main__":
    main(sys.argv[1:])
