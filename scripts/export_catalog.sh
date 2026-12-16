#!/usr/bin/env bash
# Re-export catalog/pieces from the ORIGINAL web project (TypeScript) into core/data/*.json.
# usage: scripts/export_catalog.sh /path/to/adpuzzle-planner
set -euo pipefail
WEB="${1:?path to the web project}"
HERE="$(cd "$(dirname "$0")/.." && pwd)"
TMP="$(mktemp -d)"
cd "$TMP"
npm init -y >/dev/null && npm i esbuild >/dev/null
cp "$HERE/tools/export_catalog.ts" ./export.ts
sed -i "s#__WEB__#$WEB#g" export.ts
npx esbuild export.ts --bundle --platform=node --outfile=export.js --log-level=error
node export.js "$TMP/raw.json"
python3 "$HERE/tools/shape_catalog.py" "$TMP/raw.json" "$HERE/core/data"
python3 "$HERE/tools/balance_economy.py" "$HERE/core/data/catalog.json"
echo "✔ wrote $HERE/core/data/catalog.json and pieces.json"
