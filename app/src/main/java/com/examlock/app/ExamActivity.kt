package com.examlock.app

import android.annotation.SuppressLint
import android.app.ActivityManager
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
    }
}
