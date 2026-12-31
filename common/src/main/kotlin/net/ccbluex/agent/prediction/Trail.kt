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

package net.ccbluex.agent.prediction

import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.math.Vec3
import kotlin.math.abs
import kotlin.math.hypot

/**
 * What one player did in the last [MAX_TICKS] ticks, a [Sample] a tick, oldest first.
 *
 * From LiquidBounce: [AutoBowMotionMetrics.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowMotionMetrics.kt#L27-L194), [AutoBowMotionVelocity.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowMotionVelocity.kt#L38-L154)
 */
internal class Trail {

    private val samples = ArrayDeque<Sample>(MAX_TICKS)

    val size: Int get() = samples.size

    val last: Sample get() = samples.last()

    /**
     * A jump of over three blocks starts anew: a teleport says nothing about how the player moves.
     */
    fun add(sample: Sample) {
        val previous = samples.lastOrNull()
        if (previous != null && previous.pos.distanceToSqr(sample.pos) > TELEPORT_DISTANCE_SQR) {
            samples.clear()
        }
        samples.addLast(sample)
        if (samples.size > MAX_TICKS) {
            samples.removeFirst()
        }
    }

    /**
     * Whether it stays in the air at one height, so it flies.
     *
     * From LiquidBounce: [AutoBowMotionHistory.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowMotionHistory.kt#L160-L177)
     */
    val isHovering: Boolean
        get() {
            if (size < HOVER_TICKS) {
                return false
            }
            var lowest = Double.POSITIVE_INFINITY
            var highest = Double.NEGATIVE_INFINITY
            for (i in size - HOVER_TICKS until size) {
                val sample = samples[i]
                if (sample.onGround) {
                    return false
                }
                lowest = minOf(lowest, sample.pos.y)
                highest = maxOf(highest, sample.pos.y)
            }
            return highest - lowest < 0.5
        }

    /**
     * Whether the last position is news at [tick]: just sent, or the same for so long that the player stands there.
     *
     * From LiquidBounce: [AutoBowMotionHistory.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowMotionHistory.kt#L179-L197)
     */
    fun isFresh(tick: Int): Boolean {
        if (size < 2 || !isSamePlace(size - 2)) {
            return true
        }
        var staleTicks = 0
        for (i in size - 2 downTo maxOf(0, size - 6)) {
            if (!isSamePlace(i)) {
                break
            }
            staleTicks = tick - samples[i].tick
        }
        return staleTicks >= 4
    }

    private fun isSamePlace(index: Int) = last.pos.distanceToSqr(samples[index].pos) <= SAME_PLACE_SQR

    /**
     * The samples that brought a new position, the oldest one looked at included.
     */
    fun changes(): List<Sample> {
        val start = maxOf(0, size - 120)
        val changes = ArrayList<Sample>(64)
        var latest = samples[start]
        changes.add(latest)
        for (i in start + 1 until size) {
            val sample = samples[i]
            if (sample.pos.distanceToSqr(latest.pos) > SAME_PLACE_SQR) {
                changes.add(sample)
                latest = sample
            }
        }
        return changes
    }

    /**
     * Degrees the view turns a tick, by the last two and the last four ticks alike.
     */
    val turnRate: Double get() = 0.5 * turnRate(4) + 0.5 * turnRate(2)

    /**
     * Degrees between the view now and four ticks ago.
     */
    val recentTurn: Double get() = abs(turnSince(back(4)))

    private fun turnRate(ticks: Int): Double {
        val from = back(ticks)
        return turnSince(from) / maxOf(1, last.tick - from.tick)
    }

    private fun turnSince(from: Sample): Double = Mth.wrapDegrees(last.yRot - from.yRot).toDouble()

    private fun back(ticks: Int): Sample = samples[maxOf(0, size - 1 - ticks)]

    /**
     * The movement a tick over the last ten ticks, null in a shorter trail.
     */
    fun averageVelocity(): Vec3? {
        if (size < 11) {
            return null
        }
        val first = back(10)
        val ticks = maxOf(1, last.tick - first.tick)
        return Vec3((last.pos.x - first.pos.x) / ticks, 0.0, (last.pos.z - first.pos.z) / ticks)
    }

    /**
     * The movement a tick over the last three ticks, none after a gap or a jump no player makes.
     */
    fun recentVelocity(): Vec3 {
        val first = back(3)
        val ticks = last.tick - first.tick
        if (ticks !in 1..6) {
            return Vec3.ZERO
        }
        val velocity = Vec3((last.pos.x - first.pos.x) / ticks, 0.0, (last.pos.z - first.pos.z) / ticks)
        return if (hypot(velocity.x, velocity.z) < 0.7) velocity else Vec3.ZERO
    }

    /**
     * Blocks a tick it gains in height over the last eleven ticks.
     */
    fun climbRate(): Double {
        if (size < 12) {
            return 0.0
        }
        val first = back(11)
        return (last.pos.y - first.pos.y) / maxOf(1, last.tick - first.tick)
    }

    /**
     * Blocks between the height now and four ticks ago.
     */
    fun recentRise(): Double = abs(last.pos.y - back(4).pos.y)

    /**
     * The middle of where it was in the last [ticks], with no height.
     */
    fun center(ticks: Int): Vec3 {
        val count = minOf(size, ticks)
        var x = 0.0
        var z = 0.0
        for (i in size - count until size) {
            x += samples[i].pos.x
            z += samples[i].pos.z
        }
        return Vec3(x / count, 0.0, z / count)
    }

    /**
     * The radius of the area it stayed in for the last 40 ticks, [UNCONFINED] in a short trail.
     */
    fun confinement(): Double {
        if (size < 25) {
            return UNCONFINED
        }
        val count = minOf(size, 40)
        val center = center(count)
        var farthest = 0.0
        for (i in size - count until size) {
            val pos = samples[i].pos
            farthest = maxOf(farthest, hypot(pos.x - center.x, pos.z - center.z))
        }
        return farthest
    }

    /**
     * The share of the last 40 ticks it was off the ground.
     */
    fun airShare(): Double {
        val count = minOf(size, 40)
        var inAir = 0
        for (i in size - count until size) {
            if (!samples[i].onGround) {
                inAir++
            }
        }
        return inAir.toDouble() / count
    }

    /**
     * How far it got in the last ten ticks for the way it went: 1 straight ahead, 0 back where it was.
     */
    fun straightness(): Double {
        if (size < 11) {
            return 1.0
        }
        val start = size - 11
        var way = 0.0
        for (i in start + 1 until size) {
            val from = samples[i - 1].pos
            val to = samples[i].pos
            way += hypot(to.x - from.x, to.z - from.z)
        }
        if (way <= 0.3) {
            return 1.0
        }
        val from = samples[start].pos
        val to = last.pos
        return (hypot(to.x - from.x, to.z - from.z) / way).coerceIn(0.0, 1.0)
    }

    fun persistence(): Persistence {
        val start = maxOf(0, size - 100)
        val count = (size - 1 - start) / 2 + 1
        if (size < 20 || count < 9) {
            return Persistence.UNKNOWN
        }
        var kept = 0.0
        var expected = 0.0
        for (i in 1 until count - Persistence.TICKS / 2) {
            val previous = samples[start + (i - 1) * 2].pos
            val current = samples[start + i * 2].pos
            val later = samples[start + i * 2 + Persistence.TICKS].pos
            val vx = (current.x - previous.x) * 0.5
            val vz = (current.z - previous.z) * 0.5
            val dx = later.x - current.x
            val dz = later.z - current.z
            if (hypot(vx, vz) !in 0.10..0.65 || hypot(dx, dz) > 10.0) {
                continue
            }
            val straightX = vx * Persistence.TICKS
            val straightZ = vz * Persistence.TICKS
            kept += dx * straightX + dz * straightZ
            expected += straightX * straightX + straightZ * straightZ
        }
        return Persistence(kept, expected)
    }

    /**
     * Ticks it has stood still.
     */
    fun stillTicks(): Int {
        var still = 0
        for (i in size - 2 downTo maxOf(0, size - 45)) {
            val sample = samples[i]
            val moved = hypot(sample.pos.x - last.pos.x, sample.pos.z - last.pos.z)
            if (moved > 0.03 || abs(sample.pos.y - last.pos.y) > 0.05) {
                break
            }
            still = last.tick - sample.tick
        }
        return still
    }

    /**
     * How often it jumped in the last 36 ticks.
     */
    fun jumps(): Int {
        if (size < 16) {
            return 0
        }
        var jumps = 0
        for (i in maxOf(2, size - 36) until size) {
            val rise = samples[i].pos.y - samples[i - 1].pos.y
            val riseBefore = samples[i - 1].pos.y - samples[i - 2].pos.y
            if (rise > 0.22 && riseBefore <= 0.06) {
                jumps++
            }
        }
        return jumps
    }

    companion object {
        const val UNCONFINED = 99.0
        private const val MAX_TICKS = 140
        private const val HOVER_TICKS = 15
        private const val TELEPORT_DISTANCE_SQR = 9.0
        private const val SAME_PLACE_SQR = 1.0E-10

        /**
         * How often it turned around within the last ten of [changes].
         */
        fun reversals(changes: List<Sample>): Int {
            if (changes.size < 5) {
                return 0
            }
            var previousX = 0.0
            var previousZ = 0.0
            var reversals = 0
            for (i in maxOf(1, changes.size - 10) until changes.size) {
                val dx = changes[i].pos.x - changes[i - 1].pos.x
                val dz = changes[i].pos.z - changes[i - 1].pos.z
                if (hypot(dx, dz) > 0.06) {
                    if (hypot(previousX, previousZ) > 0.06 && dx * previousX + dz * previousZ < 0.0) {
                        reversals++
                    }
                    previousX = dx
                    previousZ = dz
                }
            }
            return reversals
        }
    }
}

/**
 * How far a player keeps going the way it goes: over all [TICKS] ticks of its trail, the way it [kept] against the way
 * [expected] had it gone on straight, as the two sums of a least squares fit.
 *
 * From LiquidBounce: [AutoBowMotionMetrics.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowMotionMetrics.kt#L103-L134)
 */
internal class Persistence(val kept: Double, val expected: Double) {
    companion object {
        const val TICKS = 12
        val UNKNOWN = Persistence(0.0, 0.0)
    }
}
