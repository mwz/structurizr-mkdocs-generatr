#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")/.."

# Using main as the placeholder tag keeps the Full Changelog link usable.
gh api 'repos/{owner}/{repo}/releases/generate-notes' \
  -f tag_name=main \
  -f target_commitish=main \
  --jq .body
