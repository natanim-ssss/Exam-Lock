package com.examlock.app

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.DownloadManager
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import android.webkit.URLUtil
import java.io.File
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

/**
 * Locked, full-screen exam. The web exam runs inside a WebView.
 *  - screenshots / screen recording / recent-apps thumbnails are blocked (FLAG_SECURE)
 *  - immersive full screen, screen kept on
 *  - screen pinning (startLockTask) so Home / Recents / notifications do not leave the exam
 *  - the teacher can lock / unlock the screen from the dashboard; the web page tells this app via ExamLockBridge
 */
class ExamActivity : AppCompatActivity() {

    companion object { const val EXTRA_URL = "url" }

    private lateinit var web: WebView
    private lateinit var progress: ProgressBar
    private lateinit var loading: View
    private lateinit var errorPanel: View
    private lateinit var errorText: TextView
    private lateinit var lockChip: TextView

    private var url = ""
    private var desiredLock = true
    private var failed = false

    @SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_exam)

        url = intent.getStringExtra(EXTRA_URL) ?: ""
        if (ExamUrl.parse(url) == null) { finish(); return }

        web = findViewById(R.id.web)
        progress = findViewById(R.id.progress)
        loading = findViewById(R.id.loading)
        errorPanel = findViewById(R.id.errorPanel)
        errorText = findViewById(R.id.errorText)
        lockChip = findViewById(R.id.lockChip)

        findViewById<View>(R.id.retryBtn).setOnClickListener { retry() }
        findViewById<View>(R.id.leaveBtn).setOnClickListener { leave() }

        val s = web.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.allowFileAccess = false
        s.allowContentAccess = false
        s.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        s.setSupportMultipleWindows(false)
        s.javaScriptCanOpenWindowsAutomatically = false
        s.setSupportZoom(false)
        s.builtInZoomControls = false
        s.mediaPlaybackRequiresUserGesture = true
        s.userAgentString = s.userAgentString + " ExamLockApp/1.0"
        CookieManager.getInstance().apply { setAcceptCookie(true); setAcceptThirdPartyCookies(web, true) }
        web.setBackgroundColor(Color.parseColor("#060A16"))
        web.isLongClickable = false
        web.setOnLongClickListener { true }
        web.isHapticFeedbackEnabled = false
        web.addJavascriptInterface(Bridge(), "ExamLockBridge")

        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (!request.isForMainFrame) return false
                return if (ExamUrl.isAllowedPage(request.url)) false else {
                    Toast.makeText(this@ExamActivity, R.string.err_blocked, Toast.LENGTH_SHORT).show()
                    true
                }
            }
            override fun onPageStarted(view: WebView, u: String?, favicon: Bitmap?) {
                failed = false
                errorPanel.visibility = View.GONE
                if (loading.visibility != View.GONE) loading.visibility = View.VISIBLE
            }
            override fun onPageFinished(view: WebView, u: String?) {
                if (!failed) {
                    loading.animate().alpha(0f).setDuration(250).withEndAction { loading.visibility = View.GONE }.start()
                }
            }
            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) showError()
            }
        }
        // ፋይል ማውረድ (CSV / PDF …): WebView በራሱ አያወርድም፤ እዚህ ወደ ስልኩ "Downloads" እናስቀምጣለን
        web.setDownloadListener { dlUrl, userAgent, contentDisposition, mimeType, _ ->
            handleDownload(dlUrl, userAgent, contentDisposition, mimeType)
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) {
                progress.progress = newProgress
                progress.visibility = if (newProgress in 1..99) View.VISIBLE else View.GONE
            }
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (desiredLock) {
                    Toast.makeText(this@ExamActivity, R.string.msg_locked_back, Toast.LENGTH_SHORT).show()
                } else {
                    AlertDialog.Builder(this@ExamActivity)
                        .setTitle(R.string.leave_title)
                        .setMessage(R.string.leave_msg)
                        .setPositiveButton(R.string.leave_yes) { _, _ -> leave() }
                        .setNegativeButton(R.string.leave_no, null)
                        .show()
                }
            }
        })

        immersive()
        web.loadUrl(url)
        window.decorView.post { applyLock(true) }
    }

    override fun onResume() {
        super.onResume()
        if (!::web.isInitialized) return
        web.onResume()
        immersive()
        if (desiredLock) applyLock(true)
    }

    override fun onPause() {
        if (::web.isInitialized) web.onPause()
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) immersive()
    }

    override fun onDestroy() {
        try { stopLockTask() } catch (e: Exception) {}
        if (::web.isInitialized) {
            web.removeJavascriptInterface("ExamLockBridge")
            web.destroy()
        }
        super.onDestroy()
    }

    private fun immersive() {
        val c = WindowInsetsControllerCompat(window, window.decorView)
        c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        c.hide(WindowInsetsCompat.Type.systemBars())
    }

    private fun isPinned(): Boolean = try {
        getSystemService(ActivityManager::class.java).lockTaskModeState != ActivityManager.LOCK_TASK_MODE_NONE
    } catch (e: Exception) { false }

    /** on = true: pin the screen (Home / Recents disabled). on = false: release it. */
    private fun applyLock(on: Boolean) {
        val before = desiredLock
        desiredLock = on
        try {
            if (on && !isPinned()) startLockTask()
            else if (!on && isPinned()) stopLockTask()
        } catch (e: Exception) { }
        if (before != on) showChip(on)
    }

    private fun showChip(locked: Boolean) {
        lockChip.text = getString(if (locked) R.string.chip_locked else R.string.chip_unlocked)
        lockChip.visibility = View.VISIBLE
        lockChip.alpha = 0f
        lockChip.animate().alpha(1f).setDuration(200).withEndAction {
            lockChip.postDelayed({
                lockChip.animate().alpha(0f).setDuration(400).withEndAction { lockChip.visibility = View.GONE }.start()
            }, 2200)
        }.start()
    }

    /** http(s) እና data: ማውረዶች። blob: ን ገጹ ራሱ በ ExamLockBridge.saveFile ይልካል። */
    private fun handleDownload(dlUrl: String?, userAgent: String?, contentDisposition: String?, mimeType: String?) {
        if (dlUrl.isNullOrBlank()) return
        val mime = mimeType?.takeIf { it.isNotBlank() } ?: "application/octet-stream"
        val name = URLUtil.guessFileName(dlUrl, contentDisposition, mime)
        when {
            dlUrl.startsWith("data:") -> try {
                val comma = dlUrl.indexOf(',')
                val meta = dlUrl.substring(5, comma)
                val body = dlUrl.substring(comma + 1)
                val bytes = if (meta.contains(";base64")) Base64.decode(body, Base64.DEFAULT)
                            else Uri.decode(body).toByteArray(Charsets.UTF_8)
                writeToDownloads(name, meta.substringBefore(';').ifBlank { mime }, bytes)
            } catch (e: Exception) { Toast.makeText(this, R.string.msg_save_failed, Toast.LENGTH_LONG).show() }
            dlUrl.startsWith("http") -> {
                if (ExamUrl.isAllowedPage(Uri.parse(dlUrl))) downloadHttp(dlUrl, userAgent, mime, name)
                else Toast.makeText(this, R.string.err_blocked, Toast.LENGTH_SHORT).show()
            }
            else -> Toast.makeText(this, R.string.msg_save_failed, Toast.LENGTH_LONG).show()
        }
    }

    private fun downloadHttp(u: String, userAgent: String?, mime: String, name: String) {
        try {
            val req = DownloadManager.Request(Uri.parse(u)).apply {
                setMimeType(mime)
                if (!userAgent.isNullOrBlank()) addRequestHeader("User-Agent", userAgent)
                CookieManager.getInstance().getCookie(u)?.let { addRequestHeader("Cookie", it) }
                setTitle(name)
                setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                if (Build.VERSION.SDK_INT >= 29) setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
                else setDestinationInExternalFilesDir(this@ExamActivity, Environment.DIRECTORY_DOWNLOADS, name)
            }
            getSystemService(Context.DOWNLOAD_SERVICE).let { (it as DownloadManager).enqueue(req) }
            Toast.makeText(this, getString(R.string.msg_downloading, name), Toast.LENGTH_SHORT).show()
        } catch (e: Exception) { Toast.makeText(this, R.string.msg_save_failed, Toast.LENGTH_LONG).show() }
    }

    /** ባይቶችን ወደ ስልኩ "Downloads" አቃፊ ያስቀምጣል (Android 10+ በ MediaStore፣ ከዚያ በፊት በመተግበሪያው የውርዶች አቃፊ)። */
    private fun writeToDownloads(name: String, mime: String, bytes: ByteArray) {
        val safe = name.map { if (it in "\\/:*?\"<>|") '_' else it }.joinToString("").ifBlank { "file" }
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, safe)
                    put(MediaStore.Downloads.MIME_TYPE, mime.ifBlank { "application/octet-stream" })
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: throw java.io.IOException("insert failed")
                contentResolver.openOutputStream(uri)!!.use { it.write(bytes) }
                values.clear()
                values.put(MediaStore.Downloads.IS_PENDING, 0)
                contentResolver.update(uri, values, null, null)
            } else {
                val dir = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: filesDir
                dir.mkdirs()
                File(dir, safe).writeBytes(bytes)
            }
            Toast.makeText(this, getString(R.string.msg_saved, safe), Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(this, R.string.msg_save_failed, Toast.LENGTH_LONG).show()
        }
    }

    private fun showError() {
        failed = true
        loading.visibility = View.GONE
        errorText.setText(R.string.err_offline_msg)
        errorPanel.visibility = View.VISIBLE
    }

    private fun retry() {
        errorPanel.visibility = View.GONE
        loading.alpha = 1f
        loading.visibility = View.VISIBLE
        web.loadUrl(url)
    }

    private fun leave() {
        try { stopLockTask() } catch (e: Exception) {}
        finish()
    }

    /** Called by the exam web page (window.ExamLockBridge). */
    inner class Bridge {
        @JavascriptInterface
        fun setLock(on: Boolean) { runOnUiThread { applyLock(on) } }

        @JavascriptInterface
        fun exitToScanner() { runOnUiThread { leave() } }

        @JavascriptInterface
        fun isApp(): Boolean = true

        /** ገጹ የሚፈጥረውን ፋይል (ለምሳሌ CSV) ወደ ስልኩ Downloads ያስቀምጣል። base64 = የፋይሉ ባይቶች */
        @JavascriptInterface
        fun saveFile(name: String, mime: String, base64: String) {
            val bytes = try { Base64.decode(base64, Base64.DEFAULT) } catch (e: Exception) { null }
            runOnUiThread {
                if (bytes != null && bytes.isNotEmpty()) writeToDownloads(name, mime, bytes)
                else Toast.makeText(this@ExamActivity, R.string.msg_save_failed, Toast.LENGTH_LONG).show()
            }
        }
    }
}
