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
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.aimAt
import net.ccbluex.agent.skills.goTo
import net.ccbluex.agent.skills.hold
import net.ccbluex.agent.skills.reach
import net.ccbluex.agent.tick.tickConditional
import net.ccbluex.agent.tick.tickUntil
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.block.Fluid
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Items

/**
 * Pours [bucketItem] against [against]'s [face] until [done] holds.
 *
 * @agent gemini-4-neon
 */
@OptIn(ExperimentalAgentApi::class)
internal suspend fun Agent.pourBucket(
    bucketItem: Item,
    against: BlockPos,
    face: Direction,
    done: () -> Boolean,
): Boolean {
    val slot = slotOfItem(bucketItem) ?: return false
    if (!reach(against, face)) return false
    try {
        val hotbar = hold(slot)
        repeat(2) {
            aimAt(against, face, hotbar) ?: return@repeat
            body.selectHotbarSlot(hotbar)
            body.useItem(InteractionHand.MAIN_HAND)
            body.swing(InteractionHand.MAIN_HAND)
            if (done() || !tickConditional(10) { takeMovement(); body.selectHotbarSlot(hotbar); done() }) return true
        }
    } finally {
        body.releaseHotbarSlot()
    }
    return done()
}

/**
 * Scoops the water source at [waterPos] back into an empty bucket without climbing.
 *
 * @agent gemini-4-neon
 */
@OptIn(ExperimentalAgentApi::class)
internal suspend fun Agent.recoverWaterInPlace(waterPos: BlockPos) {
    if (body.level.getFluidState(waterPos).type != Fluid.WATER) return
    val bucket = slotOfItem(Items.BUCKET) ?: return
    val point = Vec3.atCenterOf(waterPos)
    if (body.player.eyePosition.distanceTo(point) > 4.0) goTo(point, 3.2)
    try {
        val hotbar = hold(bucket)
        var lastUse = -2
        tickUntil { ticks ->
            if (!body.player.isAlive) return@tickUntil true
            takeMovement()
            body.selectHotbarSlot(hotbar)
            body.look(ViewRotation.fromVector(point.subtract(body.player.eyePosition)), LookPurpose.AIM)
            if (ticks - lastUse >= 2 && meetsFluidSource(waterPos)) {
                body.useItem(InteractionHand.MAIN_HAND)
                lastUse = ticks
            }
            body.player.inventory.countItem(Items.WATER_BUCKET) > 0 || ticks >= 28
        }
    } finally {
        body.releaseHotbarSlot()
    }
}

internal fun Agent.slotOfItem(item: Item): Int? =
    (0 until Inventory.INVENTORY_SIZE).firstOrNull { body.player.inventory.getItem(it).`is`(item) }
