#!/usr/bin/env python3
"""Generates a Gradle Android application project for any native-shell app in apps-manifest.json.

Reuses the shared `crates/artcraft-android-shell/android-shared` Kotlin/Gradle module so
all ArtCraft APKs share identical Lenovo Idea Tab Pro Gen 2 (144 Hz), Lenovo Tab Pen Plus,
COOP/COEP offline loopback server, and Android SAF behavior.
"""

from __future__ import annotations

import argparse
import json
import shutil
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
    shared_rel = (root / "crates" / "artcraft-android-shell" / "android-shared").resolve()
    app_icon_dir = root / "branding" / "icons" / app_id
    logo_src = root / "branding" / "openart-logo.png"

    out_dir.mkdir(parents=True, exist_ok=True)
    app_dir = out_dir / "app"
    res_dir = app_dir / "src" / "main" / "res"
    java_dir = app_dir / "src" / "main" / "java" / pkg_path
    xml_dir = res_dir / "xml"
    drawable_xxxhdpi_dir = res_dir / "drawable-xxxhdpi"
    mipmap_xxxhdpi_dir = res_dir / "mipmap-xxxhdpi"
    mipmap_anydpi_dir = res_dir / "mipmap-anydpi-v26"
    values_dir = res_dir / "values"
    studio_assets_dir = app_dir / "src" / "main" / "assets" / "studio"
    for d in (
        java_dir,
        xml_dir,
        drawable_xxxhdpi_dir,
        mipmap_xxxhdpi_dir,
        mipmap_anydpi_dir,
        values_dir,
        studio_assets_dir,
    ):
        d.mkdir(parents=True, exist_ok=True)

    if (app_icon_dir / "ic_launcher_foreground.png").is_file() and (
        app_icon_dir / "ic_launcher_monochrome.png"
    ).is_file():
        colors = json.loads((app_icon_dir / "colors.json").read_text(encoding="utf-8"))
        dark_bg = colors["dark_bg"]
        shutil.copy2(
            app_icon_dir / "ic_launcher_foreground.png",
            drawable_xxxhdpi_dir / "ic_launcher_foreground.png",
        )
        shutil.copy2(
            app_icon_dir / "ic_launcher_monochrome.png",
            drawable_xxxhdpi_dir / "ic_launcher_monochrome.png",
        )
        shutil.copy2(app_icon_dir / "ic_launcher.png", mipmap_xxxhdpi_dir / "ic_launcher.png")
        shutil.copy2(app_icon_dir / "ic_launcher.png", mipmap_xxxhdpi_dir / "ic_launcher_round.png")
        (values_dir / "ic_launcher_background.xml").write_text(
            f"""<?xml version="1.0" encoding="utf-8"?>
<resources>
    <color name="ic_launcher_background">{dark_bg}</color>
</resources>
""",
            encoding="utf-8",
        )
        adaptive_xml = """<?xml version="1.0" encoding="utf-8"?>
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@color/ic_launcher_background" />
    <foreground android:drawable="@drawable/ic_launcher_foreground" />
    <monochrome android:drawable="@drawable/ic_launcher_monochrome" />
</adaptive-icon>
"""
        (mipmap_anydpi_dir / "ic_launcher.xml").write_text(adaptive_xml, encoding="utf-8")
        (mipmap_anydpi_dir / "ic_launcher_round.xml").write_text(adaptive_xml, encoding="utf-8")
        icon_attr = '\n        android:icon="@mipmap/ic_launcher"\n        android:roundIcon="@mipmap/ic_launcher_round"'
    elif logo_src.is_file():
        drawable_dir = res_dir / "drawable"
        drawable_dir.mkdir(parents=True, exist_ok=True)
        shutil.copy2(logo_src, drawable_dir / "ic_launcher.png")
        icon_attr = '\n        android:icon="@drawable/ic_launcher"\n        android:roundIcon="@drawable/ic_launcher"'
    else:
        icon_attr = ""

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

    (out_dir / "gradle.properties").write_text(
        """android.useAndroidX=true
android.enableJetifier=false
org.gradle.jvmargs=-Xmx4g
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

    androidResources {{
        noCompress += listOf("ttf", "otf", "woff2")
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
    implementation("androidx.appcompat:appcompat:1.7.0")
}}
""",
        encoding="utf-8",
    )

    # Loopback-only cleartext network policy strictly for LocalStudioServer (127.0.0.1 / localhost).
    (xml_dir / "network_security_config.xml").write_text(
        """<?xml version="1.0" encoding="utf-8"?>
<network-security-config>
    <base-config cleartextTrafficPermitted="false" />
    <domain-config cleartextTrafficPermitted="true">
        <domain includeSubdomains="false">127.0.0.1</domain>
        <domain includeSubdomains="false">localhost</domain>
    </domain-config>
</network-security-config>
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
{permissions_xml}{features_xml}    <uses-permission android:name="android.permission.INTERNET" />
    <application
        android:label="{app['name']}"{icon_attr}
        android:hardwareAccelerated="true"{large_heap_attr}
        android:resizeableActivity="true"
        android:networkSecurityConfig="@xml/network_security_config"
        android:theme="@style/Theme.AppCompat.NoActionBar">
        <activity
            android:name=".MainActivity"
            android:exported="true"
            android:configChanges="orientation|screenSize|screenLayout|keyboardHidden|keyboard|density">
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

    folder_name = app["name"].replace(" ", "_")
    (java_dir / "MainActivity.kt").write_text(
        f"""package {pkg}

import com.openart.shell.OpenArtStudioActivity

class MainActivity : OpenArtStudioActivity() {{
    override val appFolderName: String = "{folder_name}"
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
