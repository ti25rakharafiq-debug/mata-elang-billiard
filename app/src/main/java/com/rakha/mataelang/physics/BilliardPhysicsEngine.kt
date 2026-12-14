package com.rakha.mataelang.physics

import android.graphics.RectF
import com.rakha.mataelang.model.BallGroup
import com.rakha.mataelang.model.DetectedBall
import com.rakha.mataelang.model.DetectedBallType
import com.rakha.mataelang.model.PocketHitStatus
import com.rakha.mataelang.model.PocketNode
import com.rakha.mataelang.model.ShotSolution
import com.rakha.mataelang.model.TableConfig
import com.rakha.mataelang.model.TrajectorySegment
import com.rakha.mataelang.model.Vec2
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

object BilliardPhysicsEngine {

    private enum class CushionWall { LEFT, RIGHT, TOP, BOTTOM }

    /**
     * Mode AUTO-VISION: Memindai seluruh bola sasaran sesuai kelompok bola (ALL / SOLID / STRIPE / 8-BALL),
     * menghitung jalur Ghost Ball mundur dari lubang agar 100% searah, memeriksa penghalang bola lain,
     * mendeteksi risiko scratch bola putih, dan mengurutkan kandidat terbaik dari skor tertinggi.
     */
    fun findBestShots(
        config: TableConfig,
        maxBounces: Int,
        preferredGroup: BallGroup,
        preferredTargetPos: Vec2? = null
    ): List<ShotSolution> {
        val cuePos = config.cueBall
        val allBalls = config.allBalls

        val candidateTargets: List<DetectedBall> = if (allBalls.isNotEmpty()) {
            filterTargetsByGroup(allBalls, cuePos, preferredGroup, config.ballRadius)
        } else {
            listOf(
                DetectedBall(
                    id = 1,
                    center = config.targetBall,
                    radius = config.ballRadius,
                    type = DetectedBallType.UNKNOWN,
                    confidence = 1f
                )
            )
        }

        val allSolutions = mutableListOf<ShotSolution>()

        for (target in candidateTargets) {
            val obstacles = allBalls
                .filter { it.id != target.id && it.center.distanceTo(cuePos) > config.ballRadius * 1.4f }
                .map { it.center }

            val targetShots = evaluateAllShotsForTarget(
                cuePos = cuePos,
                targetPos = target.center,
                targetType = target.type,
                tableRect = config.tableRect,
                pockets = config.pockets,
                ballRadius = config.ballRadius,
                maxBounces = maxBounces,
                obstacles = obstacles
            )

            // Beri bonus jika bola ini diketuk / diprioritaskan user
            if (preferredTargetPos != null && target.center.distanceTo(preferredTargetPos) <= config.ballRadius * 2.2f) {
                allSolutions.addAll(targetShots.map { it.copy(shotScore = (it.shotScore + 28f).coerceAtMost(100f)) })
            } else {
                allSolutions.addAll(targetShots)
            }
        }

        val sorted = allSolutions
            .sortedByDescending { it.shotScore }
            .mapIndexed { idx, sol -> sol.copy(candidateIndex = idx) }

        if (sorted.isNotEmpty()) return sorted

        // Fallback jika semua jalur terblokir total: tampilkan jalur terdekat agar user tetap punya referensi
        return listOf(solveManualTargetShot(config, maxBounces))
    }

    /**
     * Mode CADANGAN 1-TAP MANUAL: User cukup menaruh lingkaran Putih (P) dan Sasaran (T).
     * Engine otomatis mencari lubang terbaik tanpa user harus menggeser titik panah manual.
     */
    fun solveManualTargetShot(config: TableConfig, maxBounces: Int): ShotSolution {
        val cuePos = config.cueBall
        val targetPos = config.targetBall
        val r = config.ballRadius

        val obstacles = config.allBalls
            .filter { it.center.distanceTo(cuePos) > r * 1.4f && it.center.distanceTo(targetPos) > r * 1.4f }
            .map { it.center }

        val candidates = evaluateAllShotsForTarget(
            cuePos = cuePos,
            targetPos = targetPos,
            targetType = DetectedBallType.UNKNOWN,
            tableRect = config.tableRect,
            pockets = config.pockets,
            ballRadius = r,
            maxBounces = maxBounces,
            obstacles = obstacles
        )

        if (candidates.isNotEmpty()) {
            return candidates.maxByOrNull { it.shotScore }!!.copy(candidateIndex = 0)
        }

        // Jika sudut potong semua lubang melebihi 80 derajat atau terhalang, arahkan ke lubang dengan sudut terbaik
        var bestFallback: ShotSolution? = null
        var bestAlignment = -2f

        for (pocket in config.pockets) {
            val safeMouth = getEffectivePocketTarget(pocket, config.tableRect, r)
            val dirTP = (safeMouth - targetPos).normalized()
            val ghost = targetPos - dirTP * (r * 2f)
            val dirCG = (ghost - cuePos).normalized()
            val cosTheta = dirCG.dot(dirTP)

            if (cosTheta > bestAlignment) {
                bestAlignment = cosTheta
                val deflect = computeCueDeflect(ghost, dirCG, dirTP, config.tableRect, config.pockets, r)
                bestFallback = ShotSolution(
                    cueSegments = listOf(TrajectorySegment(cuePos, ghost)),
                    targetSegments = listOf(TrajectorySegment(targetPos, safeMouth)),
                    ghostBallPos = ghost,
                    cueDeflectEnd = deflect.first,
                    pocketStatus = PocketHitStatus.JAW_RISK,
                    targetPocketIndex = pocket.id,
                    entryPoint = safeMouth,
                    targetBallPos = targetPos,
                    isScratchRisk = deflect.second,
                    shotScore = 25f,
                    shotTypeLabel = "Sudut Sulit"
                )
            }
        }

        return bestFallback ?: ShotSolution(
            cueSegments = listOf(TrajectorySegment(cuePos, targetPos)),
            targetSegments = emptyList(),
            ghostBallPos = null,
            cueDeflectEnd = null,
            pocketStatus = PocketHitStatus.NONE,
            targetPocketIndex = -1,
            entryPoint = null,
            targetBallPos = targetPos
        )
    }

    private fun filterTargetsByGroup(
        allBalls: List<DetectedBall>,
        cuePos: Vec2,
        group: BallGroup,
        ballRadius: Float
    ): List<DetectedBall> {
        val nonCue = allBalls.filter {
            it.type != DetectedBallType.CUE_WHITE && it.center.distanceTo(cuePos) > ballRadius * 1.4f
        }
        if (nonCue.isEmpty()) return emptyList()

        return when (group) {
            BallGroup.SOLID -> {
                val solids = nonCue.filter { it.type == DetectedBallType.SOLID }
                if (solids.isNotEmpty()) solids else nonCue.filter { it.type == DetectedBallType.EIGHT_BLACK }.ifEmpty { nonCue }
            }
            BallGroup.STRIPE -> {
                val stripes = nonCue.filter { it.type == DetectedBallType.STRIPE }
                if (stripes.isNotEmpty()) stripes else nonCue.filter { it.type == DetectedBallType.EIGHT_BLACK }.ifEmpty { nonCue }
            }
            BallGroup.EIGHT_BALL -> {
                nonCue.filter { it.type == DetectedBallType.EIGHT_BLACK }.ifEmpty { nonCue }
            }
            BallGroup.ALL -> {
                val objectBalls = nonCue.filter { it.type != DetectedBallType.EIGHT_BLACK }
                objectBalls.ifEmpty { nonCue }
            }
        }
    }

    private fun evaluateAllShotsForTarget(
        cuePos: Vec2,
        targetPos: Vec2,
        targetType: DetectedBallType,
        tableRect: RectF,
        pockets: List<PocketNode>,
        ballRadius: Float,
        maxBounces: Int,
        obstacles: List<Vec2>
    ): List<ShotSolution> {
        val results = mutableListOf<ShotSolution>()
        val tableDiag = kotlin.math.hypot(tableRect.width(), tableRect.height()).coerceAtLeast(400f)

        for (pocket in pockets) {
            val safeMouth = getEffectivePocketTarget(pocket, tableRect, ballRadius)

            // 1. TEMBAKAN LANGSUNG (0 Pantulan Dinding): Cue -> Ghost -> Target -> Pocket
            evaluateDirectShot(
                cuePos = cuePos,
                targetPos = targetPos,
                targetType = targetType,
                pocket = pocket,
                safeMouth = safeMouth,
                tableRect = tableRect,
                pockets = pockets,
                ballRadius = ballRadius,
                obstacles = obstacles,
                tableDiag = tableDiag
            )?.let { results.add(it) }

            // 2. PANTULAN 1x DINDING (Bank Shot & Kick Shot) jika maxBounces >= 1
            if (maxBounces >= 1) {
                evaluateOneRailBankShots(
                    cuePos = cuePos,
                    targetPos = targetPos,
                    targetType = targetType,
                    pocket = pocket,
                    safeMouth = safeMouth,
                    tableRect = tableRect,
                    pockets = pockets,
                    ballRadius = ballRadius,
                    obstacles = obstacles,
                    tableDiag = tableDiag
                ).forEach { results.add(it) }

                evaluateOneRailKickShots(
                    cuePos = cuePos,
                    targetPos = targetPos,
                    targetType = targetType,
                    pocket = pocket,
                    safeMouth = safeMouth,
                    tableRect = tableRect,
                    pockets = pockets,
                    ballRadius = ballRadius,
                    obstacles = obstacles,
                    tableDiag = tableDiag
                ).forEach { results.add(it) }
            }

            // 3. PANTULAN 2x DINDING (Double-Rail Bank) jika maxBounces >= 2
            if (maxBounces >= 2) {
                evaluateTwoRailBankShots(
                    cuePos = cuePos,
                    targetPos = targetPos,
                    targetType = targetType,
                    pocket = pocket,
                    safeMouth = safeMouth,
                    tableRect = tableRect,
                    pockets = pockets,
                    ballRadius = ballRadius,
                    obstacles = obstacles,
                    tableDiag = tableDiag
                ).forEach { results.add(it) }
            }
        }

        return results
    }

    /**
     * Menghitung tembakan langsung secara mundur:
     * dirTargetToPocket = normalize(safeMouth - targetPos)
     * ghostBallCenter = targetPos - dirTargetToPocket * (2 * r)
     */
    private fun evaluateDirectShot(
        cuePos: Vec2,
        targetPos: Vec2,
        targetType: DetectedBallType,
        pocket: PocketNode,
        safeMouth: Vec2,
        tableRect: RectF,
        pockets: List<PocketNode>,
        ballRadius: Float,
        obstacles: List<Vec2>,
        tableDiag: Float
    ): ShotSolution? {
        val distTP = targetPos.distanceTo(safeMouth)
        if (distTP < ballRadius * 0.8f) return null

        val dirTP = (safeMouth - targetPos).normalized()
        val ghostCenter = targetPos - dirTP * (ballRadius * 2f)

        if (!isInsideCushionBounds(ghostCenter, tableRect, ballRadius * 0.92f)) return null

        val distCG = cuePos.distanceTo(ghostCenter)
        if (distCG < ballRadius * 0.5f) return null

        val dirCG = (ghostCenter - cuePos).normalized()

        // Validasi sudut potong (cut angle): cos(theta) >= 0.17 (~maksimal 80 derajat)
        val cosTheta = dirCG.dot(dirTP)
        if (cosTheta < 0.17f) return null

        // Cek apakah ada bola lain menghalangi segmen Cue -> Ghost ATAU Target -> Pocket
        val clearanceRadius = ballRadius * 1.94f
        if (isSegmentBlocked(cuePos, ghostCenter, obstacles, clearanceRadius)) return null
        if (isSegmentBlocked(targetPos, safeMouth, obstacles, clearanceRadius)) return null

        val isJawSafe = checkJawAngleClearance(pocket, dirTP, tableRect)
        val hitStatus = if (isJawSafe && cosTheta >= 0.28f) PocketHitStatus.CLEAN_POT else PocketHitStatus.JAW_RISK

        val (deflectEnd, isScratch) = computeCueDeflect(ghostCenter, dirCG, dirTP, tableRect, pockets, ballRadius)

        val cutPenalty = (1f - cosTheta) * 32f
        val distPenalty = ((distCG + distTP) / tableDiag) * 18f
        val jawPenalty = if (hitStatus == PocketHitStatus.JAW_RISK) 16f else 0f
        val scratchPenalty = if (isScratch) 45f else 0f
        val score = (100f - cutPenalty - distPenalty - jawPenalty - scratchPenalty).coerceIn(5f, 99f)

        return ShotSolution(
            cueSegments = listOf(TrajectorySegment(cuePos, ghostCenter)),
            targetSegments = listOf(TrajectorySegment(targetPos, safeMouth)),
            ghostBallPos = ghostCenter,
            cueDeflectEnd = deflectEnd,
            pocketStatus = hitStatus,
            targetPocketIndex = pocket.id,
            entryPoint = safeMouth,
            targetBallPos = targetPos,
            targetBallType = targetType,
            isScratchRisk = isScratch,
            shotScore = score,
            shotTypeLabel = "Langsung"
        )
    }

    /**
     * Bank Shot 1x Pantulan: Bola sasaran memantul 1 dinding masuk ke lubang.
     */
    private fun evaluateOneRailBankShots(
        cuePos: Vec2,
        targetPos: Vec2,
        targetType: DetectedBallType,
        pocket: PocketNode,
        safeMouth: Vec2,
        tableRect: RectF,
        pockets: List<PocketNode>,
        ballRadius: Float,
        obstacles: List<Vec2>,
        tableDiag: Float
    ): List<ShotSolution> {
        val list = mutableListOf<ShotSolution>()
        val clearanceRadius = ballRadius * 1.94f

        for (wall in CushionWall.values()) {
            val mirroredPocket = mirrorPointAcrossWall(safeMouth, tableRect, ballRadius, wall)
            val bouncePt = intersectSegmentWithWall(targetPos, mirroredPocket, tableRect, ballRadius, wall) ?: continue

            // Pastikan titik pantul di dinding tidak jatuh masuk ke lubang lain
            if (isNearAnyPocket(bouncePt, pockets, ballRadius * 1.75f)) continue

            val dirTargetToWall = (bouncePt - targetPos).normalized()
            val dirWallToPocket = (safeMouth - bouncePt).normalized()
            val ghostCenter = targetPos - dirTargetToWall * (ballRadius * 2f)

            if (!isInsideCushionBounds(ghostCenter, tableRect, ballRadius * 0.92f)) continue

            val dirCG = (ghostCenter - cuePos).normalized()
            val cosTheta = dirCG.dot(dirTargetToWall)
            if (cosTheta < 0.24f) continue

            if (isSegmentBlocked(cuePos, ghostCenter, obstacles, clearanceRadius)) continue
            if (isSegmentBlocked(targetPos, bouncePt, obstacles, clearanceRadius)) continue
            if (isSegmentBlocked(bouncePt, safeMouth, obstacles, clearanceRadius)) continue

            val isJawSafe = checkJawAngleClearance(pocket, dirWallToPocket, tableRect)
            val hitStatus = if (isJawSafe && cosTheta >= 0.36f) PocketHitStatus.CLEAN_POT else PocketHitStatus.JAW_RISK
            val (deflectEnd, isScratch) = computeCueDeflect(ghostCenter, dirCG, dirTargetToWall, tableRect, pockets, ballRadius)

            val totalDist = cuePos.distanceTo(ghostCenter) + targetPos.distanceTo(bouncePt) + bouncePt.distanceTo(safeMouth)
            val score = (78f - (1f - cosTheta) * 28f - (totalDist / tableDiag) * 16f - (if (isScratch) 45f else 0f))
                .coerceIn(5f, 85f)

            list.add(
                ShotSolution(
                    cueSegments = listOf(TrajectorySegment(cuePos, ghostCenter)),
                    targetSegments = listOf(
                        TrajectorySegment(targetPos, bouncePt),
                        TrajectorySegment(bouncePt, safeMouth)
                    ),
                    ghostBallPos = ghostCenter,
                    cueDeflectEnd = deflectEnd,
                    pocketStatus = hitStatus,
                    targetPocketIndex = pocket.id,
                    entryPoint = safeMouth,
                    targetBallPos = targetPos,
                    targetBallType = targetType,
                    isScratchRisk = isScratch,
                    shotScore = score,
                    shotTypeLabel = "Bank 1x"
                )
            )
        }
        return list
    }

    /**
     * Kick Shot 1x Pantulan: Bola putih memantul 1 dinding mengenai Ghost Ball, bola sasaran masuk lurus ke lubang.
     */
    private fun evaluateOneRailKickShots(
        cuePos: Vec2,
        targetPos: Vec2,
        targetType: DetectedBallType,
        pocket: PocketNode,
        safeMouth: Vec2,
        tableRect: RectF,
        pockets: List<PocketNode>,
        ballRadius: Float,
        obstacles: List<Vec2>,
        tableDiag: Float
    ): List<ShotSolution> {
        val list = mutableListOf<ShotSolution>()
        val clearanceRadius = ballRadius * 1.94f

        val dirTP = (safeMouth - targetPos).normalized()
        val ghostCenter = targetPos - dirTP * (ballRadius * 2f)
        if (!isInsideCushionBounds(ghostCenter, tableRect, ballRadius * 0.92f)) return emptyList()
        if (isSegmentBlocked(targetPos, safeMouth, obstacles, clearanceRadius)) return emptyList()

        for (wall in CushionWall.values()) {
            val mirroredGhost = mirrorPointAcrossWall(ghostCenter, tableRect, ballRadius, wall)
            val bouncePt = intersectSegmentWithWall(cuePos, mirroredGhost, tableRect, ballRadius, wall) ?: continue

            if (isNearAnyPocket(bouncePt, pockets, ballRadius * 1.75f)) continue

            val dirWallToGhost = (ghostCenter - bouncePt).normalized()
            val cosTheta = dirWallToGhost.dot(dirTP)
            if (cosTheta < 0.25f) continue

            if (isSegmentBlocked(cuePos, bouncePt, obstacles, clearanceRadius)) continue
            if (isSegmentBlocked(bouncePt, ghostCenter, obstacles, clearanceRadius)) continue

            val isJawSafe = checkJawAngleClearance(pocket, dirTP, tableRect)
            val hitStatus = if (isJawSafe && cosTheta >= 0.38f) PocketHitStatus.CLEAN_POT else PocketHitStatus.JAW_RISK
            val (deflectEnd, isScratch) = computeCueDeflect(ghostCenter, dirWallToGhost, dirTP, tableRect, pockets, ballRadius)

            val totalDist = cuePos.distanceTo(bouncePt) + bouncePt.distanceTo(ghostCenter) + targetPos.distanceTo(safeMouth)
            val score = (74f - (1f - cosTheta) * 28f - (totalDist / tableDiag) * 16f - (if (isScratch) 45f else 0f))
                .coerceIn(5f, 82f)

            list.add(
                ShotSolution(
                    cueSegments = listOf(
                        TrajectorySegment(cuePos, bouncePt),
                        TrajectorySegment(bouncePt, ghostCenter)
                    ),
                    targetSegments = listOf(TrajectorySegment(targetPos, safeMouth)),
                    ghostBallPos = ghostCenter,
                    cueDeflectEnd = deflectEnd,
                    pocketStatus = hitStatus,
                    targetPocketIndex = pocket.id,
                    entryPoint = safeMouth,
                    targetBallPos = targetPos,
                    targetBallType = targetType,
                    isScratchRisk = isScratch,
                    shotScore = score,
                    shotTypeLabel = "Kick 1x"
                )
            )
        }
        return list
    }

    /**
     * Bank Shot 2x Pantulan: Bola sasaran memantul 2 dinding berurutan masuk ke lubang.
     */
    private fun evaluateTwoRailBankShots(
        cuePos: Vec2,
        targetPos: Vec2,
        targetType: DetectedBallType,
        pocket: PocketNode,
        safeMouth: Vec2,
        tableRect: RectF,
        pockets: List<PocketNode>,
        ballRadius: Float,
        obstacles: List<Vec2>,
        tableDiag: Float
    ): List<ShotSolution> {
        val list = mutableListOf<ShotSolution>()
        val clearanceRadius = ballRadius * 1.94f
        val walls = CushionWall.values()

        for (w1 in walls) {
            for (w2 in walls) {
                if (w1 == w2) continue
                // Pantulkan lubang mundur melalui w2 lalu w1
                val pAfterW2 = mirrorPointAcrossWall(safeMouth, tableRect, ballRadius, w2)
                val pAfterW1 = mirrorPointAcrossWall(pAfterW2, tableRect, ballRadius, w1)

                val b1 = intersectSegmentWithWall(targetPos, pAfterW1, tableRect, ballRadius, w1) ?: continue
                val b2 = intersectSegmentWithWall(b1, pAfterW2, tableRect, ballRadius, w2) ?: continue

                if (isNearAnyPocket(b1, pockets, ballRadius * 1.75f)) continue
                if (isNearAnyPocket(b2, pockets, ballRadius * 1.75f)) continue

                val dirTargetToB1 = (b1 - targetPos).normalized()
                val dirB2ToPocket = (safeMouth - b2).normalized()
                val ghostCenter = targetPos - dirTargetToB1 * (ballRadius * 2f)

                if (!isInsideCushionBounds(ghostCenter, tableRect, ballRadius * 0.92f)) continue
                val dirCG = (ghostCenter - cuePos).normalized()
                val cosTheta = dirCG.dot(dirTargetToB1)
                if (cosTheta < 0.30f) continue

                if (isSegmentBlocked(cuePos, ghostCenter, obstacles, clearanceRadius)) continue
                if (isSegmentBlocked(targetPos, b1, obstacles, clearanceRadius)) continue
                if (isSegmentBlocked(b1, b2, obstacles, clearanceRadius)) continue
                if (isSegmentBlocked(b2, safeMouth, obstacles, clearanceRadius)) continue

                val isJawSafe = checkJawAngleClearance(pocket, dirB2ToPocket, tableRect)
                val hitStatus = if (isJawSafe) PocketHitStatus.CLEAN_POT else PocketHitStatus.JAW_RISK
                val (deflectEnd, isScratch) = computeCueDeflect(ghostCenter, dirCG, dirTargetToB1, tableRect, pockets, ballRadius)

                val totalDist = cuePos.distanceTo(ghostCenter) + targetPos.distanceTo(b1) + b1.distanceTo(b2) + b2.distanceTo(safeMouth)
                val score = (58f - (1f - cosTheta) * 24f - (totalDist / tableDiag) * 14f - (if (isScratch) 45f else 0f))
                    .coerceIn(5f, 68f)

                list.add(
                    ShotSolution(
                        cueSegments = listOf(TrajectorySegment(cuePos, ghostCenter)),
                        targetSegments = listOf(
                            TrajectorySegment(targetPos, b1),
                            TrajectorySegment(b1, b2),
                            TrajectorySegment(b2, safeMouth)
                        ),
                        ghostBallPos = ghostCenter,
                        cueDeflectEnd = deflectEnd,
                        pocketStatus = hitStatus,
                        targetPocketIndex = pocket.id,
                        entryPoint = safeMouth,
                        targetBallPos = targetPos,
                        targetBallType = targetType,
                        isScratchRisk = isScratch,
                        shotScore = score,
                        shotTypeLabel = "Bank 2x"
                    )
                )
            }
        }
        return list
    }

    /**
     * Menghitung garis pantulan tangensial bola putih setelah tumbukan + deteksi bahaya scratch.
     */
    private fun computeCueDeflect(
        ghostPos: Vec2,
        cueDir: Vec2,
        targetDir: Vec2,
        tableRect: RectF,
        pockets: List<PocketNode>,
        ballRadius: Float
    ): Pair<Vec2?, Boolean> {
        val tangent = cueDir - targetDir * cueDir.dot(targetDir)
        if (tangent.length() <= 0.05f) return Pair(null, false)

        val tDir = tangent.normalized()
        val defaultEnd = ghostPos + tDir * (ballRadius * 6.5f)

        // Cek apakah garis tangensial bola putih mengarah masuk ke salah satu dari 6 lubang
        for (pocket in pockets) {
            val mouth = getEffectivePocketTarget(pocket, tableRect, ballRadius)
            val toPocket = mouth - ghostPos
            val proj = toPocket.dot(tDir)
            if (proj > ballRadius) {
                val closest = ghostPos + tDir * proj
                if (closest.distanceTo(mouth) <= pocket.radius * 0.92f) {
                    return Pair(closest, true)
                }
            }
        }

        return Pair(defaultEnd, false)
    }

    fun getEffectivePocketTarget(pocket: PocketNode, tableRect: RectF, ballRadius: Float): Vec2 {
        val cx = tableRect.centerX()
        val cy = tableRect.centerY()
        val inwardX = if (pocket.pos.x < cx - 20f) 1f else if (pocket.pos.x > cx + 20f) -1f else 0f
        val inwardY = if (pocket.pos.y < cy - 20f) 1f else if (pocket.pos.y > cy + 20f) -1f else 0f

        return if (pocket.isMiddle) {
            Vec2(
                pocket.pos.x + inwardX * (ballRadius * 0.42f),
                pocket.pos.y + inwardY * (ballRadius * 0.42f)
            )
        } else {
            Vec2(
                pocket.pos.x + inwardX * (ballRadius * 0.55f),
                pocket.pos.y + inwardY * (ballRadius * 0.55f)
            )
        }
    }

    private fun checkJawAngleClearance(pocket: PocketNode, dir: Vec2, tableRect: RectF): Boolean {
        val cx = tableRect.centerX()
        val cy = tableRect.centerY()
        val isHorizontalTable = tableRect.width() >= tableRect.height()

        return if (pocket.isMiddle) {
            if (isHorizontalTable) abs(dir.y) >= 0.34f else abs(dir.x) >= 0.34f
        } else {
            val inwardX = if (pocket.pos.x < cx) 1f else -1f
            val inwardY = if (pocket.pos.y < cy) 1f else -1f
            val diagNormal = Vec2(-inwardX, -inwardY).normalized()
            dir.dot(diagNormal) >= 0.28f
        }
    }

    private fun isSegmentBlocked(a: Vec2, b: Vec2, obstacles: List<Vec2>, minClearance: Float): Boolean {
        val ab = b - a
        val lenSq = ab.dot(ab)
        if (lenSq < 1e-4f) return false
        val clearSq = minClearance * minClearance

        for (obs in obstacles) {
            val t = ((obs - a).dot(ab) / lenSq).coerceIn(0f, 1f)
            val closest = a + ab * t
            val dx = obs.x - closest.x
            val dy = obs.y - closest.y
            if (dx * dx + dy * dy < clearSq) return true
        }
        return false
    }

    private fun isInsideCushionBounds(p: Vec2, rect: RectF, margin: Float): Boolean {
        return p.x >= rect.left + margin &&
            p.x <= rect.right - margin &&
            p.y >= rect.top + margin &&
            p.y <= rect.bottom - margin
    }

    private fun isNearAnyPocket(p: Vec2, pockets: List<PocketNode>, threshold: Float): Boolean {
        for (pocket in pockets) {
            if (p.distanceTo(pocket.pos) <= threshold) return true
        }
        return false
    }

    private fun mirrorPointAcrossWall(pt: Vec2, rect: RectF, r: Float, wall: CushionWall): Vec2 {
        val minX = rect.left + r
        val maxX = rect.right - r
        val minY = rect.top + r
        val maxY = rect.bottom - r

        return when (wall) {
            CushionWall.LEFT -> Vec2(2f * minX - pt.x, pt.y)
            CushionWall.RIGHT -> Vec2(2f * maxX - pt.x, pt.y)
            CushionWall.TOP -> Vec2(pt.x, 2f * minY - pt.y)
            CushionWall.BOTTOM -> Vec2(pt.x, 2f * maxY - pt.y)
        }
    }

    private fun intersectSegmentWithWall(
        start: Vec2,
        end: Vec2,
        rect: RectF,
        r: Float,
        wall: CushionWall
    ): Vec2? {
        val minX = rect.left + r
        val maxX = rect.right - r
        val minY = rect.top + r
        val maxY = rect.bottom - r

        val d = end - start
        return when (wall) {
            CushionWall.LEFT -> {
                if (abs(d.x) < 1e-4f) return null
                val t = (minX - start.x) / d.x
                if (t !in 0.02f..0.98f) return null
                val y = start.y + d.y * t
                if (y in minY..maxY) Vec2(minX, y) else null
            }
            CushionWall.RIGHT -> {
                if (abs(d.x) < 1e-4f) return null
                val t = (maxX - start.x) / d.x
                if (t !in 0.02f..0.98f) return null
                val y = start.y + d.y * t
                if (y in minY..maxY) Vec2(maxX, y) else null
            }
            CushionWall.TOP -> {
                if (abs(d.y) < 1e-4f) return null
                val t = (minY - start.y) / d.y
                if (t !in 0.02f..0.98f) return null
                val x = start.x + d.x * t
                if (x in minX..maxX) Vec2(x, minY) else null
            }
            CushionWall.BOTTOM -> {
                if (abs(d.y) < 1e-4f) return null
                val t = (maxY - start.y) / d.y
                if (t !in 0.02f..0.98f) return null
                val x = start.x + d.x * t
                if (x in minX..maxX) Vec2(x, maxY) else null
            }
        }
    }
}
