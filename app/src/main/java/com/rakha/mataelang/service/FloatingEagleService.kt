package com.rakha.mataelang.service

import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Point
import android.os.Build
import android.os.IBinder
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.ImageView
import androidx.core.app.NotificationCompat
import com.rakha.mataelang.R
import com.rakha.mataelang.model.TableConfig
import com.rakha.mataelang.model.Vec2
import com.rakha.mataelang.physics.BilliardPhysicsEngine
import com.rakha.mataelang.storage.CalibrationPrefs
import com.rakha.mataelang.ui.HandleGripView
import com.rakha.mataelang.ui.TableOverlayView
import kotlin.math.abs

class FloatingEagleService : Service() {

    private lateinit var windowManager: WindowManager
    private lateinit var prefs: CalibrationPrefs
    private lateinit var tableView: TableOverlayView
    private lateinit var eagleFabView: ImageView
    private lateinit var panelView: View

    private lateinit var tableParams: WindowManager.LayoutParams
    private lateinit var fabParams: WindowManager.LayoutParams
    private lateinit var panelParams: WindowManager.LayoutParams

    private val ballHandleViews = mutableListOf<HandleGripView>()
    private val ballHandleParams = mutableListOf<WindowManager.LayoutParams>()

    private val editHandleViews = mutableListOf<HandleGripView>()
    private val editHandleParams = mutableListOf<WindowManager.LayoutParams>()

    private lateinit var currentConfig: TableConfig
    private var isOverlayVisible = true
    private var isTableLocked = false
    private var isLandscape = true
    private var maxBounces = 2
    private var isPanelOpen = false
    private var selectedPocketCycle = 0

    private var pulseAnimator: ObjectAnimator? = null

    companion object {
        const val CHANNEL_ID = "mata_elang_overlay_channel"
        const val NOTIFICATION_ID = 1505
        const val ACTION_STOP = "com.rakha.mataelang.ACTION_STOP"
        var isRunning = false
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        prefs = CalibrationPrefs(this)

        startForegroundNotification()

        val (sw, sh) = getScreenDimensions()
        isLandscape = sw >= sh
        currentConfig = prefs.loadConfig(isLandscape, sw, sh)

        setupCanvasWindow()
        setupDraggableHandles()
        setupEagleFabAndPanel()
        recalculateAndRender()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        isOverlayVisible = true
        if (::tableView.isInitialized) {
            recalculateAndRender()
        }
        return START_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val nowLandscape = newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE
        val (sw, sh) = getScreenDimensions()

        fabParams.x = fabParams.x.coerceIn(0, (sw - fabParams.width).coerceAtLeast(0))
        fabParams.y = fabParams.y.coerceIn(0, (sh - fabParams.height).coerceAtLeast(0))
        runCatching { windowManager.updateViewLayout(eagleFabView, fabParams) }

        if (isPanelOpen) {
            toggleControlPanel(forceClose = true)
        }

        if (isLandscape != nowLandscape) {
            isLandscape = nowLandscape
            panelView.findViewById<Button>(R.id.btnToggleOrientation)?.text =
                if (isLandscape) "Orientasi: LANDSCAPE" else "Orientasi: PORTRAIT"
            currentConfig = prefs.loadConfig(isLandscape, sw, sh)
        }
        recalculateAndRender()
    }

    private fun startForegroundNotification() {
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Mata Elang Overlay Service",
            NotificationManager.IMPORTANCE_LOW
        )
        manager.createNotificationChannel(channel)

        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Mata Elang Aktif")
            .setContentText("Geser lingkaran P (Putih), T (Target), & 1-6 (Lubang)")
            .setSmallIcon(R.drawable.ic_eagle_mascot)
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun overlayWindowType(): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
    }

    private fun applyFullScreenCutout(params: WindowManager.LayoutParams) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            params.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
    }

    private fun getScreenDimensions(): Pair<Int, Int> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = windowManager.currentWindowMetrics.bounds
            Pair(bounds.width(), bounds.height())
        } else {
            val size = Point()
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.getRealSize(size)
            Pair(size.x, size.y)
        }
    }

    private fun setupCanvasWindow() {
        tableView = TableOverlayView(this)
        tableParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            applyFullScreenCutout(this)
        }
        windowManager.addView(tableView, tableParams)
    }

    private fun setupDraggableHandles() {
        val touchSize = dpToPx(64)

        // 3 Handle Bola & Bidikan dengan lingkaran grip terlihat jelas (anti tembus MIUI)
        val ballConfigs = listOf(
            Triple(Color.WHITE, Color.argb(65, 255, 255, 255), "P"),
            Triple(Color.parseColor("#FF5252"), Color.argb(70, 255, 82, 82), "T"),
            Triple(Color.parseColor("#00E676"), Color.argb(75, 0, 230, 118), "◎")
        )

        for (i in ballConfigs.indices) {
            val (ring, fill, label) = ballConfigs[i]
            val handle = HandleGripView(this, ring, fill, label)
            val params = createHandleParams(touchSize)
            attachBallDragListener(handle, params, i)
            ballHandleViews.add(handle)
            ballHandleParams.add(params)
            windowManager.addView(handle, params)
        }

        // 10 Handle Kalibrasi Meja:
        // 0..3 = 4 Sudut Meja (TL, TR, BL, BR)
        // 4..9 = 6 Lubang Meja (1..6)
        for (i in 0 until 10) {
            val isCorner = i < 4
            val ring = if (isCorner) Color.parseColor("#FF6F00") else Color.parseColor("#FFB300")
            val fill = if (isCorner) Color.argb(75, 255, 111, 0) else Color.argb(70, 255, 179, 0)
            val label = if (isCorner) "⌜⌝" else "${i - 3}"

            val handle = HandleGripView(this, ring, fill, label)
            val params = createHandleParams(touchSize)
            attachTableEditDragListener(handle, params, i)
            editHandleViews.add(handle)
            editHandleParams.add(params)
            windowManager.addView(handle, params)
        }
    }

    private fun createHandleParams(sizePx: Int): WindowManager.LayoutParams {
        return WindowManager.LayoutParams(
            sizePx,
            sizePx,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            applyFullScreenCutout(this)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachBallDragListener(view: View, params: WindowManager.LayoutParams, ballIndex: Int) {
        var initialX = 0
        var initialY = 0
        var touchX = 0f
        var touchY = 0f
        val half = params.width / 2f

        view.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val (sw, sh) = getScreenDimensions()
                    val nx = (initialX + (event.rawX - touchX).toInt()).coerceIn(-half.toInt(), sw - half.toInt())
                    val ny = (initialY + (event.rawY - touchY).toInt()).coerceIn(-half.toInt(), sh - half.toInt())
                    params.x = nx
                    params.y = ny
                    windowManager.updateViewLayout(view, params)

                    val center = Vec2(nx + half, ny + half)
                    when (ballIndex) {
                        0 -> {
                            val delta = center - currentConfig.cueBall
                            currentConfig.cueBall = center
                            currentConfig.aimHandle += delta
                            syncBallHandlePositions()
                        }
                        1 -> currentConfig.targetBall = center
                        2 -> currentConfig.aimHandle = center
                    }
                    recalculateAndRender()
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    prefs.saveConfig(currentConfig)
                    true
                }
                else -> false
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachTableEditDragListener(view: View, params: WindowManager.LayoutParams, editIndex: Int) {
        var initialX = 0
        var initialY = 0
        var touchX = 0f
        var touchY = 0f
        val half = params.width / 2f

        view.setOnTouchListener { _, event ->
            if (isTableLocked) return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val (sw, sh) = getScreenDimensions()
                    val nx = (initialX + (event.rawX - touchX).toInt()).coerceIn(-half.toInt(), sw - half.toInt())
                    val ny = (initialY + (event.rawY - touchY).toInt()).coerceIn(-half.toInt(), sh - half.toInt())
                    params.x = nx
                    params.y = ny
                    windowManager.updateViewLayout(view, params)

                    val center = Vec2(nx + half, ny + half)
                    val rect = currentConfig.tableRect
                    when (editIndex) {
                        0 -> { // Top-Left
                            rect.left = center.x.coerceAtMost(rect.right - 150f)
                            rect.top = center.y.coerceAtMost(rect.bottom - 150f)
                            autoAlignPocketsToRect()
                            syncEditHandlePositions()
                        }
                        1 -> { // Top-Right
                            rect.right = center.x.coerceAtLeast(rect.left + 150f)
                            rect.top = center.y.coerceAtMost(rect.bottom - 150f)
                            autoAlignPocketsToRect()
                            syncEditHandlePositions()
                        }
                        2 -> { // Bottom-Left
                            rect.left = center.x.coerceAtMost(rect.right - 150f)
                            rect.bottom = center.y.coerceAtLeast(rect.top + 150f)
                            autoAlignPocketsToRect()
                            syncEditHandlePositions()
                        }
                        3 -> { // Bottom-Right
                            rect.right = center.x.coerceAtLeast(rect.left + 150f)
                            rect.bottom = center.y.coerceAtLeast(rect.top + 150f)
                            autoAlignPocketsToRect()
                            syncEditHandlePositions()
                        }
                        in 4..9 -> { // 6 Lubang Individual
                            val pIdx = editIndex - 4
                            if (pIdx < currentConfig.pockets.size) {
                                currentConfig.pockets[pIdx].pos = center
                            }
                        }
                    }
                    recalculateAndRender()
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    prefs.saveConfig(currentConfig)
                    true
                }
                else -> false
            }
        }
    }

    private fun autoAlignPocketsToRect() {
        val rect = currentConfig.tableRect
        val pockets = currentConfig.pockets
        if (pockets.size < 6) return

        if (currentConfig.isLandscape) {
            val midX = rect.centerX()
            pockets[0].pos = Vec2(rect.left, rect.top)
            pockets[1].pos = Vec2(midX, rect.top - 4f)
            pockets[2].pos = Vec2(rect.right, rect.top)
            pockets[3].pos = Vec2(rect.left, rect.bottom)
            pockets[4].pos = Vec2(midX, rect.bottom + 4f)
            pockets[5].pos = Vec2(rect.right, rect.bottom)
        } else {
            val midY = rect.centerY()
            pockets[0].pos = Vec2(rect.left, rect.top)
            pockets[1].pos = Vec2(rect.right, rect.top)
            pockets[2].pos = Vec2(rect.left - 4f, midY)
            pockets[3].pos = Vec2(rect.right + 4f, midY)
            pockets[4].pos = Vec2(rect.left, rect.bottom)
            pockets[5].pos = Vec2(rect.right, rect.bottom)
        }
    }

    @SuppressLint("ClickableViewAccessibility", "InflateParams")
    private fun setupEagleFabAndPanel() {
        val fabSize = dpToPx(54)
        eagleFabView = ImageView(this).apply {
            setImageResource(R.drawable.ic_eagle_mascot)
            setBackgroundResource(R.drawable.bg_eagle_fab)
            val pad = dpToPx(6)
            setPadding(pad, pad, pad, pad)
        }

        fabParams = WindowManager.LayoutParams(
            fabSize,
            fabSize,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dpToPx(16)
            y = dpToPx(96)
            applyFullScreenCutout(this)
        }

        pulseAnimator = ObjectAnimator.ofPropertyValuesHolder(
            eagleFabView,
            PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 1.07f, 1f),
            PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 1.07f, 1f)
        ).apply {
            duration = 1800
            repeatCount = ObjectAnimator.INFINITE
            start()
        }

        var initX = 0
        var initY = 0
        var downX = 0f
        var downY = 0f

        eagleFabView.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initX = fabParams.x
                    initY = fabParams.y
                    downX = event.rawX
                    downY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    fabParams.x = initX + (event.rawX - downX).toInt()
                    fabParams.y = initY + (event.rawY - downY).toInt()
                    windowManager.updateViewLayout(eagleFabView, fabParams)
                    if (isPanelOpen) {
                        panelParams.x = (fabParams.x + dpToPx(60)).coerceAtMost(getScreenDimensions().first - dpToPx(248))
                        panelParams.y = fabParams.y.coerceAtMost(getScreenDimensions().second - dpToPx(320))
                        windowManager.updateViewLayout(panelView, panelParams)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    val moved = abs(event.rawX - downX) > 12f || abs(event.rawY - downY) > 12f
                    if (!moved) {
                        toggleControlPanel()
                    }
                    true
                }
                else -> false
            }
        }

        windowManager.addView(eagleFabView, fabParams)

        val themedContext = ContextThemeWrapper(this, R.style.Theme_MataElang)
        panelView = LayoutInflater.from(themedContext).inflate(R.layout.layout_floating_panel, null)
        panelView.visibility = View.GONE
        panelParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = fabParams.x + dpToPx(60)
            y = fabParams.y
            applyFullScreenCutout(this)
        }
        windowManager.addView(panelView, panelParams)

        bindPanelButtons()
    }

    private fun bindPanelButtons() {
        val btnVisibility = panelView.findViewById<Button>(R.id.btnToggleVisibility)
        val btnLock = panelView.findViewById<Button>(R.id.btnToggleLock)
        val btnOrientation = panelView.findViewById<Button>(R.id.btnToggleOrientation)
        val btnBounce = panelView.findViewById<Button>(R.id.btnCycleBounce)
        val btnSnap = panelView.findViewById<Button>(R.id.btnAutoSnapPocket)
        val btnReset = panelView.findViewById<Button>(R.id.btnResetPositions)
        val btnClose = panelView.findViewById<Button>(R.id.btnCloseService)
        val btnMin = panelView.findViewById<Button>(R.id.btnMinimizePanel)

        btnOrientation.text = if (isLandscape) "Orientasi: LANDSCAPE" else "Orientasi: PORTRAIT"
        btnSnap.text = "Bidik Lubang (1-6)"

        btnMin.setOnClickListener { toggleControlPanel(forceClose = true) }

        btnVisibility.setOnClickListener {
            isOverlayVisible = !isOverlayVisible
            btnVisibility.text = if (isOverlayVisible) "Meja: TAMPIL" else "Meja: SEMBUNYI"
            updateLayerVisibility()
        }

        btnLock.setOnClickListener {
            isTableLocked = !isTableLocked
            tableView.isLocked = isTableLocked
            btnLock.text = if (isTableLocked) {
                "Mode: MEJA TERKUNCI (Aman Main)"
            } else {
                "Mode: EDIT MEJA (Buka Kunci)"
            }
            prefs.saveConfig(currentConfig)
            updateLayerVisibility()
            tableView.invalidate()
        }

        btnOrientation.setOnClickListener {
            isLandscape = !isLandscape
            btnOrientation.text = if (isLandscape) "Orientasi: LANDSCAPE" else "Orientasi: PORTRAIT"
            val (sw, sh) = getScreenDimensions()
            currentConfig = prefs.loadConfig(isLandscape, sw, sh)
            recalculateAndRender()
        }

        btnBounce.setOnClickListener {
            maxBounces = when (maxBounces) {
                1 -> 2
                2 -> 3
                else -> 1
            }
            btnBounce.text = "Pantulan Dinding: ${maxBounces}x"
            recalculateAndRender()
        }

        btnSnap.setOnClickListener {
            val pocketNum = (selectedPocketCycle % 6) + 1
            btnSnap.text = "Bidik Lubang #$pocketNum"
            currentConfig.aimHandle = BilliardPhysicsEngine.aimAtPocket(currentConfig, selectedPocketCycle)
            selectedPocketCycle = (selectedPocketCycle + 1) % 6
            prefs.saveConfig(currentConfig)
            recalculateAndRender()
        }

        btnReset.setOnClickListener {
            val (sw, sh) = getScreenDimensions()
            currentConfig = prefs.resetOrientation(isLandscape, sw, sh)
            recalculateAndRender()
        }

        btnClose.setOnClickListener {
            stopSelf()
        }
    }

    private fun toggleControlPanel(forceClose: Boolean = false) {
        isPanelOpen = if (forceClose) false else !isPanelOpen
        if (isPanelOpen) {
            val (sw, sh) = getScreenDimensions()
            panelParams.x = (fabParams.x + dpToPx(60)).coerceIn(8, (sw - dpToPx(248)).coerceAtLeast(8))
            panelParams.y = fabParams.y.coerceIn(8, (sh - dpToPx(320)).coerceAtLeast(8))
            windowManager.updateViewLayout(panelView, panelParams)
            panelView.visibility = View.VISIBLE
        } else {
            panelView.visibility = View.GONE
        }
    }

    private fun updateLayerVisibility() {
        val canvasVis = if (isOverlayVisible) View.VISIBLE else View.GONE
        tableView.visibility = canvasVis

        ballHandleViews.forEach { it.visibility = canvasVis }

        val editVis = if (isOverlayVisible && !isTableLocked) View.VISIBLE else View.GONE
        editHandleViews.forEach { it.visibility = editVis }
    }

    private fun recalculateAndRender() {
        syncBallHandlePositions()
        syncEditHandlePositions()
        updateLayerVisibility()

        tableView.config = currentConfig
        tableView.isLocked = isTableLocked
        tableView.solution = BilliardPhysicsEngine.solveShot(currentConfig, maxBounces)
        tableView.invalidate()
    }

    private fun syncBallHandlePositions() {
        val positions = listOf(
            currentConfig.cueBall,
            currentConfig.targetBall,
            currentConfig.aimHandle
        )
        positions.forEachIndexed { idx, vec ->
            val p = ballHandleParams[idx]
            val half = p.width / 2
            p.x = (vec.x - half).toInt()
            p.y = (vec.y - half).toInt()
            windowManager.updateViewLayout(ballHandleViews[idx], p)
        }
    }

    private fun syncEditHandlePositions() {
        val rect = currentConfig.tableRect
        val points = mutableListOf(
            Vec2(rect.left, rect.top),
            Vec2(rect.right, rect.bottom),
            Vec2(rect.left, rect.bottom),
            Vec2(rect.right, rect.top)
        )
        // Urutan exact sesuai index 0..3: TL, TR, BL, BR
        points[0] = Vec2(rect.left, rect.top)
        points[1] = Vec2(rect.right, rect.top)
        points[2] = Vec2(rect.left, rect.bottom)
        points[3] = Vec2(rect.right, rect.bottom)

        currentConfig.pockets.forEach { points.add(it.pos) }

        points.forEachIndexed { idx, vec ->
            if (idx < editHandleParams.size) {
                val p = editHandleParams[idx]
                val half = p.width / 2
                p.x = (vec.x - half).toInt()
                p.y = (vec.y - half).toInt()
                windowManager.updateViewLayout(editHandleViews[idx], p)
            }
        }
    }

    private fun dpToPx(dp: Int): Int {
        return (dp * resources.displayMetrics.density).toInt()
    }

    override fun onDestroy() {
        isRunning = false
        pulseAnimator?.cancel()
        runCatching { windowManager.removeView(tableView) }
        runCatching { windowManager.removeView(eagleFabView) }
        runCatching { windowManager.removeView(panelView) }
        ballHandleViews.forEach { runCatching { windowManager.removeView(it) } }
        editHandleViews.forEach { runCatching { windowManager.removeView(it) } }
        super.onDestroy()
    }
}
