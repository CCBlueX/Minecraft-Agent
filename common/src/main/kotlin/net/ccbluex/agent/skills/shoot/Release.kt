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
import java.util.UUID

/**
 * From LiquidBounce: [AutoBowShotGate.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowShotGate.kt#L31-L208), [AutoBowAiShotGate.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowAiShotGate.kt#L31-L203)
 */
internal class Release(private val requiredHitChance: RequiredHitChance) {

    private class Expected(val target: UUID, val tick: Int, val ahead: Int, val rotation: ViewRotation)

    private val expected = ArrayDeque<Expected>()

    fun expect(target: UUID, tick: Int, ahead: Int, rotation: ViewRotation) {
        expected.removeAll { it.tick < tick || it.target == target && it.ahead == ahead && it.tick == tick + ahead }
        expected.addLast(Expected(target, tick + ahead, ahead, rotation))
    }

    fun clear() {
        expected.clear()
    }

    fun isDue(target: UUID, tick: Int, aim: Found, view: ViewRotation, overdrawnTicks: Int): Boolean =
        aim.along(view).hitChance >= requiredHitChance.at(aim.distance, overdrawnTicks) &&
            isSteady(target, tick, aim, view, overdrawnTicks)

    /**
     * @agent gemini-4-neon
     */
    fun isSteady(target: UUID, tick: Int, aim: Found, view: ViewRotation, overdrawnTicks: Int): Boolean {
        val shot = aim.along(view)
        val player = aim.target
        val distance = aim.distance
        val limit = angleLimit(distance, overdrawnTicks, shot.hitChance)
        val ticksWithoutAim = when {
            distance >= 14.0 -> 2
            player.hasMixture && shot.hitChance >= 0.72 -> 0
            else -> 1
        }
        return view.degreesTo(aim.rotation) <= limit &&
            (expected(target, tick, ahead = 2)?.let { it.degreesTo(aim.rotation) <= limit }
                ?: (overdrawnTicks >= ticksWithoutAim)) &&
            isLastAimClose(expected(target, tick, ahead = 1), aim.rotation, distance, overdrawnTicks) &&
            aim.launch.clearance(shot.flight) >= Launch.WIDE &&
            (player.isStanding || overdrawnTicks >= 6 || aim.visibleShare >= 0.35)
    }

    private fun expected(target: UUID, tick: Int, ahead: Int): ViewRotation? =
        expected.firstOrNull { it.target == target && it.tick == tick && it.ahead == ahead }?.rotation

    private fun isLastAimClose(last: ViewRotation?, aim: ViewRotation, distance: Double, overdrawnTicks: Int): Boolean {
        if (last == null || overdrawnTicks >= 3 || distance < 12.0) {
            return true
        }
        return last.degreesTo(aim) <=
            maxOf(0.42, Math.toDegrees(0.36 / maxOf(distance, 6.0)) + 0.20 * overdrawnTicks)
    }

    private fun angleLimit(distance: Double, overdrawnTicks: Int, hitChance: Double): Double {
        val limit = maxOf(0.26, Math.toDegrees(0.21 / maxOf(distance, 5.0))) * (if (hitChance >= 0.74) 1.30 else 1.0)
        val highest = minOf(
            if (distance < 15.0) 0.88 else 0.92,
            maxOf(0.40, Math.toDegrees(0.42 / maxOf(distance, 5.0))),
        )
        return minOf(highest, limit + 0.095 * minOf(overdrawnTicks, 12))
    }
}
