package com.examlock.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.View
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import java.util.concurrent.Executors

/**
 * Home screen = QR scanner (portrait). No login, no account: the app only opens an exam
 * after the student scans the exam QR code shown by the teacher.
 */
class ScanActivity : AppCompatActivity() {

    private lateinit var previewView: PreviewView
    private lateinit var overlay: ScannerOverlayView
    private lateinit var textBlock: View
    private lateinit var errorChip: TextView
    private lateinit var torchBtn: View
    private lateinit var torchIcon: TextView
    private lateinit var permPanel: View
    private lateinit var topBar: View
    private lateinit var bottomBar: View

    private var camera: Camera? = null
    private var torchOn = false
    private var handled = false
    private var lastBadAt = 0L

    private val executor = Executors.newSingleThreadExecutor()
    private val scanner by lazy {
        BarcodeScanning.getClient(
            BarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build()
        )
    }

    private val permLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) { permPanel.visibility = View.GONE; startCamera() } else permPanel.visibility = View.VISIBLE
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(R.layout.activity_scan)

        previewView = findViewById(R.id.previewView)
        previewView.scaleType = PreviewView.ScaleType.FILL_CENTER
        overlay = findViewById(R.id.overlay)
        textBlock = findViewById(R.id.textBlock)
        errorChip = findViewById(R.id.errorChip)
        torchBtn = findViewById(R.id.torchBtn)
        torchIcon = findViewById(R.id.torchIcon)
        permPanel = findViewById(R.id.permPanel)
        topBar = findViewById(R.id.topBar)
        bottomBar = findViewById(R.id.bottomBar)

        val topPad = topBar.paddingTop
        val bottomPad = bottomBar.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.root)) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            topBar.updatePadding(top = topPad + bars.top)
            bottomBar.updatePadding(bottom = bottomPad + bars.bottom)
            insets
        }

        // Put the title texts right under the scan window
        overlay.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            val b = overlay.windowBounds()
            if (b.bottom > 0f) {
                val lp = textBlock.layoutParams as android.widget.FrameLayout.LayoutParams
                val want = (b.bottom + 28f * resources.displayMetrics.density).toInt()
                if (lp.topMargin != want) { lp.topMargin = want; textBlock.layoutParams = lp }
            }
        }

        torchBtn.setOnClickListener {
            torchOn = !torchOn
            camera?.cameraControl?.enableTorch(torchOn)
            torchIcon.text = if (torchOn) "🔦" else "💡"
            torchBtn.alpha = if (torchOn) 1f else 0.85f
        }
        findViewById<View>(R.id.permBtn).setOnClickListener { permLauncher.launch(Manifest.permission.CAMERA) }
    }

    override fun onResume() {
        super.onResume()
        handled = false
        overlay.setSuccess(false)
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            permPanel.visibility = View.GONE
            startCamera()
        } else {
            permPanel.visibility = View.VISIBLE
            permLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    override fun onPause() {
        super.onPause()
        if (torchOn) { torchOn = false; torchIcon.text = "💡"; try { camera?.cameraControl?.enableTorch(false) } catch (e: Exception) {} }
    }

    override fun onDestroy() {
        super.onDestroy()
        try { scanner.close() } catch (e: Exception) {}
        executor.shutdown()
    }

    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            try {
                val provider = future.get()
                val preview = Preview.Builder().build().also { it.setSurfaceProvider(previewView.surfaceProvider) }
                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                analysis.setAnalyzer(executor) { proxy -> analyze(proxy) }
                provider.unbindAll()
                camera = provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
                torchBtn.visibility = if (camera?.cameraInfo?.hasFlashUnit() == true) View.VISIBLE else View.GONE
            } catch (e: Exception) {
                showError(getString(R.string.err_camera))
            }
        }, ContextCompat.getMainExecutor(this))
    }

    @androidx.annotation.OptIn(androidx.camera.core.ExperimentalGetImage::class)
    private fun analyze(proxy: ImageProxy) {
        val media = proxy.image
        if (media == null || handled) { proxy.close(); return }
        val image = InputImage.fromMediaImage(media, proxy.imageInfo.rotationDegrees)
        scanner.process(image)
            .addOnSuccessListener { codes -> onCodes(codes.mapNotNull { it.rawValue }) }
            .addOnCompleteListener { proxy.close() }
    }

    private fun onCodes(values: List<String>) {
        if (handled || values.isEmpty()) return
        for (raw in values) {
            val url = ExamUrl.parse(raw)
            if (url != null) {
                handled = true
                overlay.setSuccess(true)
                buzz()
                previewView.postDelayed({
                    startActivity(Intent(this, ExamActivity::class.java).putExtra(ExamActivity.EXTRA_URL, url))
                }, 350)
                return
            }
        }
        val now = System.currentTimeMillis()
        if (now - lastBadAt > 2500) { lastBadAt = now; showError(getString(R.string.err_not_exam_qr)) }
    }

    private fun showError(msg: String) {
        errorChip.text = msg
        errorChip.visibility = View.VISIBLE
        errorChip.alpha = 0f
        errorChip.animate().alpha(1f).setDuration(180).start()
        errorChip.removeCallbacks(hideError)
        errorChip.postDelayed(hideError, 2200)
    }

    private val hideError = Runnable {
        errorChip.animate().alpha(0f).setDuration(220).withEndAction { errorChip.visibility = View.GONE }.start()
    }

    private fun buzz() {
        try {
            val v = getSystemService(Vibrator::class.java)
            if (Build.VERSION.SDK_INT >= 26) v?.vibrate(VibrationEffect.createOneShot(45, VibrationEffect.DEFAULT_AMPLITUDE))
        } catch (e: Exception) { }
    }
}
