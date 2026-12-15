#!/usr/bin/env bash
# Runs the Rust unit + web-parity tests on the host machine.
set -euo pipefail
cd "$(dirname "$0")/../core"
cargo test --release
