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

package net.ccbluex.agent.simulation

import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.simulation.PlayerMotion.Companion.HALF_WIDTH
import kotlin.math.abs

private const val SUPPORT_EPSILON = 1.0E-6

/**
 * Entity.mainSupportingBlockPos as plain coordinates: the block the feet stand on, valid while [exists].
 *
 * From LiquidBounce: [PlayerMotion.kt](https://github.com/CCBlueX/LiquidBounce/blob/fcbd131fe5a86aa31cb999a75abf563b4c35bf7e/src/main/kotlin/net/ccbluex/liquidbounce/utils/entity/PlayerMotion.kt#L443-L471)
 *
 * @agent claude-opus-5-5
 */
internal class Support {
    var x = 0
        private set
    var y = 0
        private set
    var z = 0
        private set
    var exists = false
        private set

    fun set(x: Int, y: Int, z: Int) {
        this.x = x
        this.y = y
        this.z = z
        exists = true
    }

    fun clear() {
        exists = false
    }

    /**
     * Whether the block is below any part of a player at [feetX] [feetZ].
     *
     * @agent claude-opus-5-6
     */
    fun isUnder(feetX: Double, feetZ: Double): Boolean =
        abs(x + 0.5 - feetX) < 0.5 + HALF_WIDTH && abs(z + 0.5 - feetZ) < 0.5 + HALF_WIDTH

    fun copyFrom(other: Support) {
        x = other.x
        y = other.y
        z = other.z
        exists = other.exists
    }

    /**
     * Entity.checkSupportingBlock: the block right below feet at [feetX] [feetY] [feetZ] closest to them, looked for
     * [backX] [backZ] back.
     *
     * @agent claude-opus-5-6
     * @agent gemini-4-neon
     */
    fun find(colliders: BlockColliders, feetX: Double, feetY: Double, feetZ: Double, backX: Double, backZ: Double) {
        val minX = feetX - backX - HALF_WIDTH
        val minY = feetY - SUPPORT_EPSILON
        val minZ = feetZ - backZ - HALF_WIDTH
        val maxX = minX + 2 * HALF_WIDTH
        val maxZ = minZ + 2 * HALF_WIDTH
        var best = Double.MAX_VALUE
        var probeSet = false
        exists = false
        colliders.forEachIn(minX, minY, minZ, maxX, feetY, maxZ) { x, y, z, fullCube ->
            val distance = Mth.lengthSquared(x + 0.5 - feetX, y + 0.5 - feetY, z + 0.5 - feetZ)
            if (distance < best) {
                val hits = if (fullCube) {
                    x < maxX && x + 1 > minX && y < feetY && y + 1 > minY && z < maxZ && z + 1 > minZ
                } else {
                    if (!probeSet) {
                        colliders.setProbe(
                            minX = minX, minY = minY, minZ = minZ, maxX = maxX, maxY = feetY, maxZ = maxZ,
                        )
                        probeSet = true
                    }
                    colliders.intersectsProbe(x, y, z)
                }
                if (hits) {
                    best = distance
                    set(x, y, z)
                }
            }
        }
    }
}
