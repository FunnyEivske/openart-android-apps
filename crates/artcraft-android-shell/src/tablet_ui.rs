//! Tablet display scaling, 144 Hz refresh hints, edge-to-edge safe insets,
//! and floating touch shortcut bars for Android tablets.

use crate::StylusProfile;

/// Edge-to-edge window insets in density-independent pixels (dp) for Android 16.
#[derive(Debug, Clone, Copy, Default, PartialEq)]
pub struct SafeInsets {
    pub top_dp: f32,
    pub bottom_dp: f32,
    pub left_dp: f32,
    pub right_dp: f32,
}

/// Physical display configuration and computed `egui` UI scale.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct DisplayProfile {
    pub device_name: &'static str,
    pub width_px: u32,
    pub height_px: u32,
    pub refresh_hz: u32,
    pub density_dpi: u32,
    pub min_touch_target_dp: f32,
    pub safe_insets: SafeInsets,
}

impl DisplayProfile {
    /// Target profile for **Lenovo Idea Tab Pro Gen 2** (13" 3.5K, 16:10, 144 Hz).
    pub fn lenovo_idea_tab_pro_gen2() -> Self {
        Self {
            device_name: "Lenovo Idea Tab Pro Gen 2",
            width_px: 3504,
            height_px: 2190,
            refresh_hz: 144,
            density_dpi: 320, // xhdpi tablet density (~2.0x)
            min_touch_target_dp: 44.0,
            safe_insets: SafeInsets {
                top_dp: 24.0,
                bottom_dp: 16.0,
                left_dp: 0.0,
                right_dp: 0.0,
            },
        }
    }

    /// Optimal `pixels_per_point` scale factor for immediate-mode `egui` toolbars on HiDPI tablets.
    pub fn recommended_pixels_per_point(&self) -> f32 {
        let base = (self.density_dpi as f32) / 160.0;
        base.clamp(1.25, 3.0)
    }

    /// Minimum pixel hit area matching Material / Android accessibility guidelines (`44dp`).
    pub fn min_touch_target_px(&self) -> f32 {
        self.min_touch_target_dp * self.recommended_pixels_per_point()
    }

    /// Effective logical viewport size in dp excluding system insets.
    pub fn usable_logical_size(&self) -> (f32, f32) {
        let scale = self.recommended_pixels_per_point();
        let w = (self.width_px as f32 / scale) - self.safe_insets.left_dp - self.safe_insets.right_dp;
        let h = (self.height_px as f32 / scale) - self.safe_insets.top_dp - self.safe_insets.bottom_dp;
        (w.max(0.0), h.max(0.0))
    }
}

/// Tailored tablet studio preset configuring shortcut pills, modifiers, and ergonomics.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum TabletWorkflowPreset {
    VectorIllustration,
    RasterPainting,
    CadPrecision,
    VideoTimeline,
    VfxNodesAndRoto,
    PageLayout,
    UiDesign,
    RawPhotoGrading,
    AudioDaw,
    StandardOffice,
}

/// Compact floating pill buttons displayed on the edge of the tablet canvas.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum FloatingShortcutAction {
    Undo,
    Redo,
    ShiftModifier,
    CtrlModifier,
    AltModifier,
    ToggleStylusOnly,
    ToggleFullscreen,
    ToggleSnap,
    ToggleOrtho,
    MeasureTool,
    PlayPause,
    RazorSplit,
    KeyframeToggle,
    MaskToggle,
    BeforeAfter,
    ToggleGuides,
    RecordToggle,
    LoopToggle,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct FloatingShortcutBar {
    pub visible: bool,
    pub actions: Vec<FloatingShortcutAction>,
}

impl FloatingShortcutBar {
    pub fn for_workflow(workflow: TabletWorkflowPreset) -> Self {
        use FloatingShortcutAction::*;
        match workflow {
            TabletWorkflowPreset::VectorIllustration => Self {
                visible: true,
                actions: vec![
                    Undo,
                    Redo,
                    ShiftModifier,
                    CtrlModifier,
                    AltModifier,
                    ToggleSnap,
                    ToggleStylusOnly,
                    ToggleFullscreen,
                ],
            },
            TabletWorkflowPreset::RasterPainting => Self {
                visible: true,
                actions: vec![
                    Undo,
                    Redo,
                    ShiftModifier,
                    AltModifier,
                    MaskToggle,
                    ToggleStylusOnly,
                    ToggleFullscreen,
                ],
            },
            TabletWorkflowPreset::CadPrecision => Self {
                visible: true,
                actions: vec![
                    Undo,
                    Redo,
                    ShiftModifier,
                    ToggleSnap,
                    ToggleOrtho,
                    MeasureTool,
                    ToggleStylusOnly,
                    ToggleFullscreen,
                ],
            },
            TabletWorkflowPreset::VideoTimeline => Self {
                visible: true,
                actions: vec![
                    Undo,
                    Redo,
                    PlayPause,
                    RazorSplit,
                    ToggleSnap,
                    LoopToggle,
                    ToggleFullscreen,
                ],
            },
            TabletWorkflowPreset::VfxNodesAndRoto => Self {
                visible: true,
                actions: vec![
                    Undo,
                    Redo,
                    PlayPause,
                    KeyframeToggle,
                    MaskToggle,
                    ToggleStylusOnly,
                    ToggleFullscreen,
                ],
            },
            TabletWorkflowPreset::PageLayout => Self {
                visible: true,
                actions: vec![
                    Undo,
                    Redo,
                    ShiftModifier,
                    ToggleGuides,
                    ToggleSnap,
                    ToggleFullscreen,
                ],
            },
            TabletWorkflowPreset::UiDesign => Self {
                visible: true,
                actions: vec![
                    Undo,
                    Redo,
                    ShiftModifier,
                    CtrlModifier,
                    AltModifier,
                    ToggleGuides,
                    ToggleSnap,
                    ToggleFullscreen,
                ],
            },
            TabletWorkflowPreset::RawPhotoGrading => Self {
                visible: true,
                actions: vec![
                    Undo,
                    Redo,
                    BeforeAfter,
                    MaskToggle,
                    ToggleStylusOnly,
                    ToggleFullscreen,
                ],
            },
            TabletWorkflowPreset::AudioDaw => Self {
                visible: true,
                actions: vec![
                    Undo,
                    Redo,
                    PlayPause,
                    RecordToggle,
                    RazorSplit,
                    LoopToggle,
                    ToggleSnap,
                    ToggleFullscreen,
                ],
            },
            TabletWorkflowPreset::StandardOffice => Self {
                visible: false,
                actions: vec![Undo, Redo, ToggleFullscreen],
            },
        }
    }

    pub fn for_profile(profile: StylusProfile) -> Self {
        match profile {
            StylusProfile::Drawing => Self::for_workflow(TabletWorkflowPreset::RasterPainting),
            StylusProfile::Precision => Self::for_workflow(TabletWorkflowPreset::CadPrecision),
            StylusProfile::Navigation => Self::for_workflow(TabletWorkflowPreset::StandardOffice),
        }
    }
}
