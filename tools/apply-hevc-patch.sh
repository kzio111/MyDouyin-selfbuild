#!/usr/bin/env bash
# Idempotently apply tools/prefer-hevc.patch (H.265 first) on top of the current tree.
# Safe to run after every upstream merge: exits 0 when the change is already there.
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/.."

if git apply --check --reverse tools/prefer-hevc.patch >/dev/null 2>&1; then
	echo "prefer-hevc: already applied"
	exit 0
fi
if git apply --check tools/prefer-hevc.patch >/dev/null 2>&1; then
	git apply tools/prefer-hevc.patch
	echo "prefer-hevc: applied"
	exit 0
fi
if git apply --3way tools/prefer-hevc.patch; then
	echo "prefer-hevc: applied with 3-way merge"
	exit 0
fi

echo "prefer-hevc: conflict — internal/dy/client.go needs a manual fix:" >&2
echo "  1. qualityClasses: 1080P / 720P need allowH265: true" >&2
echo "  2. playURL: prefer h265ByClass and bestH265 over the H.264 picks" >&2
exit 1
