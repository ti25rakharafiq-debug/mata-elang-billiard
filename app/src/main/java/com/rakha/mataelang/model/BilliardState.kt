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
    val entryPoint: Vec2?
)

data class TableConfig(
    val isLandscape: Boolean,
    val tableRect: RectF,
    val pockets: MutableList<PocketNode>,
    var cueBall: Vec2,
    var targetBall: Vec2,
    var aimHandle: Vec2,
    var ballRadius: Float = 21f
)
