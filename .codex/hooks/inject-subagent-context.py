#!/usr/bin/env python3
"""Run the shared Trellis hook with the Codex entry point as sys.argv[0]."""

from pathlib import Path
from runpy import run_path


if __name__ == "__main__":
    entry = Path(__file__).resolve()
    shared_hook = entry.parents[2] / ".claude" / "hooks" / entry.name
    # run_path restores argv[0] before main detects the calling platform.
    main = run_path(str(shared_hook))["main"]
    raise SystemExit(main())
