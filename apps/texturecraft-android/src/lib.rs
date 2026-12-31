//! Thin native Android adapter for **TextureCraft Android** (`com.openart.texturecraft`).

use artcraft_android_shell::{
    AppShellConfig, ShellRuntime, StylusButtonAction, StylusProfile, TabletWorkflowPreset,
};

/// Static Android shell configuration matching `apps-manifest.json`.
pub fn app_shell_config() -> AppShellConfig {
    AppShellConfig {
        app_id: "texturecraft",
        display_name: "TextureCraft Android",
        package_name: "com.openart.texturecraft",
        upstream_repo: "storytold/texturecraft",
        upstream_ui_crate: "texturecraft-ui-egui",
        stylus_profile: StylusProfile::Drawing,
        workflow_preset: TabletWorkflowPreset::RasterPainting,
        primary_button_default: StylusButtonAction::EraserHold,
        secondary_button_default: StylusButtonAction::ColorPicker,
        lenovo_pen_plus_optimized: true,
        large_heap: true,
        low_latency_audio: false,
        file_extensions: &[".obj", ".fbx", ".gltf", ".glb", ".png", ".exr"],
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
    // Upstream `texturecraft-ui-egui` integration attaches here during pinned release builds.
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn config_matches_manifest_defaults() {
        let cfg = app_shell_config();
        assert_eq!(cfg.app_id, "texturecraft");
        assert_eq!(cfg.package_name, "com.openart.texturecraft");
        assert_eq!(cfg.upstream_repo, "storytold/texturecraft");
        assert_eq!(cfg.stylus_profile, StylusProfile::Drawing);
        assert_eq!(cfg.workflow_preset, TabletWorkflowPreset::RasterPainting);
        assert_eq!(cfg.primary_button_default, StylusButtonAction::EraserHold);
        assert_eq!(cfg.secondary_button_default, StylusButtonAction::ColorPicker);
        assert_eq!(cfg.lenovo_pen_plus_optimized, true);
        assert_eq!(cfg.large_heap, true);
        assert_eq!(cfg.low_latency_audio, false);
        assert!(!cfg.file_extensions.is_empty());

        let rt = create_runtime();
        assert!(rt.palm_rejection.stylus_only_draw);
        
        assert_eq!(rt.primary_button_action, StylusButtonAction::EraserHold);
        assert_eq!(rt.secondary_button_action, StylusButtonAction::ColorPicker);
        assert_eq!(rt.display.refresh_hz, 144);
    }
}
