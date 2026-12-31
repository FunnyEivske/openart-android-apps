#!/usr/bin/env python3
"""Generates a Gradle Android application project for any native-shell app in apps-manifest.json.

Reuses the shared `crates/artcraft-android-shell/android-shared` Kotlin/Gradle module so
all 16 ArtCraft APKs share identical Lenovo Tab Pen Plus (144 Hz) and SAF behavior.
"""

from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path


def generate_project(root: Path, app_id: str, out_dir: Path) -> Path:
    manifest = json.loads((root / "apps-manifest.json").read_text(encoding="utf-8"))
    app = next((a for a in manifest["apps"] if a["app_id"] == app_id), None)
    if app is None:
        raise SystemExit(f"ERROR: app_id '{app_id}' not found in apps-manifest.json")
    if app.get("source_mode") != "native-shell":
        raise SystemExit(f"ERROR: app_id '{app_id}' is not a native-shell app")

    pkg = app["package_name"]
    pkg_path = pkg.replace(".", "/")
    lib_name = app["crate_name"].replace("-", "_")
    shared_rel = (root / "crates" / "artcraft-android-shell" / "android-shared").resolve()

    out_dir.mkdir(parents=True, exist_ok=True)
    app_dir = out_dir / "app"
    java_dir = app_dir / "src" / "main" / "java" / pkg_path
    jni_dir = app_dir / "src" / "main" / "jniLibs" / "arm64-v8a"
    java_dir.mkdir(parents=True, exist_ok=True)
    jni_dir.mkdir(parents=True, exist_ok=True)

    (out_dir / "settings.gradle.kts").write_text(
        f"""pluginManagement {{
    repositories {{
        google()
        mavenCentral()
        gradlePluginPortal()
    }}
}}
dependencyResolutionManagement {{
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {{
        google()
        mavenCentral()
    }}
}}
rootProject.name = "{app['crate_name']}"
include(":app", ":android-shared")
project(":android-shared").projectDir = file("{shared_rel}")
""",
        encoding="utf-8",
    )

    (out_dir / "build.gradle.kts").write_text(
        """plugins {
    id("com.android.application") version "8.7.2" apply false
    id("com.android.library") version "8.7.2" apply false
    id("org.jetbrains.kotlin.android") version "2.0.21" apply false
}
""",
        encoding="utf-8",
    )

    (app_dir / "build.gradle.kts").write_text(
        f"""plugins {{
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}}

android {{
    namespace = "{pkg}"
    compileSdk = 35

    defaultConfig {{
        applicationId = "{pkg}"
        minSdk = 29
        targetSdk = 35
        versionCode = {int(app['version_code'])}
        versionName = "{app['version_name']}"
        ndk {{
            abiFilters += listOf("arm64-v8a")
        }}
    }}

    signingConfigs {{
        create("release") {{
            val ksPath = System.getenv("ANDROID_KEYSTORE_PATH")
            if (!ksPath.isNullOrBlank()) {{
                storeFile = file(ksPath)
                storePassword = System.getenv("ANDROID_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("ANDROID_KEY_ALIAS")
                keyPassword = System.getenv("ANDROID_KEY_PASSWORD")
            }}
        }}
    }}

    buildTypes {{
        release {{
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("release")
        }}
    }}

    compileOptions {{
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }}

    kotlinOptions {{
        jvmTarget = "17"
    }}
}}

dependencies {{
    implementation(project(":android-shared"))
    implementation("androidx.core:core-ktx:1.15.0")
}}
""",
        encoding="utf-8",
    )

    permissions_xml = "".join(
        f'    <uses-permission android:name="{perm}" />\n'
        for perm in app.get("android_permissions", [])
    )
    features_xml = ""
    if app.get("low_latency_audio", False):
        features_xml = (
            '    <uses-feature android:name="android.hardware.audio.low_latency" android:required="false" />\n'
            '    <uses-feature android:name="android.hardware.audio.pro" android:required="false" />\n'
        )
    large_heap_attr = '\n        android:largeHeap="true"' if app.get("large_heap", True) else ""

    (app_dir / "src" / "main" / "AndroidManifest.xml").write_text(
        f"""<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android">
{permissions_xml}{features_xml}    <application
        android:label="{app['name']}"
        android:hardwareAccelerated="true"{large_heap_attr}
        android:resizeableActivity="true"
        android:theme="@style/Theme.AppCompat.NoActionBar">
        <activity
            android:name=".MainActivity"
            android:exported="true"
            android:configChanges="orientation|screenSize|screenLayout|keyboardHidden|keyboard|density">
            <meta-data android:name="android.app.lib_name" android:value="{lib_name}" />
            <intent-filter>
                <action android:name="android.intent.action.MAIN" />
                <category android:name="android.intent.category.LAUNCHER" />
            </intent-filter>
        </activity>
    </application>
</manifest>
""",
        encoding="utf-8",
    )

    (java_dir / "MainActivity.kt").write_text(
        f"""package {pkg}

import com.openart.shell.OpenArtActivity

class MainActivity : OpenArtActivity() {{
    companion object {{
        init {{
            System.loadLibrary("{lib_name}")
        }}
    }}
}}
""",
        encoding="utf-8",
    )

    print(f"Generated Android project for {app_id} at {out_dir}")
    return out_dir


def main() -> int:
    root = Path(__file__).resolve().parent.parent
    parser = argparse.ArgumentParser(description="Generate Gradle Android project for an ArtCraft app")
    parser.add_argument("app_id", help="App ID from apps-manifest.json (e.g. vectorcraft)")
    parser.add_argument("--out-dir", type=Path, required=True)
    args = parser.parse_args()
    generate_project(root, args.app_id, args.out_dir)
    return 0


if __name__ == "__main__":
    sys.exit(main())
