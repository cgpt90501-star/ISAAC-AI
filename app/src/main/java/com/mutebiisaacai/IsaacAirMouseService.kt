package com.mutebi.isaacai

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.lifecycle.ProcessCameraProvider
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
import kotlin.math.hypot

class IsaacAirMouseService : LifecycleService() {
    private lateinit var worker: ExecutorService
    private var landmarker: HandLandmarker? = null
    private var overlay: CursorOverlay? = null
    private var windowManager: WindowManager? = null
    private var provider: ProcessCameraProvider? = null
    private var originX = Float.NaN
    private var originY = Float.NaN
    private var cursorX = 0f
    private var cursorY = 0f
    private var secondX = 0f
    private var secondY = 0f
    private var lastX = Float.NaN
    private var lastY = Float.NaN
    private var lastSecondX = Float.NaN
    private var lastSecondY = Float.NaN
    private var filteredX = 0f
    private var filteredY = 0f
    private val filterX = OneEuroFilter()
    private val filterY = OneEuroFilter()
    private var pinch = false
    private var longPressSent = false
    private var pinchStartedAt = 0L
    private var previousScrollY = Float.NaN
    private var lastScrollAt = 0L
    private var screenWidth = 1
    private var screenHeight = 1
    private var modelReady = false

    override fun onCreate() {
        super.onCreate()
        running = true
        worker = Executors.newSingleThreadExecutor()
        createNotificationChannel()
        startForeground(NOTIFICATION_ID, buildNotification())
        val metrics = resources.displayMetrics
        screenWidth = metrics.widthPixels
        screenHeight = metrics.heightPixels
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        showOverlay()
        createLandmarker()
        startCamera()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (intent?.action == ACTION_STOP) stopSelf()
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        try { provider?.unbindAll() } catch (_: Exception) {}
        try { landmarker?.close() } catch (_: Exception) {}
        landmarker = null
        try { worker.shutdownNow() } catch (_: Exception) {}
        try { overlay?.let { windowManager?.removeView(it) } } catch (_: Exception) {}
        overlay = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent): IBinder? = super.onBind(intent)

    private fun createLandmarker() {
        try {
            val gpu = BaseOptions.builder().setModelAssetPath(MODEL_ASSET).setDelegate(Delegate.GPU).build()
            landmarker = HandLandmarker.createFromOptions(this, options(gpu))
            modelReady = true
        } catch (_: Exception) {
            try {
                val cpu = BaseOptions.builder().setModelAssetPath(MODEL_ASSET).setDelegate(Delegate.CPU).build()
                landmarker = HandLandmarker.createFromOptions(this, options(cpu))
                modelReady = true
            } catch (_: Exception) {
                modelReady = false
                stopSelf()
            }
        }
    }

    private fun options(base: BaseOptions): HandLandmarker.HandLandmarkerOptions {
        return HandLandmarker.HandLandmarkerOptions.builder()
            .setBaseOptions(base)
            .setRunningMode(RunningMode.LIVE_STREAM)
            .setNumHands(2)
            .setMinHandDetectionConfidence(0.55f)
            .setMinHandPresenceConfidence(0.55f)
            .setMinTrackingConfidence(0.55f)
            .setResultListener { result, _ -> onLandmarks(result) }
            .setErrorListener { }
            .build()
    }

    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            try {
                val cameraProvider = future.get()
                provider = cameraProvider
                val analysis = ImageAnalysis.Builder()
                    .setTargetResolution(android.util.Size(640, 480))
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                analysis.setAnalyzer(worker) { image ->
                    try {
                        val bitmap = image.toBitmap()
                        val mpImage = BitmapImageBuilder(bitmap).build()
                        landmarker?.detectAsync(mpImage, SystemClock.uptimeMillis())
                    } catch (_: Exception) {
                    } finally {
                        image.close()
                    }
                }
                cameraProvider.unbindAll()
                cameraProvider.bindToLifecycle(this, CameraSelector.DEFAULT_FRONT_CAMERA, analysis)
            } catch (_: Exception) {
                stopSelf()
            }
        }, ContextCompat.getMainExecutor(this))
    }

    @Synchronized
    private fun onLandmarks(result: HandLandmarkerResult) {
        if (!modelReady) return
        val hands = result.landmarks()
        if (hands.isEmpty()) {
            pinch = false
            longPressSent = false
            originX = Float.NaN
            originY = Float.NaN
            lastX = Float.NaN
            lastY = Float.NaN
            lastSecondX = Float.NaN
            lastSecondY = Float.NaN
            overlay?.update(null, null, false)
            return
        }

        val first = hands[0]
        val rawX = 1f - first[8].x()
        val rawY = first[8].y()
        if (originX.isNaN()) {
            originX = rawX
            originY = rawY
            cursorX = screenWidth * 0.5f
            cursorY = screenHeight * 0.5f
            filteredX = cursorX
            filteredY = cursorY
        } else {
            val targetX = (cursorX + (rawX - originX) * screenWidth * SENSITIVITY).coerceIn(4f, screenWidth - 4f)
            val targetY = (cursorY + (rawY - originY) * screenHeight * SENSITIVITY).coerceIn(4f, screenHeight - 4f)
            originX = rawX
            originY = rawY
            filteredX = filterX.filter(targetX, now)
            filteredY = filterY.filter(targetY, now)
            cursorX = filteredX
            cursorY = filteredY
        }

        val now = SystemClock.uptimeMillis()
        val thumb = first[4]
        val index = first[8]
        val middle = first[12]
        val pinchDistance = distance(thumb.x(), thumb.y(), index.x(), index.y())
        val middleDistance = distance(thumb.x(), thumb.y(), middle.x(), middle.y())
        val scrollMode = pinchDistance < SCROLL_PINCH && middleDistance < SCROLL_PINCH
        val isPinched = if (pinch) pinchDistance < PINCH_RELEASE else pinchDistance < PINCH_START

        var secondPoint: Pair<Float, Float>? = null
        var secondPinched = false
        if (hands.size > 1) {
            val second = hands[1]
            secondPoint = mapSecond(second[8].x(), second[8].y())
            secondPinched = distance(second[4].x(), second[4].y(), second[8].x(), second[8].y()) < PINCH_START
        }

        if (scrollMode) {
            if (!previousScrollY.isNaN()) {
                val delta = cursorY - previousScrollY
                if (now - lastScrollAt > 75L && kotlin.math.abs(delta) > 1.2f) {
                    AirMouseAccessibilityService.scroll(delta)
                    lastScrollAt = now
                }
            }
            previousScrollY = cursorY
            pinch = false
            longPressSent = false
        } else {
            previousScrollY = Float.NaN
            if (isPinched && !pinch) {
                pinchStartedAt = now
                longPressSent = false
            }
            if (isPinched && !longPressSent && now - pinchStartedAt >= LONG_PRESS_MS) {
                AirMouseAccessibilityService.longPress(cursorX, cursorY)
                longPressSent = true
            }
            if (!isPinched && pinch && !longPressSent) {
                AirMouseAccessibilityService.tap(cursorX, cursorY)
            }
            pinch = isPinched
        }

        if (hands.size > 1 && secondPinched && secondPoint != null) {
            val sx = secondPoint.first
            val sy = secondPoint.second
            if (!lastX.isNaN() && !lastSecondX.isNaN()) {
                AirMouseAccessibilityService.twoFinger(lastX, lastY, cursorX, cursorY, lastSecondX, lastSecondY, sx, sy)
            }
            lastSecondX = sx
            lastSecondY = sy
        } else {
            lastSecondX = Float.NaN
            lastSecondY = Float.NaN
        }

        if (pinch && longPressSent && !lastX.isNaN()) {
            AirMouseAccessibilityService.drag(lastX, lastY, cursorX, cursorY)
        }
        lastX = cursorX
        lastY = cursorY
        overlay?.update(Pair(cursorX, cursorY), if (secondPinched) secondPoint else null, scrollMode)
    }

    private fun mapSecond(x: Float, y: Float): Pair<Float, Float> {
        return Pair((1f - x).coerceIn(0f, 1f) * screenWidth, y.coerceIn(0f, 1f) * screenHeight)
    }

    private fun distance(x1: Float, y1: Float, x2: Float, y2: Float): Float =
        hypot(x1 - x2, y1 - y2)

    private fun showOverlay() {
        val view = CursorOverlay(this)
        val type = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else WindowManager.LayoutParams.TYPE_PHONE
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START }
        try {
            windowManager?.addView(view, params)
            overlay = view
        } catch (_: Exception) {
            stopSelf()
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(NotificationChannel(CHANNEL_ID, "Hand Control", NotificationManager.IMPORTANCE_LOW))
        }
    }

    private fun buildNotification(): Notification {
        val stopIntent = PendingIntent.getService(
            this, 71, Intent(this, IsaacAirMouseService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle("Hand Control - Air Mouse")
            .setContentText("Air mouse is active. Use Stop to turn it off.")
            .setOngoing(true)
            .addAction(android.R.drawable.ic_media_pause, "Stop", stopIntent)
            .build()
    }

    private class CursorOverlay(context: Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        @Volatile private var first: Pair<Float, Float>? = null
        @Volatile private var second: Pair<Float, Float>? = null
        @Volatile private var scrolling = false
        fun update(a: Pair<Float, Float>?, b: Pair<Float, Float>?, scroll: Boolean) {
            first = a; second = b; scrolling = scroll
            postInvalidate()
        }
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            first?.let { drawDot(canvas, it.first, it.second, 10f, 0xFFFFD36A.toInt()) }
            second?.let { drawDot(canvas, it.first, it.second, 9f, 0xFF64D8FF.toInt()) }
            if (scrolling) {
                paint.color = 0xFFFFD36A.toInt()
                paint.textSize = 34f
                canvas.drawText("↕", 28f, 72f, paint)
            }
        }
        private fun drawDot(canvas: Canvas, x: Float, y: Float, radius: Float, color: Int) {
            paint.color = color
            paint.style = Paint.Style.FILL
            canvas.drawCircle(x, y, radius, paint)
            paint.color = 0xAAFFFFFF.toInt()
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2f
            canvas.drawCircle(x, y, radius + 4f, paint)
            paint.style = Paint.Style.FILL
        }
    }

    companion object {
        const val ACTION_STOP = "com.mutebi.isaacai.AIR_MOUSE_STOP"
        private const val CHANNEL_ID = "isaac_air_mouse"
        private const val NOTIFICATION_ID = 7102
        private const val MODEL_ASSET = "hand_landmarker.task"
        private const val SENSITIVITY = 2.5f
        private const val PINCH_START = 0.045f
        private const val PINCH_RELEASE = 0.065f
        private const val SCROLL_PINCH = 0.055f
        private const val LONG_PRESS_MS = 520L
        @Volatile var running = false
            private set
    }
}


private class OneEuroFilter(
    private val minCutoff: Float = 1.2f,
    private val beta: Float = 0.035f,
    private val derivativeCutoff: Float = 1.0f
) {
    private var previousTime = 0L
    private var previousValue = 0f
    private var previousDerivative = 0f
    private var initialized = false

    fun filter(value: Float, timestampMs: Long): Float {
        if (!initialized) {
            initialized = true
            previousTime = timestampMs
            previousValue = value
            return value
        }
        val dt = ((timestampMs - previousTime).coerceAtLeast(1L) / 1000f).coerceIn(0.001f, 0.2f)
        val derivative = (value - previousValue) / dt
        val derivativeAlpha = smoothingAlpha(derivativeCutoff, dt)
        val filteredDerivative = derivativeAlpha * derivative + (1f - derivativeAlpha) * previousDerivative
        val cutoff = minCutoff + beta * kotlin.math.abs(filteredDerivative)
        val alpha = smoothingAlpha(cutoff, dt)
        val filtered = alpha * value + (1f - alpha) * previousValue
        previousTime = timestampMs
        previousValue = filtered
        previousDerivative = filteredDerivative
        return filtered
    }

    private fun smoothingAlpha(cutoff: Float, dt: Float): Float {
        val tau = 1f / (2f * Math.PI.toFloat() * cutoff.coerceAtLeast(0.01f))
        return 1f / (1f + tau / dt)
    }
}
