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

package net.ccbluex.agent.navigation.walk

import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.yRot
import net.ccbluex.agent.navigation.MovementKeys
import net.ccbluex.agent.navigation.NavigationContext
import net.ccbluex.agent.pathfinder.terrain.Terrain
import net.ccbluex.agent.pathfinder.walk.Step
import kotlin.math.abs

/**
 * Walks steps or sprint-hops over them, also up and down blocks.
 *
 * From LiquidBounce: [Follower.kt](https://github.com/CCBlueX/LiquidBounce/blob/d240e1012aaaca32895a341eab69595685510175/src/main/kotlin/net/ccbluex/liquidbounce/utils/navigation/walk/Follower.kt#L365-L397)
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal class Walking(
    private val context: NavigationContext,
    private val route: FollowerRoute,
    stride: Stride,
) {

    private val player get() = context.body.player
    private val level get() = context.body.level

    private val hops = Hops(context, stride)
    private val overshoot = Overshoot(context)

    val overshoots: Int get() = overshoot.count

    fun clear() {
        hops.clear()
    }

    /**
     * @agent claude-opus-5-5
     * @agent gemini-4-neon
     */
    fun walk(keys: MovementKeys, frameYRot: Float, step: Step): Movement {
        val position = player.position()
        if (player.onGround()) {
            hops.clear()
        } else {
            hops.advanceAir(position, player.deltaMovement) { route.pointAhead(position, HOP_LOOKAHEAD) }
        }
        val shortcut = route.path?.takeIf { step.isPlain && player.onGround() }
            ?.shortcut(route.index, position, Terrain.live(level))
        val forward = overshoot.forwardAim(position, shortcut ?: hops.aim ?: step.feet, step, route::pointAhead)
        val aim = if (player.onGround()) forward else route.aimInAir(forward)
        val hopAim = when {
            aim !== step.feet -> aim
            canHopOnward() -> route.pointAhead(position, HOP_LOOKAHEAD)
            else -> null
        }

        keys.directionalInput = centerInput(position, aim, frameYRot)
        keys.sneak = step.shift
        val hopping = hopAim != null && !leadsOntoStairs(step, level) && hops.starts(position, hopAim)
        keys.jump = shouldJump(step, player) || hopping || wantsEarlyAscend(position, step)
        return Movement(aim, sprint = !step.shift, isPlainWalk = step.isLevelWalk, safeWalk = step.edge)
    }

    /**
     * Whether the next steps go straight on, level or up and down a few blocks, so a hop carries the speed over them.
     *
     * @agent gemini-4-neon
     * @agent claude-opus-5-6
     */
    private fun canHopOnward(): Boolean {
        if (!player.onGround() || !player.isSprinting || route.turnAhead(HOP_LOOKAHEAD) > 35f) {
            return false
        }
        val next = route.path?.steps.orEmpty().drop(route.index).take(4)
        return next.size >= 3 && next.all(::canHopOver)
    }

    /**
     * @agent gemini-4-neon
     * @agent claude-opus-5-6
     */
    private fun canHopOver(step: Step): Boolean = !step.shift &&
        (step.isPlain || step.isPlainFall(3) || step.isPlainAscend && !leadsOntoStairs(step, level))

    /**
     * Whether to jump early onto the block one up behind [step], so a sprint does not run into its side.
     *
     * @agent gemini-4-neon
     */
    private fun wantsEarlyAscend(position: Vec3, step: Step): Boolean {
        if (!step.isPlain || !player.onGround() || !player.isSprinting) {
            return false
        }
        val next = route.path?.steps?.getOrNull(route.index + 1) ?: return false
        if (!next.isPlainAscend || leadsOntoStairs(next, level)) {
            return false
        }
        return wantsJump(next, position, stable = true, inWater = false, sprinting = true) &&
            abs(Mth.wrapDegrees(next.feet.subtract(position).yRot - context.body.movementYRot)) <= 25f
    }

    private companion object {
        const val HOP_LOOKAHEAD = 4.0
    }
}
