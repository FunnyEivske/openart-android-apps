//! Shared native Android shell crate used by all 16 ArtCraft Android apps.
//!
//! Provides Lenovo Idea Tab Pro Gen 2 (144 Hz, 3504×2190) display tuning,
//! Lenovo Tab Pen Plus (4,096 pressure levels, tilt, hover, palm rejection,
//! side button) input processing, Krita-style multi-finger gestures, and
//! Android Storage Access Framework (SAF) descriptors.

pub mod jni_bridge;
pub mod storage;
pub mod stylus;
pub mod tablet_ui;

pub use jni_bridge::{BridgeEvent, InputEventQueue};
pub use storage::{SafAction, SafFileRequest, SafFileResult, WorkspacePaths};
pub use stylus::{
    CanvasGestureRecognizer, GestureAction, PalmRejectionFilter, PressureCurve,
    StylusButtonAction, StylusButtons, StylusSample, ToolType,
};
pub use tablet_ui::{
    DisplayProfile, FloatingShortcutAction, FloatingShortcutBar, SafeInsets, TabletWorkflowPreset,
};

/// High-level input tuning profile assigned to each ArtCraft Android app.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum StylusProfile {
    /// Full drawing mode: stylus-only draw, palm rejection, 4,096 pressure curve, floating pills.
    Drawing,
    /// Precision editing mode: timeline/node precision, compact shortcut bar.
    Precision,
    /// Navigation/productivity mode: finger & mouse friendly with optional stylus pointer.
    Navigation,
}

/// Static app configuration declared by each thin `apps/*-android` crate.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct AppShellConfig {
    pub app_id: &'static str,
    pub display_name: &'static str,
    pub package_name: &'static str,
    pub upstream_repo: &'static str,
    pub upstream_ui_crate: &'static str,
    pub stylus_profile: StylusProfile,
    pub workflow_preset: TabletWorkflowPreset,
    pub primary_button_default: StylusButtonAction,
    pub secondary_button_default: StylusButtonAction,
    pub lenovo_pen_plus_optimized: bool,
    pub large_heap: bool,
    pub low_latency_audio: bool,
    pub file_extensions: &'static [&'static str],
}

/// Live runtime state managed per Android app instance.
#[derive(Debug, Clone)]
pub struct ShellRuntime {
    pub config: AppShellConfig,
    pub display: DisplayProfile,
    pub pressure_curve: PressureCurve,
    pub palm_rejection: PalmRejectionFilter,
    pub gestures: CanvasGestureRecognizer,
    pub shortcut_bar: FloatingShortcutBar,
    pub workspace: WorkspacePaths,
    pub primary_button_action: StylusButtonAction,
    pub secondary_button_action: StylusButtonAction,
    pub event_queue: InputEventQueue,
}

impl ShellRuntime {
    pub fn new(config: AppShellConfig) -> Self {
        let mut palm_rejection = PalmRejectionFilter::default();
        palm_rejection.stylus_only_draw = matches!(config.stylus_profile, StylusProfile::Drawing);

        let pressure_curve = match config.stylus_profile {
            StylusProfile::Precision => PressureCurve::precision_linear(),
            _ => PressureCurve::lenovo_tab_pen_plus(),
        };
        let shortcut_bar = FloatingShortcutBar::for_workflow(config.workflow_preset);
        let workspace = WorkspacePaths::for_app(config.display_name);
        let primary_button_action = config.primary_button_default;
        let secondary_button_action = config.secondary_button_default;

        Self {
            config,
            display: DisplayProfile::lenovo_idea_tab_pro_gen2(),
            pressure_curve,
            palm_rejection,
            gestures: CanvasGestureRecognizer::default(),
            shortcut_bar,
            workspace,
            primary_button_action,
            secondary_button_action,
            event_queue: InputEventQueue::new(),
        }
    }

    /// Processes a raw sample through palm rejection and pressure calibration.
    /// Returns `None` if rejected as palm or accidental touch.
    pub fn process_draw_sample(&mut self, mut sample: StylusSample) -> Option<StylusSample> {
        if !self.palm_rejection.allow_draw_sample(&sample) {
            return None;
        }
        if matches!(sample.tool_type, ToolType::Stylus | ToolType::Eraser) && !sample.hover {
            sample.pressure = self.pressure_curve.apply(sample.pressure);
        }
        Some(sample)
    }

    /// Builds a Storage Access Framework file-open request for this app's file formats.
    pub fn create_open_request(&self, request_id: u64) -> SafFileRequest {
        SafFileRequest::open(request_id, self.config.file_extensions)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::stylus::TouchPoint;

    fn sample_config(profile: StylusProfile) -> AppShellConfig {
        AppShellConfig {
            app_id: "vectorcraft",
            display_name: "VectorCraft Android",
            package_name: "com.openart.vectorcraft",
            upstream_repo: "storytold/vectorcraft",
            upstream_ui_crate: "vectorcraft-ui-egui",
            stylus_profile: profile,
            workflow_preset: TabletWorkflowPreset::VectorIllustration,
            primary_button_default: StylusButtonAction::NodeEdit,
            secondary_button_default: StylusButtonAction::ColorPicker,
            lenovo_pen_plus_optimized: true,
            large_heap: true,
            low_latency_audio: false,
            file_extensions: &[".svg", ".vectorcraft"],
        }
    }

    #[test]
    fn all_nine_priority_workflow_presets_have_visible_shortcut_bars() {
        let presets = [
            TabletWorkflowPreset::VectorIllustration,
            TabletWorkflowPreset::RasterPainting,
            TabletWorkflowPreset::CadPrecision,
            TabletWorkflowPreset::VideoTimeline,
            TabletWorkflowPreset::VfxNodesAndRoto,
            TabletWorkflowPreset::PageLayout,
            TabletWorkflowPreset::UiDesign,
            TabletWorkflowPreset::RawPhotoGrading,
            TabletWorkflowPreset::AudioDaw,
        ];
        for preset in presets {
            let bar = FloatingShortcutBar::for_workflow(preset);
            assert!(bar.visible, "priority preset {:?} should show floating shortcut bar", preset);
            assert!(
                bar.actions.len() >= 5,
                "priority preset {:?} should provide rich studio controls",
                preset
            );
            assert!(bar.actions.contains(&FloatingShortcutAction::Undo));
            assert!(bar.actions.contains(&FloatingShortcutAction::Redo));
        }

        let linear = PressureCurve::precision_linear();
        assert!((linear.gamma - 1.0).abs() < 0.001);
        let office = FloatingShortcutBar::for_workflow(TabletWorkflowPreset::StandardOffice);
        assert!(!office.visible);
    }

    #[test]
    fn pressure_curve_quantizes_4096_levels() {
        assert_eq!(PressureCurve::to_hardware_level(0.0), 0);
        assert_eq!(PressureCurve::to_hardware_level(1.0), 4095);
        assert_eq!(PressureCurve::to_hardware_level(-0.5), 0);
        assert_eq!(PressureCurve::to_hardware_level(1.5), 4095);
        let mid = PressureCurve::to_hardware_level(0.5);
        assert!((2047..=2048).contains(&mid));
    }

    #[test]
    fn pressure_curve_deadzone_and_smoothing() {
        let mut curve = PressureCurve::lenovo_tab_pen_plus();
        assert_eq!(curve.apply(0.01), 0.0);
        let p1 = curve.apply(0.5);
        assert!(p1 > 0.0 && p1 < 1.0);
        let p2 = curve.apply(1.0);
        assert!(p2 > p1 && p2 < 1.0);
        curve.reset();
        assert_eq!(curve.apply(1.0), 1.0);
    }

    #[test]
    fn palm_rejection_drops_palm_and_finger_in_drawing_mode() {
        let mut runtime = ShellRuntime::new(sample_config(StylusProfile::Drawing));
        let palm = StylusSample {
            tool_type: ToolType::Palm,
            ..StylusSample::stylus(10.0, 20.0, 0.5, 1_000_000)
        };
        assert!(runtime.process_draw_sample(palm).is_none());

        let finger = StylusSample {
            tool_type: ToolType::Finger,
            ..StylusSample::stylus(10.0, 20.0, 0.5, 2_000_000)
        };
        assert!(runtime.process_draw_sample(finger).is_none());

        let stylus = StylusSample::stylus(10.0, 20.0, 0.6, 3_000_000);
        assert!(runtime.process_draw_sample(stylus).is_some());
    }

    #[test]
    fn palm_rejection_respects_cooldown_when_finger_draw_enabled() {
        let mut filter = PalmRejectionFilter::default();
        filter.stylus_only_draw = false;
        filter.cooldown_ms = 350;
        let pen = StylusSample::stylus(50.0, 50.0, 0.5, 1_000_000_000);
        assert!(filter.allow_draw_sample(&pen));
        filter.on_stylus_lift(1_000_000_000);

        let early_finger = StylusSample {
            tool_type: ToolType::Finger,
            ..StylusSample::stylus(52.0, 52.0, 0.4, 1_200_000_000)
        };
        assert!(filter.is_in_cooldown(early_finger.timestamp_ns));
        assert!(!filter.allow_draw_sample(&early_finger));

        let late_finger = StylusSample {
            tool_type: ToolType::Finger,
            ..StylusSample::stylus(52.0, 52.0, 0.4, 1_500_000_000)
        };
        assert!(!filter.is_in_cooldown(late_finger.timestamp_ns));
        assert!(filter.allow_draw_sample(&late_finger));
    }

    #[test]
    fn hover_sample_skips_pressure_smoothing_and_tracks_presence() {
        let mut runtime = ShellRuntime::new(sample_config(StylusProfile::Drawing));
        let hover = StylusSample {
            hover: true,
            active: false,
            pressure: 0.0,
            ..StylusSample::stylus(100.0, 200.0, 0.0, 500_000_000)
        };
        let out = runtime.process_draw_sample(hover).expect("hover accepted");
        assert!(out.hover);
        assert!(runtime.palm_rejection.is_in_cooldown(600_000_000));
    }

    #[test]
    fn stylus_side_buttons_map_to_actions() {
        let mut s = StylusSample::stylus(1.0, 2.0, 0.5, 1);
        assert_eq!(
            s.active_button_action(StylusButtonAction::EraserHold, StylusButtonAction::ColorPicker),
            None
        );
        s.buttons.primary = true;
        assert_eq!(
            s.active_button_action(StylusButtonAction::EraserHold, StylusButtonAction::ColorPicker),
            Some(StylusButtonAction::EraserHold)
        );
        s.buttons.primary = false;
        s.buttons.secondary = true;
        assert_eq!(
            s.active_button_action(StylusButtonAction::EraserHold, StylusButtonAction::ColorPicker),
            Some(StylusButtonAction::ColorPicker)
        );
    }

    #[test]
    fn gesture_two_finger_tap_triggers_undo() {
        let mut g = CanvasGestureRecognizer::default();
        let pts = [
            TouchPoint { id: 0, x: 100.0, y: 100.0 },
            TouchPoint { id: 1, x: 200.0, y: 100.0 },
        ];
        assert_eq!(g.update(&pts, 0), None);
        assert_eq!(g.update(&[], 120_000_000), Some(GestureAction::Undo));
    }

    #[test]
    fn gesture_three_finger_tap_triggers_redo() {
        let mut g = CanvasGestureRecognizer::default();
        let pts = [
            TouchPoint { id: 0, x: 100.0, y: 100.0 },
            TouchPoint { id: 1, x: 150.0, y: 100.0 },
            TouchPoint { id: 2, x: 200.0, y: 100.0 },
        ];
        assert_eq!(g.update(&pts, 0), None);
        assert_eq!(g.update(&[], 150_000_000), Some(GestureAction::Redo));
    }

    #[test]
    fn gesture_four_finger_tap_toggles_canvas_only() {
        let mut g = CanvasGestureRecognizer::default();
        let pts = [
            TouchPoint { id: 0, x: 100.0, y: 100.0 },
            TouchPoint { id: 1, x: 140.0, y: 100.0 },
            TouchPoint { id: 2, x: 180.0, y: 100.0 },
            TouchPoint { id: 3, x: 220.0, y: 100.0 },
        ];
        assert_eq!(g.update(&pts, 0), None);
        assert_eq!(g.update(&[], 140_000_000), Some(GestureAction::ToggleCanvasOnly));
    }

    #[test]
    fn gesture_two_finger_pinch_zoom_and_pan() {
        let mut g = CanvasGestureRecognizer::default();
        let start = [
            TouchPoint { id: 0, x: 100.0, y: 100.0 },
            TouchPoint { id: 1, x: 200.0, y: 100.0 },
        ];
        let moved = [
            TouchPoint { id: 0, x: 60.0, y: 120.0 },
            TouchPoint { id: 1, x: 260.0, y: 120.0 },
        ];
        assert_eq!(g.update(&start, 0), None);
        match g.update(&moved, 50_000_000) {
            Some(GestureAction::Transform { pan_dx, pan_dy, zoom_factor, .. }) => {
                assert!((pan_dx - 10.0).abs() < 0.01);
                assert!((pan_dy - 20.0).abs() < 0.01);
                assert!((zoom_factor - 2.0).abs() < 0.01);
            }
            other => panic!("expected Transform gesture, got {:?}", other),
        }
    }

    #[test]
    fn lenovo_display_profile_scales_properly() {
        let profile = DisplayProfile::lenovo_idea_tab_pro_gen2();
        assert_eq!(profile.width_px, 3504);
        assert_eq!(profile.height_px, 2190);
        assert_eq!(profile.refresh_hz, 144);
        assert!((profile.recommended_pixels_per_point() - 2.0).abs() < 0.01);
        assert!((profile.min_touch_target_px() - 88.0).abs() < 0.01);
        let (w, h) = profile.usable_logical_size();
        assert!(w > 1700.0 && h > 1000.0);
    }

    #[test]
    fn saf_request_and_event_queue_roundtrip() {
        let runtime = ShellRuntime::new(sample_config(StylusProfile::Drawing));
        let req = runtime.create_open_request(42);
        assert_eq!(req.action, SafAction::OpenDocument);
        assert_eq!(req.extensions, vec![".svg", ".vectorcraft"]);
        assert_eq!(runtime.workspace.root_relative_path, "Documents/OpenArt/VectorCraft_Android");

        runtime.event_queue.push(BridgeEvent::SafResult(SafFileResult {
            request_id: 42,
            content_uri: "content://com.android.externalstorage/doc/1".into(),
            display_name: "logo.svg".into(),
            bytes: Some(b"<svg/>".to_vec()),
            cancelled: false,
        }));
        assert_eq!(runtime.event_queue.len(), 1);
        let events = runtime.event_queue.drain();
        assert_eq!(events.len(), 1);
        assert!(runtime.event_queue.is_empty());
    }
}
