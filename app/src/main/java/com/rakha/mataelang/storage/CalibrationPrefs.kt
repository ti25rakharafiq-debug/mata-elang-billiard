package com.rakha.mataelang.storage

import android.content.Context
import android.graphics.RectF
import com.rakha.mataelang.model.PocketNode
import com.rakha.mataelang.model.TableConfig
import com.rakha.mataelang.model.Vec2

class CalibrationPrefs(context: Context) {

    private val prefs = context.getSharedPreferences("mata_elang_calibration_v3", Context.MODE_PRIVATE)

    fun saveConfig(config: TableConfig) {
        val prefix = if (config.isLandscape) "land_" else "port_"
        prefs.edit().apply {
            putFloat("${prefix}left", config.tableRect.left)
            putFloat("${prefix}top", config.tableRect.top)
            putFloat("${prefix}right", config.tableRect.right)
            putFloat("${prefix}bottom", config.tableRect.bottom)
            putFloat("${prefix}cue_x", config.cueBall.x)
            putFloat("${prefix}cue_y", config.cueBall.y)
            putFloat("${prefix}target_x", config.targetBall.x)
            putFloat("${prefix}target_y", config.targetBall.y)
            putFloat("${prefix}aim_x", config.aimHandle.x)
            putFloat("${prefix}aim_y", config.aimHandle.y)
            config.pockets.forEachIndexed { idx, pocket ->
                putFloat("${prefix}p_${idx}_x", pocket.pos.x)
                putFloat("${prefix}p_${idx}_y", pocket.pos.y)
            }
            apply()
        }
    }

    fun loadConfig(isLandscape: Boolean, screenW: Int, screenH: Int): TableConfig {
        val prefix = if (isLandscape) "land_" else "port_"
        val defaultConfig = createDefaultConfig(isLandscape, screenW, screenH)

        if (!prefs.contains("${prefix}left")) {
            return defaultConfig
        }

        val rect = RectF(
            prefs.getFloat("${prefix}left", defaultConfig.tableRect.left),
            prefs.getFloat("${prefix}top", defaultConfig.tableRect.top),
            prefs.getFloat("${prefix}right", defaultConfig.tableRect.right),
            prefs.getFloat("${prefix}bottom", defaultConfig.tableRect.bottom)
        )

        val pockets = defaultConfig.pockets.mapIndexed { idx, defPocket ->
            val px = prefs.getFloat("${prefix}p_${idx}_x", defPocket.pos.x)
            val py = prefs.getFloat("${prefix}p_${idx}_y", defPocket.pos.y)
            defPocket.copy(pos = Vec2(px, py))
        }.toMutableList()

        val cue = Vec2(
            prefs.getFloat("${prefix}cue_x", defaultConfig.cueBall.x),
            prefs.getFloat("${prefix}cue_y", defaultConfig.cueBall.y)
        )
        val target = Vec2(
            prefs.getFloat("${prefix}target_x", defaultConfig.targetBall.x),
            prefs.getFloat("${prefix}target_y", defaultConfig.targetBall.y)
        )
        val aim = Vec2(
            prefs.getFloat("${prefix}aim_x", defaultConfig.aimHandle.x),
            prefs.getFloat("${prefix}aim_y", defaultConfig.aimHandle.y)
        )

        return TableConfig(
            isLandscape = isLandscape,
            tableRect = rect,
            pockets = pockets,
            cueBall = cue,
            targetBall = target,
            aimHandle = aim
        )
    }

    fun createDefaultConfig(isLandscape: Boolean, screenW: Int, screenH: Int): TableConfig {
        val longSide = maxOf(screenW, screenH).toFloat().coerceAtLeast(1280f)
        val shortSide = minOf(screenW, screenH).toFloat().coerceAtLeast(720f)
        val w = if (isLandscape) longSide else shortSide
        val h = if (isLandscape) shortSide else longSide

        val rect: RectF
        val pockets = mutableListOf<PocketNode>()

        if (isLandscape) {
            val tableW = w * 0.76f
            val tableH = (tableW * 0.50f).coerceAtMost(h * 0.74f)
            val left = (w - tableW) / 2f
            val top = (h - tableH) / 2f
            rect = RectF(left, top, left + tableW, top + tableH)
            val midX = (rect.left + rect.right) / 2f

            pockets.add(PocketNode(0, Vec2(rect.left, rect.top), isMiddle = false))
            pockets.add(PocketNode(1, Vec2(midX, rect.top - 4f), isMiddle = true))
            pockets.add(PocketNode(2, Vec2(rect.right, rect.top), isMiddle = false))
            pockets.add(PocketNode(3, Vec2(rect.left, rect.bottom), isMiddle = false))
            pockets.add(PocketNode(4, Vec2(midX, rect.bottom + 4f), isMiddle = true))
            pockets.add(PocketNode(5, Vec2(rect.right, rect.bottom), isMiddle = false))
        } else {
            val tableH = h * 0.70f
            val tableW = (tableH * 0.50f).coerceAtMost(w * 0.84f)
            val left = (w - tableW) / 2f
            val top = (h - tableH) / 2f
            rect = RectF(left, top, left + tableW, top + tableH)
            val midY = (rect.top + rect.bottom) / 2f

            pockets.add(PocketNode(0, Vec2(rect.left, rect.top), isMiddle = false))
            pockets.add(PocketNode(1, Vec2(rect.right, rect.top), isMiddle = false))
            pockets.add(PocketNode(2, Vec2(rect.left - 4f, midY), isMiddle = true))
            pockets.add(PocketNode(3, Vec2(rect.right + 4f, midY), isMiddle = true))
            pockets.add(PocketNode(4, Vec2(rect.left, rect.bottom), isMiddle = false))
            pockets.add(PocketNode(5, Vec2(rect.right, rect.bottom), isMiddle = false))
        }

        val cx = rect.centerX()
        val cy = rect.centerY()
        val cue = Vec2(cx - rect.width() * 0.22f, cy + rect.height() * 0.12f)
        val target = Vec2(cx + rect.width() * 0.08f, cy - rect.height() * 0.06f)
        // Posisi handle bidik diletakkan jelas terpisah di depan arah tembakan
        val aim = Vec2(cx + rect.width() * 0.26f, cy - rect.height() * 0.18f)

        return TableConfig(
            isLandscape = isLandscape,
            tableRect = rect,
            pockets = pockets,
            cueBall = cue,
            targetBall = target,
            aimHandle = aim
        )
    }

    fun resetOrientation(isLandscape: Boolean, screenW: Int, screenH: Int): TableConfig {
        val def = createDefaultConfig(isLandscape, screenW, screenH)
        saveConfig(def)
        return def
    }
}
