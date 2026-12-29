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

package net.ccbluex.agent.skills.nether

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.navigation.Ending
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.dig
import net.ccbluex.agent.skills.goTo
import net.ccbluex.agent.skills.hold
import net.ccbluex.agent.tick.tickConditional
import net.ccbluex.agent.world.BlockGetter
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.entity.Piglin

/**
 * Pit detection, safe shaft excavation, and gold-lure corralling helpers backing [Bartering].
 *
 * @agent gemini-4-neon
 */
@OptIn(ExperimentalAgentApi::class)
internal fun Agent.detectExistingPit(piglins: List<Piglin>): BarterPit? {
    val level = body.level
    val trapped = piglins.filter { isInEnclosedPit(level, it.blockPosition()) }
    if (trapped.size < 2) return null
    val pitBottom = trapped.first().blockPosition()
    val standPos = Direction.Plane.HORIZONTAL.asSequence()
        .map { pitBottom.above(2).relative(it) }
        .filter { isDryWalkableStand(level, it) }
        .minByOrNull { it.distSqr(body.player.blockPosition()) } ?: return null
    return BarterPit(pitBottom, standPos, trapped.size)
}

private fun isInEnclosedPit(level: BlockGetter, pos: BlockPos): Boolean =
    level.getBlockState(pos.below()).isFaceSturdy(level, pos.below(), Direction.UP) &&
        Direction.Plane.HORIZONTAL.count { dir ->
            val w1 = pos.relative(dir)
            !level.getBlockState(w1).getCollisionShape(level, w1).isEmpty &&
                !level.getBlockState(w1.above()).getCollisionShape(level, w1.above()).isEmpty
        } >= 3

internal fun Agent.findSafePitSpot(origin: BlockPos): Pair<BlockPos, BlockPos>? =
    Direction.Plane.HORIZONTAL.firstNotNullOfOrNull { dir ->
        val pitTop = origin.relative(dir, 2).below()
        val stand = origin.relative(dir, 1)
        val ok = isSafePitShaft(body.level, pitTop, pitTop.below()) && isDryWalkableStand(body.level, stand)
        if (ok) pitTop to stand else null
    }

private fun isSafePitShaft(level: BlockGetter, pitTop: BlockPos, pitBottom: BlockPos): Boolean {
    val floor = pitBottom.below()
    if (!level.getBlockState(floor).isFaceSturdy(level, floor, Direction.UP)) return false
    val safe = listOf(pitTop, pitBottom, floor).all { cell ->
        level.getFluidState(cell).isEmpty && !level.getBlockState(cell).`is`(Blocks.MAGMA_BLOCK) &&
            Direction.Plane.HORIZONTAL.all { level.getFluidState(cell.relative(it)).isEmpty }
    }
    return safe && listOf(pitTop, pitBottom).all { level.getBlockState(it).getDestroySpeed(level, it) in 0f..19.9f }
}

private fun isDryWalkableStand(level: BlockGetter, stand: BlockPos): Boolean =
    level.getBlockState(stand.below()).isFaceSturdy(level, stand.below(), Direction.UP) &&
        level.getFluidState(stand.below()).isEmpty && level.getFluidState(stand).isEmpty &&
        level.getBlockState(stand).getCollisionShape(level, stand).isEmpty &&
        level.getBlockState(stand.above()).getCollisionShape(level, stand.above()).isEmpty

internal suspend fun Agent.digPitShaft(pitTop: BlockPos, pitBottom: BlockPos, standPos: BlockPos): Boolean {
    if (goTo(Vec3.atBottomCenterOf(standPos), 0.45) != Ending.ARRIVED) return false
    if (!body.level.getBlockState(pitTop).canBeReplaced() && !dig(pitTop, forDrops = false)) return false
    if (!body.level.getBlockState(pitBottom).canBeReplaced() && !dig(pitBottom, forDrops = false)) return false
    return body.level.getBlockState(pitTop).canBeReplaced() && body.level.getBlockState(pitBottom).canBeReplaced()
}

internal suspend fun Agent.lurePiglinsIntoPit(
    pitBottom: BlockPos,
    standPos: BlockPos,
    goal: Int,
    timeout: Int,
): Int {
    if (goTo(Vec3.atBottomCenterOf(standPos), 0.45) != Ending.ARRIVED) return 0
    val pitCenter = Vec3.atCenterOf(pitBottom)
    val pitMouth = Vec3(pitBottom.x + 0.5, pitBottom.y + 1.85, pitBottom.z + 0.5)
    dropLureGoldIntoPit(pitMouth)
    var count = 0
    var elapsed = 0
    while (body.player.isAlive && elapsed < timeout && count < goal) {
        if (elapsed > 0 && elapsed % 15 == 0 && !hasLooseGoldInPit(pitCenter)) {
            dropLureGoldIntoPit(pitMouth)
        }
        val stopped = tickConditional(15.coerceAtMost(timeout - elapsed)) {
            takeMovement()
            elapsed++
            count = piglinsNear(pitCenter, 1.6).count { it.blockY <= pitBottom.y + 1 }
            !body.player.isAlive || count >= goal
        }
        if (!stopped) break
    }
    return count
}

private suspend fun Agent.dropLureGoldIntoPit(pitMouth: Vec3) {
    val slot = goldIngotSlot() ?: return
    try {
        val hotbar = hold(slot)
        val aim = ViewRotation.fromVector(pitMouth.subtract(body.player.eyePosition))
        tickConditional(3) { takeMovement(); body.selectHotbarSlot(hotbar); body.look(aim, LookPurpose.AIM); true }
        body.selectHotbarSlot(hotbar)
        body.drop(hotbar, wholeStack = false)
    } finally {
        body.releaseHotbarSlot()
    }
}
