package com.rakha.mataelang.model

import android.graphics.RectF
import kotlin.math.hypot

data class Vec2(val x: Float, val y: Float) {
    operator fun plus(other: Vec2) = Vec2(x + other.x, y + other.y)
    operator fun minus(other: Vec2) = Vec2(x - other.x, y - other.y)
    operator fun times(scalar: Float) = Vec2(x * scalar, y * scalar)

    fun dot(other: Vec2): Float = x * other.x + y * other.y
    fun length(): Float = hypot(x, y)
    fun distanceTo(other: Vec2): Float = hypot(x - other.x, y - other.y)

    fun normalized(): Vec2 {
        val len = length()
        return if (len > 1e-6f) Vec2(x / len, y / len) else Vec2(1f, 0f)
    }
}

data class PocketNode(
    val id: Int,
    var pos: Vec2,
    val isMiddle: Boolean,
    val radius: Float = 34f
)

enum class PocketHitStatus {
    NONE,
    CLEAN_POT,   // Jalur bersih masuk mulut lubang (Hijau Neon)
    JAW_RISK     // Terlalu mepet bibir lubang / rawan memantul keluar (Oranye)
}

enum class BallGroup {
    ALL,
    SOLID,
    STRIPE,
    EIGHT_BALL
}

enum class DetectedBallType {
    CUE_WHITE,
    SOLID,
    STRIPE,
    EIGHT_BLACK,
    UNKNOWN
}

data class DetectedBall(
    val id: Int,
    val center: Vec2,
    val radius: Float,
    val type: DetectedBallType,
    val confidence: Float
)

data class VisionFrameResult(
    val detectedTableRect: RectF?,
    val detectedPockets: List<PocketNode>,
    val cueBall: Vec2?,
    val balls: List<DetectedBall>,
    val estimatedBallRadius: Float,
    val timestampMs: Long
)

data class TrajectorySegment(
    val start: Vec2,
    val end: Vec2
)

data class ShotSolution(
    val cueSegments: List<TrajectorySegment>,
    val targetSegments: List<TrajectorySegment>,
    val ghostBallPos: Vec2?,
    val cueDeflectEnd: Vec2?,
    val pocketStatus: PocketHitStatus,
    val targetPocketIndex: Int,
    val entryPoint: Vec2?,
    val targetBallPos: Vec2? = null,
    val targetBallType: DetectedBallType = DetectedBallType.UNKNOWN,
    val isScratchRisk: Boolean = false,
    val shotScore: Float = 0f,
    val candidateIndex: Int = 0,
    val shotTypeLabel: String = "Langsung"
)

data class TableConfig(
    val isLandscape: Boolean,
    val tableRect: RectF,
    val pockets: MutableList<PocketNode>,
    var cueBall: Vec2,
    var targetBall: Vec2,
    var aimHandle: Vec2,
    var ballRadius: Float = 21f,
    var allBalls: List<DetectedBall> = emptyList(),
    var selectedGroup: BallGroup = BallGroup.ALL
)
