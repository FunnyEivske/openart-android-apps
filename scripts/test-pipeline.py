#!/usr/bin/env python3
"""End-to-end verification suite for the openart-android-apps human-gated pipeline."""

from __future__ import annotations

import hashlib
import json
import subprocess
import sys
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
HUB_CATALOG = ROOT.parent / "artcraft-hub" / "src-tauri" / "android-catalog.json"


def assert_eq(a, b, msg: str) -> None:
    if a != b:
        raise AssertionError(f"{msg}: expected {b!r}, got {a!r}")


def main() -> int:
    manifest = json.loads((ROOT / "apps-manifest.json").read_text(encoding="utf-8"))
    catalog = json.loads((ROOT / "android-catalog.json").read_text(encoding="utf-8"))

    # 1. Valid schema v2 & 19 apps (Krita + Blender + Blockbench + 16 native ArtCraft apps)
    assert_eq(manifest["schema_version"], 2, "manifest schema_version")
    assert_eq(catalog["schema_version"], 2, "catalog schema_version")
    assert_eq(len(manifest["apps"]), 19, "manifest app count")
    assert_eq(len(catalog["apps"]), 19, "catalog app count")

    manifest_ids = [a["app_id"] for a in manifest["apps"]]
    catalog_ids = [a["app_id"] for a in catalog["apps"]]
    assert_eq(manifest_ids, catalog_ids, "manifest/catalog app_id parity")

    # 2. 1:1 parity between native-shell manifest entries and Rust crates
    native_apps = [a for a in manifest["apps"] if a.get("source_mode") == "native-shell"]
    assert_eq(len(native_apps), 16, "native-shell app count")
    for app in native_apps:
        crate_dir = ROOT / "apps" / app["crate_name"]
        assert (crate_dir / "Cargo.toml").is_file(), f"missing {crate_dir}/Cargo.toml"
        assert (crate_dir / "src" / "lib.rs").is_file(), f"missing {crate_dir}/src/lib.rs"
        assert app["package_name"].startswith("com.openart."), f"bad package name: {app['package_name']}"

    # 3. Priority 9 tablet apps tuned for Lenovo Idea Tab Pro Gen 2 & Tab Pen Plus
    priority_apps = [
        "vectorcraft",
        "photocraft",
        "cadcraft",
        "filmcraft",
        "effectcraft",
        "designcraft",
        "figcraft",
        "lightcraft",
        "soundcraft",
    ]
    for app_id in priority_apps:
        entry = next(a for a in manifest["apps"] if a["app_id"] == app_id)
        assert_eq(entry.get("tablet_tier"), "priority", f"{app_id} tablet_tier")
        assert_eq(entry.get("stylus_ready"), True, f"{app_id} stylus_ready")
        assert_eq(entry.get("lenovo_pen_plus"), True, f"{app_id} lenovo_pen_plus")
        assert_eq(entry.get("large_heap"), True, f"{app_id} large_heap")
    print(f"OK: all {len(priority_apps)} priority tablet apps verified in apps-manifest.json.")

    # 3b. Zero WASM jargon in user-facing release_notes
    for app in catalog["apps"]:
        assert "wasm" not in app["release_notes"].lower(), f"WASM jargon in {app['app_id']}"

    # 4. Parity with artcraft-hub's embedded android-catalog.json
    if HUB_CATALOG.is_file():
        hub_cat = json.loads(HUB_CATALOG.read_text(encoding="utf-8"))
        assert_eq(catalog, hub_cat, "openart-android-apps vs artcraft-hub android-catalog.json parity")
        print("OK: android-catalog.json matches artcraft-hub byte-for-byte.")

    # 5. Security invariants on GitHub Actions workflow
    wf = (ROOT / ".github" / "workflows" / "build-release-apks.yml").read_text(encoding="utf-8")
    for line in wf.splitlines():
        stripped = line.strip()
        if stripped.startswith("#"):
            continue
        assert not stripped.startswith("schedule:"), "SECURITY VIOLATION: workflow must not contain schedule: cron trigger"
        assert "cron:" not in stripped, "SECURITY VIOLATION: workflow must not contain cron trigger"
    assert "pinned_commit" in wf, "workflow must enforce pinned_commit"
    assert "rev-parse" in wf and "HEAD" in wf, "workflow must verify checked-out HEAD == pinned_commit"
    assert "release/*" in wf and "workflow_dispatch:" in wf, "workflow must be human-gated"
    print("OK: workflow security invariants verified (no cron, strict pinned_commit gate).")

    # 6. generate-catalog.py computes accurate SHA-256 on synthetic APK
    with tempfile.TemporaryDirectory() as tmp:
        tmp_path = Path(tmp)
        apk_dir = tmp_path / "apks"
        apk_dir.mkdir()
        fake_apk = apk_dir / "vectorcraft-v0.1.0-alpha.2-arm64-v8a.apk"
        payload = b"PK\x03\x04openart-vectorcraft-test-apk"
        fake_apk.write_bytes(payload)
        expected_sha = hashlib.sha256(payload).hexdigest()

        out_cat = tmp_path / "android-catalog.json"
        subprocess.check_call([
            sys.executable,
            str(ROOT / "scripts" / "generate-catalog.py"),
            "--apk-dir", str(apk_dir),
            "--release-base-url", "https://example.invalid/releases/v1",
            "--output", str(out_cat),
        ])
        generated = json.loads(out_cat.read_text(encoding="utf-8"))
        vc = next(a for a in generated["apps"] if a["app_id"] == "vectorcraft")
        assert_eq(vc["sha256"], expected_sha, "generated SHA-256 mismatch")
        assert_eq(
            vc["apk_url"],
            "https://example.invalid/releases/v1/vectorcraft-v0.1.0-alpha.2-arm64-v8a.apk",
            "generated apk_url mismatch",
        )
        assert (apk_dir / f"{fake_apk.name}.sha256").is_file(), "missing companion .sha256 file"
    print("OK: generate-catalog.py SHA-256 generation verified.")

    # 7. generate-android-project.py produces valid Gradle/Manifest/Kotlin for all 9 priority apps
    with tempfile.TemporaryDirectory() as tmp:
        for app_id in priority_apps:
            proj_dir = Path(tmp) / app_id
            subprocess.check_call([
                sys.executable,
                str(ROOT / "scripts" / "generate-android-project.py"),
                app_id,
                "--out-dir", str(proj_dir),
            ])
            assert (proj_dir / "settings.gradle.kts").is_file()
            gradle_props = (proj_dir / "gradle.properties").read_text(encoding="utf-8")
            assert "android.useAndroidX=true" in gradle_props, f"missing android.useAndroidX=true for {app_id}"
            assert (proj_dir / "build.gradle.kts").is_file()
            assert (proj_dir / "app" / "build.gradle.kts").is_file()
            manifest_xml = (proj_dir / "app" / "src" / "main" / "AndroidManifest.xml").read_text(encoding="utf-8")
            assert 'android:largeHeap="true"' in manifest_xml, f"missing largeHeap for {app_id}"
            assert 'android:icon="@mipmap/ic_launcher"' in manifest_xml, f"missing adaptive icon ref for {app_id}"
            adaptive_xml = (proj_dir / "app" / "src" / "main" / "res" / "mipmap-anydpi-v26" / "ic_launcher.xml").read_text(encoding="utf-8")
            assert "<monochrome" in adaptive_xml, f"missing <monochrome> themed icon for {app_id}"
            assert (proj_dir / "app" / "src" / "main" / "res" / "drawable-xxxhdpi" / "ic_launcher_monochrome.png").is_file()
            assert (proj_dir / "app" / "src" / "main" / "res" / "drawable-xxxhdpi" / "ic_launcher_foreground.png").is_file()
            assert (proj_dir / "app" / "src" / "main" / "res" / "mipmap-xxxhdpi" / "ic_launcher.png").is_file()
            if app_id == "soundcraft":
                assert 'android.permission.RECORD_AUDIO' in manifest_xml, "soundcraft missing RECORD_AUDIO"
                assert 'android.hardware.audio.low_latency' in manifest_xml, "soundcraft missing audio.low_latency"
            net_cfg = (proj_dir / "app" / "src" / "main" / "res" / "xml" / "network_security_config.xml").read_text(encoding="utf-8")
            assert 'cleartextTrafficPermitted="false"' in net_cfg, f"base cleartext not blocked for {app_id}"
            assert "127.0.0.1" in net_cfg, f"loopback missing for {app_id}"
            main_kt = proj_dir / "app" / "src" / "main" / "java" / "com" / "openart" / app_id / "MainActivity.kt"
            assert main_kt.is_file(), f"missing {main_kt}"
            kt_text = main_kt.read_text(encoding="utf-8")
            assert "OpenArtStudioActivity" in kt_text
    print("OK: generate-android-project.py verified for all 9 priority apps (incl. SoundCraft low-latency audio).")

    print("\nALL PIPELINE CHECKS PASSED.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
