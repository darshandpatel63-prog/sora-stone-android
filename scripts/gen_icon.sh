#!/usr/bin/env bash
# Regenerates store icons with the pure-Dart generator (no packages needed).
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p store
dart run tools/gen_icon.dart store
ls -lh store
