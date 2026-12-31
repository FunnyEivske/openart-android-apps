#!/usr/bin/env bash
set -euo pipefail

# Explicitly approves and pins an exact 40-char upstream commit SHA for one app.
# Regenerates android-catalog.json and prints manual git commands (NEVER pushes).
#
# Usage:
#   ./scripts/review-and-pin.sh <app_id> <40-char-sha> <version_name> [audit_notes]

if [[ $# -lt 3 ]]; then
  echo "Usage: $0 <app_id> <40-char-sha> <version_name> [audit_notes]" >&2
  exit 1
fi

APP_ID="$1"
COMMIT_SHA="$2"
VERSION_NAME="$3"
AUDIT_NOTES="${4:-Manually reviewed and approved upstream commit.}"
ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
MANIFEST="${ROOT_DIR}/apps-manifest.json"
APPROVER="${OPENART_APPROVER:-$(git -C "${ROOT_DIR}" config user.name 2>/dev/null || echo FunnyEivske)}"

if [[ ! "${COMMIT_SHA}" =~ ^[0-9a-f]{40}$ ]]; then
  echo "ERROR: Commit SHA must be exactly 40 lowercase hex characters. Got: ${COMMIT_SHA}" >&2
  exit 1
fi

python3 - "${MANIFEST}" "${APP_ID}" "${COMMIT_SHA}" "${VERSION_NAME}" "${APPROVER}" "${AUDIT_NOTES}" <<'PY'
import datetime
import json
import sys
from pathlib import Path

manifest_path = Path(sys.argv[1])
app_id, commit_sha, version_name, approver, audit_notes = sys.argv[2:7]

data = json.loads(manifest_path.read_text(encoding="utf-8"))
now = datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")

found = None
for app in data["apps"]:
    if app["app_id"] == app_id:
        found = app
        break

if not found:
    raise SystemExit(f"ERROR: app_id '{app_id}' not found in apps-manifest.json")

if found.get("source_mode") != "native-shell":
    raise SystemExit(f"ERROR: app_id '{app_id}' is not a native-shell app")

found["pinned_commit"] = commit_sha
found["version_name"] = version_name
found["version_code"] = int(found.get("version_code", 0)) + 1
found["approved_by"] = approver
found["approved_at"] = now
found["audit_notes"] = audit_notes
data["updated_at"] = now

manifest_path.write_text(json.dumps(data, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
print(f"Pinned {app_id} -> {commit_sha} (v{version_name}, versionCode={found['version_code']})")
PY

python3 "${ROOT_DIR}/scripts/generate-catalog.py"

TAG="release/${APP_ID}-v${VERSION_NAME}"
cat <<EOF

Next steps (review and push manually when ready):
  git add apps-manifest.json android-catalog.json
  git commit -m "chore(release): pin ${APP_ID} v${VERSION_NAME}"
  git tag ${TAG}
  git push origin main ${TAG}
EOF
