//! Lenovo Tab Pen Plus stylus pipeline, pressure curves, Krita-style palm rejection,
//! and multi-finger canvas gestures.
//!
//! Pure `std` so all input math and state machines can be unit-tested offline on Linux,
//! macOS, and Windows without an Android NDK.

/// Android `MotionEvent` tool type mapped into platform-neutral enum.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ToolType {
    Stylus,
    Eraser,
    Finger,
    Palm,
    Mouse,
}

/// Hardware stylus side-button flags from `BUTTON_STYLUS_*` and `KEYCODE_STYLUS_*`.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub struct StylusButtons {
    pub primary: bool,
    pub secondary: bool,
}

/// Configurable action for the Lenovo Tab Pen Plus Bluetooth/barrel side button.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum StylusButtonAction {
    EraserHold,
    ColorPicker,
    RightClick,
    QuickRadialMenu,
    NodeEdit,
    SnapToggle,
    RazorSplit,
    KeyframeToggle,
    BeforeAfter,
}

/// A single raw pointer/stylus event sample (including historical & predicted samples).
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct StylusSample {
    pub pointer_id: i32,
    pub x: f32,
    pub y: f32,
    /// Raw Android pressure (`0.0..=1.0`, representing 4,096 hardware levels on Tab Pen Plus).
    pub pressure: f32,
    /// Angle from screen normal in radians (`0.0` = perpendicular).
    pub tilt: f32,
    /// Azimuth orientation in radians (`-PI..=PI`).
    pub orientation: f32,
    pub hover: bool,
    pub active: bool,
    pub tool_type: ToolType,
    pub buttons: StylusButtons,
    pub timestamp_ns: u64,
    pub is_predicted: bool,
}

impl StylusSample {
    pub fn stylus(x: f32, y: f32, pressure: f32, timestamp_ns: u64) -> Self {
        Self {
            pointer_id: 0,
            x,
            y,
            pressure,
            tilt: 0.0,
            orientation: 0.0,
            hover: false,
            active: true,
            tool_type: ToolType::Stylus,
            buttons: StylusButtons::default(),
            timestamp_ns,
            is_predicted: false,
        }
    }

    /// Maps hardware side-button state to the configured drawing action.
    pub fn active_button_action(
        &self,
        primary_action: StylusButtonAction,
        secondary_action: StylusButtonAction,
    ) -> Option<StylusButtonAction> {
        if self.buttons.primary {
            Some(primary_action)
        } else if self.buttons.secondary {
            Some(secondary_action)
        } else {
            None
        }
    }
}

/// Pressure calibration curve tailored to Lenovo Tab Pen Plus (4,096 levels).
#[derive(Debug, Clone, Copy)]
pub struct PressureCurve {
    /// Gamma exponent (`< 1.0` = softer feel, `1.0` = linear, `> 1.0` = firmer feel).
    pub gamma: f32,
    /// Deadzone below which pressure snaps to `0.0`.
    pub min_deadzone: f32,
    /// Upper clamp threshold mapped to `1.0`.
    pub max_threshold: f32,
    /// Exponential smoothing factor (`0.0..=1.0`, higher = less lag, lower = smoother).
    pub smoothing_alpha: f32,
    last_smoothed: Option<f32>,
}

impl Default for PressureCurve {
    fn default() -> Self {
        Self {
            gamma: 0.85,
            min_deadzone: 0.02,
            max_threshold: 0.98,
            smoothing_alpha: 0.65,
            last_smoothed: None,
        }
    }
}

impl PressureCurve {
    pub fn lenovo_tab_pen_plus() -> Self {
        Self::default()
    }

    /// Crisp linear response for CAD drafting, timelines, and audio automation.
    pub fn precision_linear() -> Self {
        Self {
            gamma: 1.0,
            min_deadzone: 0.01,
            max_threshold: 0.99,
            smoothing_alpha: 0.85,
            last_smoothed: None,
        }
    }

    /// Quantizes raw float pressure into discrete 4,096-level steps (0..=4095).
    pub fn to_hardware_level(raw: f32) -> u16 {
        let clamped = raw.clamp(0.0, 1.0);
        (clamped * 4095.0).round() as u16
    }

    /// Applies deadzone, upper clamp, gamma curve, and optional exponential smoothing.
    pub fn apply(&mut self, raw: f32) -> f32 {
        let clamped = raw.clamp(0.0, 1.0);
        let mapped = if clamped <= self.min_deadzone {
            0.0
        } else if clamped >= self.max_threshold {
            1.0
        } else {
            let norm = (clamped - self.min_deadzone) / (self.max_threshold - self.min_deadzone);
            norm.powf(self.gamma.max(0.1))
        };

        let smoothed = match self.last_smoothed {
            Some(prev) => prev + self.smoothing_alpha * (mapped - prev),
            None => mapped,
        };
        self.last_smoothed = Some(smoothed);
        smoothed
    }

    pub fn reset(&mut self) {
        self.last_smoothed = None;
    }
}

/// Krita-style palm rejection filter separating stylus drawing from finger/palm input.
#[derive(Debug, Clone)]
pub struct PalmRejectionFilter {
    /// When true, single-finger input never draws on the canvas (stylus-only draw).
    pub stylus_only_draw: bool,
    /// Milliseconds after the last stylus touch/hover during which single-finger taps are ignored.
    pub cooldown_ms: u64,
    last_stylus_ns: Option<u64>,
    stylus_currently_present: bool,
}

impl Default for PalmRejectionFilter {
    fn default() -> Self {
        Self {
            stylus_only_draw: true,
            cooldown_ms: 350,
            last_stylus_ns: None,
            stylus_currently_present: false,
        }
    }
}

impl PalmRejectionFilter {
    /// Returns `true` if this sample should be accepted for drawing/tool interaction,
    /// or `false` if it must be rejected as palm/accidental touch.
    pub fn allow_draw_sample(&mut self, sample: &StylusSample) -> bool {
        match sample.tool_type {
            ToolType::Stylus | ToolType::Eraser => {
                self.last_stylus_ns = Some(sample.timestamp_ns);
                self.stylus_currently_present = sample.active || sample.hover;
                true
            }
            ToolType::Mouse => true,
            ToolType::Palm => false,
            ToolType::Finger => {
                if self.stylus_only_draw || self.stylus_currently_present {
                    return false;
                }
                if let Some(last_ns) = self.last_stylus_ns {
                    let elapsed_ms = sample.timestamp_ns.saturating_sub(last_ns) / 1_000_000;
                    if elapsed_ms < self.cooldown_ms {
                        return false;
                    }
                }
                true
            }
        }
    }

    pub fn is_in_cooldown(&self, timestamp_ns: u64) -> bool {
        if self.stylus_currently_present {
            return true;
        }
        self.last_stylus_ns
            .map(|last| (timestamp_ns.saturating_sub(last) / 1_000_000) < self.cooldown_ms)
            .unwrap_or(false)
    }

    pub fn on_stylus_lift(&mut self, timestamp_ns: u64) {
        self.stylus_currently_present = false;
        self.last_stylus_ns = Some(timestamp_ns);
    }
}

/// High-level tablet canvas gestures modeled after Krita / Procreate.
#[derive(Debug, Clone, Copy, PartialEq)]
pub enum GestureAction {
    Undo,
    Redo,
    ToggleCanvasOnly,
    Transform {
        pan_dx: f32,
        pan_dy: f32,
        zoom_factor: f32,
        rotation_delta_rad: f32,
    },
}

#[derive(Debug, Clone, Copy)]
pub struct TouchPoint {
    pub id: i32,
    pub x: f32,
    pub y: f32,
}

#[derive(Debug, Default, Clone)]
pub struct CanvasGestureRecognizer {
    active_count: usize,
    max_count_in_sequence: usize,
    sequence_start_ns: u64,
    total_movement_px: f32,
    prev_two_points: Option<(TouchPoint, TouchPoint)>,
}

impl CanvasGestureRecognizer {
    /// Maximum duration (ms) for a multi-finger gesture to qualify as a quick tap.
    const TAP_MAX_DURATION_MS: u64 = 260;
    /// Maximum drift (px) for a multi-finger gesture to qualify as a tap rather than a drag.
    const TAP_MAX_MOVEMENT_PX: f32 = 24.0;

    /// Feeds the current snapshot of finger touch points (excluding stylus/palm).
    /// Returns an optional `GestureAction` when a tap completes or a 2-finger transform updates.
    pub fn update(&mut self, points: &[TouchPoint], timestamp_ns: u64) -> Option<GestureAction> {
        let count = points.len();

        // Sequence started
        if self.active_count == 0 && count > 0 {
            self.active_count = count;
            self.max_count_in_sequence = count;
            self.sequence_start_ns = timestamp_ns;
            self.total_movement_px = 0.0;
            self.prev_two_points = if count == 2 {
                Some((points[0], points[1]))
            } else {
                None
            };
            return None;
        }

        // Sequence ended -> check multi-finger quick tap
        if count == 0 && self.active_count > 0 {
            let duration_ms = timestamp_ns.saturating_sub(self.sequence_start_ns) / 1_000_000;
            let max_fingers = self.max_count_in_sequence;
            let movement = self.total_movement_px;
            self.reset();

            if duration_ms <= Self::TAP_MAX_DURATION_MS && movement <= Self::TAP_MAX_MOVEMENT_PX {
                return match max_fingers {
                    2 => Some(GestureAction::Undo),
                    3 => Some(GestureAction::Redo),
                    4 => Some(GestureAction::ToggleCanvasOnly),
                    _ => None,
                };
            }
            return None;
        }

        self.active_count = count;
        if count > self.max_count_in_sequence {
            self.max_count_in_sequence = count;
        }

        if count == 2 {
            let p0 = points[0];
            let p1 = points[1];
            if let Some((prev0, prev1)) = self.prev_two_points {
                let prev_cx = (prev0.x + prev1.x) * 0.5;
                let prev_cy = (prev0.y + prev1.y) * 0.5;
                let curr_cx = (p0.x + p1.x) * 0.5;
                let curr_cy = (p0.y + p1.y) * 0.5;
                let pan_dx = curr_cx - prev_cx;
                let pan_dy = curr_cy - prev_cy;

                let prev_dist = ((prev1.x - prev0.x).hypot(prev1.y - prev0.y)).max(1.0);
                let curr_dist = ((p1.x - p0.x).hypot(p1.y - p0.y)).max(1.0);
                let zoom_factor = curr_dist / prev_dist;

                let prev_angle = (prev1.y - prev0.y).atan2(prev1.x - prev0.x);
                let curr_angle = (p1.y - p0.y).atan2(p1.x - p0.x);
                let rotation_delta_rad = normalize_angle(curr_angle - prev_angle);

                let move_mag = pan_dx.hypot(pan_dy) + (curr_dist - prev_dist).abs();
                self.total_movement_px += move_mag;
                self.prev_two_points = Some((p0, p1));

                if move_mag > 0.5 {
                    return Some(GestureAction::Transform {
                        pan_dx,
                        pan_dy,
                        zoom_factor,
                        rotation_delta_rad,
                    });
                }
            } else {
                self.prev_two_points = Some((p0, p1));
            }
        } else {
            self.prev_two_points = None;
        }

        None
    }

    pub fn reset(&mut self) {
        self.active_count = 0;
        self.max_count_in_sequence = 0;
        self.sequence_start_ns = 0;
        self.total_movement_px = 0.0;
        self.prev_two_points = None;
    }
}

fn normalize_angle(mut angle: f32) -> f32 {
    let pi = std::f32::consts::PI;
    while angle > pi {
        angle -= 2.0 * pi;
    }
    while angle < -pi {
        angle += 2.0 * pi;
    }
    angle
}
