package com.openart.shell

import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.webkit.DownloadListener
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import java.io.File

/**
 * Fullscreen offline Android host for all OpenArt / ArtCraft creative studios.
 *
 * Tuned for **Lenovo Idea Tab Pro Gen 2 (3504×2190, 144 Hz)** and **Lenovo Tab Pen Plus**:
 * - Locks highest supported refresh rate (144 Hz) and edge-to-edge immersive canvas.
 * - Serves bundled `assets/studio/` strictly from `127.0.0.1` via [LocalStudioServer]
 *   with COOP/COEP headers (100% offline, zero external tracking).
 * - Disables browser zoom so Pointer Events (pressure, tilt, hover, eraser end,
 *   palm rejection, 2-finger pinch/pan, 2/3-finger undo/redo) go directly to the studio engine.
 * - Bridges file open/save dialogs to Android SAF (`ACTION_OPEN_DOCUMENT`) and handles
 *   audio capture permission requests for SoundCraft.
 */
open class OpenArtStudioActivity : AppCompatActivity() {

    private var server: LocalStudioServer? = null
    private var webView: WebView? = null
    private var filePathCallback: ValueCallback<Array<Uri>>? = null

    protected open val appFolderName: String = "OpenArt"

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        requestHighestRefreshRate()

        val localServer = LocalStudioServer(assets, "studio")
        server = localServer

        val view = WebView(this).apply {
            setBackgroundColor(Color.parseColor("#0f1014"))
            setLayerType(View.LAYER_TYPE_HARDWARE, null)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.databaseEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = true
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
            settings.mediaPlaybackRequiresUserGesture = false
            settings.cacheMode = WebSettings.LOAD_DEFAULT
            // Disable WebView pinch-zoom so canvas & Lenovo Tab Pen Plus gestures own touch input.
            settings.setSupportZoom(false)
            settings.builtInZoomControls = false
            settings.displayZoomControls = false
            addJavascriptInterface(OpenArtStudioBridge(), "OpenArtStudio")

            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    try {
                        view?.evaluateJavascript(TabletGesturesScript.JS, null)
                    } catch (_: Throwable) {
                    }
                }

                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: WebResourceRequest?
                ): Boolean {
                    val uri = request?.url ?: return false
                    return when (uri.host) {
                        "127.0.0.1", "localhost" -> false
                        else -> {
                            try {
                                startActivity(Intent(Intent.ACTION_VIEW, uri))
                            } catch (_: Exception) {
                            }
                            true
                        }
                    }
                }

                override fun onRenderProcessGone(
                    view: WebView?,
                    detail: RenderProcessGoneDetail?
                ): Boolean {
                    // Recover cleanly instead of crashing the studio Activity if WebView renderer dies.
                    view?.post {
                        try {
                            view.loadUrl("${localServer.baseUrl}/index.html")
                        } catch (_: Throwable) {
                        }
                    }
                    return true
                }
            }

            webChromeClient = object : WebChromeClient() {
                override fun onShowFileChooser(
                    webView: WebView?,
                    callback: ValueCallback<Array<Uri>>?,
                    params: FileChooserParams?
                ): Boolean {
                    filePathCallback?.onReceiveValue(null)
                    filePathCallback = callback
                    val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "*/*"
                        putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                    }
                    return try {
                        @Suppress("DEPRECATION")
                        startActivityForResult(intent, FILE_CHOOSER_REQUEST)
                        true
                    } catch (_: Exception) {
                        filePathCallback = null
                        false
                    }
                }

                override fun onPermissionRequest(request: PermissionRequest?) {
                    request ?: return
                    val allowed = request.resources.filter {
                        it == PermissionRequest.RESOURCE_AUDIO_CAPTURE
                    }.toTypedArray()
                    if (allowed.isNotEmpty()) {
                        request.grant(allowed)
                    } else {
                        request.deny()
                    }
                }
            }

            setDownloadListener(DownloadListener { url, _, _, mimeType, _ ->
                if (url.startsWith("http://127.0.0.1") || url.startsWith("http://localhost")) {
                    try {
                        val destDir = File(
                            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                            "OpenArt/$appFolderName"
                        )
                        destDir.mkdirs()
                        val req = DownloadManager.Request(Uri.parse(url))
                            .setMimeType(mimeType)
                            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                        (getSystemService(DOWNLOAD_SERVICE) as? DownloadManager)?.enqueue(req)
                    } catch (_: Exception) {
                    }
                }
            })

            loadUrl("${localServer.baseUrl}/index.html")
        }

        webView = view
        setContentView(view)
        view.post { enterImmersiveMode() }
    }

    private fun requestHighestRefreshRate() {
        try {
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
        } catch (_: Throwable) {
        }
    }

    private fun enterImmersiveMode() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                window.insetsController?.let { controller ->
                    controller.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                    controller.systemBarsBehavior =
                        WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                }
            } else {
                @Suppress("DEPRECATION")
                window.decorView.systemUiVisibility = (
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        or View.SYSTEM_UI_FLAG_FULLSCREEN
                        or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    )
            }
        } catch (_: Throwable) {
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) enterImmersiveMode()
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == FILE_CHOOSER_REQUEST) {
            val uris = mutableListOf<Uri>()
            if (resultCode == RESULT_OK && data != null) {
                data.clipData?.let { clip ->
                    for (i in 0 until clip.itemCount) {
                        clip.getItemAt(i).uri?.let { uris.add(it) }
                    }
                } ?: data.data?.let { uris.add(it) }
            }
            filePathCallback?.onReceiveValue(if (uris.isEmpty()) null else uris.toTypedArray())
            filePathCallback = null
        }
    }

    override fun onDestroy() {
        webView?.destroy()
        webView = null
        server?.close()
        server = null
        super.onDestroy()
    }

    inner class OpenArtStudioBridge {
        @JavascriptInterface
        fun hapticTick() {
            runOnUiThread {
                try {
                    webView?.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                } catch (_: Throwable) {
                }
            }
        }
    }

    companion object {
        private const val FILE_CHOOSER_REQUEST = 4101
    }
}
