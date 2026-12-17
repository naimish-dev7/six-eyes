package com.naimish.sixeyes

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Size
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarkerResult
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

class FloatingVisionService : LifecycleService() {

    companion object {
        @Volatile
        var isRunning = false
            private set
        private const val CHANNEL_ID = "six_eyes_bridge"
        private const val NOTIF_ID = 601
    }

    private lateinit var windowManager: WindowManager
    private lateinit var bubbleParams: WindowManager.LayoutParams
    private var bubbleView: View? = null
    private var previewView: PreviewView? = null
    private var statusLabel: TextView? = null
    private var btnLock: TextView? = null
    private var btnMinimize: TextView? = null
    private var resizeHandle: View? = null

    private lateinit var cameraExecutor: ExecutorService
    private var handLandmarker: HandLandmarker? = null
    private val classifier = GestureClassifier()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val isAnalyzing = AtomicBoolean(false)

    private var isLocked = false
    private var isMinimized = false
    private var savedWidthPx = 0
    private var savedHeightPx = 0
    private var fpsFrames = 0
    private var lastFpsTick = System.currentTimeMillis()
    private var currentFps = 0

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        cameraExecutor = Executors.newSingleThreadExecutor()
        startForegroundNotification()
        setupHandLandmarker()
        setupFloatingBubble()
        startCamera()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        return START_STICKY
    }

    private fun dpToPx(dp: Int): Int =
        (dp * resources.displayMetrics.density).roundToInt()

    private fun startForegroundNotification() {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(
                CHANNEL_ID,
                "Six-Eyes Gesture Bridge",
                NotificationManager.IMPORTANCE_LOW
            )
            nm.createNotificationChannel(ch)
        }
        val notif: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Six-Eyes Bridge Active")
            .setContentText("Spatial hand gesture control running (320x240)")
            .setSmallIcon(R.mipmap.ic_launcher)
            .setOngoing(true)
            .build()
        startForeground(NOTIF_ID, notif)
    }

    private fun setupHandLandmarker() {
        try {
            val baseOptions = BaseOptions.builder()
                .setModelAssetPath("hand_landmarker.task")
                .build()

            val options = HandLandmarker.HandLandmarkerOptions.builder()
                .setBaseOptions(baseOptions)
                .setRunningMode(RunningMode.LIVE_STREAM)
                .setNumHands(1)
                .setMinHandDetectionConfidence(0.6f)
                .setMinTrackingConfidence(0.6f)
                .setResultListener { result, _ -> onHandResult(result) }
                .setErrorListener { err ->
                    isAnalyzing.set(false)
                    mainHandler.post { statusLabel?.text = "MP ERR: ${err.message?.take(14)}" }
                }
                .build()

            handLandmarker = HandLandmarker.createFromOptions(this, options)
        } catch (t: Throwable) {
            mainHandler.post { statusLabel?.text = "INIT ERR: ${t.message?.take(14)}" }
        }
    }

    private fun setupFloatingBubble() {
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        val view = LayoutInflater.from(this).inflate(R.layout.floating_bubble, null)
        previewView = view.findViewById(R.id.bubblePreview)
        statusLabel = view.findViewById(R.id.bubbleStatus)
        btnLock = view.findViewById(R.id.btnLock)
        btnMinimize = view.findViewById(R.id.btnMinimize)
        resizeHandle = view.findViewById(R.id.resizeHandle)

        val initW = dpToPx(132)
        val initH = dpToPx(176)
        savedWidthPx = initW
        savedHeightPx = initH

        bubbleParams = WindowManager.LayoutParams(
            initW,
            initH,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 24
            y = 180
        }

        val minW = dpToPx(96)
        val maxW = dpToPx(280)
        val minH = dpToPx(128)
        val maxH = dpToPx(370)

        // Lock / Unlock pill
        btnLock?.setOnClickListener {
            isLocked = !isLocked
            btnLock?.text = if (isLocked) "LOCKED" else "UNLOCKED"
            btnLock?.setTextColor(
                Color.parseColor(if (isLocked) "#F5C451" else "#00F0FF")
            )
            resizeHandle?.visibility = if (isLocked || isMinimized) View.GONE else View.VISIBLE
        }

        // Minimize / Restore pill
        btnMinimize?.setOnClickListener {
            isMinimized = !isMinimized
            if (isMinimized) {
                savedWidthPx = bubbleParams.width
                savedHeightPx = bubbleParams.height
                previewView?.visibility = View.GONE
                resizeHandle?.visibility = View.GONE
                btnMinimize?.text = "□"
                bubbleParams.width = dpToPx(124)
                bubbleParams.height = dpToPx(52)
            } else {
                previewView?.visibility = View.VISIBLE
                resizeHandle?.visibility = if (isLocked) View.GONE else View.VISIBLE
                btnMinimize?.text = "—"
                bubbleParams.width = savedWidthPx.coerceIn(minW, maxW)
                bubbleParams.height = savedHeightPx.coerceIn(minH, maxH)
            }
            windowManager.updateViewLayout(view, bubbleParams)
        }

        // Corner drag-resize handle
        resizeHandle?.setOnTouchListener(object : View.OnTouchListener {
            private var startW = 0
            private var startH = 0
            private var touchX = 0f
            private var touchY = 0f

            override fun onTouch(v: View, event: MotionEvent): Boolean {
                if (isLocked || isMinimized) return false
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        startW = bubbleParams.width
                        startH = bubbleParams.height
                        touchX = event.rawX
                        touchY = event.rawY
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        bubbleParams.width = (startW + (event.rawX - touchX).roundToInt()).coerceIn(minW, maxW)
                        bubbleParams.height = (startH + (event.rawY - touchY).roundToInt()).coerceIn(minH, maxH)
                        savedWidthPx = bubbleParams.width
                        savedHeightPx = bubbleParams.height
                        windowManager.updateViewLayout(view, bubbleParams)
                        return true
                    }
                }
                return false
            }
        })

        // Pinch-to-resize + 1-finger drag
        val scaleDetector = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                if (isLocked || isMinimized) return false
                val factor = detector.scaleFactor
                bubbleParams.width = (bubbleParams.width * factor).roundToInt().coerceIn(minW, maxW)
                bubbleParams.height = (bubbleParams.height * factor).roundToInt().coerceIn(minH, maxH)
                savedWidthPx = bubbleParams.width
                savedHeightPx = bubbleParams.height
                windowManager.updateViewLayout(view, bubbleParams)
                return true
            }
        })

        view.setOnTouchListener(object : View.OnTouchListener {
            private var initX = 0
            private var initY = 0
            private var touchX = 0f
            private var touchY = 0f

            override fun onTouch(v: View, event: MotionEvent): Boolean {
                scaleDetector.onTouchEvent(event)
                if (isLocked || event.pointerCount > 1) return true
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        initX = bubbleParams.x
                        initY = bubbleParams.y
                        touchX = event.rawX
                        touchY = event.rawY
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        bubbleParams.x = initX + (event.rawX - touchX).roundToInt()
                        bubbleParams.y = initY + (event.rawY - touchY).roundToInt()
                        windowManager.updateViewLayout(view, bubbleParams)
                        return true
                    }
                }
                return false
            }
        })

        windowManager.addView(view, bubbleParams)
        bubbleView = view
    }

    @Suppress("DEPRECATION")
    private fun startCamera() {
        val pv = previewView ?: return
        val providerFuture = ProcessCameraProvider.getInstance(this)
        providerFuture.addListener({
            val provider = providerFuture.get()
            val preview = Preview.Builder().build().also {
                it.setSurfaceProvider(pv.surfaceProvider)
            }
            val analysis = ImageAnalysis.Builder()
                .setTargetResolution(Size(320, 240))
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                .build()
                .also {
                    it.setAnalyzer(cameraExecutor) { proxy -> analyzeFrame(proxy) }
                }

            provider.unbindAll()
            provider.bindToLifecycle(
                this,
                CameraSelector.DEFAULT_FRONT_CAMERA,
                preview,
                analysis
            )
        }, ContextCompat.getMainExecutor(this))
    }

    private fun analyzeFrame(proxy: ImageProxy) {
        if (!isAnalyzing.compareAndSet(false, true)) {
            proxy.close()
            return
        }
        try {
            val bitmap = proxy.toBitmap()
            val mpImage = BitmapImageBuilder(bitmap).build()
            handLandmarker?.detectAsync(mpImage, System.currentTimeMillis())
        } catch (_: Throwable) {
            isAnalyzing.set(false)
        } finally {
            proxy.close()
        }
    }

    private fun onHandResult(result: HandLandmarkerResult) {
        isAnalyzing.set(false)

        val now = System.currentTimeMillis()
        fpsFrames++
        if (now - lastFpsTick >= 1000L) {
            currentFps = fpsFrames
            fpsFrames = 0
            lastFpsTick = now
        }

        val handCount = result.landmarks().size
        val hand = result.landmarks().firstOrNull()
        val gesture = if (hand != null) classifier.process(hand, now) else null

        if (gesture != null) {
            val svc = SixEyesAccessibilityService.instance
            when (gesture) {
                is RecognizedGesture.Swipe -> svc?.performSwipe(gesture.direction)
                is RecognizedGesture.PinchTap -> svc?.performTap(gesture.normX, gesture.normY)
                is RecognizedGesture.OpenPalmHome -> svc?.performHome()
                is RecognizedGesture.TwoFingerFlick -> svc?.performBackOrMediaSkip(mediaSkip = true)
            }
            mainHandler.post {
                statusLabel?.text = "${gesture.label} · ${currentFps}fps"
            }
        } else {
            mainHandler.post {
                statusLabel?.text = "${currentFps}fps · H:$handCount"
            }
        }
    }

    override fun onDestroy() {
        isRunning = false
        bubbleView?.let {
            if (it.isAttachedToWindow) windowManager.removeView(it)
        }
        handLandmarker?.close()
        cameraExecutor.shutdown()
        super.onDestroy()
    }
}
