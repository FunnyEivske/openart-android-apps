package com.openart.shell

/**
 * JNI bridge matching `crates/artcraft-android-shell/src/jni_bridge.rs`.
 * Shared across all 16 native ArtCraft Android apps.
 */
object StylusBridge {
    const val TOOL_TYPE_FINGER = 1
    const val TOOL_TYPE_STYLUS = 2
    const val TOOL_TYPE_MOUSE = 3
    const val TOOL_TYPE_ERASER = 4
    const val TOOL_TYPE_PALM = 5

    external fun nativeOnStylusEvent(
        pointerId: Int,
        x: Float,
        y: Float,
        pressure: Float,
        tilt: Float,
        orientation: Float,
        hover: Byte,
        active: Byte,
        toolTypeCode: Int,
        primaryBtn: Byte,
        secondaryBtn: Byte,
        timestampNs: Long,
        isPredicted: Byte
    )

    external fun nativeOnInsetsChanged(
        topDp: Float,
        bottomDp: Float,
        leftDp: Float,
        rightDp: Float
    )

    external fun nativeOnStylusKeyButton(
        primary: Byte,
        pressed: Byte
    )
}
