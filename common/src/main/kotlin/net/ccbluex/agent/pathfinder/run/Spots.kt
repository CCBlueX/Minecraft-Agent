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

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.terrain.Terrain
import net.ccbluex.agent.simulation.PlayerMotion
import net.ccbluex.agent.simulation.isBubbleColumnBlock
import net.ccbluex.agent.simulation.isBubbleColumnDragDown
import net.ccbluex.agent.world.block.BlockKind
import net.ccbluex.agent.world.block.BlockState
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.block.Fluids
import net.ccbluex.agent.world.entity.Entity.Companion.DELTA_AFFECTED_BY_BLOCKS_BELOW_0_2
import net.ccbluex.agent.world.entity.Entity.Companion.DELTA_AFFECTED_BY_BLOCKS_BELOW_0_5
import kotlin.math.abs

/**
 * Lazily builds and caches standable [Spot]s and cushion indices for a [Field].
 *
 * @agent claude-opus-5-6
 * @agent gemini-4-neon
 */
internal class Spots(
    private val terrain: Terrain,
    private val clearance: Clearance,
    private val canClimb: Boolean,
    private val canSwim: Boolean,
) {

    private val spots = Long2ObjectOpenHashMap<Spot>()
    val cushions = Cushions()

    fun reset() {
        spots.values.forEach { if (it !== NONE) it.reset() }
    }

    /**
     * The spot a flight passes at [x] [y] [z], where nothing is to stand on; null where a player does not fit.
     *
     * @agent claude-opus-5-6
     */
    fun inAir(x: Int, y: Int, z: Int): Spot? {
        if (!terrain.isPassable(x, y, z) || !terrain.isPassable(x, y + 1, z)) {
            return null
        }
        return Spot(x, y, z, y.toDouble(), Flights.OPEN, PlayerMotion.PLAIN_FRICTION, speedFactor = 1f)
            .also { spots.put(BlockPos.asLong(x, y, z), it) }
    }

    /**
     * The spot at [x] [y] [z] if it was asked for [at] before, on any thread.
     */
    fun known(x: Int, y: Int, z: Int): Spot? = spots.get(BlockPos.asLong(x, y, z)).takeUnless { it === NONE }

    fun at(x: Int, y: Int, z: Int): Spot? {
        val key = BlockPos.asLong(x, y, z)
        val spot = spots.get(key) ?: create(x, y, z).also { spots.put(key, it) }
        return spot.takeUnless { it === NONE }
    }

    private fun create(x: Int, y: Int, z: Int): Spot {
        val at = terrain.state(x, y, z)
        return if (at.isAir && terrain.state(x, y - 1, z).isAir) overhangLedge(x, y, z) else create(x, y, z, at)
    }

    /**
     * The spot at [feet], or the one a step up or down of it, as on the lower half of a stair.
     */
    fun around(feet: BlockPos): Spot? = around(feet, ::at)

    private inline fun around(feet: BlockPos, spotAt: (x: Int, y: Int, z: Int) -> Spot?): Spot? =
        spotAt(feet.x, feet.y, feet.z) ?: spotAt(feet.x, feet.y + 1, feet.z) ?: spotAt(feet.x, feet.y - 1, feet.z)

    /**
     * The spot a run landed on as [motion] tells, null where no way goes on.
     */
    fun of(motion: PlayerMotion): Spot? =
        (under(motion) ?: around(motion.blockPosition, ::known))?.takeIf { it.left < Float.MAX_VALUE }

    private fun under(motion: PlayerMotion): Spot? {
        val reach = PlayerMotion.HALF_WIDTH - TOLERANCE
        val y = Mth.floor(motion.y + TOLERANCE)
        var nearest: Spot? = null
        var distance = Double.MAX_VALUE
        for (x in Mth.floor(motion.x - reach)..Mth.floor(motion.x + reach)) {
            for (z in Mth.floor(motion.z - reach)..Mth.floor(motion.z + reach)) {
                val spot = known(x, y, z)?.takeIf { abs(it.top - motion.y) < TOLERANCE } ?: continue
                val away = Mth.lengthSquared(spot.centerX - motion.x, spot.centerZ - motion.z)
                if (away < distance) {
                    nearest = spot
                    distance = away
                }
            }
        }
        return nearest
    }

    private fun create(x: Int, y: Int, z: Int, at: BlockState): Spot {
        val climbable = canClimb && terrain.isClimbable(x, y, z)
        val water = canSwim && at.fluidState.type.isSame(Fluids.WATER)
        val bubbleUp = water && isBubbleColumnBlock(at.block) && !terrain.isBubbleColumnDragDown(x, y, z, at)
        val surfaceWater = water && terrain.state(x, y + 1, z).fluidState.isEmpty
        val allowedWater = water && (surfaceWater || bubbleUp || hasWaterCeiling(x, y, z))
        val magma = canSwim && !water && at.fluidState.isEmpty &&
            terrain.state(x, y - 1, z).block === Blocks.MAGMA_BLOCK
        val top = standTop(
            x = x, y = y, z = z, at = at, climbable = climbable, allowedWater = allowedWater, magma = magma,
        )
        if (top.isNaN()) return if (!water && at.fluidState.isEmpty) overhangLedge(x, y, z) else NONE
        val flags = packFlags(
            climbable = climbable, water = water, surfaceWater = surfaceWater, bubbleUp = bubbleUp, magma = magma,
        )
        return buildSpot(x = x, y = y, z = z, at = at, top = top, flags = flags, anchor = null)
    }

    private class Anchor(val supportX: Int, val supportZ: Int, val centerX: Double, val centerZ: Double)

    private fun overhangLedge(x: Int, y: Int, z: Int): Spot {
        if (!terrain.isKnown(x, y, z) || terrain.isHazard(x, y, z)) return NONE
        for (i in 0 until 4) {
            val spot = overhangFrom(x = x, y = y, z = z, dx = CARDINAL_DX[i], dz = CARDINAL_DZ[i])
            if (spot !== NONE) return spot
        }
        return NONE
    }

    private fun overhangFrom(x: Int, y: Int, z: Int, dx: Int, dz: Int): Spot {
        val nx = x + dx
        val nz = z + dz
        val above = terrain.state(nx, y, nz)
        if (above.isAir || above.isCollisionShapeFullBlock(terrain.level, BlockPos(nx, y, nz))) return NONE
        val below = terrain.state(nx, y - 1, nz)
        if (below.isAir || Terrain.isHazard(below) || !terrain.standHeight(nx, y, nz).isNaN()) return NONE
        val shape = terrain.shape(nx, y - 1, nz)
        if (shape.isEmpty) return NONE
        val top = (y - 1) + shape.max(Direction.Axis.Y)
        if (top < y - 0.1 || top > y + 0.5) return NONE
        val cx = x + 0.5 + dx * OVERHANG_SHIFT
        val cz = z + 0.5 + dz * OVERHANG_SHIFT
        if (!terrain.isClear(terrain.box(cx, top, cz)) || !terrain.isSupported(Vec3(cx, top, cz))) return NONE
        return buildSpot(
            x = x, y = y, z = z, at = terrain.state(x, y, z), top = top, flags = 0,
            anchor = Anchor(nx, nz, cx, cz),
        )
    }

    private fun packFlags(
        climbable: Boolean,
        water: Boolean,
        surfaceWater: Boolean,
        bubbleUp: Boolean,
        magma: Boolean,
    ): Int = (if (climbable) 1 else 0) or
        (if (water) 2 else 0) or
        (if (surfaceWater) 4 else 0) or
        (if (bubbleUp) 8 else 0) or
        (if (magma) 16 else 0)

    private fun buildSpot(
        x: Int,
        y: Int,
        z: Int,
        at: BlockState,
        top: Double,
        flags: Int,
        anchor: Anchor?,
    ): Spot {
        val climbable = (flags and 1) != 0
        val water = (flags and 2) != 0
        val surfaceWater = (flags and 4) != 0
        val bubbleUp = (flags and 8) != 0
        val magma = (flags and 16) != 0
        val supportX = anchor?.supportX ?: x
        val supportZ = anchor?.supportZ ?: z
        val belowY = Mth.floor(top - DELTA_AFFECTED_BY_BLOCKS_BELOW_0_5)
        val below = terrain.state(supportX, belowY, supportZ).block
        val legacy = terrain.state(supportX, Mth.floor(top - DELTA_AFFECTED_BY_BLOCKS_BELOW_0_2), supportZ).block
        val speed = minOf(
            at.block.speedFactor,
            if (water) WATER_SPEED_FACTOR else below.speedFactor,
            if (climbable) CLIMB_SPEED_FACTOR else 1f,
            if (magma) MAGMA_SNEAK_SPEED else 1f,
        )
        val fallScale = if (climbable || water || legacy.`is`(BlockKind.SLIME)) {
            0f
        } else {
            1f - legacy.fallDistanceReduction
        }
        val room = clearance.room(x, y, z, top + PlayerMotion.HEIGHT)
        val launchFriction = launchFriction(x = x, y = y, belowY = belowY, z = z, friction = below.friction)
        val canIceBoost = launchFriction > PlayerMotion.PLAIN_FRICTION && hasIceHeadhitter(x, y, z, top, room)
        val spot = Spot(
            x = x, y = y, z = z, top = top, room = room, friction = below.friction, speedFactor = speed,
            bounce = legacy.bounceRestitution, fallScale = fallScale, isClimbable = climbable,
            isWater = water, isSurfaceWater = surfaceWater, isBubbleUp = bubbleUp, isMagma = magma,
            launchFriction = launchFriction, canIceBoost = canIceBoost,
            centerX = anchor?.centerX ?: (x + 0.5), centerZ = anchor?.centerZ ?: (z + 0.5),
        )
        if (fallScale < 1f && (!water || surfaceWater)) cushions.register(spot)
        return spot
    }

    private fun hasWaterCeiling(x: Int, y: Int, z: Int): Boolean {
        val aboveTwo = terrain.state(x, y + 2, z)
        return !aboveTwo.isAir && aboveTwo.fluidState.isEmpty
    }

    private fun standTop(
        x: Int,
        y: Int,
        z: Int,
        at: BlockState,
        climbable: Boolean,
        allowedWater: Boolean,
        magma: Boolean,
    ): Double {
        if (!allowedWater && !at.fluidState.isEmpty) return Double.NaN
        val top = terrain.standHeight(x, y, z)
        if (!top.isNaN()) return top
        val clearSpecial = (climbable || allowedWater || magma) &&
            terrain.isClear(terrain.box(x + 0.5, y.toDouble(), z + 0.5))
        return if (clearSpecial) y.toDouble() else Double.NaN
    }

    private fun hasIceHeadhitter(x: Int, y: Int, z: Int, top: Double, room: Double): Boolean {
        if (room < HEADHITTER_ROOM) return true
        val belowY = Mth.floor(top - DELTA_AFFECTED_BY_BLOCKS_BELOW_0_5)
        for (dx in -1..1) {
            for (dz in -1..1) {
                if (dx == 0 && dz == 0) continue
                val nx = x + dx
                val nz = z + dz
                if (terrain.state(nx, belowY, nz).block.friction > PlayerMotion.PLAIN_FRICTION &&
                    terrain.isPassable(nx, y, nz) &&
                    terrain.isPassable(nx, y + 1, nz) &&
                    clearance.room(nx, y, nz, top + PlayerMotion.HEIGHT) < HEADHITTER_ROOM
                ) {
                    return true
                }
            }
        }
        return false
    }

    private fun launchFriction(x: Int, y: Int, belowY: Int, z: Int, friction: Float): Float {
        var best = friction
        if (best > PlayerMotion.PLAIN_FRICTION) return best
        for (i in 0 until 4) {
            val nx = x + CARDINAL_DX[i]
            val nz = z + CARDINAL_DZ[i]
            val nf = terrain.state(nx, belowY, nz).block.friction
            if (nf > best && terrain.isPassable(nx, y, nz) && terrain.isPassable(nx, y + 1, nz)) {
                best = nf
            }
        }
        return best
    }

    private companion object {
        const val CLIMB_SPEED_FACTOR = 0.42f
        const val WATER_SPEED_FACTOR = 0.30f
        const val MAGMA_SNEAK_SPEED = 0.30f
        const val HEADHITTER_ROOM = 0.55
        const val OVERHANG_SHIFT = 0.25
        const val TOLERANCE = 1.0E-4
        val CARDINAL_DX = intArrayOf(1, -1, 0, 0)
        val CARDINAL_DZ = intArrayOf(0, 0, 1, -1)
        val NONE = Spot(
            x = 0, y = 0, z = 0, top = Double.NaN, room = Double.NaN, friction = 0f, speedFactor = 1f,
        )
    }
}
