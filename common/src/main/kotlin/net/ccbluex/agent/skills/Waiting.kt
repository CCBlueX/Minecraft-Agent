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

package net.ccbluex.agent.skills

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.navigation.Turning
import net.ccbluex.agent.skills.gather.Resource
import net.ccbluex.agent.skills.gather.canGather
import net.ccbluex.agent.skills.gather.findBlock
import net.ccbluex.agent.skills.gather.mine
import net.ccbluex.agent.skills.gather.pickUpItems
import net.ccbluex.agent.tick.tickUntil
import net.ccbluex.agent.world.BlockGetter
import java.util.Random
import java.util.concurrent.ThreadLocalRandom
import java.util.function.Predicate
import kotlin.math.roundToInt
import kotlin.random.asKotlinRandom

/**
 * Waits until [isDone] or [limitTicks] passed, as a player does while a furnace burns or health comes back, never
 * standing dead still: it picks up what lies about, mines an ore or a tree's log that [allows] lets it, strolls to
 * another spot and looks about, all within 8 blocks of where it began.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public suspend fun Agent.keepBusy(
    limitTicks: Int,
    allows: Predicate<BlockPos> = Predicate { true },
    isDone: () -> Boolean = { false },
) {
    val player = body.player
    val origin = player.blockPosition()
    val near = Predicate<BlockPos> { it.closerThan(origin, 8.0) && allows.test(it) }
    val random = ThreadLocalRandom.current()
    val start = ticks
    val skipped = HashSet<BlockPos>()
    fun isOver() = isDone() || !player.isAlive || ticks - start >= limitTicks
    while (!isOver()) {
        pickUpItems(player.position(), 6.0, 60)
        val block = Resource.entries.reversed().filter { it != Resource.STONE && canGather(it) }
            .firstNotNullOfOrNull { findBlock(it, skipped, near) }
        if (block != null && !isOver() && !mine(block)) skipped += block
        val spot = strollSpots(body.level, origin, player.blockPosition()).randomOrNull(random.asKotlinRandom())
        if (spot != null && !isOver()) goTo(Vec3.atBottomCenterOf(spot), 0.5)
        if (!isOver()) lookAbout(random, ::isOver)
    }
}

/**
 * Free spots on firm ground 4 to 7 blocks off [feet], a block up or down at most and within 8 blocks of [origin]:
 * room for the body and no fluid in or under them.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal fun strollSpots(level: BlockGetter, origin: BlockPos, feet: BlockPos): List<BlockPos> =
    (-7..7).flatMap { dx -> (-7..7).flatMap { dz -> (-1..1).map { dy -> feet.offset(dx, dy, dz) } } }.filter { spot ->
        val below = spot.below()
        val hasSpace = listOf(spot, spot.above()).all {
            level.getBlockState(it).getCollisionShape(level, it).isEmpty && level.getFluidState(it).isEmpty
        }
        !spot.closerThan(feet, 4.0) && spot.closerThan(origin, 8.0) &&
            hasSpace && level.getFluidState(below).isEmpty &&
            level.getBlockState(below).isFaceSturdy(level, below, Direction.UP)
    }

/**
 * Turns to look somewhere else about it at a calm pace, in whole mouse steps, and looks there for a moment.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal suspend fun Agent.lookAbout(random: Random, stop: () -> Boolean = { false }) {
    val player = body.player
    val turn = 30f + random.nextFloat() * 120f
    val to = ViewRotation(player.yRot + if (random.nextBoolean()) turn else -turn, -20f + random.nextFloat() * 65f)
    val turning = Turning.eased(most = 12f)
    val step = body.viewStep
    fun steps(degrees: Float) = if (step > 0f) (degrees / step).roundToInt() * step else degrees
    val limit = 40 + random.nextInt(80)
    tickUntil { ticks ->
        if (stop()) return@tickUntil true
        takeMovement()
        val from = ViewRotation(player.yRot, player.xRot)
        val next = turning.turn(from, to, LookPurpose.VIEW)
        val rotated = ViewRotation(
            from.yRot + steps(next.yRot - from.yRot),
            from.xRot + steps(next.xRot - from.xRot),
        )
        body.look(rotated, LookPurpose.VIEW)
        !player.isAlive || ticks >= limit || stop()
    }
}
