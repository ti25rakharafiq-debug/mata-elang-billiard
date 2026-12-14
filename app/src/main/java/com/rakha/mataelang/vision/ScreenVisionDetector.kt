package com.rakha.mataelang.vision

import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.graphics.RectF
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import com.rakha.mataelang.model.DetectedBall
import com.rakha.mataelang.model.DetectedBallType
import com.rakha.mataelang.model.PocketNode
import com.rakha.mataelang.model.TableConfig
import com.rakha.mataelang.model.Vec2
import com.rakha.mataelang.model.VisionFrameResult
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

class ScreenVisionDetector(
    private val context: Context,
    private val onFrameAnalyzed: (VisionFrameResult) -> Unit,
    private val onProjectionStopped: () -> Unit
) {
    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var workerThread: HandlerThread? = null
    private var workerHandler: Handler? = null

    private var screenW = 1280
    private var screenH = 720
    private var densityDpi = 320
    private var fallbackConfigProvider: (() -> TableConfig)? = null

    @Volatile
    var isRunning: Boolean = false
        private set

    @Volatile
    private var lastProcessTimeMs = 0L

    @Volatile
    private var forceImmediateScan = false

    private val scanIntervalMs = 300L

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            stop()
            onProjectionStopped()
        }
    }

    fun start(
        resultCode: Int,
        resultData: Intent,
        width: Int,
        height: Int,
        dpi: Int,
        configProvider: () -> TableConfig
    ): Boolean {
        stop()
        screenW = width.coerceAtLeast(320)
        screenH = height.coerceAtLeast(320)
        densityDpi = dpi.coerceAtLeast(120)
        fallbackConfigProvider = configProvider

        val manager = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
            ?: return false

        val projection = runCatching {
            manager.getMediaProjection(resultCode, resultData)
        }.getOrNull() ?: return false

        val thread = HandlerThread("MataElangVisionThread").apply { start() }
        val handler = Handler(thread.looper)

        workerThread = thread
        workerHandler = handler
        mediaProjection = projection

        // Wajib didaftarkan sebelum createVirtualDisplay pada Android 14+
        projection.registerCallback(projectionCallback, handler)

        val reader = ImageReader.newInstance(screenW, screenH, PixelFormat.RGBA_8888, 2)
        imageReader = reader

        reader.setOnImageAvailableListener({ ir ->
            val image = runCatching { ir.acquireLatestImage() }.getOrNull() ?: return@setOnImageAvailableListener
            try {
                val now = SystemClock.elapsedRealtime()
                if (isRunning && (forceImmediateScan || now - lastProcessTimeMs >= scanIntervalMs)) {
                    forceImmediateScan = false
                    lastProcessTimeMs = now
                    val result = analyzeImage(image)
                    if (result != null) {
                        onFrameAnalyzed(result)
                    }
                }
            } catch (_: Throwable) {
            } finally {
                runCatching { image.close() }
            }
        }, handler)

        virtualDisplay = runCatching {
            projection.createVirtualDisplay(
                "MataElangVisionDisplay",
                screenW,
                screenH,
                densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface,
                null,
                handler
            )
        }.getOrNull()

        if (virtualDisplay == null) {
            stop()
            return false
        }

        isRunning = true
        forceImmediateScan = true
        return true
    }

    fun updateScreenMetrics(width: Int, height: Int, dpi: Int) {
        if (width <= 0 || height <= 0) return
        if (width == screenW && height == screenH) return
        screenW = width
        screenH = height
        densityDpi = dpi

        val projection = mediaProjection ?: return
        val handler = workerHandler ?: return

        runCatching {
            virtualDisplay?.release()
            imageReader?.close()

            val reader = ImageReader.newInstance(screenW, screenH, PixelFormat.RGBA_8888, 2)
            imageReader = reader
            reader.setOnImageAvailableListener({ ir ->
                val image = runCatching { ir.acquireLatestImage() }.getOrNull() ?: return@setOnImageAvailableListener
                try {
                    val now = SystemClock.elapsedRealtime()
                    if (isRunning && (forceImmediateScan || now - lastProcessTimeMs >= scanIntervalMs)) {
                        forceImmediateScan = false
                        lastProcessTimeMs = now
                        val result = analyzeImage(image)
                        if (result != null) {
                            onFrameAnalyzed(result)
                        }
                    }
                } catch (_: Throwable) {
                } finally {
                    runCatching { image.close() }
                }
            }, handler)

            virtualDisplay = projection.createVirtualDisplay(
                "MataElangVisionDisplay",
                screenW,
                screenH,
                densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface,
                null,
                handler
            )
            forceImmediateScan = true
        }
    }

    fun triggerImmediateScan() {
        forceImmediateScan = true
    }

    fun stop() {
        isRunning = false
        runCatching { virtualDisplay?.release() }
        virtualDisplay = null
        runCatching { imageReader?.close() }
        imageReader = null
        runCatching {
            mediaProjection?.unregisterCallback(projectionCallback)
            mediaProjection?.stop()
        }
        mediaProjection = null
        runCatching { workerThread?.quitSafely() }
        workerThread = null
        workerHandler = null
    }

    private fun analyzeImage(image: Image): VisionFrameResult? {
        val plane = image.planes.firstOrNull() ?: return null
        val buffer = plane.buffer
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride
        val imgW = image.width
        val imgH = image.height
        if (imgW < 200 || imgH < 200) return null

        fun getRgb(x: Int, y: Int): Int {
            val offset = y * rowStride + x * pixelStride
            if (offset < 0 || offset + 2 >= buffer.limit()) return 0
            val r = buffer.get(offset).toInt() and 0xFF
            val g = buffer.get(offset + 1).toInt() and 0xFF
            val b = buffer.get(offset + 2).toInt() and 0xFF
            return (r shl 16) or (g shl 8) or b
        }

        val fallback = fallbackConfigProvider?.invoke()

        // 1. Deteksi Warna Kain Meja (Felt) di area tengah layar
        val feltColor = estimateDominantFeltColor(imgW, imgH, ::getRgb)
        val feltR = (feltColor shr 16) and 0xFF
        val feltG = (feltColor shr 8) and 0xFF
        val feltB = feltColor and 0xFF

        // 2. Auto-deteksi batas dalam meja 8 Ball Pool (fallback ke kalibrasi user)
        val autoTable = if (feltColor != 0) {
            detectTableBoundaries(imgW, imgH, feltR, feltG, feltB, ::getRgb)
        } else null

        val activeRect = autoTable ?: fallback?.tableRect ?: return null
        val isLandscape = activeRect.width() >= activeRect.height()
        val pockets = if (autoTable != null) {
            buildPocketsFromRect(autoTable, isLandscape)
        } else {
            fallback?.pockets ?: buildPocketsFromRect(activeRect, isLandscape)
        }

        // 3. Estimasi jari-jari bola standar 8 Ball Pool Miniclip (panjang meja / 38.5)
        val longDim = max(activeRect.width(), activeRect.height())
        val ballRadius = (longDim / 38.5f).coerceIn(11f, 44f)
        val ballDiameter = ballRadius * 2f

        // 4. Pindai piksel non-felt di dalam meja untuk menemukan kandidat bola
        val step = 2
        val margin = (ballRadius * 0.35f).toInt()
        val scanLeft = (activeRect.left.toInt() + margin).coerceIn(0, imgW - 1)
        val scanTop = (activeRect.top.toInt() + margin).coerceIn(0, imgH - 1)
        val scanRight = (activeRect.right.toInt() - margin).coerceIn(scanLeft + 10, imgW)
        val scanBottom = (activeRect.bottom.toInt() - margin).coerceIn(scanTop + 10, imgH)

        val gridW = ((scanRight - scanLeft) / step).coerceAtLeast(1)
        val gridH = ((scanBottom - scanTop) / step).coerceAtLeast(1)
        val mask = ByteArray(gridW * gridH)

        for (gy in 0 until gridH) {
            val py = scanTop + gy * step
            val rowOffset = gy * gridW
            for (gx in 0 until gridW) {
                val px = scanLeft + gx * step
                val rgb = getRgb(px, py)
                val r = (rgb shr 16) and 0xFF
                val g = (rgb shr 8) and 0xFF
                val b = rgb and 0xFF

                if (feltColor != 0) {
                    val distSq = colorDistSq(r, g, b, feltR, feltG, feltB)
                    // Abaikan kain meja yang seragam dan bayangan sangat gelap di bibir lubang
                    val isPocketVoid = max(r, max(g, b)) < 36 && isNearAnyPocket(px.toFloat(), py.toFloat(), pockets, ballRadius * 1.9f)
                    if (distSq > 2200 && !isPocketVoid) {
                        mask[rowOffset + gx] = 1
                    }
                } else {
                    // Fallback jika felt tidak terkunci: deteksi objek terang/berwarna kontras
                    val sat = max(r, max(g, b)) - min(r, min(g, b))
                    val lum = (r + g + b) / 3
                    if (lum > 185 || sat > 75) {
                        mask[rowOffset + gx] = 1
                    }
                }
            }
        }

        // 5. Connected-components BFS untuk menyaring blob bulat berukuran bola
        val visited = ByteArray(gridW * gridH)
        val queueX = IntArray(gridW * gridH)
        val queueY = IntArray(gridW * gridH)

        val minBoxPx = ballDiameter * 0.54f
        val maxBoxPx = ballDiameter * 1.58f

        val rawCandidates = mutableListOf<RawBallCandidate>()
        var nextId = 1

        for (gy in 0 until gridH) {
            for (gx in 0 until gridW) {
                val startIdx = gy * gridW + gx
                if (mask[startIdx].toInt() == 0 || visited[startIdx].toInt() != 0) continue

                var head = 0
                var tail = 0
                queueX[tail] = gx
                queueY[tail] = gy
                tail++
                visited[startIdx] = 1

                var minX = gx
                var maxX = gx
                var minY = gy
                var maxY = gy
                var sumX = 0L
                var sumY = 0L
                var count = 0

                while (head < tail) {
                    val cx = queueX[head]
                    val cy = queueY[head]
                    head++

                    if (cx < minX) minX = cx
                    if (cx > maxX) maxX = cx
                    if (cy < minY) minY = cy
                    if (cy > maxY) maxY = cy
                    sumX += cx
                    sumY += cy
                    count++

                    // 4-neighbor expansion
                    if (cx > 0) {
                        val ni = cy * gridW + (cx - 1)
                        if (mask[ni].toInt() == 1 && visited[ni].toInt() == 0) {
                            visited[ni] = 1; queueX[tail] = cx - 1; queueY[tail] = cy; tail++
                        }
                    }
                    if (cx + 1 < gridW) {
                        val ni = cy * gridW + (cx + 1)
                        if (mask[ni].toInt() == 1 && visited[ni].toInt() == 0) {
                            visited[ni] = 1; queueX[tail] = cx + 1; queueY[tail] = cy; tail++
                        }
                    }
                    if (cy > 0) {
                        val ni = (cy - 1) * gridW + cx
                        if (mask[ni].toInt() == 1 && visited[ni].toInt() == 0) {
                            visited[ni] = 1; queueX[tail] = cx; queueY[tail] = cy - 1; tail++
                        }
                    }
                    if (cy + 1 < gridH) {
                        val ni = (cy + 1) * gridW + cx
                        if (mask[ni].toInt() == 1 && visited[ni].toInt() == 0) {
                            visited[ni] = 1; queueX[tail] = cx; queueY[tail] = cy + 1; tail++
                        }
                    }
                }

                val bw = ((maxX - minX + 1) * step).toFloat()
                val bh = ((maxY - minY + 1) * step).toFloat()

                // Saring garis bidik tipis bawaan game, stick biliar, atau noise kecil
                if (bw !in minBoxPx..maxBoxPx || bh !in minBoxPx..maxBoxPx) continue
                val aspect = bw / bh.coerceAtLeast(1f)
                if (aspect !in 0.65f..1.48f) continue

                val areaPx = count * step * step
                val boxArea = bw * bh
                val fillRatio = areaPx / boxArea.coerceAtLeast(1f)
                if (fillRatio < 0.42f) continue

                val centerX = scanLeft + (sumX.toFloat() / count) * step
                val centerY = scanTop + (sumY.toFloat() / count) * step

                if (isNearAnyPocket(centerX, centerY, pockets, ballRadius * 1.15f)) continue

                // Klasifikasi isi warna lingkaran bola (Cue, 8-Ball, Solid, Stripe)
                val classified = classifyBallPixels(
                    id = nextId++,
                    cx = centerX,
                    cy = centerY,
                    radius = ballRadius,
                    imgW = imgW,
                    imgH = imgH,
                    feltR = feltR,
                    feltG = feltG,
                    feltB = feltB,
                    hasFelt = feltColor != 0,
                    getRgb = ::getRgb
                )
                rawCandidates.add(classified)
            }
        }

        // 6. Pastikan maksimal hanya 1 Bola Putih (Cue Ball) terbaik; sisanya jika putih bergaris -> Stripe
        val finalBalls = mutableListOf<DetectedBall>()
        val bestCueCandidate = rawCandidates
            .filter { it.whiteRatio >= 0.70f && it.saturatedRatio < 0.20f }
            .maxByOrNull { it.whiteRatio - it.saturatedRatio * 1.5f }

        for (cand in rawCandidates) {
            val resolvedType: DetectedBallType
            val resolvedConf: Float

            if (bestCueCandidate != null && cand.id == bestCueCandidate.id) {
                resolvedType = DetectedBallType.CUE_WHITE
                resolvedConf = cand.whiteRatio.coerceIn(0.75f, 0.99f)
            } else if (cand.type == DetectedBallType.CUE_WHITE) {
                // Jika ada bola putih kedua, kemungkinan besar bola Stripe yang sisi putihnya menghadap kamera
                resolvedType = DetectedBallType.STRIPE
                resolvedConf = 0.68f
            } else {
                resolvedType = cand.type
                resolvedConf = cand.confidence
            }

            finalBalls.add(
                DetectedBall(
                    id = cand.id,
                    center = Vec2(cand.cx, cand.cy),
                    radius = ballRadius,
                    type = resolvedType,
                    confidence = resolvedConf
                )
            )
        }

        val cuePos = finalBalls.firstOrNull { it.type == DetectedBallType.CUE_WHITE }?.center

        return VisionFrameResult(
            detectedTableRect = autoTable,
            detectedPockets = pockets,
            cueBall = cuePos,
            balls = finalBalls,
            estimatedBallRadius = ballRadius,
            timestampMs = SystemClock.elapsedRealtime()
        )
    }

    private data class RawBallCandidate(
        val id: Int,
        val cx: Float,
        val cy: Float,
        val type: DetectedBallType,
        val confidence: Float,
        val whiteRatio: Float,
        val blackRatio: Float,
        val saturatedRatio: Float
    )

    private fun classifyBallPixels(
        id: Int,
        cx: Float,
        cy: Float,
        radius: Float,
        imgW: Int,
        imgH: Int,
        feltR: Int,
        feltG: Int,
        feltB: Int,
        hasFelt: Boolean,
        getRgb: (Int, Int) -> Int
    ): RawBallCandidate {
        val sampleR = (radius * 0.86f).toInt().coerceAtLeast(4)
        val rSq = sampleR * sampleR
        val x0 = (cx.toInt() - sampleR).coerceIn(0, imgW - 1)
        val x1 = (cx.toInt() + sampleR).coerceIn(0, imgW - 1)
        val y0 = (cy.toInt() - sampleR).coerceIn(0, imgH - 1)
        val y1 = (cy.toInt() + sampleR).coerceIn(0, imgH - 1)

        var total = 0
        var whiteCount = 0
        var blackCount = 0
        var satCount = 0

        for (y in y0..y1) {
            val dy = y - cy
            for (x in x0..x1) {
                val dx = x - cx
                if (dx * dx + dy * dy > rSq) continue

                val rgb = getRgb(x, y)
                val r = (rgb shr 16) and 0xFF
                val g = (rgb shr 8) and 0xFF
                val b = rgb and 0xFF

                if (hasFelt && colorDistSq(r, g, b, feltR, feltG, feltB) < 1600) continue

                total++
                val maxC = max(r, max(g, b))
                val minC = min(r, min(g, b))
                val spread = maxC - minC

                if (minC >= 192 && spread <= 58) {
                    whiteCount++
                } else if (maxC <= 64) {
                    blackCount++
                } else if (spread >= 52 && maxC >= 72) {
                    satCount++
                }
            }
        }

        if (total < 10) {
            return RawBallCandidate(id, cx, cy, DetectedBallType.UNKNOWN, 0.4f, 0f, 0f, 0f)
        }

        val whiteRatio = whiteCount.toFloat() / total
        val blackRatio = blackCount.toFloat() / total
        val satRatio = satCount.toFloat() / total

        return when {
            whiteRatio >= 0.72f && satRatio < 0.20f -> {
                RawBallCandidate(id, cx, cy, DetectedBallType.CUE_WHITE, whiteRatio, whiteRatio, blackRatio, satRatio)
            }
            blackRatio >= 0.46f && satRatio < 0.24f -> {
                RawBallCandidate(id, cx, cy, DetectedBallType.EIGHT_BLACK, (blackRatio + 0.25f).coerceAtMost(0.96f), whiteRatio, blackRatio, satRatio)
            }
            whiteRatio in 0.27f..0.75f && satRatio >= 0.14f -> {
                val conf = (0.62f + min(whiteRatio, satRatio)).coerceAtMost(0.94f)
                RawBallCandidate(id, cx, cy, DetectedBallType.STRIPE, conf, whiteRatio, blackRatio, satRatio)
            }
            satRatio >= 0.45f -> {
                val conf = (0.65f + satRatio * 0.3f).coerceAtMost(0.95f)
                RawBallCandidate(id, cx, cy, DetectedBallType.SOLID, conf, whiteRatio, blackRatio, satRatio)
            }
            else -> {
                val fallbackType = if (whiteRatio > 0.26f) DetectedBallType.STRIPE else DetectedBallType.SOLID
                RawBallCandidate(id, cx, cy, fallbackType, 0.55f, whiteRatio, blackRatio, satRatio)
            }
        }
    }

    private fun estimateDominantFeltColor(imgW: Int, imgH: Int, getRgb: (Int, Int) -> Int): Int {
        // Kuantisasi warna 4-bit per channel di area tengah layar (30%..70%)
        val bins = IntArray(4096)
        val sumR = LongArray(4096)
        val sumG = LongArray(4096)
        val sumB = LongArray(4096)

        val xStart = (imgW * 0.28f).toInt()
        val xEnd = (imgW * 0.72f).toInt()
        val yStart = (imgH * 0.28f).toInt()
        val yEnd = (imgH * 0.72f).toInt()

        for (y in yStart until yEnd step 6) {
            for (x in xStart until xEnd step 6) {
                val rgb = getRgb(x, y)
                val r = (rgb shr 16) and 0xFF
                val g = (rgb shr 8) and 0xFF
                val b = rgb and 0xFF

                val maxC = max(r, max(g, b))
                val minC = min(r, min(g, b))
                // Kain meja biliar selalu memiliki saturasi warna (biru/hijau/ungu/merah), bukan putih/hitam polos
                if (maxC - minC < 32 || maxC < 45 || minC > 205) continue

                val key = ((r shr 4) shl 8) or ((g shr 4) shl 4) or (b shr 4)
                bins[key]++
                sumR[key] += r.toLong()
                sumG[key] += g.toLong()
                sumB[key] += b.toLong()
            }
        }

        var bestKey = -1
        var bestCount = 0
        for (i in bins.indices) {
            if (bins[i] > bestCount) {
                bestCount = bins[i]
                bestKey = i
            }
        }

        if (bestKey < 0 || bestCount < 45) return 0
        val avgR = (sumR[bestKey] / bestCount).toInt()
        val avgG = (sumG[bestKey] / bestCount).toInt()
        val avgB = (sumB[bestKey] / bestCount).toInt()
        return (avgR shl 16) or (avgG shl 8) or avgB
    }

    private fun detectTableBoundaries(
        imgW: Int,
        imgH: Int,
        feltR: Int,
        feltG: Int,
        feltB: Int,
        getRgb: (Int, Int) -> Int
    ): RectF? {
        val cx = imgW / 2
        val cy = imgH / 2
        val bandHalfY = (imgH * 0.16f).toInt()
        val bandHalfX = (imgW * 0.22f).toInt()

        // Cari batas kiri & kanan kain meja
        var left = -1
        for (x in (imgW * 0.04f).toInt() until cx step 3) {
            if (columnFeltRatio(x, cy - bandHalfY, cy + bandHalfY, feltR, feltG, feltB, getRgb) >= 0.48f) {
                left = x
                break
            }
        }

        var right = -1
        for (x in (imgW * 0.96f).toInt() downTo cx step 3) {
            if (columnFeltRatio(x, cy - bandHalfY, cy + bandHalfY, feltR, feltG, feltB, getRgb) >= 0.48f) {
                right = x
                break
            }
        }

        // Cari batas atas & bawah kain meja
        var top = -1
        for (y in (imgH * 0.06f).toInt() until cy step 3) {
            if (rowFeltRatio(y, cx - bandHalfX, cx + bandHalfX, feltR, feltG, feltB, getRgb) >= 0.48f) {
                top = y
                break
            }
        }

        var bottom = -1
        for (y in (imgH * 0.94f).toInt() downTo cy step 3) {
            if (rowFeltRatio(y, cx - bandHalfX, cx + bandHalfX, feltR, feltG, feltB, getRgb) >= 0.48f) {
                bottom = y
                break
            }
        }

        if (left < 0 || right <= left || top < 0 || bottom <= top) return null

        val w = (right - left).toFloat()
        val h = (bottom - top).toFloat()
        val aspect = w / h.coerceAtLeast(1f)

        val validLandscape = imgW >= imgH && w >= imgW * 0.48f && aspect in 1.65f..2.35f
        val validPortrait = imgH > imgW && h >= imgH * 0.45f && aspect in 0.42f..0.62f

        return if (validLandscape || validPortrait) {
            RectF(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat())
        } else {
            null
        }
    }

    private fun columnFeltRatio(
        x: Int,
        yStart: Int,
        yEnd: Int,
        feltR: Int,
        feltG: Int,
        feltB: Int,
        getRgb: (Int, Int) -> Int
    ): Float {
        var hits = 0
        var total = 0
        for (y in yStart..yEnd step 4) {
            total++
            val rgb = getRgb(x, y)
            val r = (rgb shr 16) and 0xFF
            val g = (rgb shr 8) and 0xFF
            val b = rgb and 0xFF
            if (colorDistSq(r, g, b, feltR, feltG, feltB) < 2000) hits++
        }
        return if (total > 0) hits.toFloat() / total else 0f
    }

    private fun rowFeltRatio(
        y: Int,
        xStart: Int,
        xEnd: Int,
        feltR: Int,
        feltG: Int,
        feltB: Int,
        getRgb: (Int, Int) -> Int
    ): Float {
        var hits = 0
        var total = 0
        for (x in xStart..xEnd step 4) {
            total++
            val rgb = getRgb(x, y)
            val r = (rgb shr 16) and 0xFF
            val g = (rgb shr 8) and 0xFF
            val b = rgb and 0xFF
            if (colorDistSq(r, g, b, feltR, feltG, feltB) < 2000) hits++
        }
        return if (total > 0) hits.toFloat() / total else 0f
    }

    private fun buildPocketsFromRect(rect: RectF, isLandscape: Boolean): List<PocketNode> {
        val pocketR = (max(rect.width(), rect.height()) / 26f).coerceIn(22f, 44f)
        return if (isLandscape) {
            val midX = rect.centerX()
            listOf(
                PocketNode(0, Vec2(rect.left, rect.top), isMiddle = false, radius = pocketR),
                PocketNode(1, Vec2(midX, rect.top - 4f), isMiddle = true, radius = pocketR),
                PocketNode(2, Vec2(rect.right, rect.top), isMiddle = false, radius = pocketR),
                PocketNode(3, Vec2(rect.left, rect.bottom), isMiddle = false, radius = pocketR),
                PocketNode(4, Vec2(midX, rect.bottom + 4f), isMiddle = true, radius = pocketR),
                PocketNode(5, Vec2(rect.right, rect.bottom), isMiddle = false, radius = pocketR)
            )
        } else {
            val midY = rect.centerY()
            listOf(
                PocketNode(0, Vec2(rect.left, rect.top), isMiddle = false, radius = pocketR),
                PocketNode(1, Vec2(rect.right, rect.top), isMiddle = false, radius = pocketR),
                PocketNode(2, Vec2(rect.left - 4f, midY), isMiddle = true, radius = pocketR),
                PocketNode(3, Vec2(rect.right + 4f, midY), isMiddle = true, radius = pocketR),
                PocketNode(4, Vec2(rect.left, rect.bottom), isMiddle = false, radius = pocketR),
                PocketNode(5, Vec2(rect.right, rect.bottom), isMiddle = false, radius = pocketR)
            )
        }
    }

    private fun isNearAnyPocket(x: Float, y: Float, pockets: List<PocketNode>, threshold: Float): Boolean {
        val thSq = threshold * threshold
        for (p in pockets) {
            val dx = x - p.pos.x
            val dy = y - p.pos.y
            if (dx * dx + dy * dy <= thSq) return true
        }
        return false
    }

    private fun colorDistSq(r1: Int, g1: Int, b1: Int, r2: Int, g2: Int, b2: Int): Int {
        val dr = r1 - r2
        val dg = g1 - g2
        val db = b1 - b2
        return dr * dr + dg * dg + db * db
    }
}
