#!/usr/bin/env bash
# Runs the R1 setup tool with the first Python 3.10+ found. See docs/setup-script.md.
set -euo pipefail

here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"

for candidate in python3 python; do
  if command -v "$candidate" >/dev/null 2>&1 &&
    "$candidate" -c 'import sys; sys.exit(0 if sys.version_info >= (3, 10) else 1)' 2>/dev/null; then
    PYTHONPATH="$here${PYTHONPATH:+:$PYTHONPATH}" exec "$candidate" -m r1setup "$@"
  fi
done

echo "Python 3.10 or newer is required. Install it, then run this again." >&2
exit 1
