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
import net.ccbluex.agent.navigation.Ending
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.dig
import net.ccbluex.agent.skills.goTo
import net.ccbluex.agent.skills.hold
import net.ccbluex.agent.skills.night.sealingBlockSlot
import net.ccbluex.agent.skills.placeBlock
import net.ccbluex.agent.tick.tickUntil
import net.ccbluex.agent.world.ClipContext
import net.ccbluex.agent.world.HitResult
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.block.Block
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.block.Fluid
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Items
import java.util.function.Predicate

/**
 * Fills a carried empty bucket from the nearest lava source in sight within 24 blocks, clicking only while the look
 * meets that lava first; with none in sight it mines down and tunnels as for iron, where lava shows in caves. Whether
 * it carries lava now.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public suspend fun Agent.fillLava(): Boolean {
    val filled = fillFluid(Blocks.LAVA, Items.LAVA_BUCKET)
    if (filled != null) return filled
    return search(Resource.IRON, Predicate { true })
}

/**
 * Fills a carried empty bucket from the nearest water source in sight within 24 blocks, clicking only while the look
 * meets that water first; with none in sight it digs to water underground, walks to some farther off or explores.
 * Whether it carries water now or got somewhere new to look.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public suspend fun Agent.fillWater(): Boolean {
    if (slotOfItem(Items.BUCKET) == null && slotOfItem(Items.WATER_BUCKET) == null && !pourLavaAway()) return false
    return fillFluid(Blocks.WATER, Items.WATER_BUCKET) == true || tapWater() || digToWater() ||
        walkToSurface("water", 4.0) { it.`is`(Blocks.WATER) } || explore()
}

/**
 * Digs from underground to water around, in a cave or not, as the way up to the surface and down again takes longer.
 *
 * @agent claude-opus-5-6
 */
private suspend fun Agent.digToWater(): Boolean = depth() > WATER_DEPTH && digToPool(
    Blocks.WATER,
    isNear = { ticksToDig(it) < depth() * STAIR_TICKS },
    goesOn = { waterBeside(it) == null },
)

private fun Agent.waterBeside(stand: BlockPos): BlockPos? = body.level.nearestBlocks(stand, 3, 3, 1) { pos, state ->
    state.`is`(Blocks.WATER) && body.level.getFluidState(pos).isSource
}.firstOrNull()

/**
 * Opens the rock to a water source right behind it, fills the bucket there and closes the rock again.
 *
 * @agent claude-opus-5-6
 */
private suspend fun Agent.tapWater(): Boolean {
    val bucket = slotOfItem(Items.BUCKET) ?: return false
    val level = body.level
    var opening: BlockPos? = null
    repeat(WALL) {
        val water = waterBeside(body.player.blockPosition()) ?: return false
        val target = Vec3.atCenterOf(water)
        val clip = ClipContext(
            body.player.eyePosition, target, ClipContext.Block.OUTLINE, body.player, ClipContext.Fluid.SOURCE_ONLY,
        )
        val cell = level.clip(clip).blockPos
        if (level.getFluidState(cell).isSource) {
            val isFilled = scoopFluidAt(bucket, cell, Items.WATER_BUCKET)
            opening?.let { placeBlock(sealingBlockSlot(), it) }
            return isFilled
        }
        if (!mayBreak(cell) || !dig(cell, forDrops = false)) return false
        opening = cell
    }
    return false
}

/**
 * Empties a lava bucket two blocks ahead and walks away from it.
 *
 * @agent claude-opus-5-6
 */
private suspend fun Agent.pourLavaAway(): Boolean {
    if (slotOfItem(Items.LAVA_BUCKET) == null) return false
    val feet = body.player.blockPosition()
    val level = body.level
    return Direction.Plane.HORIZONTAL.any { side ->
        val floor = feet.relative(side, 2).below()
        val isOpen = level.getBlockState(feet.relative(side)).isAir && level.getBlockState(floor.above()).isAir
        isOpen && level.getBlockState(floor).isFaceSturdy(level, floor, Direction.UP) &&
            pourBucket(Items.LAVA_BUCKET, floor, Direction.UP) { slotOfItem(Items.BUCKET) != null } &&
            goTo(Vec3.atBottomCenterOf(feet.relative(side.opposite, 6)), 2.0) == Ending.ARRIVED
    } || slotOfItem(Items.BUCKET) != null
}

/**
 * Goes where [isNear] finds lava: to a pool on the surface in sight, else on to new ground, or when it [digs] down a
 * shaft to the height where caves are full of it and along a tunnel there. Lava it stands at already it leaves behind.
 * Whether it got anywhere.
 *
 * @agent claude-opus-5-6
 */
internal suspend fun Agent.findLava(digs: Boolean, isNear: (BlockPos) -> Boolean): Boolean {
    val start = body.player.blockPosition()
    val isLeaving = isNear(start)
    fun goesOn(pos: BlockPos) = !isNear(pos) || isLeaving && pos.closerThan(start, 24.0)
    if (walkToSurface("lava", 8.0) { it.`is`(Blocks.LAVA) } || digToPool(Blocks.LAVA, isNear, ::goesOn)) return true
    if (!digs || pickaxeTier() == 0) return explore()
    val depth = body.player.blockY - LAVA_HEIGHT
    if (depth > 0) {
        listener.step("digging down for lava from y=${body.player.blockY}")
        if (digShaft(depth, { mayBreak(it) && !isHaunted(body.level, it) }, ::goesOn) > 0) return true
    }
    val facing = Direction.fromYRot(body.player.yRot.toDouble())
    return Direction.Plane.HORIZONTAL.filter { it != facing.opposite }.sortedBy { it != facing }.any { direction ->
        listener.step("tunnelling for lava towards $direction at y=${body.player.blockY}")
        digTunnel(direction, 48, ::goesOn) > 0
    } || start.relative(facing, CAVE_WIDTH).let { crossCave(it) || climbAside(it) } || explore()
}

/**
 * Digs to one of the nearest pools of [fluid] it has not been to, until it no longer [goesOn]; whether it got there.
 *
 * @agent claude-opus-5-6
 */
private suspend fun Agent.digToPool(
    fluid: Block,
    isNear: (BlockPos) -> Boolean,
    goesOn: (BlockPos) -> Boolean,
): Boolean {
    if (pickaxeTier() == 0) return false
    val pools = findPools(fluid) { pool ->
        walkedTo.none { it.closerThan(pool, 16.0) } && isNear(pool) && !goesOn(pool)
    }
    return pools.take(MAX_POOLS).any { pool ->
        listener.step("digging to ${fluid.id.removePrefix("minecraft:")} at ${pool.toShortString()}")
        digTowards(pool) { !goesOn(it) }.also { walkedTo += pool }
    }
}

/**
 * The lava that shows in the caves around or any water, soonest dug to first, where no monsters are and [isGood] takes
 * it.
 *
 * @agent claude-opus-5-6
 */
private fun Agent.findPools(fluid: Block, isGood: (BlockPos) -> Boolean): Sequence<BlockPos> {
    val level = body.level
    val feet = body.player.blockPosition()
    return level.nearestBlocks(feet, POOL_RADIUS, feet.y - level.minY, Int.MAX_VALUE) { pos, state ->
        state.`is`(fluid) && level.getFluidState(pos).isSource &&
            (fluid == Blocks.WATER || level.getBlockState(pos.above()).isAir)
    }.distinctBy { Triple(it.x shr 3, it.y shr 3, it.z shr 3) }.map { it to ticksToDig(it) }
        .filter { it.second < MAX_POOL_TICKS }.sortedBy { it.second }.take(POOLS).map { it.first }.asSequence()
        .filter { !isHaunted(level, it.above()) && isGood(it) }
}

private const val POOL_RADIUS = 64
private const val MAX_POOL_TICKS = 4_000.0
private const val WATER_DEPTH = 16
private const val WALL = 8
private const val POOLS = 24
private const val MAX_POOLS = 2

/**
 * Just over the height below which caves hold lava in place of air.
 */
private const val LAVA_HEIGHT = -50

/**
 * Scoops [fluidBlock] into a carried empty bucket to obtain [filledItem]; null when no source is within 24 blocks.
 *
 * @agent gemini-4-neon
 */
internal suspend fun Agent.fillFluid(fluidBlock: Block, filledItem: Item, radius: Int = 24): Boolean? {
    val inventory = body.player.inventory
    if (inventory.countItem(filledItem) > 0) return true
    val bucket = (0 until Inventory.INVENTORY_SIZE).firstOrNull { inventory.getItem(it).`is`(Items.BUCKET) }
        ?: return false
    val level = body.level
    val source = level.nearestBlocks(body.player.blockPosition(), radius, 12, 1) { pos, state ->
        state.`is`(fluidBlock) && level.getFluidState(pos).isSource && level.isExposed(pos)
    }.firstOrNull() ?: return null
    return scoopFluidAt(bucket, source, filledItem)
}

/**
 * Walks up to the fluid source at [source] and scoops it with the empty bucket in [bucketSlot] until [filledItem] is
 * carried; false when unreachable or the scoop did not go through.
 *
 * @agent gemini-4-neon
 */
internal suspend fun Agent.scoopFluidAt(bucketSlot: Int, source: BlockPos, filledItem: Item): Boolean {
    val inventory = body.player.inventory
    val before = inventory.countItem(filledItem)
    val center = Vec3.atCenterOf(source)
    val point = Vec3(source.x + 0.5, source.y + 0.7, source.z + 0.5)
    if (!canSeeFluidFromHere(source, point) && goTo(center, 3.5) != Ending.ARRIVED) return false
    if (!tryScoopLoop(bucketSlot, source, point, filledItem, before)) {
        goTo(center, 2.2)
        tryScoopLoop(bucketSlot, source, point, filledItem, before)
    }
    return inventory.countItem(filledItem) > before
}

/**
 * Whether the fluid source at [source] is within reach and unobstructed from the player's current eye position.
 *
 * @agent gemini-4-neon
 */
internal fun Agent.canSeeFluidFromHere(
    source: BlockPos,
    point: Vec3 = Vec3(source.x + 0.5, source.y + 0.7, source.z + 0.5),
): Boolean {
    val player = body.player
    val eye = player.eyePosition
    if (eye.distanceTo(point) > player.blockInteractionRange() - 0.15) return false
    val clip = ClipContext(eye, point, ClipContext.Block.OUTLINE, player, ClipContext.Fluid.SOURCE_ONLY)
    val hit = body.level.clip(clip)
    return hit.type == HitResult.Type.BLOCK && hit.blockPos == source
}

internal suspend fun Agent.tryScoopLoop(
    bucketSlot: Int,
    source: BlockPos,
    point: Vec3,
    filledItem: Item,
    before: Int,
): Boolean {
    val inventory = body.player.inventory
    try {
        val hotbar = hold(bucketSlot)
        var lastUse = -2
        tickUntil { ticks ->
            if (!body.player.isAlive) return@tickUntil true
            takeMovement()
            body.selectHotbarSlot(hotbar)
            body.look(ViewRotation.fromVector(point.subtract(body.player.eyePosition)), LookPurpose.AIM)
            if (ticks - lastUse >= 2 && meetsFluidSource(source)) {
                body.useItem(InteractionHand.MAIN_HAND)
                lastUse = ticks
            }
            inventory.countItem(filledItem) > before || ticks >= 24
        }
    } finally {
        body.releaseHotbarSlot()
    }
    return inventory.countItem(filledItem) > before
}

/**
 * Whether a look with the rotation the server has meets the fluid source at [pos] before any block.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal fun Agent.meetsFluidSource(pos: BlockPos): Boolean {
    val player = body.player
    val eye = player.eyePosition
    val end = eye.add(body.sentRotation.viewVector.scale(player.blockInteractionRange()))
    val hit = body.level.clip(ClipContext(eye, end, ClipContext.Block.OUTLINE, player, ClipContext.Fluid.SOURCE_ONLY))
    return hit.type == HitResult.Type.BLOCK && hit.blockPos == pos
}
