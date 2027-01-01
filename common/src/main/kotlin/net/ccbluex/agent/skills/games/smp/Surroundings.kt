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

package net.ccbluex.agent.skills.games.smp

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.ItemMatch
import net.ccbluex.agent.skills.gather.nearestBlocks
import net.ccbluex.agent.skills.slotOf
import net.ccbluex.agent.world.Input
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.block.BlockState
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.block.Fluid
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.entity.Player
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Items

/**
 * @agent claude-opus-5-6
 */
internal fun Level.isPassable(pos: BlockPos): Boolean = getBlockState(pos).getCollisionShape(this, pos).isEmpty

/**
 * Whether a player fits at [feet].
 *
 * @agent claude-opus-5-6
 */
internal fun Level.isRoom(feet: BlockPos): Boolean = isPassable(feet) && isPassable(feet.above())

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal fun Level.isStandable(feet: BlockPos): Boolean {
    val floor = feet.below()
    return isRoom(feet) && getBlockState(floor).isFaceSturdy(this, floor, Direction.UP)
}

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal fun Level.isLava(pos: BlockPos): Boolean =
    getFluidState(pos).type == Fluid.LAVA || getBlockState(pos).`is`(Blocks.LAVA)

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal fun Level.isOverVoid(pos: BlockPos): Boolean =
    (pos.y - 1 downTo minY).all { isPassable(BlockPos(pos.x, it, pos.z)) }

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal fun Level.isNearVoid(feet: BlockPos, radius: Int): Boolean =
    cells(feet.offset(-radius, 0, -radius), feet.offset(radius, 0, radius)).any { it != feet && isOverVoid(it) }

/**
 * The closest block that [matches] within [radius] of [center] and [heights] above it.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal fun Level.nearestBlock(
    center: BlockPos,
    radius: Int,
    heights: IntRange,
    matches: (BlockPos, BlockState) -> Boolean,
): BlockPos? {
    val depth = maxOf(-heights.first, heights.last)
    return nearestBlocks(center = center, radius = radius, depth = depth, limit = 1) { pos, state ->
        pos.y - center.y in heights && matches(pos, state)
    }.firstOrNull()
}

/**
 * @agent claude-opus-5-6
 */
internal fun cells(from: BlockPos, to: BlockPos): Sequence<BlockPos> =
    BlockPos.betweenClosed(from, to).asSequence().map { it.immutable() }

/**
 * The level direction that leads from [danger] to here.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal fun Vec3.awayFrom(danger: Vec3): Vec3 {
    val away = subtract(danger).horizontal()
    return if (away.lengthSqr() >= 1.0E-4) away.normalize() else Vec3(1.0, 0.0, 0.0)
}

/**
 * @agent claude-opus-5-6
 */
internal fun Vec3.rotationTo(point: Vec3): ViewRotation = ViewRotation.fromVector(point.subtract(this))

/**
 * The inventory slot with an [item] that can be used now, or -1.
 *
 * @agent claude-opus-5-6
 */
internal fun Player.usableSlot(item: Item): Int =
    if (cooldowns.isOnCooldown(item)) -1 else inventory.slotOf(ItemMatch.of(item))

/**
 * @agent claude-opus-5-6
 */
internal fun runForward(jump: Boolean = false, sprint: Boolean = true): Input = Input(
    forward = true,
    backward = false,
    left = false,
    right = false,
    jump = jump,
    shift = false,
    sprint = sprint,
)

/**
 * Whether the server has the bot look at its feet, as to pour or splash there.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal fun Agent.lookDown(): Boolean {
    body.look(ViewRotation(body.player.yRot, 88f), LookPurpose.AIM)
    return body.sentRotation.xRot >= 80f
}

/**
 * @agent claude-opus-5-6
 */
internal val Session.opponents: List<Player>
    get() = agent.body.players().filter {
        it !== agent.body.player && it.isAlive && !it.isSpectator && senses.isOpponent(it)
    }

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal fun Session.equipTotem() {
    val inventory = agent.body.player.inventory
    val slot = inventory.slotOf(ItemMatch.of(Items.TOTEM_OF_UNDYING))
    if (slot < 0 || inventory.getItem(Inventory.SLOT_OFFHAND).`is`(Items.TOTEM_OF_UNDYING)) return
    agent.body.swapWithOffhand(slot)
    record(Stat.TOTEMS_RESTOCKED)
}
