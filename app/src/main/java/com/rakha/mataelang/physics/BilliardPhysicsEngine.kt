package com.rakha.mataelang.physics

import android.graphics.RectF
import com.rakha.mataelang.model.PocketHitStatus
import com.rakha.mataelang.model.PocketNode
import com.rakha.mataelang.model.ShotSolution
import com.rakha.mataelang.model.TableConfig
import com.rakha.mataelang.model.TrajectorySegment
import com.rakha.mataelang.model.Vec2
import kotlin.math.abs
import kotlin.math.sqrt

object BilliardPhysicsEngine {

    private data class RayTraceResult(
        val segments: List<TrajectorySegment>,
        val hitStatus: PocketHitStatus,
        val pocketIndex: Int,
        val entryPoint: Vec2?
    )

    fun solveShot(config: TableConfig, maxBounces: Int): ShotSolution {
        val r = config.ballRadius
        val rawDir = config.aimHandle - config.cueBall
        val aimDir = if (rawDir.length() > 2f) rawDir.normalized() else Vec2(1f, 0f)

        // Cek tumbukan bola putih dengan bola sasaran pada segmen pertama
        val hitT = intersectRayCircle(
            origin = config.cueBall,
            dir = aimDir,
            center = config.targetBall,
            radius = r * 2f
        )

        val firstWallT = distanceToCushion(config.cueBall, aimDir, config.tableRect, r)

        if (hitT != null && hitT > 1f && hitT < firstWallT) {
            val ghostCenter = config.cueBall + aimDir * hitT
            val cueFirstSeg = TrajectorySegment(config.cueBall, ghostCenter)

            // Arah dorongan bola sasaran (garis pusat Ghost Ball -> Target Ball)
            val targetDir = (config.targetBall - ghostCenter).normalized()

            // Arah pantulan tangensial bola putih (90 derajat dari garis benturan)
            val tangent = aimDir - targetDir * (aimDir.dot(targetDir))
            val cueDeflectEnd = if (tangent.length() > 0.05f) {
                ghostCenter + tangent.normalized() * 145f
            } else null

            val targetTrace = traceBallPath(
                startPos = config.targetBall,
                startDir = targetDir,
                tableRect = config.tableRect,
                pockets = config.pockets,
                ballRadius = r,
                maxBounces = maxBounces
            )

            return ShotSolution(
                cueSegments = listOf(cueFirstSeg),
                targetSegments = targetTrace.segments,
                ghostBallPos = ghostCenter,
                cueDeflectEnd = cueDeflectEnd,
                pocketStatus = targetTrace.hitStatus,
                targetPocketIndex = targetTrace.pocketIndex,
                entryPoint = targetTrace.entryPoint
            )
        }

        // Jika tidak mengenai bola sasaran, lacak jalur pantulan bola putih (bank / kick)
        val cueTrace = traceBallPath(
            startPos = config.cueBall,
            startDir = aimDir,
            tableRect = config.tableRect,
            pockets = config.pockets,
            ballRadius = r,
            maxBounces = maxBounces
        )

        return ShotSolution(
            cueSegments = cueTrace.segments,
            targetSegments = emptyList(),
            ghostBallPos = null,
            cueDeflectEnd = null,
            pocketStatus = cueTrace.hitStatus,
            targetPocketIndex = cueTrace.pocketIndex,
            entryPoint = cueTrace.entryPoint
        )
    }

    /**
     * Menghitung titik masuk aman (throat center) agar bola tidak menyenggol bibir cushion
     * saat menembak dari sudut sempit.
     */
    fun getEffectivePocketTarget(pocket: PocketNode, tableRect: RectF, ballRadius: Float): Vec2 {
        val cx = tableRect.centerX()
        val cy = tableRect.centerY()
        val inwardX = if (pocket.pos.x < cx) 1f else if (pocket.pos.x > cx) -1f else 0f
        val inwardY = if (pocket.pos.y < cy) 1f else if (pocket.pos.y > cy) -1f else 0f

        return if (pocket.isMiddle) {
            // Lubang tengah: geser sedikit ke dalam mulut cushion (throat)
            Vec2(
                pocket.pos.x + inwardX * (ballRadius * 0.45f),
                pocket.pos.y + inwardY * (ballRadius * 0.45f)
            )
        } else {
            // Lubang sudut: geser diagonal ke dalam 45 derajat agar bebas dari kedua jaw cushion
            Vec2(
                pocket.pos.x + inwardX * (ballRadius * 0.58f),
                pocket.pos.y + inwardY * (ballRadius * 0.58f)
            )
        }
    }

    /**
     * Menyelaraskan otomatis titik bidik ke lubang paling sejajar dengan perhitungan Ghost Ball & Jaw Clearance
     */
    fun snapAimToBestPocket(config: TableConfig): Vec2 {
        val r = config.ballRadius
        val rawDir = config.aimHandle - config.cueBall
        val currentDir = if (rawDir.length() > 2f) rawDir.normalized() else Vec2(1f, 0f)

        var bestAim = config.aimHandle
        var bestScore = -2f

        for (pocket in config.pockets) {
            val safeMouth = getEffectivePocketTarget(pocket, config.tableRect, r)
            val targetToPocket = (safeMouth - config.targetBall).normalized()
            val idealGhost = config.targetBall - targetToPocket * (r * 2f)
            val cueToGhost = (idealGhost - config.cueBall).normalized()

            // Pastikan sudut potong memungkinkan secara fisika (< 82 derajat)
            val cutCos = cueToGhost.dot(targetToPocket)
            if (cutCos > 0.14f) {
                val alignScore = currentDir.dot(cueToGhost)
                if (alignScore > bestScore) {
                    bestScore = alignScore
                    bestAim = config.cueBall + cueToGhost * 140f
                }
            }
        }
        return bestAim
    }

    private fun traceBallPath(
        startPos: Vec2,
        startDir: Vec2,
        tableRect: RectF,
        pockets: List<PocketNode>,
        ballRadius: Float,
        maxBounces: Int
    ): RayTraceResult {
        val segments = mutableListOf<TrajectorySegment>()
        var pos = startPos
        var dir = startDir.normalized()

        val minX = tableRect.left + ballRadius
        val maxX = tableRect.right - ballRadius
        val minY = tableRect.top + ballRadius
        val maxY = tableRect.bottom - ballRadius

        if (maxX <= minX + 8f || maxY <= minY + 8f) {
            return RayTraceResult(emptyList(), PocketHitStatus.NONE, -1, null)
        }

        val totalLegs = maxBounces.coerceIn(1, 3) + 1

        for (leg in 0 until totalLegs) {
            var tWall = Float.MAX_VALUE
            var hitVertical = false

            if (dir.x < -1e-5f) {
                val t = (minX - pos.x) / dir.x
                if (t in 0.001f..tWall) {
                    tWall = t
                    hitVertical = true
                }
            } else if (dir.x > 1e-5f) {
                val t = (maxX - pos.x) / dir.x
                if (t in 0.001f..tWall) {
                    tWall = t
                    hitVertical = true
                }
            }

            if (dir.y < -1e-5f) {
                val t = (minY - pos.y) / dir.y
                if (t in 0.001f..tWall) {
                    tWall = t
                    hitVertical = false
                }
            } else if (dir.y > 1e-5f) {
                val t = (maxY - pos.y) / dir.y
                if (t in 0.001f..tWall) {
                    tWall = t
                    hitVertical = false
                }
            }

            if (tWall == Float.MAX_VALUE) break

            // Cek apakah segmen ini masuk ke salah satu dari 6 lubang (dengan fisika throat & jaw)
            var closestPocketT = Float.MAX_VALUE
            var matchedPocket: PocketNode? = null
            var matchedStatus = PocketHitStatus.NONE
            var matchedPoint: Vec2? = null

            for (pocket in pockets) {
                val throatCenter = getEffectivePocketTarget(pocket, tableRect, ballRadius)
                val toPocket = throatCenter - pos
                val proj = toPocket.dot(dir)
                if (proj > 2f && proj <= tWall + ballRadius * 0.9f) {
                    val closestPt = pos + dir * proj
                    val perpDist = closestPt.distanceTo(throatCenter)

                    val cleanRadius = pocket.radius * if (pocket.isMiddle) 0.68f else 0.86f
                    val jawRadius = pocket.radius * 1.15f

                    if (perpDist <= jawRadius && proj < closestPocketT) {
                        val isAngleSafe = checkJawAngleClearance(pocket, dir, tableRect)
                        closestPocketT = proj
                        matchedPocket = pocket
                        matchedPoint = closestPt
                        matchedStatus = if (perpDist <= cleanRadius && isAngleSafe) {
                            PocketHitStatus.CLEAN_POT
                        } else {
                            PocketHitStatus.JAW_RISK
                        }
                    }
                }
            }

            if (matchedPocket != null && matchedPoint != null) {
                segments.add(TrajectorySegment(pos, matchedPoint))
                return RayTraceResult(
                    segments = segments,
                    hitStatus = matchedStatus,
                    pocketIndex = matchedPocket.id,
                    entryPoint = matchedPoint
                )
            }

            val nextPos = pos + dir * tWall
            segments.add(TrajectorySegment(pos, nextPos))

            pos = nextPos
            dir = if (hitVertical) Vec2(-dir.x, dir.y) else Vec2(dir.x, -dir.y)
        }

        return RayTraceResult(segments, PocketHitStatus.NONE, -1, null)
    }

    /**
     * Memastikan sudut masuk tidak terlalu menyusuri dinding rail yang menyebabkan jaw bounce
     */
    private fun checkJawAngleClearance(pocket: PocketNode, dir: Vec2, tableRect: RectF): Boolean {
        val cx = tableRect.centerX()
        val cy = tableRect.centerY()
        val isHorizontalTable = tableRect.width() >= tableRect.height()

        return if (pocket.isMiddle) {
            if (isHorizontalTable) {
                // Lubang tengah atas/bawah: butuh komponen vertikal yang cukup agar tidak nabrak jaw kiri/kanan
                abs(dir.y) >= 0.34f
            } else {
                // Lubang tengah kiri/kanan (Portrait): butuh komponen horizontal yang cukup
                abs(dir.x) >= 0.34f
            }
        } else {
            val inwardX = if (pocket.pos.x < cx) 1f else -1f
            val inwardY = if (pocket.pos.y < cy) 1f else -1f
            val diagNormal = Vec2(-inwardX, -inwardY).normalized()
            dir.dot(diagNormal) >= 0.26f
        }
    }

    private fun distanceToCushion(origin: Vec2, dir: Vec2, tableRect: RectF, ballRadius: Float): Float {
        val minX = tableRect.left + ballRadius
        val maxX = tableRect.right - ballRadius
        val minY = tableRect.top + ballRadius
        val maxY = tableRect.bottom - ballRadius
        var tMin = Float.MAX_VALUE

        if (dir.x < -1e-5f) tMin = minOf(tMin, (minX - origin.x) / dir.x)
        if (dir.x > 1e-5f) tMin = minOf(tMin, (maxX - origin.x) / dir.x)
        if (dir.y < -1e-5f) tMin = minOf(tMin, (minY - origin.y) / dir.y)
        if (dir.y > 1e-5f) tMin = minOf(tMin, (maxY - origin.y) / dir.y)
        return tMin
    }

    private fun intersectRayCircle(origin: Vec2, dir: Vec2, center: Vec2, radius: Float): Float? {
        val oc = origin - center
        val b = oc.dot(dir)
        val c = oc.dot(oc) - radius * radius
        val disc = b * b - c
        if (disc < 0f) return null
        val t = -b - sqrt(disc)
        return if (t > 0f) t else null
    }
}
