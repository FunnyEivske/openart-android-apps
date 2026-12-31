#!/usr/bin/env bash
set -euo pipefail

# READ-ONLY upstream security & diff auditor.
# NEVER modifies apps-manifest.json, android-catalog.json, or any repository file.
#
# Usage:
#   ./scripts/check-upstream.sh [app_id]

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
MANIFEST="${ROOT_DIR}/apps-manifest.json"
FILTER_APP="${1:-all}"

python3 - "${MANIFEST}" "${FILTER_APP}" <<'PY'
import json
import subprocess
import sys
import tempfile
from pathlib import Path

manifest_path = Path(sys.argv[1])
filter_app = sys.argv[2]
data = json.loads(manifest_path.read_text(encoding="utf-8"))

RED_FLAGS = [
    "build.rs",
    "proc-macro",
    "reqwest",
    "ureq",
    "std::net",
    "std::process::Command",
    "unsafe",
]

apps = [
    a for a in data["apps"]
    if a.get("source_mode") == "native-shell"
    and (filter_app == "all" or a["app_id"] == filter_app)
]

if not apps:
    raise SystemExit(f"No native-shell app matched '{filter_app}'.")

for app in apps:
    app_id = app["app_id"]
    repo = app["upstream_repo"]
    ref = app.get("upstream_ref", "main")
    pinned = app.get("pinned_commit")
    url = f"https://github.com/{repo}.git"

    print(f"\n=== {app['name']} ({repo}@{ref}) ===")
    print(f"Pinned commit: {pinned or 'NONE (not pinned yet)'}")

    ls = subprocess.run(
        ["git", "ls-remote", url, f"refs/heads/{ref}"],
        capture_output=True,
        text=True,
    )
    if ls.returncode != 0 or not ls.stdout.strip():
        print(f"  WARN: Could not reach {url} (offline or ref missing).")
        continue

    latest_sha = ls.stdout.split()[0]
    print(f"Latest upstream SHA: {latest_sha}")
    if pinned == latest_sha:
        print("  OK: Already pinned at latest upstream commit.")
        continue

    if not pinned:
        print("  ACTION: Review upstream repo manually, then run:")
        print(f"    ./scripts/review-and-pin.sh {app_id} {latest_sha} 0.1.0-alpha.1")
        continue

    with tempfile.TemporaryDirectory(prefix=f"audit_{app_id}_") as tmp:
        clone = subprocess.run(
            ["git", "clone", "--depth", "50", "--branch", ref, url, tmp],
            capture_output=True,
            text=True,
        )
        if clone.returncode != 0:
            print(f"  WARN: Failed shallow clone: {clone.stderr.strip()}")
            continue

        diff_files = subprocess.run(
            ["git", "-C", tmp, "diff", "--name-only", f"{pinned}..{latest_sha}"],
            capture_output=True,
            text=True,
        )
        diff_body = subprocess.run(
            ["git", "-C", tmp, "diff", f"{pinned}..{latest_sha}"],
            capture_output=True,
            text=True,
        )
        if diff_files.returncode != 0:
            print("  WARN: Pinned commit outside shallow window; inspect on GitHub compare view.")
            continue

        changed = [l for l in diff_files.stdout.splitlines() if l.strip()]
        print(f"  Changed files ({len(changed)}):")
        for f in changed[:20]:
            print(f"    - {f}")
        if len(changed) > 20:
            print(f"    ... (+{len(changed) - 20} more)")

        flagged = [kw for kw in RED_FLAGS if kw in diff_body.stdout]
        binary_flags = [f for f in changed if f.lower().endswith((".so", ".dll", ".exe", ".bin", ".jar", ".apk"))]
        if flagged or binary_flags:
            print("  [SECURITY REVIEW REQUIRED] Red flags detected:")
            if flagged:
                print(f"    Keywords in diff: {', '.join(flagged)}")
            if binary_flags:
                print(f"    Binary files changed: {', '.join(binary_flags)}")
        else:
            print("  No automated red flags found. Still review diff before pinning!")

        print(f"  To approve & pin:\n    ./scripts/review-and-pin.sh {app_id} {latest_sha} <new-version>")
PY
