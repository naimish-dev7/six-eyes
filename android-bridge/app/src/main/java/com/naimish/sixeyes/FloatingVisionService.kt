package com.naimish.sixeyes

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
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
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarkerResult
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import kotlin.math.roundToInt

class FloatingVisionService : LifecycleService() {

    companion object {
        @Volatile
        var isRunning = false
            private set

        @Volatile
        var activeDelegateLabel: String = "INIT"
            private set

        @Volatile
        var onGestureTriggered: ((String) -> Unit)? = null

        private const val CHANNEL_ID = "six_eyes_bridge"
        private const val NOTIF_ID = 601
        const val ACTION_TOGGLE_BANK_MODE = "com.naimish.sixeyes.ACTION_TOGGLE_BANK_MODE"
        const val ACTION_PAUSE_BANK_MODE = "com.naimish.sixeyes.ACTION_PAUSE_BANK_MODE"
        const val ACTION_RESUME_BANK_MODE = "com.naimish.sixeyes.ACTION_RESUME_BANK_MODE"

        private var activeInstance: FloatingVisionService? = null

        fun pauseForBanking(context: Context) {
            val svc = activeInstance
            if (svc != null) {
                svc.applyBankModeState(paused = true)
            }
        }

        fun resumeFromBanking(context: Context) {
            val svc = activeInstance
            if (svc != null) {
                svc.applyBankModeState(paused = false)
            }
        }
    }

    private lateinit var windowManager: WindowManager
    private lateinit var bubbleParams: WindowManager.LayoutParams
    private var bubbleView: View? = null
    private var previewView: PreviewView? = null
    private var handOverlay: HandLandmarkOverlayView? = null
    private var cursorOverlay: ScreenCursorOverlayView? = null
    private var isCursorAttached = false
    private lateinit var hapticBridge: GestureActionBridge
    private var statusLabel: TextView? = null
    private var btnLock: TextView? = null
    private var btnMinimize: TextView? = null
    private var resizeHandle: View? = null

    private var cameraProvider: ProcessCameraProvider? = null
    private lateinit var cameraExecutor: ExecutorService
    private var handLandmarker: HandLandmarker? = null
    private val classifier = GestureClassifier()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val isAnalyzing = AtomicBoolean(false)

    private var isLocked = false
    private var isMinimized = false
    private var isBubbleAttached = false
    private var savedWidthPx = 0
    private var savedHeightPx = 0
    private var fpsFrames = 0
    private var lastFpsTick = System.currentTimeMillis()
    private var currentFps = 0
    private var lastGestureBannerUntil = 0L
    private var lastGestureLabel = ""

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        activeInstance = this
        BankShield.load(this)
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        cameraExecutor = Executors.newSingleThreadExecutor()
        hapticBridge = GestureActionBridge(applicationContext)

        startForegroundNotification()
        setupHandLandmarker()

        if (!BankShield.isPaused && Settings.canDrawOverlays(this)) {
            setupFloatingBubble()
            startCamera()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
            ACTION_TOGGLE_BANK_MODE -> BankShield.toggle(this)
            ACTION_PAUSE_BANK_MODE -> BankShield.setPausedManual(this, true)
            ACTION_RESUME_BANK_MODE -> BankShield.setPausedManual(this, false)
        }
        return START_STICKY
    }

    private fun dpToPx(dp: Int): Int =
        (dp * resources.displayMetrics.density).roundToInt()

    private fun buildNotification(): Notification {
        val paused = BankShield.isPaused
        val openIntent = PendingIntent.getActivity(
            this,
            610,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val bankToggleIntent = PendingIntent.getService(
            this,
            611,
            Intent(this, FloatingVisionService::class.java).setAction(ACTION_TOGGLE_BANK_MODE),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val actionLabel = if (paused) "RESUME SIX-EYES" else "PAUSE FOR BANKING"
        val title = if (paused) "Six-Eyes Paused (Bank-Safe)" else "Six-Eyes Bridge Active ($activeDelegateLabel)"
        val text = if (paused) {
            "Overlay, camera & gestures halted for banking/UPI."
        } else {
            "Tracking @ 256×192 · Tap action to pause for banking."
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(text)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(openIntent)
            .addAction(0, actionLabel, bankToggleIntent)
            .build()
    }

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
        startForeground(NOTIF_ID, buildNotification())
    }

    private fun refreshNotification() {
        val nm = getSystemService(NotificationManager::class.java)
        nm?.notify(NOTIF_ID, buildNotification())
    }

    private fun applyBankModeState(paused: Boolean) {
        mainHandler.post {
            if (paused) {
                classifier.reset()
                isAnalyzing.set(false)
                stopCamera()
                removeFloatingBubble()
            } else {
                if (!isBubbleAttached && Settings.canDrawOverlays(this)) {
                    setupFloatingBubble()
                }
                startCamera()
            }
            refreshNotification()
        }
    }

    private fun createLandmarkerWithDelegate(delegate: Delegate): HandLandmarker {
        val baseOptions = BaseOptions.builder()
            .setModelAssetPath("hand_landmarker.task")
            .setDelegate(delegate)
            .build()

        val options = HandLandmarker.HandLandmarkerOptions.builder()
            .setBaseOptions(baseOptions)
            .setRunningMode(RunningMode.LIVE_STREAM)
            .setNumHands(1)
            .setMinHandDetectionConfidence(0.35f)
            .setMinHandPresenceConfidence(0.35f)
            .setMinTrackingConfidence(0.35f)
            .setResultListener { result, _ -> onHandResult(result) }
            .setErrorListener { err ->
                isAnalyzing.set(false)
                mainHandler.post { statusLabel?.text = "MP: ${err.message?.take(14)}" }
            }
            .build()

        return HandLandmarker.createFromOptions(this, options)
    }

    private fun setupHandLandmarker() {
        handLandmarker = try {
            val gpu = createLandmarkerWithDelegate(Delegate.GPU)
            activeDelegateLabel = "GPU"
            gpu
        } catch (_: Throwable) {
            try {
                val cpu = createLandmarkerWithDelegate(Delegate.CPU)
                activeDelegateLabel = "CPU"
                cpu
            } catch (t: Throwable) {
                activeDelegateLabel = "ERR"
                mainHandler.post { statusLabel?.text = "INIT ERR: ${t.message?.take(12)}" }
                null
            }
        }
        refreshNotification()
    }

    private fun setupFloatingBubble() {
        if (isBubbleAttached) return
        val view = LayoutInflater.from(this).inflate(R.layout.floating_bubble, null)
        previewView = view.findViewById(R.id.bubblePreview)
        handOverlay = view.findViewById(R.id.handOverlay)
        statusLabel = view.findViewById(R.id.bubbleStatus)
        btnLock = view.findViewById(R.id.btnLock)
        btnMinimize = view.findViewById(R.id.btnMinimize)
        resizeHandle = view.findViewById(R.id.resizeHandle)

        val initW = if (savedWidthPx > 0) savedWidthPx else dpToPx(136)
        val initH = if (savedHeightPx > 0) savedHeightPx else dpToPx(182)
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
            val container = view.findViewById<View>(R.id.bubblePreviewContainer)
            if (isMinimized) {
                savedWidthPx = bubbleParams.width
                savedHeightPx = bubbleParams.height
                container?.visibility = View.GONE
                resizeHandle?.visibility = View.GONE
                btnMinimize?.text = "□"
                bubbleParams.width = dpToPx(126)
                bubbleParams.height = dpToPx(52)
            } else {
                container?.visibility = View.VISIBLE
                resizeHandle?.visibility = if (isLocked) View.GONE else View.VISIBLE
                btnMinimize?.text = "—"
                bubbleParams.width = savedWidthPx.coerceIn(minW, maxW)
                bubbleParams.height = savedHeightPx.coerceIn(minH, maxH)
            }
            try {
                if (view.isAttachedToWindow) windowManager.updateViewLayout(view, bubbleParams)
            } catch (_: Throwable) {
            }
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
                        try {
                            if (view.isAttachedToWindow) windowManager.updateViewLayout(view, bubbleParams)
                        } catch (_: Throwable) {
                        }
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
                try {
                    if (view.isAttachedToWindow) windowManager.updateViewLayout(view, bubbleParams)
                } catch (_: Throwable) {
                }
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
                        try {
                            if (view.isAttachedToWindow) windowManager.updateViewLayout(view, bubbleParams)
                        } catch (_: Throwable) {
                        }
                        return true
                    }
                }
                return false
            }
        })

        try {
            windowManager.addView(view, bubbleParams)
            bubbleView = view
            isBubbleAttached = true
            attachCursorOverlay()
        } catch (_: Throwable) {
            isBubbleAttached = false
        }
    }

    private fun attachCursorOverlay() {
        if (isCursorAttached || BankShield.isPaused || !Settings.canDrawOverlays(this)) return
        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
        }
        val cv = ScreenCursorOverlayView(this)
        try {
            windowManager.addView(cv, params)
            cursorOverlay = cv
            isCursorAttached = true
        } catch (_: Throwable) {
            cursorOverlay = null
            isCursorAttached = false
        }
    }

    private fun removeCursorOverlay() {
        val cv = cursorOverlay
        if (cv != null) {
            try {
                if (cv.isAttachedToWindow) windowManager.removeView(cv)
            } catch (_: Throwable) {
            }
        }
        cursorOverlay = null
        isCursorAttached = false
    }

    private fun removeFloatingBubble() {
        removeCursorOverlay()
        val view = bubbleView
        if (view != null) {
            try {
                if (view.isAttachedToWindow) windowManager.removeView(view)
            } catch (_: Throwable) {
            }
        }
        bubbleView = null
        previewView = null
        handOverlay = null
        statusLabel = null
        btnLock = null
        btnMinimize = null
        resizeHandle = null
        isBubbleAttached = false
    }

    @Suppress("DEPRECATION")
    private fun startCamera() {
        if (BankShield.isPaused) return
        val pv = previewView ?: return
        val providerFuture = ProcessCameraProvider.getInstance(this)
        providerFuture.addListener({
            if (BankShield.isPaused || !isRunning || !isBubbleAttached) return@addListener
            try {
                val provider = providerFuture.get()
                cameraProvider = provider
                val preview = Preview.Builder()
                    .setTargetResolution(Size(256, 192))
                    .build()
                    .also { it.setSurfaceProvider(pv.surfaceProvider) }

                val analysis = ImageAnalysis.Builder()
                    .setTargetResolution(Size(256, 192))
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
            } catch (t: Throwable) {
                mainHandler.post { statusLabel?.text = "CAM ERR: ${t.message?.take(12)}" }
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun stopCamera() {
        try {
            cameraProvider?.unbindAll()
        } catch (_: Throwable) {
        }
    }

    private fun analyzeFrame(proxy: ImageProxy) {
        if (BankShield.isPaused || !isAnalyzing.compareAndSet(false, true)) {
            proxy.close()
            return
        }
        try {
            val landmarker = handLandmarker
            if (landmarker == null) {
                isAnalyzing.set(false)
                return
            }

            val raw = proxy.toBitmap()
            val rotation = proxy.imageInfo.rotationDegrees

            // Rotate to upright portrait orientation & downscale to <=256px max side for 20-30fps on Vivo Y35
            val maxSide = max(raw.width, raw.height).toFloat()
            val scale = if (maxSide > 256f) 256f / maxSide else 1f
            val uprightBitmap = if (rotation != 0 || scale < 0.99f) {
                val m = Matrix().apply {
                    if (scale < 0.99f) postScale(scale, scale)
                    if (rotation != 0) postRotate(rotation.toFloat())
                }
                Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, false)
            } else {
                raw
            }

            val mpImage = BitmapImageBuilder(uprightBitmap).build()
            landmarker.detectAsync(mpImage, System.currentTimeMillis())
        } catch (_: Throwable) {
            isAnalyzing.set(false)
        } finally {
            proxy.close()
        }
    }

    private fun onHandResult(result: HandLandmarkerResult) {
        isAnalyzing.set(false)
        if (BankShield.isPaused) return

        val now = System.currentTimeMillis()
        fpsFrames++
        if (now - lastFpsTick >= 1000L) {
            currentFps = fpsFrames
            fpsFrames = 0
            lastFpsTick = now
        }

        val handCount = result.landmarks().size
        val hand = result.landmarks().firstOrNull()

        // Drive system-wide smooth laptop cursor from mirrored index fingertip (landmark 8)
        mainHandler.post {
            if (hand != null && hand.size >= 21) {
                val tip = hand[8]
                cursorOverlay?.updateFromLandmarks(tip.x(), tip.y())
            } else {
                cursorOverlay?.onHandLost()
            }
        }

        val gesture = if (hand != null) classifier.process(hand, now) else null

        if (gesture != null) {
            lastGestureLabel = gesture.label
            lastGestureBannerUntil = now + 900L
            onGestureTriggered?.invoke(gesture.key)
            hapticBridge.onHaptic()

            val svc = SixEyesAccessibilityService.instance
            if (svc != null && !BankShield.isPaused) {
                when (gesture) {
                    is RecognizedGesture.Swipe -> {
                        mainHandler.post { cursorOverlay?.triggerClickPulse(amber = true) }
                        svc.performSwipe(gesture.direction)
                    }
                    is RecognizedGesture.PinchTap -> {
                        // Tap at exact smooth overlay cursor tip for laptop-grade precision across all apps
                        val tipPair = cursorOverlay?.normalizedTip() ?: (gesture.normX to gesture.normY)
                        mainHandler.post { cursorOverlay?.triggerClickPulse(amber = false) }
                        svc.performTap(tipPair.first, tipPair.second)
                    }
                    is RecognizedGesture.OpenPalmHome -> {
                        mainHandler.post { cursorOverlay?.triggerClickPulse(amber = true) }
                        svc.performHome()
                    }
                    is RecognizedGesture.TwoFingerFlick -> {
                        mainHandler.post { cursorOverlay?.triggerClickPulse(amber = true) }
                        svc.performBackOrMediaSkip(mediaSkip = true)
                    }
                }
            }
        }

        mainHandler.post {
            handOverlay?.updateLandmarks(hand, mirrorHorizontal = true)
            statusLabel?.text = if (now < lastGestureBannerUntil) {
                "$lastGestureLabel · ${currentFps}fps"
            } else {
                "${currentFps}fps · H:$handCount · $activeDelegateLabel"
            }
        }
    }

    override fun onDestroy() {
        isRunning = false
        if (activeInstance === this) activeInstance = null
        stopCamera()
        removeFloatingBubble()
        handLandmarker?.close()
        cameraExecutor.shutdown()
        super.onDestroy()
    }
}
