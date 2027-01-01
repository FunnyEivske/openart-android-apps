package com.openart.shell

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.WindowManager
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.input.motionprediction.MotionEventPredictor
import com.google.androidgamesdk.GameActivity

/**
 * Base Activity for all 16 native ArtCraft Android apps.
 *
 * Optimized for Lenovo Idea Tab Pro Gen 2 (3504×2190, 144 Hz) and Lenovo Tab Pen Plus:
 * - Requests highest display refresh rate (144 Hz)
 * - Forwards MotionEvent historical batches + Jetpack MotionEventPredictor samples
 * - Maps AXIS_TILT, AXIS_ORIENTATION, ACTION_HOVER_MOVE, TOOL_TYPE_*, BUTTON_STYLUS_*
 * - Captures KEYCODE_STYLUS_PRIMARY / KEYCODE_STYLUS_SECONDARY side-button events
 * - Forwards Android 16 edge-to-edge safe insets in dp
 * - Provides Storage Access Framework (SAF) open/create document helpers
 */
open class OpenArtActivity : GameActivity() {

    private var motionPredictor: MotionEventPredictor? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        requestHighestRefreshRate()

        window.decorView.let { decor ->
            motionPredictor = MotionEventPredictor.newInstance(decor)
            ViewCompat.setOnApplyWindowInsetsListener(decor) { view, insets ->
                val sys = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
                )
                val density = view.resources.displayMetrics.density.coerceAtLeast(1f)
                safeNative {
                    StylusBridge.nativeOnInsetsChanged(
                        sys.top / density,
                        sys.bottom / density,
                        sys.left / density,
                        sys.right / density
                    )
                }
                insets
            }
        }
    }

    private fun requestHighestRefreshRate() {
        val currentDisplay = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            display
        } else {
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay
        } ?: return

        val bestMode = currentDisplay.supportedModes.maxByOrNull { it.refreshRate } ?: return
        val params = window.attributes
        params.preferredDisplayModeId = bestMode.modeId
        params.layoutInDisplayCutoutMode =
            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        window.attributes = params
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        forwardMotionEvent(ev, isHover = false)
        return super.dispatchTouchEvent(ev)
    }

    override fun dispatchGenericMotionEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_HOVER_MOVE ||
            ev.actionMasked == MotionEvent.ACTION_HOVER_ENTER ||
            ev.actionMasked == MotionEvent.ACTION_HOVER_EXIT
        ) {
            forwardMotionEvent(ev, isHover = true)
        }
        return super.dispatchGenericMotionEvent(ev)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val pressed: Byte = if (event.action == KeyEvent.ACTION_DOWN) 1 else 0
        when (event.keyCode) {
            KeyEvent.KEYCODE_STYLUS_BUTTON_PRIMARY -> {
                safeNative { StylusBridge.nativeOnStylusKeyButton(1, pressed) }
                return true
            }
            KeyEvent.KEYCODE_STYLUS_BUTTON_SECONDARY -> {
                safeNative { StylusBridge.nativeOnStylusKeyButton(0, pressed) }
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun forwardMotionEvent(ev: MotionEvent, isHover: Boolean) {
        motionPredictor?.record(ev)
        val buttons = ev.buttonState
        val primaryBtn: Byte = if ((buttons and MotionEvent.BUTTON_STYLUS_PRIMARY) != 0) 1 else 0
        val secondaryBtn: Byte = if ((buttons and MotionEvent.BUTTON_STYLUS_SECONDARY) != 0) 1 else 0
        val hoverByte: Byte = if (isHover) 1 else 0
        val activeByte: Byte = if (
            !isHover &&
            ev.actionMasked != MotionEvent.ACTION_UP &&
            ev.actionMasked != MotionEvent.ACTION_CANCEL
        ) 1 else 0

        // Historical samples keep fast 144 Hz strokes silky-smooth.
        for (p in 0 until ev.pointerCount) {
            val pointerId = ev.getPointerId(p)
            val toolCode = mapToolType(ev.getToolType(p))
            for (h in 0 until ev.historySize) {
                safeNative {
                    StylusBridge.nativeOnStylusEvent(
                        pointerId,
                        ev.getHistoricalX(p, h),
                        ev.getHistoricalY(p, h),
                        ev.getHistoricalPressure(p, h),
                        ev.getHistoricalAxisValue(MotionEvent.AXIS_TILT, p, h),
                        ev.getHistoricalAxisValue(MotionEvent.AXIS_ORIENTATION, p, h),
                        hoverByte,
                        activeByte,
                        toolCode,
                        primaryBtn,
                        secondaryBtn,
                        ev.getHistoricalEventTime(h) * 1_000_000L,
                        0
                    )
                }
            }

            // Current sample
            safeNative {
                StylusBridge.nativeOnStylusEvent(
                    pointerId,
                    ev.getX(p),
                    ev.getY(p),
                    ev.getPressure(p),
                    ev.getAxisValue(MotionEvent.AXIS_TILT, p),
                    ev.getAxisValue(MotionEvent.AXIS_ORIENTATION, p),
                    hoverByte,
                    activeByte,
                    toolCode,
                    primaryBtn,
                    secondaryBtn,
                    ev.eventTime * 1_000_000L,
                    0
                )
            }
        }

        // Low-latency predicted sample when drawing
        if (!isHover) {
            motionPredictor?.predict()?.let { predicted ->
                try {
                    for (p in 0 until predicted.pointerCount) {
                        val toolCode = mapToolType(predicted.getToolType(p))
                        safeNative {
                            StylusBridge.nativeOnStylusEvent(
                                predicted.getPointerId(p),
                                predicted.getX(p),
                                predicted.getY(p),
                                predicted.getPressure(p),
                                predicted.getAxisValue(MotionEvent.AXIS_TILT, p),
                                predicted.getAxisValue(MotionEvent.AXIS_ORIENTATION, p),
                                0,
                                1,
                                toolCode,
                                primaryBtn,
                                secondaryBtn,
                                predicted.eventTime * 1_000_000L,
                                1
                            )
                        }
                    }
                } finally {
                    predicted.recycle()
                }
            }
        }
    }

    private fun mapToolType(toolType: Int): Int = when (toolType) {
        MotionEvent.TOOL_TYPE_STYLUS -> StylusBridge.TOOL_TYPE_STYLUS
        MotionEvent.TOOL_TYPE_ERASER -> StylusBridge.TOOL_TYPE_ERASER
        MotionEvent.TOOL_TYPE_MOUSE -> StylusBridge.TOOL_TYPE_MOUSE
        else -> StylusBridge.TOOL_TYPE_FINGER
    }

    /** Launches Android Storage Access Framework open-document dialog. */
    fun launchSafOpen(mimeTypes: Array<String> = arrayOf("*/*"), requestCode: Int = SAF_OPEN_CODE) {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, mimeTypes)
        }
        @Suppress("DEPRECATION")
        startActivityForResult(intent, requestCode)
    }

    /** Launches Android Storage Access Framework create-document dialog. */
    fun launchSafCreate(suggestedName: String, mimeType: String, requestCode: Int = SAF_SAVE_CODE) {
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = mimeType
            putExtra(Intent.EXTRA_TITLE, suggestedName)
        }
        @Suppress("DEPRECATION")
        startActivityForResult(intent, requestCode)
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri: Uri? = data?.data
        if (resultCode == RESULT_OK && uri != null) {
            try {
                contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            } catch (_: SecurityException) {
                // Provider may not support persistable permissions.
            }
        }
    }

    private inline fun safeNative(block: () -> Unit) {
        try {
            block()
        } catch (_: UnsatisfiedLinkError) {
            // Native library not loaded during early lifecycle checks.
        }
    }

    companion object {
        const val SAF_OPEN_CODE = 4001
        const val SAF_SAVE_CODE = 4002
    }
}
