package com.rakha.mataelang.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.view.View
import com.rakha.mataelang.model.PocketHitStatus
import com.rakha.mataelang.model.ShotSolution
import com.rakha.mataelang.model.TableConfig
import com.rakha.mataelang.physics.BilliardPhysicsEngine

class TableOverlayView(context: Context) : View(context) {

    var config: TableConfig? = null
    var solution: ShotSolution? = null
    var isLocked: Boolean = false

    private val borderOuterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 5f
        color = Color.parseColor("#FFB300")
    }

    private val cushionInnerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f
        color = Color.parseColor("#66FFB300")
        pathEffect = DashPathEffect(floatArrayOf(14f, 10f), 0f)
    }

    private val pocketFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#880D1017")
    }

    private val pocketStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 4f
        color = Color.parseColor("#FFB300")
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
        strokeWidth = 5.5f
        color = Color.parseColor("#00E676")
    }

    private val deflectLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f
        color = Color.parseColor("#80FFFFFF")
        pathEffect = DashPathEffect(floatArrayOf(10f, 10f), 0f)
    }

    private val ghostBallPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3.5f
        color = Color.parseColor("#00E676")
    }

    private val cueBallPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 5f
        color = Color.WHITE
    }

    private val targetBallPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 5f
        color = Color.parseColor("#FF5252")
    }

    private val aimNodePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#CCFFB300")
    }

    private val cornerHandlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#CCFF6F00")
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cfg = config ?: return
        val sol = solution ?: return
        val rect = cfg.tableRect
        val r = cfg.ballRadius

        // 1. Garis Tepi Meja Biliar 2D (Outer Rail & Inner Cushion Bounce Line)
        borderOuterPaint.color = if (isLocked) Color.parseColor("#88FFB300") else Color.parseColor("#FFB300")
        canvas.drawRect(rect, borderOuterPaint)
        canvas.drawRect(
            rect.left + r,
            rect.top + r,
            rect.right - r,
            rect.bottom - r,
            cushionInnerPaint
        )

        // 2. Gambar 6 Lubang & Titik Aman Throat Fisika
        for (pocket in cfg.pockets) {
            canvas.drawCircle(pocket.pos.x, pocket.pos.y, pocket.radius, pocketFillPaint)

            val isTargetPocket = (sol.targetPocketIndex == pocket.id && sol.pocketStatus != PocketHitStatus.NONE)
            if (isTargetPocket) {
                pocketPotHighlightPaint.color = if (sol.pocketStatus == PocketHitStatus.CLEAN_POT) {
                    Color.parseColor("#00E676")
                } else {
                    Color.parseColor("#FF9100")
                }
                canvas.drawCircle(pocket.pos.x, pocket.pos.y, pocket.radius + 6f, pocketPotHighlightPaint)
            } else {
                canvas.drawCircle(pocket.pos.x, pocket.pos.y, pocket.radius, pocketStrokePaint)
            }

            // Titik masuk aman (jaw clearance throat)
            val safeMouth = BilliardPhysicsEngine.getEffectivePocketTarget(pocket, rect, r)
            canvas.drawCircle(safeMouth.x, safeMouth.y, 4.5f, throatDotPaint)
        }

        // 3. Jika mode EDIT MEJA (belum dikunci), tampilkan penanda sudut Top-Left & Bottom-Right
        if (!isLocked) {
            canvas.drawCircle(rect.left, rect.top, 20f, cornerHandlePaint)
            canvas.drawCircle(rect.right, rect.bottom, 20f, cornerHandlePaint)
        }

        // 4. Warna garis sesuai status fisika (Hijau = Masuk Bersih, Oranye = Rawan Bibir Lubang)
        val activeShotColor = when (sol.pocketStatus) {
            PocketHitStatus.CLEAN_POT -> Color.parseColor("#00E676")
            PocketHitStatus.JAW_RISK -> Color.parseColor("#FF9100")
            PocketHitStatus.NONE -> Color.parseColor("#F4F6FA")
        }

        // Jalur Bola Putih
        cueLinePaint.color = if (sol.targetSegments.isEmpty()) activeShotColor else Color.parseColor("#F4F6FA")
        for (seg in sol.cueSegments) {
            canvas.drawLine(seg.start.x, seg.start.y, seg.end.x, seg.end.y, cueLinePaint)
        }

        // Jalur Bola Sasaran (setelah tumbukan Ghost Ball)
        targetLinePaint.color = activeShotColor
        for (seg in sol.targetSegments) {
            canvas.drawLine(seg.start.x, seg.start.y, seg.end.x, seg.end.y, targetLinePaint)
        }

        // Lingkaran Ghost Ball & Arah Pantulan Bola Putih setelah menabrak
        sol.ghostBallPos?.let { ghost ->
            ghostBallPaint.color = activeShotColor
            canvas.drawCircle(ghost.x, ghost.y, r, ghostBallPaint)
            sol.cueDeflectEnd?.let { deflect ->
                canvas.drawLine(ghost.x, ghost.y, deflect.x, deflect.y, deflectLinePaint)
            }
        }

        // Titik target masuk lubang
        sol.entryPoint?.let { ep ->
            canvas.drawCircle(ep.x, ep.y, 8f, aimNodePaint)
        }

        // 5. Lingkaran Indikator Bola Putih, Bola Sasaran, & Handle Bidikan
        canvas.drawCircle(cfg.cueBall.x, cfg.cueBall.y, r, cueBallPaint)
        canvas.drawCircle(cfg.targetBall.x, cfg.targetBall.y, r, targetBallPaint)
        canvas.drawLine(cfg.cueBall.x, cfg.cueBall.y, cfg.aimHandle.x, cfg.aimHandle.y, deflectLinePaint)
        canvas.drawCircle(cfg.aimHandle.x, cfg.aimHandle.y, 13f, aimNodePaint)
    }
}
