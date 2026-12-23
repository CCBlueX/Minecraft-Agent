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

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.component1
import net.ccbluex.agent.math.component2
import net.ccbluex.agent.math.component3
import net.ccbluex.agent.navigation.MovementKeys
import net.ccbluex.agent.navigation.NavigationContext
import net.ccbluex.agent.pathfinder.terrain.Terrain
import net.ccbluex.agent.pathfinder.walk.Jumps
import net.ccbluex.agent.pathfinder.walk.LeapInput
import net.ccbluex.agent.pathfinder.walk.Step
import net.ccbluex.agent.pathfinder.walk.WalkAbilities
import net.ccbluex.agent.simulation.PlayerMotion

/**
 * Jumps a gap out of the sprint onto one of the level steps behind its landing, where a leap would brake and go back
 * for a run-up that hits the landing itself.
 *
 * @agent gemini-4-neon
 */
internal class GapJump(
    private val context: NavigationContext,
    private val route: FollowerRoute,
    private val stride: Stride,
) {

    private val player get() = context.body.player

    /**
     * Where the jump in the air goes, held so a leap does not brake it backwards.
     */
    private var aim: Vec3? = null

    fun clear() {
        aim = null
    }

    /**
     * The movement of a jump over the gap of [step], or null when it takes a leap.
     *
     * @agent gemini-4-neon
     * @agent claude-opus-5-6
     */
    fun tick(keys: MovementKeys, frameYRot: Float, step: Step, abilities: WalkAbilities): Movement? {
        if (!player.onGround()) {
            return tickInAir(keys, frameYRot)
        }
        aim = null
        val targets = if (player.isSprinting) stepsBehind(step) else emptyList()
        return if (targets.isEmpty()) null else runUp(keys, frameYRot, targets, abilities)
    }

    private fun tickInAir(keys: MovementKeys, frameYRot: Float): Movement? {
        val target = route.aimInAir(aim ?: return null)
        aim = target
        keys.directionalInput = centerInput(player.position(), target, frameYRot)
        keys.jump = false
        keys.sneak = false
        return Movement(target, sprint = true)
    }

    /**
     * Up to three steps that go on behind [step] on its level, the furthest first, each with one more to run out on.
     *
     * @agent gemini-4-neon
     * @agent claude-opus-5-6
     */
    private fun stepsBehind(step: Step): List<Step> =
        route.path?.steps.orEmpty().asSequence().drop(route.index + 1).take(4)
            .takeWhile { it.isPlain && it.to.y == step.to.y }
            .toList().dropLast(1).asReversed()

    /**
     * Jumps as soon as that gets to one of [targets], runs on while it will, and is null when it never does.
     *
     * @agent gemini-4-neon
     * @agent claude-opus-5-6
     */
    private fun runUp(keys: MovementKeys, frameYRot: Float, targets: List<Step>, abilities: WalkAbilities): Movement? {
        val terrain = Terrain.live(context.body.level)
        val liveAbilities = stride.abilities(abilities, player)
        val state = PlayerMotion(terrain, liveAbilities.motion).apply { reset(player) }
        val jumps = Jumps(terrain, liveAbilities)
        val yRot = context.body.movementYRot
        for (step in targets) {
            val jump = jumps.takingOffNow(state, yRot, step.to, step.feet.y)
                ?: posBeside(terrain, step)?.let { jumps.takingOffNow(state, yRot, it, step.feet.y) }
                ?: continue
            aim = step.feet
            return sprintStraight(keys, frameYRot, jump.aim, jump = true)
        }
        val ahead = targets.firstNotNullOfOrNull { step ->
            jumps.fromHere(state, yRot, step.to, step.feet.y)?.takeIf { it.jumps && it.takeoff > 0 }
        }
        return ahead?.let { sprintStraight(keys, frameYRot, it.aim, jump = false) }
    }

    /**
     * The block next to the one of [step] in the row the player runs in, if its floor is as high.
     *
     * @agent gemini-4-neon
     * @agent claude-opus-5-6
     */
    private fun posBeside(terrain: Terrain, step: Step): BlockPos? {
        val (x, y, z) = step.to
        return listOf(BlockPos(x, y, Mth.floor(player.z)), BlockPos(Mth.floor(player.x), y, z)).find {
            it.distManhattan(step.to) == 1 && terrain.standHeight(it.x, it.y, it.z) == step.feet.y
        }
    }

    private fun sprintStraight(keys: MovementKeys, frameYRot: Float, target: Vec3, jump: Boolean): Movement {
        context.press(keys, frameYRot, LeapInput(1, 0, jump, sprint = true))
        return Movement(target, sprint = true)
    }
}
