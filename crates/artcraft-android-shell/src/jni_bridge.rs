//! Thread-safe input & SAF bridge queue shared between Kotlin (`StylusBridge.kt`) and Rust.

use std::collections::VecDeque;
use std::sync::{Arc, Mutex};

use crate::storage::{SafFileResult};
use crate::stylus::StylusSample;
use crate::tablet_ui::SafeInsets;

/// Events pushed from Kotlin `OpenArtActivity` into the Rust shell loop.
#[derive(Debug, Clone, PartialEq)]
pub enum BridgeEvent {
    Stylus(StylusSample),
    InsetsChanged(SafeInsets),
    SafResult(SafFileResult),
    StylusKeyButton { primary: bool, pressed: bool },
}

/// Lock-guarded queue drained once per frame at 144 Hz.
#[derive(Debug, Default, Clone)]
pub struct InputEventQueue {
    inner: Arc<Mutex<VecDeque<BridgeEvent>>>,
}

impl InputEventQueue {
    pub fn new() -> Self {
        Self::default()
    }

    pub fn push(&self, event: BridgeEvent) {
        if let Ok(mut guard) = self.inner.lock() {
            guard.push_back(event);
        }
    }

    pub fn drain(&self) -> Vec<BridgeEvent> {
        if let Ok(mut guard) = self.inner.lock() {
            guard.drain(..).collect()
        } else {
            Vec::new()
        }
    }

    pub fn len(&self) -> usize {
        self.inner.lock().map(|g| g.len()).unwrap_or(0)
    }

    pub fn is_empty(&self) -> bool {
        self.len() == 0
    }
}

/// Android JNI entry points linked only when building with `--features android-runtime` for Android.
#[cfg(all(target_os = "android", feature = "android-runtime"))]
pub mod android_jni {
    use super::*;
    use crate::stylus::{StylusButtons, ToolType};
    use std::sync::OnceLock;

    static GLOBAL_QUEUE: OnceLock<InputEventQueue> = OnceLock::new();

    pub fn global_queue() -> &'static InputEventQueue {
        GLOBAL_QUEUE.get_or_init(InputEventQueue::new)
    }

    #[no_mangle]
    pub extern "system" fn Java_com_openart_shell_StylusBridge_nativeOnStylusEvent(
        _env: *mut core::ffi::c_void,
        _class: *mut core::ffi::c_void,
        pointer_id: i32,
        x: f32,
        y: f32,
        pressure: f32,
        tilt: f32,
        orientation: f32,
        hover: u8,
        active: u8,
        tool_type_code: i32,
        primary_btn: u8,
        secondary_btn: u8,
        timestamp_ns: i64,
        is_predicted: u8,
    ) {
        let tool_type = match tool_type_code {
            2 => ToolType::Stylus,
            4 => ToolType::Eraser,
            3 => ToolType::Mouse,
            5 => ToolType::Palm,
            _ => ToolType::Finger,
        };
        global_queue().push(BridgeEvent::Stylus(StylusSample {
            pointer_id,
            x,
            y,
            pressure,
            tilt,
            orientation,
            hover: hover != 0,
            active: active != 0,
            tool_type,
            buttons: StylusButtons {
                primary: primary_btn != 0,
                secondary: secondary_btn != 0,
            },
            timestamp_ns: timestamp_ns.max(0) as u64,
            is_predicted: is_predicted != 0,
        }));
    }

    #[no_mangle]
    pub extern "system" fn Java_com_openart_shell_StylusBridge_nativeOnInsetsChanged(
        _env: *mut core::ffi::c_void,
        _class: *mut core::ffi::c_void,
        top_dp: f32,
        bottom_dp: f32,
        left_dp: f32,
        right_dp: f32,
    ) {
        global_queue().push(BridgeEvent::InsetsChanged(SafeInsets {
            top_dp,
            bottom_dp,
            left_dp,
            right_dp,
        }));
    }

    #[no_mangle]
    pub extern "system" fn Java_com_openart_shell_StylusBridge_nativeOnStylusKeyButton(
        _env: *mut core::ffi::c_void,
        _class: *mut core::ffi::c_void,
        primary: u8,
        pressed: u8,
    ) {
        global_queue().push(BridgeEvent::StylusKeyButton {
            primary: primary != 0,
            pressed: pressed != 0,
        });
    }
}
