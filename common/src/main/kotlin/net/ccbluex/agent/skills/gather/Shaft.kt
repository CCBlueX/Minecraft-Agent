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
package net.ccbluex.agent.skills.gather

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.dig
import net.ccbluex.agent.skills.goTo
import net.ccbluex.agent.tick.tickConditional
import net.ccbluex.agent.world.BlockGetter
import java.util.function.Predicate

/**
 * Digs straight down for [levels] levels, one block each, standing on the next: several times as fast as a staircase,
 * and it can pillar back up. Where the ground below is not safe or a cave opens, it tunnels aside and goes on from
 * there. It opens only cells [mayOpen] allows; [onStep] hears where it stands before each level and says whether to
 * go on. How many levels it went down; fewer than asked when [onStep] ended it, nothing around was safe or it carries
 * no pickaxe.
 *
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public suspend fun Agent.digShaft(
    levels: Int,
    mayOpen: Predicate<BlockPos> = Predicate { mayOpenTo(it) },
    onStep: Predicate<BlockPos>,
): Int {
    val player = body.player
    val top = player.blockY
    var asides = 0
    while (player.isAlive && pickaxeTier() > 0 && top - player.blockY < levels) {
        val feet = player.blockPosition()
        if (feet.y <= body.level.minY + 5 || !onStep.test(feet)) break
        if (canDigDown(feet, mayOpen) && digFloor(feet)) continue
        if (++asides > MAX_ASIDES || !tunnelAside { it != feet && canDigDown(it, mayOpen) }) break
    }
    return top - player.blockY
}

internal fun Agent.canDigDown(feet: BlockPos, mayOpen: Predicate<BlockPos> = Predicate { mayOpenTo(it) }): Boolean =
    mayOpen.test(feet.below()) && landingBelow(body.level, feet.below())?.let(mayOpen::test) == true

private fun Agent.mayOpenTo(cell: BlockPos): Boolean =
    mayBreak(cell) && !leadsIntoCave(body.level, body.player.blockPosition(), cell)

private suspend fun Agent.digFloor(feet: BlockPos): Boolean {
    val centre = Vec3.atBottomCenterOf(feet)
    if (body.player.position().distanceTo(centre) > 0.2) goTo(centre, 0.15)
    val floor = feet.below()
    val isOpen = body.level.getBlockState(floor).getCollisionShape(body.level, floor).isEmpty
    if (!isOpen && !dig(floor, forDrops = false)) return false
    return !tickConditional(30) {
        takeMovement()
        body.player.blockY < feet.y && body.player.onGround()
    }
}

private suspend fun Agent.tunnelAside(isGood: (BlockPos) -> Boolean): Boolean =
    Direction.Plane.HORIZONTAL.any { direction ->
        digTunnel(direction, ASIDE) { !isGood(it) }
        isGood(body.player.blockPosition())
    }

private const val ASIDE = 16
private const val MAX_ASIDES = 8

/**
 * Whether a player can fall into [cell] once it is dug out: no fluid in or around it, nothing above falls in, and a
 * dry floor at most three blocks below.
 *
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public fun isSafeToDrop(level: BlockGetter, cell: BlockPos): Boolean = landingBelow(level, cell) != null

private fun landingBelow(level: BlockGetter, cell: BlockPos): BlockPos? =
    (0 until MAX_DROP).map { cell.below(it) }.takeWhile { isSafeToOpen(level, listOf(it)) }
        .firstOrNull { level.getBlockState(it.below()).isFaceSturdy(level, it.below(), Direction.UP) }

private const val MAX_DROP = 3
