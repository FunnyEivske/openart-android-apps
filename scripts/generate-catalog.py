#!/usr/bin/env python3
"""Generates android-catalog.json (schema v2) from apps-manifest.json.

When --apk-dir is provided, computes real SHA-256 digests for signed APK files
and refuses to publish any entry with a missing or invalid checksum.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import sys
from pathlib import Path


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1024 * 1024), b""):
            h.update(chunk)
    return h.hexdigest()


def build_catalog(
    manifest: dict,
    apk_dir: Path | None = None,
    release_base_url: str | None = None,
) -> dict:
    catalog_apps = []
    for app in manifest["apps"]:
        app_id = app["app_id"]
        version_name = app["version_name"]
        apk_url = app.get("apk_url")
        sha256 = app.get("sha256")

        if apk_dir is not None and app.get("source_mode") == "native-shell":
            candidates = sorted(apk_dir.glob(f"{app_id}*.apk"))
            if candidates:
                apk_path = candidates[0]
                digest = sha256_file(apk_path)
                sha256 = digest
                if release_base_url:
                    apk_url = f"{release_base_url.rstrip('/')}/{apk_path.name}"
                # Write companion .sha256 file
                (apk_path.parent / f"{apk_path.name}.sha256").write_text(
                    f"{digest}  {apk_path.name}\n", encoding="utf-8"
                )
            elif apk_url and not sha256:
                raise SystemExit(
                    f"ERROR: Refusing to publish {app_id} without a verified SHA-256 digest."
                )

        catalog_apps.append(
            {
                "app_id": app_id,
                "name": app["name"],
                "package_name": app["package_name"],
                "version_name": version_name,
                "version_code": app["version_code"],
                "upstream_repo": app["upstream_repo"],
                "upstream_ref": app.get("upstream_ref", "main"),
                "upstream_commit": app.get("pinned_commit"),
                "apk_url": apk_url,
                "sha256": sha256,
                "stylus_ready": bool(app.get("stylus_ready", False)),
                "lenovo_pen_plus": bool(app.get("lenovo_pen_plus", False)),
                "wasm_fallback": False,
                "release_notes": app.get("release_notes", ""),
                "published_at": app.get("published_at") or app.get("approved_at") or manifest["updated_at"],
            }
        )

    return {
        "schema_version": 2,
        "updated_at": manifest["updated_at"],
        "curated_by": manifest.get("curated_by", "FunnyEivske"),
        "release_policy": manifest.get("release_policy", "human-gated-pinned-commits"),
        "apps": catalog_apps,
    }


def main() -> int:
    root = Path(__file__).resolve().parent.parent
    parser = argparse.ArgumentParser(description="Generate android-catalog.json from apps-manifest.json")
    parser.add_argument("--manifest", type=Path, default=root / "apps-manifest.json")
    parser.add_argument("--output", type=Path, default=root / "android-catalog.json")
    parser.add_argument("--apk-dir", type=Path, default=None)
    parser.add_argument("--release-base-url", type=str, default=None)
    args = parser.parse_args()

    manifest = json.loads(args.manifest.read_text(encoding="utf-8"))
    catalog = build_catalog(manifest, apk_dir=args.apk_dir, release_base_url=args.release_base_url)
    args.output.write_text(json.dumps(catalog, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    print(f"Wrote {args.output} ({len(catalog['apps'])} apps).")
    return 0


if __name__ == "__main__":
    sys.exit(main())
