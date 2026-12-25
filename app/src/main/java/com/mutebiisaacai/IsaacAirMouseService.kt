package com.mutebi.isaacai

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.ComponentName
import android.Manifest
import android.content.pm.ServiceInfo
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import android.util.Log
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.RectF
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.Surface
import android.view.View
import android.view.WindowManager
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.framework.image.MPImage
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarkerResult
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * On-device hand tracking and pointer renderer.
 * Camera frames are rotated using ImageInfo.rotationDegrees before inference.
 */
class IsaacAirMouseService : LifecycleService() {
    private lateinit var analysisExecutor: ExecutorService
    private val mainHandler = Handler(Looper.getMainLooper())
    // Keep at most one UI render queued. If inference outruns the UI thread,
    // newer pointer states replace older ones instead of building a backlog.
    private val uiRenderPending = AtomicBoolean(false)
    private val previewRenderPending = AtomicBoolean(false)
    private val pendingPreviewFrame = AtomicReference<Bitmap?>(null)
    private val previewRenderRunnable = Runnable {
        val bitmap = pendingPreviewFrame.getAndSet(null)
        if (bitmap != null) {
            val overlay = debugOverlay
            if (running && overlay != null) overlay.setFrame(bitmap)
            else if (!bitmap.isRecycled) bitmap.recycle()
        }
        previewRenderPending.set(false)
        if (pendingPreviewFrame.get() != null) schedulePreviewRender()
    }
    @Volatile private var latestUiSnapshot: UiSnapshot? = null
    private val uiRenderRunnable = Runnable {
        val snapshot = latestUiSnapshot
        if (running && snapshot != null) {
            pointerOverlay?.update(snapshot.pointers)
            if (!previewHiddenForLowFps) {
                debugOverlay?.setTracking(snapshot.hands, snapshot.fps, snapshot.pinch, snapshot.scroll, snapshot.multi)
            }
        }
        uiRenderPending.set(false)
        if (latestUiSnapshot !== snapshot) scheduleUiRender()
    }
    private var landmarker: HandLandmarker? = null
    private var cameraProvider: ProcessCameraProvider? = null
    private var pointerOverlay: PointerOverlay? = null
    private var debugOverlay: DebugOverlay? = null
    private var windowManager: WindowManager? = null
    private var screenWidth = 1f
    private var screenHeight = 1f
    private val filters = mutableMapOf<Int, Pair<OneEuroFilter, OneEuroFilter>>()
    private val handStates = mutableMapOf<Int, HandState>()
    private var lastTimestamp = 0L
    private var lastFrameNanos = 0L
    private var fps = 0f
    private var fpsFrames = 0
    private var fpsWindowStart = 0L
    private var modelReady = false
    @Volatile private var lastError = "none"
    @Volatile private var detectedHands = 0
    private val framesIn = AtomicLong(0L)
    private val framesSent = AtomicLong(0L)
    private val resultsReceived = AtomicLong(0L)
    private var lastDiagnosticsAt = 0L
    private var lastPreviewAt = 0L
    private var previewHiddenForLowFps = false
    private var lastHandSeenAt = 0L
    private var noHandSince = 0L
    private var handLossHandled = false
    private var lowFpsSince = 0L
    private var lastKnownCursorX = 0f
    private var lastKnownCursorY = 0f
    private var multiGestureActive = false
    private val pendingFrameCleanup = ConcurrentHashMap<Long, Pair<MPImage, FrameSlot>>()
    private val framePool = ConcurrentLinkedQueue<FrameSlot>()
    private var framePoolSignature = ""

    override fun onCreate() {
        super.onCreate()
        running = true
        analysisExecutor = Executors.newSingleThreadExecutor()
        createNotificationChannel()
        if (!checkPrerequisites()) {
            running = false
            stopSelf()
            return
        }
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, buildNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA)
        } else {
            startForeground(NOTIFICATION_ID, buildNotification())
        }
        val metrics = resources.displayMetrics
        screenWidth = metrics.widthPixels.toFloat()
        screenHeight = metrics.heightPixels.toFloat()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        if (!showOverlays()) {
            stopSelf()
            return
        }
        analysisExecutor.execute {
            createLandmarker()
            mainHandler.post {
                if (running) startCamera()
                else { try { landmarker?.close() } catch (_: Exception) {}; landmarker = null; stopSelf() }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (intent?.action == ACTION_STOP) stopSelf()
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        AirMouseAccessibilityService.cancelActive()
        try { cameraProvider?.unbindAll() } catch (_: Exception) {}
        // Stop frame production before reclaiming pooled bitmaps. A frame may be
        // between ImageAnalysis delivery and pendingFrameCleanup registration.
        val analyzerStopped = try {
            analysisExecutor.shutdownNow()
            analysisExecutor.awaitTermination(750L, TimeUnit.MILLISECONDS)
        } catch (_: Exception) { false }
        mainHandler.removeCallbacks(previewRenderRunnable)
        pendingPreviewFrame.getAndSet(null)?.let { if (!it.isRecycled) it.recycle() }
        try { landmarker?.close() } catch (_: Exception) {}
        if (analyzerStopped) {
            pendingFrameCleanup.entries.toList().forEach { entry ->
                if (pendingFrameCleanup.remove(entry.key, entry.value)) {
                    try { entry.value.first.close() } catch (_: Exception) {}
                    framePool.offer(entry.value.second)
                }
            }
            framePool.forEach { slot -> slot.recycle() }
            framePool.clear()
        } else {
            // Do not recycle bitmaps while a camera analyzer may still be reading them.
            pendingFrameCleanup.clear()
            framePool.clear()
            Log.w(TAG, "Analyzer shutdown exceeded 750ms; deferred bitmap recycling to avoid a use-after-recycle crash.")
        }
        landmarker = null
        try { pointerOverlay?.remove() } catch (_: Exception) {}
        try { debugOverlay?.let { windowManager?.removeView(it) } } catch (_: Exception) {}
        pointerOverlay = null
        debugOverlay = null
        handStates.clear()
        filters.clear()
        super.onDestroy()
    }

    override fun onBind(intent: Intent): IBinder? = super.onBind(intent)

    private fun checkPrerequisites(): Boolean {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(this, "Allow Camera permission for Hand Control.", Toast.LENGTH_LONG).show()
            openSettings(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            return false
        }
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Allow display over other apps for the Air Mouse pointer.", Toast.LENGTH_LONG).show()
            openSettings(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            return false
        }
        val enabled = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
        val component = ComponentName(this, AirMouseAccessibilityService::class.java).flattenToString()
        if (!enabled.contains(component, ignoreCase = true)) {
            Toast.makeText(this, "Enable ISAAC Air Mouse Accessibility to use clicks and scrolling.", Toast.LENGTH_LONG).show()
            openSettings(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            return false
        }
        return true
    }

    private fun openSettings(intent: Intent) {
        try {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(intent)
        } catch (_: Exception) {}
    }

    private fun createLandmarker() {
        // Rescue Mode is deliberately CPU-only. GPU is never attempted.
        try {
            val cpu = BaseOptions.builder().setModelAssetPath(MODEL_ASSET).setDelegate(Delegate.CPU).build()
            landmarker = HandLandmarker.createFromOptions(this, options(cpu))
            modelReady = true
            lastError = "none"
            Log.i(TAG, "MediaPipe delegate: CPU (Rescue Mode)")
        } catch (error: Exception) {
            landmarker = null
            modelReady = false
            lastError = "${error.javaClass.simpleName}: ${error.message ?: "CPU model initialization failed"}"
            Log.e(TAG, "Unable to initialize CPU-only MediaPipe Hand Landmarker", error)
        }
        publishDiagnostics()
    }
    private fun options(base: BaseOptions): HandLandmarker.HandLandmarkerOptions =
        HandLandmarker.HandLandmarkerOptions.builder()
            .setBaseOptions(base)
            .setRunningMode(RunningMode.LIVE_STREAM)
            .setNumHands(1)
            .setMinHandDetectionConfidence(0.5f)
            .setMinHandPresenceConfidence(0.5f)
            .setMinTrackingConfidence(0.5f)
            .setResultListener { result, _ ->
                resultsReceived.incrementAndGet()
                val resultTimestamp: Long = result.timestampMs()
                val frameResources: Pair<MPImage, FrameSlot>? = pendingFrameCleanup.remove(resultTimestamp)
                if (frameResources != null) {
                    try { frameResources.first.close() } catch (_: Exception) {}
                    framePool.offer(frameResources.second)
                }
                onLandmarks(result)
            }
            .setErrorListener { error ->
                lastError = "${error.javaClass.simpleName}: ${error.message ?: "MediaPipe inference error"}"
                Log.e(TAG, "MediaPipe inference error", error)
                publishDiagnostics()
                pendingFrameCleanup.entries.toList().forEach { entry ->
                    if (pendingFrameCleanup.remove(entry.key, entry.value)) {
                        try { entry.value.first.close() } catch (_: Exception) {}
                        framePool.offer(entry.value.second)
                    }
                }
            }
            .build()

    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            try {
                if (!running) return@addListener
                val provider = future.get()
                cameraProvider = provider
                val analysis = ImageAnalysis.Builder()
                    .setTargetResolution(android.util.Size(480, 360))
                    .setTargetRotation(Surface.ROTATION_0)
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                analysis.setAnalyzer(analysisExecutor) { proxy ->
                    var acquired: FrameSlot? = null
                    var submittedTimestamp = 0L
                    try {
                        framesIn.incrementAndGet()
                        val rotation = proxy.imageInfo.rotationDegrees
                        ensureFramePool(proxy.width, proxy.height, rotation)
                        val slot = framePool.poll() ?: return@setAnalyzer
                        acquired = slot
                        copyRgbaFrame(proxy, slot)
                        slot.canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
                        slot.canvas.drawBitmap(slot.source, slot.transform, slot.paint)
                        val timestamp = max(SystemClock.uptimeMillis(), lastTimestamp + 1L)
                        lastTimestamp = timestamp
                        submittedTimestamp = timestamp
                        val mpImage = BitmapImageBuilder(slot.upright).build()
                        pendingFrameCleanup[timestamp] = mpImage to slot
                        acquired = null
                        if (timestamp - lastDiagnosticsAt >= 250L) {
                            lastDiagnosticsAt = timestamp
                            publishDiagnostics()
                        }
                        if (timestamp - lastPreviewAt >= 100L) {
                            lastPreviewAt = timestamp
                            val previewCopy = slot.upright.copy(Bitmap.Config.ARGB_8888, false)
                            publishPreviewFrame(previewCopy)
                        }
                        val detector = landmarker
                        if (detector != null) {
                            try {
                                framesSent.incrementAndGet()
                                detector.detectAsync(mpImage, timestamp)
                            }
                            catch (error: Exception) {
                                lastError = "${error.javaClass.simpleName}: ${error.message ?: "detectAsync rejected frame"}"
                                Log.e(TAG, "MediaPipe detectAsync rejected frame at $timestamp", error)
                                publishDiagnostics()
                                pendingFrameCleanup.remove(timestamp)?.let { (image, frame) ->
                                    try { image.close() } catch (_: Exception) {}
                                    framePool.offer(frame)
                                }
                            }
                        } else {
                            pendingFrameCleanup.remove(timestamp)?.let { (image, frame) ->
                                try { image.close() } catch (_: Exception) {}
                                framePool.offer(frame)
                            }
                        }
                    } catch (error: Exception) {
                        lastError = "${error.javaClass.simpleName}: ${error.message ?: "camera frame processing failed"}"
                        Log.e(TAG, "Air Mouse camera frame processing failed", error)
                        publishDiagnostics()
                        if (submittedTimestamp != 0L) {
                            pendingFrameCleanup.remove(submittedTimestamp)?.let { (image, frame) ->
                                try { image.close() } catch (_: Exception) {}
                                framePool.offer(frame)
                            }
                        }
                    } finally {
                        if (acquired != null) framePool.offer(acquired)
                        proxy.close()
                    }
                }
                provider.unbindAll()
                provider.bindToLifecycle(this, CameraSelector.DEFAULT_FRONT_CAMERA, analysis)
            } catch (_: Exception) {
                stopSelf()
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun ensureFramePool(width: Int, height: Int, rotation: Int) {
        val signature = "$width:$height:$rotation"
        if (framePoolSignature == signature && framePool.isNotEmpty()) return
        if (framePoolSignature.isNotEmpty()) return
        val rotated = rotation == 90 || rotation == 270
        repeat(FRAME_POOL_SIZE) {
            framePool.offer(FrameSlot(width, height, if (rotated) height else width, if (rotated) width else height, rotation))
        }
        framePoolSignature = signature
    }

    private fun copyRgbaFrame(proxy: androidx.camera.core.ImageProxy, slot: FrameSlot) {
        val plane = proxy.planes.first()
        val buffer = plane.buffer.duplicate()
        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride
        require(pixelStride >= 4) { "RGBA_8888 pixelStride is invalid: $pixelStride" }
        require(rowStride >= slot.source.width * pixelStride) { "RGBA_8888 rowStride is invalid: $rowStride" }
        val pixels = slot.pixels
        val bufferStart = buffer.position()
        val bufferLimit = buffer.limit()
        for (y in 0 until slot.source.height) {
            val row = bufferStart + y * rowStride
            val out = y * slot.source.width
            for (x in 0 until slot.source.width) {
                val offset = row + x * pixelStride
                require(offset + 3 < bufferLimit) { "RGBA_8888 plane buffer is shorter than rowStride/pixelStride describe" }
                val r = buffer.get(offset).toInt() and 0xff
                val g = buffer.get(offset + 1).toInt() and 0xff
                val b = buffer.get(offset + 2).toInt() and 0xff
                val a = buffer.get(offset + 3).toInt() and 0xff
                pixels[out + x] = (a shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        slot.source.setPixels(pixels, 0, slot.source.width, 0, 0, slot.source.width, slot.source.height)
    }

    @Synchronized
    private fun onLandmarks(result: HandLandmarkerResult) {
        val now = SystemClock.uptimeMillis()
        // Count detector results even when no hand is visible; FPS is camera/inference
        // throughput, not the number of frames that happened to contain a hand.
        updateFps(now)
        val hands = result.landmarks()
        detectedHands = hands.size
        publishDiagnostics()
        if (hands.isEmpty()) {
            if (noHandSince == 0L) noHandSince = now
            if (now - noHandSince > HAND_LOST_MS && !handLossHandled) {
                handLossHandled = true
                AirMouseAccessibilityService.cancelActive()
                publishUiSnapshot(UiSnapshot(emptyList(), emptyList(), fps, false, false, false))
                handStates.clear()
                filters.clear()
                multiGestureActive = false
                lastHandSeenAt = 0L
            }
            if (!previewHiddenForLowFps) publishUiSnapshot(UiSnapshot(emptyList(), emptyList(), fps, false, false, false))
            return
        }

        if (noHandSince != 0L && now - noHandSince >= HAND_REACQUIRE_RESET_MS) {
            // Do not reuse stale pinch/filter anchors after a brief camera occlusion:
            // release any held contact and reacquire from the last visible cursor point.
            AirMouseAccessibilityService.cancelActive()
            handStates.clear()
            filters.clear()
            multiGestureActive = false
        }
        noHandSince = 0L
        handLossHandled = false
        if (lastHandSeenAt == 0L && handStates.isNotEmpty()) {
            handStates.clear()
            filters.clear()
        }
        lastHandSeenAt = now
        val output = ArrayList<PointerState>(hands.size)
        val debugHands = ArrayList<List<Pair<Float, Float>>>(hands.size)
        var anyPinch = false
        var anyScroll = false

        hands.take(2).forEachIndexed { handIndex, lm ->
            if (lm.size < 21) return@forEachIndexed
            val wrist = lm[0]
            val thumb = lm[4]
            val index = lm[8]
            val middle = lm[12]
            val palmScale = max(0.025f, hypot(lm[5].x() - lm[17].x(), lm[5].y() - lm[17].y()))
            val pinchRatio = hypot(thumb.x() - index.x(), thumb.y() - index.y()) / palmScale
            val middleRatio = hypot(thumb.x() - middle.x(), thumb.y() - middle.y()) / palmScale
            val state = handStates.getOrPut(handIndex) { HandState() }
            val settled = now - state.appearedAt >= HAND_SETTLE_MS
            val wasPinched = state.pinch
            val wasScrolling = state.scroll
            val scrollCandidate = settled && (if (state.scroll) middleRatio < SCROLL_RELEASE else middleRatio < SCROLL_START)
            val scroll = state.updateScroll(scrollCandidate)
            val pinchCandidate = settled && pinchRatio < (if (state.pinch) PINCH_RELEASE else PINCH_START)
            val isPinched = !scroll && state.updatePinch(pinchCandidate)
            if (scroll) {
                state.pinch = false
                // Clear stale click votes so leaving scroll mode cannot synthesize a pinch.
                state.pinchVotes.clear()
            } else if (isPinched && !wasPinched) {
                state.scrollVotes.clear()
            }
            val freezeForPinch = pinchCandidate || isPinched
            anyPinch = anyPinch || isPinched
            anyScroll = anyScroll || scroll

            // Coordinates already have the front-camera mirror applied to the bitmap.
            val nx = index.x().coerceIn(0f, 1f)
            val ny = index.y().coerceIn(0f, 1f)
            if (isPinched && !wasPinched) {
                state.pinchStartedAt = now
                state.pinchStartX = state.cursorX
                state.pinchStartY = state.cursorY
                state.pinchAnchorNx = nx
                state.pinchAnchorNy = ny
                state.lastActionAt = now
                state.longPressSent = false
                state.dragStarted = false
            }
            val pinchTravelFromAnchor = hypot(
                (nx - state.pinchAnchorNx) * screenWidth * SENSITIVITY,
                (ny - state.pinchAnchorNy) * screenHeight * SENSITIVITY
            )
            if (isPinched && pinchTravelFromAnchor > DRAG_SLOP_PX) state.dragStarted = true
            val filterPair = filters.getOrPut(handIndex) { OneEuroFilter() to OneEuroFilter() }
            if (!state.initialized) {
                state.initialized = true
                state.anchorX = nx
                state.anchorY = ny
                state.lastSampleAt = now
                state.cursorX = if (lastKnownCursorX > 0f) lastKnownCursorX else if (handIndex == 0) screenWidth * 0.5f else screenWidth * 0.65f
                state.cursorY = if (lastKnownCursorY > 0f) lastKnownCursorY else screenHeight * 0.5f
                state.lastCursorX = state.cursorX
                state.lastCursorY = state.cursorY
            } else {
                val dtSeconds = ((now - state.lastSampleAt).coerceAtLeast(1L) / 1000f).coerceIn(0.008f, 0.12f)
                val rawDx = nx - state.anchorX
                val rawDy = ny - state.anchorY
                val handSpeed = hypot(rawDx, rawDy) / dtSeconds
                if (state.stillWindowFrames == 0) {
                    state.stillWindowX = nx
                    state.stillWindowY = ny
                }
                state.stillWindowFrames++
                if (state.stillWindowFrames >= STILL_WINDOW_FRAMES) {
                    val windowTravel = hypot(
                        (nx - state.stillWindowX) * screenWidth,
                        (ny - state.stillWindowY) * screenHeight
                    )
                    if (windowTravel < DEADZONE_PX) state.stillLocked = true
                    else if (windowTravel > STILL_UNLOCK_DISTANCE_PX) state.stillLocked = false
                    state.stillWindowX = nx
                    state.stillWindowY = ny
                    state.stillWindowFrames = 0
                }
                // Keep the requested 2.5x baseline, add velocity acceleration, and
                // increase gain only when moving toward a nearby edge so corners are reachable.
                val dynamicGain = SENSITIVITY + (handSpeed * 0.55f).coerceIn(0f, 0.85f)
                val edgeBandX = screenWidth * EDGE_ACCELERATION_BAND
                val edgeBandY = screenHeight * EDGE_ACCELERATION_BAND
                val distanceToXEdge = if (rawDx >= 0f) screenWidth - state.cursorX else state.cursorX
                val distanceToYEdge = if (rawDy >= 0f) screenHeight - state.cursorY else state.cursorY
                val edgeGainX = if (distanceToXEdge < edgeBandX) 1f + (1f - distanceToXEdge / edgeBandX).coerceIn(0f, 1f) * EDGE_ACCELERATION_MAX else 1f
                val edgeGainY = if (distanceToYEdge < edgeBandY) 1f + (1f - distanceToYEdge / edgeBandY).coerceIn(0f, 1f) * EDGE_ACCELERATION_MAX else 1f
                val dx = rawDx * screenWidth * dynamicGain * edgeGainX
                val dy = rawDy * screenHeight * dynamicGain * edgeGainY
                state.anchorX = nx
                state.anchorY = ny
                state.lastSampleAt = now
                if ((!freezeForPinch || state.dragStarted) && !scroll && !state.stillLocked && hypot(dx, dy) >= DEADZONE_PX) {
                    val tx = (state.cursorX + dx).coerceIn(2f, screenWidth - 2f)
                    val ty = (state.cursorY + dy).coerceIn(2f, screenHeight - 2f)
                    state.cursorX = filterPair.first.filter(tx, now).coerceIn(2f, screenWidth - 2f)
                    state.cursorY = filterPair.second.filter(ty, now).coerceIn(2f, screenHeight - 2f)
                }
            }

            val rawAngle = Math.toDegrees(atan2(index.x() - wrist.x(), wrist.y() - index.y()).toDouble()).toFloat()
            if (!state.angleInitialized) { state.pointerAngle = rawAngle; state.angleInitialized = true }
            else {
                var angleDelta = (rawAngle - state.pointerAngle + 540f) % 360f - 180f
                state.pointerAngle += angleDelta * 0.25f
            }
            val angle = state.pointerAngle
            val moved = hypot(state.cursorX - state.lastCursorX, state.cursorY - state.lastCursorY)
            if (scroll) {
                if (!wasScrolling) {
                    state.scrollAnchorY = ny
                    state.scrollAccumulated = 0f
                    if (wasPinched) AirMouseAccessibilityService.endStroke()
                }
                val scrollDelta = (state.scrollAnchorY - ny) * screenHeight * SCROLL_GAIN
                state.scrollAccumulated += scrollDelta
                state.scrollAnchorY = ny
                if (abs(state.scrollAccumulated) >= SCROLL_MIN_PIXELS &&
                    now - state.lastActionAt >= SCROLL_INTERVAL_MS) {
                    AirMouseAccessibilityService.scrollAt(state.cursorX, state.cursorY, state.scrollAccumulated)
                    state.scrollAccumulated = 0f
                    state.lastActionAt = now
                }
                state.longPressSent = false
            } else if (shouldUsePrimaryHandGesture(handIndex, hands.size, handStates[1]?.pinch == true)) {
                // The primary hand remains usable when a second, unpinched hand is visible.
                // Suppress the single-finger stroke only while the second hand is also pinched. 
                if (isPinched && !wasPinched) {
                    AirMouseAccessibilityService.beginStroke(state.cursorX, state.cursorY)
                }
                if (isPinched && !state.longPressSent && !state.dragStarted &&
                    now - state.pinchStartedAt >= LONG_PRESS_MS) state.longPressSent = true
                if (isPinched && handIndex == 0 && now - state.lastStrokeUpdateAt >= STROKE_UPDATE_MS) {
                    AirMouseAccessibilityService.continueStroke(state.cursorX, state.cursorY)
                    state.lastStrokeUpdateAt = now
                }
                if (!isPinched && wasPinched && handIndex == 0) AirMouseAccessibilityService.endStroke()
            }
            state.scroll = scroll
            state.lastCursorX = state.cursorX
            state.lastCursorY = state.cursorY
            if (handIndex == 0) { lastKnownCursorX = state.cursorX; lastKnownCursorY = state.cursorY }
            if (handIndex == 0 || isPinched) output.add(PointerState(state.cursorX, state.cursorY, angle, isPinched, scroll, handIndex))
            debugHands.add(lm.map { Pair(it.x(), it.y()) })
        }

        // Two pinched hands form two continuous accessibility strokes. Their changing
        // separation and atan2 angle encode spread, pinch, twist, and common translation.
        if (hands.size >= 2 && output.size >= 2 && output[0].pinched && output[1].pinched) {
            val a = handStates[0]!!
            val b = handStates[1]!!
            if (!multiGestureActive) {
                AirMouseAccessibilityService.endStroke()
                AirMouseAccessibilityService.beginMultiTouch(a.cursorX, a.cursorY, b.cursorX, b.cursorY)
                multiGestureActive = true
            } else {
                AirMouseAccessibilityService.continueMultiTouch(a.cursorX, a.cursorY, b.cursorX, b.cursorY)
            }
            a.lastMultiX = a.cursorX; a.lastMultiY = a.cursorY
            b.lastMultiX = b.cursorX; b.lastMultiY = b.cursorY
        } else {
            if (multiGestureActive) {
                AirMouseAccessibilityService.endMultiTouch()
                if (output.firstOrNull()?.pinched == true) {
                    // If the secondary hand releases first, continue the primary hand's
                    // held contact as a normal one-finger drag even while both hands remain visible.
                    val first = handStates[0]
                    if (first != null) AirMouseAccessibilityService.beginStroke(first.cursorX, first.cursorY)
                }
            }
            multiGestureActive = false
            handStates.values.forEach { it.lastMultiX = Float.NaN; it.lastMultiY = Float.NaN }
        }

        publishUiSnapshot(UiSnapshot(output.toList(), debugHands.toList(), fps, anyPinch, anyScroll, multiGestureActive))
        // A lost second hand is removed immediately; a lost first hand cancels held actions.
        handStates.keys.filter { it >= hands.size }.toList().forEach { handStates.remove(it); filters.remove(it) }
    }

    private fun publishDiagnostics() {
        debugOverlay?.setDiagnostics(
            "CPU", if (modelReady) "LOADED" else "FAILED",
            Build.SUPPORTED_ABIS.firstOrNull() ?: Build.CPU_ABI,
            framesIn.get(), framesSent.get(), resultsReceived.get(), fps, detectedHands, lastError
        )
    }

    private fun publishPreviewFrame(bitmap: Bitmap) {
        pendingPreviewFrame.getAndSet(bitmap)?.let { old ->
            if (old !== bitmap && !old.isRecycled) old.recycle()
        }
        schedulePreviewRender()
    }

    private fun schedulePreviewRender() {
        if (previewRenderPending.compareAndSet(false, true)) mainHandler.post(previewRenderRunnable)
    }

    private fun publishUiSnapshot(snapshot: UiSnapshot) {
        latestUiSnapshot = snapshot
        scheduleUiRender()
    }

    private fun scheduleUiRender() {
        if (uiRenderPending.compareAndSet(false, true)) mainHandler.post(uiRenderRunnable)
    }

    private fun updateFps(now: Long) {
        if (fpsWindowStart == 0L) fpsWindowStart = now
        fpsFrames++
        if (now - fpsWindowStart >= 1000L) {
            fps = fpsFrames * 1000f / (now - fpsWindowStart).toFloat()
            fpsFrames = 0
            fpsWindowStart = now
        }
        // Keep the preview and diagnostics visible even when inference is slow.
        // Hiding the only diagnostic panel would conceal the exact failure state
        // needed to recover on older devices.
        if (fps >= 25f) lowFpsSince = 0L
    }

    private fun showOverlays(): Boolean {
        val type = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                   else WindowManager.LayoutParams.TYPE_PHONE
        return try {
            val wm = windowManager ?: return false
            val cursor = PointerOverlay(this, wm, dp(28), type)
            pointerOverlay = cursor
            val debug = DebugOverlay(this)
            val debugParams = WindowManager.LayoutParams(
                dp(250), dp(370), type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = dp(8); y = dp(80)
                alpha = 0.8f
            }
            debug.attachParams(debugParams)
            windowManager?.addView(debug, debugParams)
            debugOverlay = debug
            true
        } catch (_: Exception) {
            try { pointerOverlay?.remove() } catch (_: Exception) {}
            false
        }
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Hand Control", NotificationManager.IMPORTANCE_LOW)
            )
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

    private class FrameSlot(
        width: Int, height: Int, outputWidth: Int, outputHeight: Int, rotation: Int
    ) {
        val source = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val upright = Bitmap.createBitmap(outputWidth, outputHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(upright)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        val pixels = IntArray(width * height)
        val transform = Matrix().apply {
            setRotate(rotation.toFloat())
            val bounds = RectF(0f, 0f, width.toFloat(), height.toFloat())
            mapRect(bounds)
            postTranslate(-bounds.left, -bounds.top)
            postScale(-1f, 1f, outputWidth / 2f, outputHeight / 2f)
        }
        fun recycle() {
            if (!source.isRecycled) source.recycle()
            if (!upright.isRecycled) upright.recycle()
        }
    }

    private data class UiSnapshot(
        val pointers: List<PointerState>,
        val hands: List<List<Pair<Float, Float>>>,
        val fps: Float,
        val pinch: Boolean,
        val scroll: Boolean,
        val multi: Boolean
    )

    private data class PointerState(
        val x: Float, val y: Float, val angle: Float,
        val pinched: Boolean, val scrolling: Boolean, val hand: Int
    )

    private class HandState {
        var initialized = false
        val appearedAt = SystemClock.uptimeMillis()
        val pinchVotes = ArrayList<Boolean>(5)
        val scrollVotes = ArrayList<Boolean>(5)
        var pinchOffFrames = 0
        var scrollOffFrames = 0
        var pinchStartX = 0f; var pinchStartY = 0f
        var pinchAnchorNx = 0f; var pinchAnchorNy = 0f
        var lastStrokeUpdateAt = 0L
        var angleInitialized = false
        var pointerAngle = 0f
        var stillWindowX = 0f; var stillWindowY = 0f
        var stillWindowFrames = 0
        var stillLocked = false
        var scrollAnchorY = 0f; var scrollAccumulated = 0f
        var anchorX = 0f; var anchorY = 0f
        var cursorX = 0f; var cursorY = 0f
        var lastCursorX = 0f; var lastCursorY = 0f
        var lastSampleAt = 0L
        var pinch = false; var scroll = false
        var pinchStartedAt = 0L; var lastActionAt = 0L
        var longPressSent = false; var dragStarted = false
        var lastScrollY = 0f
        fun updatePinch(candidate: Boolean): Boolean {
            pinchVotes.add(candidate); if (pinchVotes.size > 5) pinchVotes.removeAt(0)
            if (!pinch && pinchVotes.count { it } >= 3) { pinch = true; pinchOffFrames = 0 }
            else if (pinch) {
                if (candidate) pinchOffFrames = 0 else pinchOffFrames++
                if (pinchOffFrames >= 2) { pinch = false; pinchOffFrames = 0; pinchVotes.clear() }
            }
            return pinch
        }
        fun updateScroll(candidate: Boolean): Boolean {
            scrollVotes.add(candidate); if (scrollVotes.size > 5) scrollVotes.removeAt(0)
            if (!scroll && scrollVotes.count { it } >= 3) { scroll = true; scrollOffFrames = 0 }
            else if (scroll) {
                if (candidate) scrollOffFrames = 0 else scrollOffFrames++
                if (scrollOffFrames >= 2) { scroll = false; scrollOffFrames = 0; scrollVotes.clear() }
            }
            return scroll
        }
        var lastMultiX = Float.NaN; var lastMultiY = Float.NaN
    }

    private class PointerOverlay(
        private val context: Context,
        private val wm: WindowManager,
        private val sizePx: Int,
        private val windowType: Int
    ) {
        private val glyphs = ArrayList<PointerGlyph>()
        fun update(value: List<PointerState>) {
            while (glyphs.size > value.size) {
                val glyph = glyphs.removeAt(glyphs.lastIndex)
                try { wm.removeView(glyph) } catch (_: Exception) {}
            }
            value.forEachIndexed { index, pointer ->
                val glyph = if (index < glyphs.size) glyphs[index] else {
                    PointerGlyph(context).also { view ->
                        val params = WindowManager.LayoutParams(
                            sizePx, sizePx, windowType,
                            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                            PixelFormat.TRANSLUCENT
                        ).apply {
                            gravity = Gravity.TOP or Gravity.START
                            alpha = 0.8f
                        }
                        try { wm.addView(view, params); glyphs.add(view) }
                        catch (_: Exception) { return@forEachIndexed }
                    }
                }
                val params = glyph.layoutParams as? WindowManager.LayoutParams ?: return@forEachIndexed
                params.x = pointer.x.toInt().coerceAtLeast(0)
                params.y = pointer.y.toInt().coerceAtLeast(0)
                glyph.pointer = pointer
                try { wm.updateViewLayout(glyph, params) } catch (_: Exception) {}
                glyph.invalidate()
            }
        }
        fun remove() {
            glyphs.forEach { try { wm.removeView(it) } catch (_: Exception) {} }
            glyphs.clear()
        }
    }

    private class PointerGlyph(context: Context) : View(context) {
        private val density = resources.displayMetrics.density
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        @Volatile var pointer: PointerState? = null
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val p = pointer ?: return
            canvas.save()
            canvas.scale(0.93f, 0.93f)
            canvas.rotate(p.angle, 0f, 0f)
            val path = Path().apply {
                moveTo(0f, 0f)
                lineTo(0f, 27f * density)
                lineTo(6f * density, 21f * density)
                lineTo(12f * density, 30f * density)
                lineTo(16f * density, 27f * density)
                lineTo(10f * density, 18f * density)
                lineTo(26f * density, 18f * density)
                close()
            }
            paint.style = Paint.Style.FILL
            paint.color = if (p.pinched) Color.rgb(255, 205, 95) else Color.WHITE
            paint.setShadowLayer(2.5f * density, 1f * density, 2f * density, 0x99000000.toInt())
            canvas.drawPath(path, paint)
            paint.clearShadowLayer()
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 1.35f * density
            paint.color = Color.BLACK
            canvas.drawPath(path, paint)
            paint.style = Paint.Style.FILL
            if (p.scrolling) {
                paint.color = Color.rgb(255, 205, 95)
                paint.textSize = 18f * density
                canvas.drawText("↕", 20f * density, 10f * density, paint)
            }
            canvas.restore()
        }
    }

    private inner class DebugOverlay(context: Context) : View(context) {
        private val density = resources.displayMetrics.density
        private val bg = Paint(Paint.ANTI_ALIAS_FLAG)
        private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 10f * density }
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(80, 220, 160); strokeWidth = 1.2f * density }
        private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.YELLOW; style = Paint.Style.FILL }
        private var frame: Bitmap? = null
        private var hands: List<List<Pair<Float, Float>>> = emptyList()
        private var currentFps = 0f
        private var pinchOn = false
        private var scrollOn = false
        private var twoPointerOn = false
        private var diagDelegate = "CPU"
        private var diagModel = "LOADING"
        private var diagAbi = "unknown"
        private var diagFramesIn = 0L
        private var diagSent = 0L
        private var diagResults = 0L
        private var diagFps = 0f
        private var diagHands = 0
        private var diagLastError = "none"
        private var windowParams: WindowManager.LayoutParams? = null
        private var downRawX = 0f; private var downRawY = 0f
        private var downWindowX = 0; private var downWindowY = 0
        private var dragging = false
        private val closeRect = RectF()

        fun setFrame(bitmap: Bitmap) {
            val previous = frame
            frame = bitmap
            if (previous !== bitmap && previous != null && !previous.isRecycled) previous.recycle()
            postInvalidate()
        }
        fun hideForLowFps() { visibility = GONE }
        fun setDiagnostics(delegate: String, model: String, abi: String, input: Long, sent: Long, results: Long, rate: Float, handCount: Int, error: String) {
            // All view state is changed on the main thread; camera and inference
            // callbacks may call publishDiagnostics from background executors.
            post {
                diagDelegate = delegate; diagModel = model; diagAbi = abi
                diagFramesIn = input; diagSent = sent; diagResults = results
                diagFps = rate; diagHands = handCount; diagLastError = error.take(54)
                invalidate()
            }
        }
        fun setTracking(points: List<List<Pair<Float, Float>>>, rate: Float, pinch: Boolean, scroll: Boolean, twoPointer: Boolean = false) {
            hands = points; currentFps = rate; pinchOn = pinch; scrollOn = scroll; twoPointerOn = twoPointer; postInvalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat(); val h = height.toFloat()
            bg.color = 0xDD101010.toInt(); canvas.drawRoundRect(0f, 0f, w, h, 9f * density, 9f * density, bg)
            text.typeface = android.graphics.Typeface.DEFAULT_BOLD
            canvas.drawText("AIR MOUSE", 7f * density, 15f * density, text)
            closeRect.set(w - 25f * density, 2f * density, w - 2f * density, 23f * density)
            text.color = Color.RED; canvas.drawText("X", w - 17f * density, 16f * density, text); text.color = Color.WHITE
            val imageRect = RectF(5f * density, 27f * density, w - 5f * density, h - 132f * density)
            frame?.let { bmp ->
                val scale = max(imageRect.width() / bmp.width, imageRect.height() / bmp.height)
                val dw = bmp.width * scale; val dh = bmp.height * scale
                val dst = RectF(imageRect.centerX() - dw / 2, imageRect.centerY() - dh / 2,
                    imageRect.centerX() + dw / 2, imageRect.centerY() + dh / 2)
                canvas.save(); canvas.clipRect(imageRect)
                canvas.drawBitmap(bmp, null, dst, bg)
                val connections = arrayOf(
                    intArrayOf(0,1,2,3,4), intArrayOf(0,5,6,7,8),
                    intArrayOf(5,9,10,11,12), intArrayOf(9,13,14,15,16),
                    intArrayOf(13,17,18,19,20), intArrayOf(0,17), intArrayOf(5,9,13,17)
                )
                hands.forEach { hand ->
                    fun point(i: Int): Pair<Float, Float> {
                        val p = hand[i]
                        return Pair(dst.left + p.first * dw, dst.top + p.second * dh)
                    }
                    connections.forEach { chain ->
                        for (i in 0 until chain.size - 1) {
                            val a = point(chain[i]); val b = point(chain[i + 1])
                            canvas.drawLine(a.first, a.second, b.first, b.second, line)
                        }
                    }
                    hand.take(21).forEachIndexed { i, _ ->
                        val p = point(i); canvas.drawCircle(p.first, p.second, 1.8f * density, dot)
                    }
                }
                canvas.restore()
            }
            text.textSize = 8f * density
            val stateLabel = if (twoPointerOn) "TWO_POINTER" else if (scrollOn) "SCROLL" else if (pinchOn) "CLICK_DRAG" else "MOVE"
            val diagnosticLines = arrayOf(
                "Delegate $diagDelegate | Model $diagModel | ABI $diagAbi",
                "FramesIn $diagFramesIn | Sent $diagSent | Results $diagResults",
                "FPS %.1f | Hands %d | State %s".format(diagFps, diagHands, stateLabel),
                "LastError: $diagLastError"
            )
            diagnosticLines.forEachIndexed { index, value ->
                canvas.drawText(value, 5f * density, h - (96f - index * 18f) * density, text)
            }
            canvas.drawText("Pinch ${if (pinchOn) "ON" else "OFF"} | Scroll ${if (scrollOn) "ON" else "OFF"}",
                5f * density, h - 8f * density, text)
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            val params = windowParams ?: return true
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX; downRawY = event.rawY
                    downWindowX = params.x; downWindowY = params.y
                    dragging = event.y < 25f * density && event.x < width - 25f * density
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (dragging) {
                        params.x = downWindowX + (event.rawX - downRawX).toInt()
                        params.y = downWindowY + (event.rawY - downRawY).toInt()
                        try { windowManager?.updateViewLayout(this, params) } catch (_: Exception) {}
                    }
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    if (closeRect.contains(event.x, event.y)) {
                        visibility = GONE
                        try { windowManager?.removeView(this) } catch (_: Exception) {}
                        debugOverlay = null
                    }
                    return true
                }
            }
            return true
        }

        fun attachParams(params: WindowManager.LayoutParams) { windowParams = params }
    }

    companion object {
        const val ACTION_STOP = "com.mutebi.isaacai.AIR_MOUSE_STOP"
        private const val CHANNEL_ID = "isaac_air_mouse"
        private const val TAG = "IsaacAirMouse"
        private const val NOTIFICATION_ID = 7102
        private const val MODEL_ASSET = "hand_landmarker.task"
        private const val SENSITIVITY = 2.5f
        private const val EDGE_ACCELERATION_BAND = 0.14f
        private const val EDGE_ACCELERATION_MAX = 0.45f
        private const val PINCH_START = 0.42f
        private const val PINCH_RELEASE = 0.62f
        private const val SCROLL_START = 0.40f
        private const val SCROLL_RELEASE = 0.60f
        private const val DEADZONE_PX = 2.5f
        private const val STILL_WINDOW_FRAMES = 5
        private const val STILL_UNLOCK_DISTANCE_PX = 4.0f
        private const val LONG_PRESS_MS = 520L
        private const val SCROLL_INTERVAL_MS = 50L
        private const val DRAG_INTERVAL_MS = 50L
        private const val FRAME_POOL_SIZE = 3
        private const val HAND_SETTLE_MS = 150L
        private const val STROKE_UPDATE_MS = 50L
        private const val HAND_LOST_MS = 300L
        private const val HAND_REACQUIRE_RESET_MS = 120L
        private const val LOW_FPS_HIDE_MS = 2000L
        private const val DRAG_SLOP_PX = 20f
        private const val SCROLL_GAIN = 0.65f
        private const val SCROLL_MIN_PIXELS = 10f
        @Volatile var running = false
            private set
    }
}

private class OneEuroFilter(
    // A higher minimum cutoff keeps slow aiming responsive; beta increases filtering
    // bandwidth as movement speed rises, avoiding the "lazy cursor" feel.
    private val minCutoff: Float = 1.0f,
    private val beta: Float = 0.007f,
    private val derivativeCutoff: Float = 1.0f
) {
    private var previousTime = 0L
    private var previousValue = 0f
    private var previousDerivative = 0f
    private var initialized = false

    fun filter(value: Float, timestampMs: Long): Float {
        if (!initialized) {
            initialized = true; previousTime = timestampMs; previousValue = value
            return value
        }
        val dt = ((timestampMs - previousTime).coerceAtLeast(1L) / 1000f).coerceIn(0.001f, 0.2f)
        val derivative = (value - previousValue) / dt
        val derivativeAlpha = alpha(derivativeCutoff, dt)
        val filteredDerivative = derivativeAlpha * derivative + (1f - derivativeAlpha) * previousDerivative
        val cutoff = minCutoff + beta * kotlin.math.abs(filteredDerivative)
        val a = alpha(cutoff, dt)
        val filtered = a * value + (1f - a) * previousValue
        // A tiny 5ms lead compensates for inference/render scheduling without large overshoot.
        val lead = if (kotlin.math.abs(filteredDerivative) < 8f) 0f else (filteredDerivative * 0.030f).coerceIn(-12f, 12f)
        previousTime = timestampMs; previousValue = filtered; previousDerivative = filteredDerivative
        return filtered + lead
    }

    private fun alpha(cutoff: Float, dt: Float): Float {
        val tau = 1f / (2f * Math.PI.toFloat() * cutoff.coerceAtLeast(0.01f))
        return 1f / (1f + tau / dt)
    }
}
