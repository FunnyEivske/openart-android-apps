//! Thin native Android adapter for **VectorCraft Android** (`com.openart.vectorcraft`).
//!
//! ## Upstream Adapter Wiring (`storytold/vectorcraft`)
//! When CI builds a pinned `storytold/vectorcraft` commit with `--features android-runtime`:
//! - Mount `vectorcraft_ui_egui` inside `eframe` with `wgpu` backend (`gles`/`vulkan` fallback).
//! - Wire `vectorcraft_ui_egui::Services` file open/save callbacks to `OpenArtActivity` SAF helpers.
//! - Feed drained `ShellRuntime::event_queue` stylus/hover/tilt/button samples into the `egui` input layer.
//! - Enable `PalmRejectionFilter` (`stylus_only_draw = true`) so Lenovo Tab Pen Plus draws while fingers pan/zoom/undo/redo.

use artcraft_android_shell::{
    AppShellConfig, ShellRuntime, StylusButtonAction, StylusProfile, TabletWorkflowPreset,
};

/// Static Android shell configuration matching `apps-manifest.json`.
pub fn app_shell_config() -> AppShellConfig {
    AppShellConfig {
        app_id: "vectorcraft",
        display_name: "VectorCraft Android",
        package_name: "com.openart.vectorcraft",
        upstream_repo: "storytold/vectorcraft",
        upstream_ui_crate: "vectorcraft-ui-egui",
        stylus_profile: StylusProfile::Drawing,
        workflow_preset: TabletWorkflowPreset::VectorIllustration,
        primary_button_default: StylusButtonAction::NodeEdit,
        secondary_button_default: StylusButtonAction::ColorPicker,
        lenovo_pen_plus_optimized: true,
        large_heap: true,
        low_latency_audio: false,
        file_extensions: &[".svg", ".eps", ".ai", ".vectorcraft", ".pdf"],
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
    // Upstream `vectorcraft-ui-egui` integration attaches here during pinned release builds.
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn config_matches_manifest_defaults() {
        let cfg = app_shell_config();
        assert_eq!(cfg.app_id, "vectorcraft");
        assert_eq!(cfg.package_name, "com.openart.vectorcraft");
        assert_eq!(cfg.upstream_repo, "storytold/vectorcraft");
        assert_eq!(cfg.stylus_profile, StylusProfile::Drawing);
        assert_eq!(cfg.workflow_preset, TabletWorkflowPreset::VectorIllustration);
        assert_eq!(cfg.primary_button_default, StylusButtonAction::NodeEdit);
        assert_eq!(cfg.secondary_button_default, StylusButtonAction::ColorPicker);
        assert_eq!(cfg.lenovo_pen_plus_optimized, true);
        assert_eq!(cfg.large_heap, true);
        assert_eq!(cfg.low_latency_audio, false);
        assert!(!cfg.file_extensions.is_empty());

        let rt = create_runtime();
        assert!(rt.palm_rejection.stylus_only_draw);
        assert!(rt.shortcut_bar.visible);
        assert_eq!(rt.primary_button_action, StylusButtonAction::NodeEdit);
        assert_eq!(rt.secondary_button_action, StylusButtonAction::ColorPicker);
        assert_eq!(rt.display.refresh_hz, 144);
    }
}
