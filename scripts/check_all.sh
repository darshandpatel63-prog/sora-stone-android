#!/usr/bin/env bash
# One-shot local verification (works on Termux/Linux if Rust + Dart are installed).
set -euo pipefail
ROOT="$(dirname "$0")/.."
"$ROOT/scripts/test_core.sh"
if command -v dart >/dev/null 2>&1; then
  dart run "$ROOT/tools/validate_catalog.dart"
else
  echo "(dart not installed – skipping catalog validation)"
fi
echo "✔ all checks passed"
