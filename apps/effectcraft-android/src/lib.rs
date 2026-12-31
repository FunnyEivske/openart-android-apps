//! Thin native Android adapter for **EffectCraft Android** (`com.openart.effectcraft`).

use artcraft_android_shell::{
    AppShellConfig, ShellRuntime, StylusButtonAction, StylusProfile, TabletWorkflowPreset,
};

/// Static Android shell configuration matching `apps-manifest.json`.
pub fn app_shell_config() -> AppShellConfig {
    AppShellConfig {
        app_id: "effectcraft",
        display_name: "EffectCraft Android",
        package_name: "com.openart.effectcraft",
        upstream_repo: "storytold/effectcraft",
        upstream_ui_crate: "effectcraft-ui-egui",
        stylus_profile: StylusProfile::Precision,
        workflow_preset: TabletWorkflowPreset::VfxNodesAndRoto,
        primary_button_default: StylusButtonAction::KeyframeToggle,
        secondary_button_default: StylusButtonAction::QuickRadialMenu,
        lenovo_pen_plus_optimized: true,
        large_heap: true,
        low_latency_audio: false,
        file_extensions: &[".mp4", ".mov", ".json", ".exr"],
    }
}

/// Creates a configured shell runtime tuned for Lenovo Idea Tab Pro Gen 2 (144 Hz).
pub fn create_runtime() -> ShellRuntime {
    ShellRuntime::new(app_shell_config())
}

/// Native Android `GameActivity` entry point used during pinned CI builds.
#[cfg(all(target_os = "android", feature = "android-runtime"))]
#[no_mangle]
pub extern "C" fn android_main(_state: *mut core::ffi::c_void) {
    let _runtime = create_runtime();
    // Upstream `effectcraft-ui-egui` integration attaches here during pinned release builds.
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn config_matches_manifest_defaults() {
        let cfg = app_shell_config();
        assert_eq!(cfg.app_id, "effectcraft");
        assert_eq!(cfg.package_name, "com.openart.effectcraft");
        assert_eq!(cfg.upstream_repo, "storytold/effectcraft");
        assert_eq!(cfg.stylus_profile, StylusProfile::Precision);
        assert_eq!(cfg.workflow_preset, TabletWorkflowPreset::VfxNodesAndRoto);
        assert_eq!(cfg.primary_button_default, StylusButtonAction::KeyframeToggle);
        assert_eq!(cfg.secondary_button_default, StylusButtonAction::QuickRadialMenu);
        assert_eq!(cfg.lenovo_pen_plus_optimized, true);
        assert_eq!(cfg.large_heap, true);
        assert_eq!(cfg.low_latency_audio, false);
        assert!(!cfg.file_extensions.is_empty());

        let rt = create_runtime();
        assert!(!rt.palm_rejection.stylus_only_draw);
        assert!(rt.shortcut_bar.visible);
        assert_eq!(rt.primary_button_action, StylusButtonAction::KeyframeToggle);
        assert_eq!(rt.secondary_button_action, StylusButtonAction::QuickRadialMenu);
        assert_eq!(rt.display.refresh_hz, 144);
    }
}
