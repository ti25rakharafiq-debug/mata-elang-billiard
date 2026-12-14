package com.rakha.mataelang.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import com.rakha.mataelang.model.DetectedBallType
import com.rakha.mataelang.model.PocketHitStatus
import com.rakha.mataelang.model.ShotSolution
import com.rakha.mataelang.model.TableConfig
import com.rakha.mataelang.physics.BilliardPhysicsEngine

class TableOverlayView(context: Context) : View(context) {

    var config: TableConfig? = null
    var solution: ShotSolution? = null
    var isLocked: Boolean = false
    var isAutoVision: Boolean = false

    private val borderOuterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 4.5f
        color = Color.parseColor("#FFB300")
    }

    private val cushionInnerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.8f
        color = Color.parseColor("#55FFB300")
        pathEffect = DashPathEffect(floatArrayOf(12f, 10f), 0f)
    }

    private val pocketFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#660D1017")
    }

    private val pocketStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3.5f
        color = Color.parseColor("#99FFB300")
    }

    private val pocketPotHighlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 7f
        color = Color.parseColor("#00E676")
    }

    private val throatDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#8000E676")
    }

    private val cueLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 4.5f
        color = Color.parseColor("#F4F6FA")
    }

    private val targetLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 6f
        color = Color.parseColor("#00E676")
    }

    private val deflectLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f
        color = Color.parseColor("#88FFFFFF")
        pathEffect = DashPathEffect(floatArrayOf(10f, 8f), 0f)
    }

    private val ghostBallPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3.5f
        color = Color.parseColor("#00E676")
        pathEffect = DashPathEffect(floatArrayOf(8f, 6f), 0f)
    }

    private val cueBallPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 5f
        color = Color.WHITE
    }

    private val targetBallPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 5.5f
        color = Color.parseColor("#FF5252")
    }

    private val detectedRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.5f
        color = Color.parseColor("#8800E676")
    }

    private val detectedTagPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 18f
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
        setShadowLayer(3f, 0f, 1f, Color.BLACK)
    }

    private val aimNodePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#DDFFB300")
    }

    private val badgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#CC0D1017")
    }

    private val badgeBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.5f
        color = Color.parseColor("#FFB300")
    }

    private val badgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#00E676")
        textSize = 24f
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }

    private val scratchTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FF5252")
        textSize = 24f
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
        setShadowLayer(4f, 0f, 1f, Color.BLACK)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cfg = config ?: return
        val sol = solution ?: return
        val rect = cfg.tableRect
        val r = cfg.ballRadius

        // 1. Garis Tepi Meja Biliar 2D
        borderOuterPaint.color = if (isLocked) Color.parseColor("#66FFB300") else Color.parseColor("#FFB300")
        canvas.drawRect(rect, borderOuterPaint)
        if (!isLocked) {
            canvas.drawRect(
                rect.left + r,
                rect.top + r,
                rect.right - r,
                rect.bottom - r,
                cushionInnerPaint
            )
        }

        // 2. Gambar 6 Lubang & Sorot Lubang Target Aktif
        for (pocket in cfg.pockets) {
            canvas.drawCircle(pocket.pos.x, pocket.pos.y, pocket.radius, pocketFillPaint)

            val isTargetPocket = (sol.targetPocketIndex == pocket.id && sol.pocketStatus != PocketHitStatus.NONE)
            if (isTargetPocket) {
                pocketPotHighlightPaint.color = if (sol.pocketStatus == PocketHitStatus.CLEAN_POT) {
                    Color.parseColor("#00E676")
                } else {
                    Color.parseColor("#FF9100")
                }
                canvas.drawCircle(pocket.pos.x, pocket.pos.y, pocket.radius + 7f, pocketPotHighlightPaint)
            } else {
                canvas.drawCircle(pocket.pos.x, pocket.pos.y, pocket.radius, pocketStrokePaint)
            }

            val safeMouth = BilliardPhysicsEngine.getEffectivePocketTarget(pocket, rect, r)
            canvas.drawCircle(safeMouth.x, safeMouth.y, 4f, throatDotPaint)
        }

        // 3. Pada Mode AUTO-VISION: Gambar indikator ring tipis pada seluruh bola terdeteksi
        if (isAutoVision && cfg.allBalls.isNotEmpty()) {
            for (ball in cfg.allBalls) {
                val (ringCol, tag) = when (ball.type) {
                    DetectedBallType.CUE_WHITE -> Pair(Color.WHITE, "P")
                    DetectedBallType.SOLID -> Pair(Color.parseColor("#00E676"), "S")
                    DetectedBallType.STRIPE -> Pair(Color.parseColor("#FFB300"), "ST")
                    DetectedBallType.EIGHT_BLACK -> Pair(Color.parseColor("#FF5252"), "8")
                    DetectedBallType.UNKNOWN -> Pair(Color.parseColor("#88FFFFFF"), "?")
                }
                detectedRingPaint.color = ringCol
                canvas.drawCircle(ball.center.x, ball.center.y, ball.radius + 3f, detectedRingPaint)
                detectedTagPaint.color = ringCol
                canvas.drawText(tag, ball.center.x, ball.center.y - ball.radius - 6f, detectedTagPaint)
            }
        }

        // 4. Gambar Jalur Tembakan Searah (Cue -> Ghost -> Target -> Pocket)
        val activeShotColor = when (sol.pocketStatus) {
            PocketHitStatus.CLEAN_POT -> Color.parseColor("#00E676")
            PocketHitStatus.JAW_RISK -> Color.parseColor("#FF9100")
            PocketHitStatus.NONE -> Color.parseColor("#F4F6FA")
        }

        // Jalur Bola Putih ke Ghost Ball
        cueLinePaint.color = Color.parseColor("#F4F6FA")
        for (seg in sol.cueSegments) {
            canvas.drawLine(seg.start.x, seg.start.y, seg.end.x, seg.end.y, cueLinePaint)
        }

        // Jalur Bola Sasaran ke Lubang
        targetLinePaint.color = activeShotColor
        for (seg in sol.targetSegments) {
            canvas.drawLine(seg.start.x, seg.start.y, seg.end.x, seg.end.y, targetLinePaint)
        }

        // Ghost Ball & Jalur Pantulan Bola Putih (Merah Menyala jika SCRATCH)
        sol.ghostBallPos?.let { ghost ->
            ghostBallPaint.color = activeShotColor
            canvas.drawCircle(ghost.x, ghost.y, r, ghostBallPaint)

            sol.cueDeflectEnd?.let { deflect ->
                deflectLinePaint.color = if (sol.isScratchRisk) {
                    Color.parseColor("#FF5252")
                } else {
                    Color.parseColor("#88FFFFFF")
                }
                canvas.drawLine(ghost.x, ghost.y, deflect.x, deflect.y, deflectLinePaint)
                if (sol.isScratchRisk) {
                    canvas.drawText("SCRATCH!", deflect.x, deflect.y - 12f, scratchTextPaint)
                }
            }
        }

        // Titik target masuk mulut lubang
        sol.entryPoint?.let { ep ->
            canvas.drawCircle(ep.x, ep.y, 7.5f, aimNodePaint)
        }

        // 5. Lingkaran Utama Bola Putih & Bola Sasaran Aktif
        canvas.drawCircle(cfg.cueBall.x, cfg.cueBall.y, r + 2f, cueBallPaint)
        val activeTarget = sol.targetBallPos ?: cfg.targetBall
        canvas.drawCircle(activeTarget.x, activeTarget.y, r + 3f, targetBallPaint)

        // 6. Badge Status Akurasi di Atas Meja
        val modeTag = if (isAutoVision) "AUTO-VISION" else "1-TAP"
        val pocketLabel = if (sol.targetPocketIndex >= 0) "LUBANG #${sol.targetPocketIndex + 1}" else "CARI LUBANG"
        val accPct = sol.shotScore.toInt().coerceIn(0, 99)
        val scratchWarn = if (sol.isScratchRisk) " | AWAS SCRATCH!" else ""
        val hudLabel = "$modeTag | ${sol.shotTypeLabel.uppercase()} | $pocketLabel ($accPct%)$scratchWarn"

        val textWidth = badgeTextPaint.measureText(hudLabel)
        val badgeCx = rect.centerX()
        val badgeTop = (rect.top - 44f).coerceAtLeast(14f)
        val badgeRect = RectF(
            badgeCx - textWidth / 2f - 20f,
            badgeTop,
            badgeCx + textWidth / 2f + 20f,
            badgeTop + 34f
        )
        badgeBorderPaint.color = if (sol.isScratchRisk) Color.parseColor("#FF5252") else activeShotColor
        badgeTextPaint.color = if (sol.isScratchRisk) Color.parseColor("#FF5252") else activeShotColor
        canvas.drawRoundRect(badgeRect, 12f, 12f, badgeBgPaint)
        canvas.drawRoundRect(badgeRect, 12f, 12f, badgeBorderPaint)
        canvas.drawText(hudLabel, badgeCx, badgeTop + 24f, badgeTextPaint)
    }
}
