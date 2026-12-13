#!/usr/bin/env bash
# Idempotently apply every tools/*.patch on top of the current tree.
# Safe after an upstream merge: already-applied patches are skipped.
set -uo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/.."

rc=0
for patch in tools/*.patch; do
	[ -e "$patch" ] || continue
	name=$(basename "$patch")
	if git apply --check --reverse "$patch" >/dev/null 2>&1; then
		echo "$name: already applied"
	elif git apply --check "$patch" >/dev/null 2>&1; then
		git apply "$patch" && echo "$name: applied"
	elif git apply --3way "$patch"; then
		echo "$name: applied with 3-way merge"
	else
		echo "$name: CONFLICT — fix by hand (see h265-patch/README.md)" >&2
		rc=1
	fi
done
exit $rc
