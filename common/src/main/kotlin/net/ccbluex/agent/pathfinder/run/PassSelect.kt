/*
 * This file is part of Minecraft Agent (https://github.com/CCBlueX/Minecraft-Agent)
 *
 * Copyright (c) 2026 CCBlueX
 *
 * Minecraft Agent is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * Minecraft Agent is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with Minecraft Agent. If not, see <https://www.gnu.org/licenses/>.
 */
package net.ccbluex.agent.pathfinder.run

import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap
import it.unimi.dsi.fastutil.longs.LongOpenHashSet
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.simulation.PlayerMotion

/**
 * Diversity-preserving selection of [Landing]s in one tick bucket for [Pass]: deduplicates near-identical states,
 * caps landings per block and per spatial area, and always retains the anchor of the known run.
 *
 * @agent claude-opus-5-6
 * @agent gemini-4-neon
 */
internal class PassSelect(
    private val width: Int,
    private val perArea: Int,
    private val perBlock: Int,
) {

    class Bucket {
        val list = ArrayList<Landing>()
        var minTotal = Float.MAX_VALUE

        fun add(landing: Landing) {
            list.add(landing)
            val total = landing.total
            if (total < minTotal) minTotal = total
        }
    }

    fun select(landed: List<Landing>, slowest: Float): List<Landing> {
        val sorted = landed.sortedWith(compareBy({ it.index < 0 }, Landing::left))
        val states = LongOpenHashSet(width * 2)
        val blocks = Long2IntOpenHashMap(width * 2)
        val areas = Long2IntOpenHashMap(width)
        val kept = ArrayList<Landing>(minOf(width, sorted.size))
        for (i in sorted.indices) {
            val item = sorted[i]
            val motion = item.runner.motion
            val accept = (item.index >= 0 || item.total <= slowest) &&
                states.add(stateKey(motion)) &&
                blocks.addTo(blockKey(motion), 1) < perBlock &&
                areas.addTo(areaKey(item), 1) < perArea
            if (accept) {
                kept.add(item)
                if (kept.size >= width) break
            }
        }
        return kept
    }

    private fun stateKey(motion: PlayerMotion): Long {
        var h = HASH_SEED
        h = mix(h, Mth.floor(motion.x * 10))
        h = mix(h, Mth.floor(motion.y * 16))
        h = mix(h, Mth.floor(motion.z * 10))
        h = mix(h, Mth.floor(motion.deltaX * 33))
        return mix(h, Mth.floor(motion.deltaZ * 33))
    }

    private fun mix(hash: Long, value: Int): Long {
        val mixed = (hash xor value.toLong()) * HASH_MULT
        return mixed xor (mixed ushr 27)
    }

    private fun blockKey(motion: PlayerMotion): Long {
        val fy = Mth.floor(motion.y + 1.0E-3)
        val fx = if (motion.hasSupport) motion.supportX else Mth.floor(motion.x)
        val fz = if (motion.hasSupport) motion.supportZ else Mth.floor(motion.z)
        return BlockPos.asLong(fx, fy, fz)
    }

    private fun areaKey(landing: Landing): Long {
        val ax = Mth.floor(landing.position.x / AREA).toLong()
        val az = Mth.floor(landing.position.z / AREA).toLong()
        return (ax shl 32) or (az and 0xFFFFFFFFL)
    }

    private companion object {
        const val AREA = 8.0
        const val HASH_SEED = -0x61c8864680b583ebL
        const val HASH_MULT = -0x40a7b892e31b1a47L
    }
}
