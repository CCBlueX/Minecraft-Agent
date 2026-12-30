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

import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.pathfinder.run.Dual.MotionStep
import net.ccbluex.agent.pathfinder.run.Schedule.Plan
import net.ccbluex.agent.simulation.PlayerMotion
import net.ccbluex.agent.world.entity.Entity.Companion.DELTA_AFFECTED_BY_BLOCKS_BELOW_0_5
import net.ccbluex.agent.world.entity.LivingEntity.Companion.BASE_HORIZONTAL_AIR_DRAG
import kotlin.math.abs

/**
 * Fixed or edited vertical beat schedule linearized for [Dual] and [CurveFit], supporting tick drops, downward
 * jump-to-drop replacements, and two-hop merges.
 *
 * @agent gemini-4-neon
 */
internal class BeatPlan(
    val winStart: Int,
    val steps: Array<MotionStep>,
    val beatY: DoubleArray,
    val guideX: DoubleArray,
    val guideZ: DoubleArray,
    val sides: IntArray,
    private val flags: ByteArray,
) {
    val ticks: Int get() = steps.size

    fun isGround(t: Int): Boolean = (flags[t].toInt() and FLAG_GROUND) != 0

    fun isCeiling(t: Int): Boolean = (flags[t].toInt() and FLAG_CEILING) != 0

    fun isJump(t: Int): Boolean = (flags[t].toInt() and FLAG_JUMP) != 0

    private class Builder(private val course: Course, private val winStart: Int, count: Int) {
        private val prefersStrafe = course.start.prefersStrafe
        private val walkingSpeed = course.start.motion.traits.walkingSpeed * SPRINT_FACTOR
        private val steps = ArrayList<MotionStep>(count)
        private val beatY = DoubleArray(count + 1)
        private val guideX = DoubleArray(count + 1)
        private val guideZ = DoubleArray(count + 1)
        private val sides = IntArray(count)
        private val flags = ByteArray(count + 1)
        private var k = 0

        fun initStart(s0: PlayerMotion) {
            beatY[0] = s0.y
            guideX[0] = s0.x
            guideZ[0] = s0.z
            if (s0.onGround) flags[0] = (flags[0].toInt() or FLAG_GROUND).toByte()
        }

        fun appendOriginal(plan: Plan, t: Int): Boolean {
            val before = plan.snaps[t].motion
            val after = plan.snaps[t + 1].motion
            if (isSpecial(before, after, plan.sneaks[t])) return false
            val jump = plan.jumps[t] && before.onGround && !after.onGround && after.y > before.y + 0.1
            steps.add(linearStep(before, after, jump))
            if (jump) flags[k] = (flags[k].toInt() or FLAG_JUMP).toByte()
            sides[k] = if (plan.sides[t] != 0) plan.sides[t] else if (prefersStrafe) 1 else 0
            beatY[k + 1] = after.y
            guideX[k + 1] = after.x
            guideZ[k + 1] = after.z
            var nextFlags = if (after.onGround) FLAG_GROUND else 0
            if (!after.onGround && before.deltaY > 0.05 && after.deltaY <= 0.0) nextFlags = nextFlags or FLAG_CEILING
            flags[k + 1] = nextFlags.toByte()
            k++
            return true
        }

        fun appendSynthetic(
            plan: Plan,
            fromTick: Int,
            toTick: Int,
            groundRun: Int,
            wantJump: Boolean,
            flight: DoubleArray,
        ) {
            val newSpan = groundRun + flight.size
            val oldSpan = toTick - fromTick
            val startM = plan.snaps[fromTick].motion
            val side = defaultSide(plan.sides[fromTick])
            val strafe = if (prefersStrafe) 1.0 else PlayerMotion.INPUT_FRICTION.toDouble()
            val airStep = MotionStep(PlayerMotion.SPRINT_AIR_SPEED * strafe, BASE_HORIZONTAL_AIR_DRAG.toDouble())
            val groundStep = linearStep(startM, startM, jump = false)
            val jumpStep = linearStep(startM, startM, jump = true)
            for (i in 0 until newSpan) {
                val isGround = i < groundRun
                val isJump = i == groundRun && wantJump
                val step = when {
                    isJump -> jumpStep
                    isGround -> groundStep
                    else -> airStep
                }
                val y = if (isGround) startM.y else flight[i - groundRun]
                appendSyntheticTick(
                    step = step, side = side, y = y,
                    isJump = isJump, isGroundEnd = isGround || i == newSpan - 1,
                )
                val frac = (i + 1).toDouble() / newSpan * oldSpan
                setGuideAt(plan = plan, fromTick = fromTick, toTick = toTick, frac = frac)
                k++
            }
        }

        private fun defaultSide(saved: Int): Int = when {
            saved != 0 -> saved
            prefersStrafe -> 1
            else -> 0
        }

        private fun appendSyntheticTick(
            step: MotionStep,
            side: Int,
            y: Double,
            isJump: Boolean,
            isGroundEnd: Boolean,
        ) {
            steps.add(step)
            if (isJump) flags[k] = (flags[k].toInt() or FLAG_JUMP).toByte()
            sides[k] = side
            beatY[k + 1] = y
            flags[k + 1] = (if (isGroundEnd) FLAG_GROUND else 0).toByte()
        }

        private fun setGuideAt(plan: Plan, fromTick: Int, toTick: Int, frac: Double) {
            val lo = minOf(fromTick + frac.toInt(), toTick - 1)
            val part = frac - (lo - fromTick)
            val a = plan.snaps[lo].motion
            val b = plan.snaps[lo + 1].motion
            guideX[k + 1] = a.x + (b.x - a.x) * part
            guideZ[k + 1] = a.z + (b.z - a.z) * part
        }

        fun build(): BeatPlan? = if (!course.isOuterGoalY(beatY[k])) {
            null
        } else {
            BeatPlan(
                winStart = winStart, steps = steps.toTypedArray(), beatY = beatY, guideX = guideX,
                guideZ = guideZ, sides = sides, flags = flags,
            )
        }

        private fun linearStep(before: PlayerMotion, after: PlayerMotion, jump: Boolean): MotionStep {
            val terrain = course.terrain
            val onGround = before.onGround
            val bx = if (before.hasSupport) before.supportX else Mth.floor(before.x)
            val bz = if (before.hasSupport) before.supportZ else Mth.floor(before.z)
            val below = terrain.state(bx, Mth.floor(before.y - DELTA_AFFECTED_BY_BLOCKS_BELOW_0_5), bz).block
            val ax = if (after.hasSupport) after.supportX else Mth.floor(after.x)
            val az = if (after.hasSupport) after.supportZ else Mth.floor(after.z)
            val afterHere = terrain.state(Mth.floor(after.x), Mth.floor(after.y), Mth.floor(after.z)).block
            val afterBelow = terrain.state(ax, Mth.floor(after.y - DELTA_AFFECTED_BY_BLOCKS_BELOW_0_5), az).block
            val friction = if (onGround) below.friction.toDouble() else 1.0
            val speedFactor = minOf(afterHere.speedFactor, afterBelow.speedFactor).toDouble()
            val strafeMult = if (prefersStrafe && !jump) 1.0 else PlayerMotion.INPUT_FRICTION.toDouble()
            val grip = if (friction > 0.6) GROUND_FACTOR / (friction * friction * friction) else 1.0
            val push = when {
                jump -> PlayerMotion.SPRINT_JUMP_BOOST + walkingSpeed * grip * PlayerMotion.INPUT_FRICTION
                onGround -> walkingSpeed * grip * strafeMult
                else -> PlayerMotion.SPRINT_AIR_SPEED * strafeMult
            }
            return MotionStep(push = push, kept = friction * BASE_HORIZONTAL_AIR_DRAG * speedFactor)
        }
    }

    companion object {
        private const val FLAG_GROUND = 1
        private const val FLAG_CEILING = 2
        private const val FLAG_JUMP = 4
        private const val SPRINT_FACTOR = 1.3
        private const val GROUND_FACTOR = 0.21600002
        private const val MAX_WINDOW = 320

        fun fromPlan(course: Course, plan: Plan, targetOuter: Int, dropTick: Int): BeatPlan? {
            val winStart = maxOf(findPlainWindowStart(plan, targetOuter), targetOuter - MAX_WINDOW)
            val srcEnd = if (dropTick >= 0) minOf(plan.size, targetOuter + 1) else targetOuter
            if (dropTick >= 0 && (dropTick < winStart || dropTick >= srcEnd)) return null
            val count = srcEnd - winStart - if (dropTick >= 0) 1 else 0
            if (count < 3) return null
            val builder = Builder(course, winStart, count)
            builder.initStart(plan.snaps[winStart].motion)
            for (t in winStart until srcEnd) {
                if (t == dropTick) continue
                if (!builder.appendOriginal(plan, t)) return null
            }
            return builder.build()
        }

        fun fromHopEdit(
            course: Course,
            plan: Plan,
            fromTick: Int,
            toTick: Int,
            groundRun: Int,
            wantJump: Boolean,
        ): BeatPlan? {
            val targetOuter = plan.bestOuter
            val winStart = maxOf(findPlainWindowStart(plan, targetOuter), targetOuter - MAX_WINDOW)
            if (fromTick < winStart || toTick > targetOuter || toTick <= fromTick) return null
            val startY = plan.snaps[fromTick].motion.y
            val endY = plan.snaps[toTick].motion.y
            val flight = synthesizeFlight(course, startY, endY, wantJump) ?: return null
            val newSpan = groundRun + flight.size
            val oldSpan = toTick - fromTick
            if (newSpan >= oldSpan || newSpan < 2) return null
            val count = targetOuter - winStart - (oldSpan - newSpan)
            if (count < 3) return null
            val builder = Builder(course, winStart, count)
            builder.initStart(plan.snaps[winStart].motion)
            for (t in winStart until fromTick) if (!builder.appendOriginal(plan, t)) return null
            builder.appendSynthetic(
                plan = plan, fromTick = fromTick, toTick = toTick,
                groundRun = groundRun, wantJump = wantJump, flight = flight,
            )
            for (t in toTick until targetOuter) if (!builder.appendOriginal(plan, t)) return null
            return builder.build()
        }

        private fun synthesizeFlight(course: Course, startY: Double, endY: Double, jumps: Boolean): DoubleArray? {
            val ys = ArrayList<Double>(24)
            var y = startY
            var vy = if (jumps) course.start.motion.traits.jumpPower else PlayerMotion.RESTING.y
            var peak = startY
            for (t in 0 until 32) {
                peak = maxOf(peak, y)
                val nextY = y + vy
                if (vy < 0.0 && y >= endY - 1.0E-5 && nextY <= endY) {
                    if (peak - endY > course.deepestFall) return null
                    ys.add(endY)
                    return ys.toDoubleArray()
                }
                if (vy < 0.0 && y < endY) return null
                ys.add(nextY)
                y = nextY
                vy = (vy - 0.08) * 0.9800000190734863
                if (abs(vy) < 0.003) vy = 0.0
            }
            return null
        }

        private fun isSpecial(before: PlayerMotion, after: PlayerMotion, sneak: Boolean): Boolean =
            before.isInWater || before.isOnClimbable || after.isInWater || after.isOnClimbable || sneak

        private fun findPlainWindowStart(plan: Plan, limit: Int): Int {
            var start = 0
            for (t in 0 until minOf(limit, plan.size)) {
                if (isSpecial(plan.snaps[t].motion, plan.snaps[t + 1].motion, plan.sneaks[t])) start = t + 1
            }
            return start
        }
    }
}
