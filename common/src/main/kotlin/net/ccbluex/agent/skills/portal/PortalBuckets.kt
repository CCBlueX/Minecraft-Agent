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

package net.ccbluex.agent.skills.portal

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.math.AABB
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.aimAt
import net.ccbluex.agent.skills.buildingBlockSlot
import net.ccbluex.agent.skills.buildingBlocks
import net.ccbluex.agent.skills.gather.fillFluid
import net.ccbluex.agent.skills.hold
import net.ccbluex.agent.skills.reach
import net.ccbluex.agent.skills.seenPoint
import net.ccbluex.agent.skills.useItemOn
import net.ccbluex.agent.tick.tickConditional
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.BlockGetter
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.item.Items

/**
 * Fast block placement for portal molds and obsidian frames without multi-tick post-place idle delays.
 *
 * @agent gemini-4-neon
 */
@OptIn(ExperimentalAgentApi::class)
internal suspend fun Agent.placePortalBlock(slot: Int, pos: BlockPos, allowWalk: Boolean = true): Boolean {
    val level = body.level
    if (!level.getBlockState(pos).canBeReplaced() || body.player.boundingBox.intersects(AABB(pos))) return false
    val supports = (listOf(Direction.DOWN) + Direction.Plane.HORIZONTAL + Direction.UP)
        .filter { !level.getBlockState(pos.relative(it)).getCollisionShape(level, pos.relative(it)).isEmpty }
    fun seen() = supports.firstOrNull { seenPoint(pos.relative(it), it.opposite) != null }
    val support = seen()
        ?: (if (allowWalk) supports.firstOrNull { reach(pos.relative(it), it.opposite) }?.let { seen() } else null)
        ?: return false
    val against = pos.relative(support)
    val face = support.opposite
    try {
        val hotbar = hold(slot)
        val hit = aimAt(against, face, hotbar) ?: return false
        body.selectHotbarSlot(hotbar)
        navigator.useItemOn(InteractionHand.MAIN_HAND, hit)
        body.swing(InteractionHand.MAIN_HAND)
        if (level.getBlockState(pos).canBeReplaced() &&
            tickConditional(15) { takeMovement(); !level.getBlockState(pos).canBeReplaced() }
        ) {
            return false
        }
        repeat(body.latencyMillis / 25) { takeMovement(); waitTicks(1) }
        return !level.getBlockState(pos).canBeReplaced()
    } finally {
        body.releaseHotbarSlot()
    }
}

/**
 * Ensures a water bucket is carried (filling an empty bucket from nearby water if needed); returns an error message
 * when none is available.
 *
 * @agent gemini-4-neon
 */
internal suspend fun Agent.validateWaterBucket(): String? {
    val inventory = body.player.inventory
    if (inventory.countItem(Items.WATER_BUCKET) > 0) return null
    val filled = inventory.countItem(Items.BUCKET) > 0 && fillFluid(Blocks.WATER, Items.WATER_BUCKET) == true
    return if (filled) null else "no water bucket"
}

internal fun Agent.buildingSlot(): Int? = body.player.inventory.buildingBlockSlot()

internal fun Agent.countBuildingBlocks(): Int = body.player.inventory.buildingBlocks()

internal fun isClearPortalCell(level: BlockGetter, pos: BlockPos): Boolean =
    level.getBlockState(pos).let { (it.isAir || it.canBeReplaced()) && it.fluidState.isEmpty }

internal fun isDrySturdyFloor(level: BlockGetter, pos: BlockPos): Boolean =
    level.getBlockState(pos).isFaceSturdy(level, pos, Direction.UP) && level.getFluidState(pos).isEmpty
