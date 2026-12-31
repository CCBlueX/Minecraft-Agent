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

package net.ccbluex.agent.skills.shoot

import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.math.angleTo
import java.util.UUID

/**
 * When to let go of a drawn bow: once the view hits likely enough and the aim is steady, for one that keeps changing is
 * a guess.
 *
 * From LiquidBounce: [AutoBowShotGate.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowShotGate.kt#L31-L208), [AutoBowAiShotGate.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowAiShotGate.kt#L31-L203)
 */
internal class Release {

    /**
     * The [rotation] found [ahead] ticks earlier for an arrow that leaves at [tick].
     */
    private class Expected(val target: UUID, val tick: Int, val ahead: Int, val rotation: ViewRotation)

    private val expected = ArrayDeque<Expected>()

    /**
     * Remembers the [rotation] an arrow at the player [target] needs [ahead] ticks after [tick].
     */
    fun expect(target: UUID, tick: Int, ahead: Int, rotation: ViewRotation) {
        expected.removeAll { it.tick < tick || it.target == target && it.ahead == ahead && it.tick == tick + ahead }
        expected.addLast(Expected(target, tick + ahead, ahead, rotation))
    }

    fun clear() {
        expected.clear()
    }

    /**
     * Whether an arrow along [view] may leave at [tick] when the player [target] needs [aim]. The bow is drawn
     * [overdrawnTicks] longer than wanted, and each makes this less strict.
     */
    fun isDue(target: UUID, tick: Int, aim: Aim, view: ViewRotation, overdrawnTicks: Int): Boolean =
        aim.along(view).hitChance >= requiredHitChance(aim.distance, overdrawnTicks) &&
            isSteady(target, tick, aim, view, overdrawnTicks)

    /**
     * As [isDue], however unlikely the hit; still not while a block is in or close to its way.
     */
    fun isSteady(target: UUID, tick: Int, aim: Aim, view: ViewRotation, overdrawnTicks: Int): Boolean {
        val shot = aim.along(view)
        val odds = aim.odds
        val distance = aim.distance
        val limit = angleLimit(distance, overdrawnTicks, shot.hitChance)
        val patience = when {
            distance >= 14.0 -> 2
            odds.hasMixture && shot.hitChance >= 0.72 -> 0
            else -> 1
        }
        return degreesBetween(view, aim.rotation) <= limit &&
            (expected(target, tick, ahead = 2)?.let { degreesBetween(it, aim.rotation) <= limit }
                ?: (overdrawnTicks >= patience)) &&
            isLastAimClose(expected(target, tick, ahead = 1), aim.rotation, distance, overdrawnTicks) &&
            aim.launch.clearance(shot.flight, below = 0.08) >= Launch.WIDE &&
            (odds.isStanding || overdrawnTicks >= 6 || odds.visibleShare(aim.launch, aim.flight) >= 0.35)
    }

    private fun expected(target: UUID, tick: Int, ahead: Int): ViewRotation? =
        expected.firstOrNull { it.target == target && it.tick == tick && it.ahead == ahead }?.rotation

    private fun isLastAimClose(last: ViewRotation?, aim: ViewRotation, distance: Double, overdrawnTicks: Int): Boolean {
        if (last == null || overdrawnTicks >= 3 || distance < 12.0) {
            return true
        }
        return degreesBetween(last, aim) <=
            maxOf(0.42, Math.toDegrees(0.36 / maxOf(distance, 6.0)) + 0.20 * overdrawnTicks)
    }

    /**
     * How many degrees the view may be off.
     */
    private fun angleLimit(distance: Double, overdrawnTicks: Int, hitChance: Double): Double {
        val limit = maxOf(0.26, Math.toDegrees(0.21 / maxOf(distance, 5.0))) * (if (hitChance >= 0.74) 1.30 else 1.0)
        val highest = minOf(
            if (distance < 15.0) 0.88 else 0.92,
            maxOf(0.40, Math.toDegrees(0.42 / maxOf(distance, 5.0))),
        )
        return minOf(highest, limit + 0.095 * minOf(overdrawnTicks, 12))
    }

    private fun degreesBetween(first: ViewRotation, second: ViewRotation): Double =
        Math.toDegrees(first.viewVector.angleTo(second.viewVector))

    companion object {
        /**
         * How likely an arrow has to hit a player [distance] blocks away to be worth it, with the bow drawn
         * [overdrawnTicks] longer than wanted.
         *
         * From LiquidBounce: [AutoBowMotionBayes.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowMotionBayes.kt#L212-L231)
         */
        fun requiredHitChance(distance: Double, overdrawnTicks: Int): Double {
            val wanted = when {
                distance >= 45.0 -> 0.72
                distance >= 38.0 -> 0.56
                distance >= 25.0 -> 0.46
                distance >= 16.0 -> 0.38
                distance >= 8.0 -> 0.42
                else -> return 0.0
            }
            val lowest = when {
                distance >= 45.0 -> 0.62
                distance >= 38.0 -> 0.44
                else -> 0.30
            }
            return if (overdrawnTicks < 10) maxOf(lowest, wanted - 0.020 * overdrawnTicks) else lowest
        }
    }
}
