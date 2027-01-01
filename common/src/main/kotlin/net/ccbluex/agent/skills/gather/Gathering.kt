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
import net.ccbluex.agent.navigation.Ending
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.craft.countOf
import net.ccbluex.agent.skills.goTo
import net.ccbluex.agent.skills.placeBlock
import net.ccbluex.agent.world.block.BlockTags
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.item.Items
import java.util.Locale
import java.util.function.Predicate

/**
 * Mines blocks of [resource] in sight that [allows] lets it, nearest first, until it has [count] more; with
 * none in sight it digs to one that shows in a cave around or looks further, see [search]. Stops once it no longer
 * carries a pickaxe that mines it, as one that broke on the way. Whether it mined any, or got somewhere new to look.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
@JvmOverloads
public suspend fun Agent.gather(
    resource: Resource,
    count: Int,
    allows: Predicate<BlockPos> = Predicate { true },
): Boolean {
    val skipped = HashSet<BlockPos>()
    val carried = countOf(resource.drops)
    var mined = 0
    fun hasEnough() = mined >= count && (countOf(resource.drops) - carried >= count || mined >= count * 2) ||
        resource == Resource.GRAVEL && (mined >= count || countOf(resource.drops) > carried)
    while (body.player.isAlive && !hasEnough() && skipped.size < MAX_SKIPPED) {
        if (pickaxeTier() < resource.tier) return mined > 0
        val target = findBlock(resource, skipped, allows) ?: findFarBlock(resource, skipped, allows) ?: break
        if (!approach(target) || !allows.test(target) || !mine(target)) {
            skipped += target
            continue
        }
        mined++
    }
    if (resource == Resource.GRAVEL) siftGravel()
    if (mined > 0) {
        listener.step("gathered ${resource.name.lowercase(Locale.ROOT)} x$mined")
        return true
    }
    return body.player.isAlive && pickaxeTier() >= resource.tier && search(resource, allows)
}

/**
 * Digs to where an underground [target] is in reach, as a way through the caves meets what lives there.
 *
 * @agent claude-opus-5-6
 */
private suspend fun Agent.approach(target: BlockPos): Boolean =
    pickaxeTier() == 0 || depth() <= 0 && body.player.blockY - target.y < SHALLOW ||
        digTowards(target) { it.closerThan(target, NEAR) }

/**
 * Places carried gravel and digs it again until it drops flint or runs out.
 *
 * @agent claude-opus-5-6
 */
internal suspend fun Agent.siftGravel() {
    val inventory = body.player.inventory
    repeat(MAX_SIFTS) {
        val slot = slotOfItem(Items.GRAVEL)
        if (slot == null || inventory.countItem(Items.FLINT) > 0 || !body.player.isAlive) return
        val feet = body.player.blockPosition()
        val cell = Direction.Plane.HORIZONTAL.map(feet::relative).firstOrNull {
            body.level.getBlockState(it).isAir &&
                body.level.getBlockState(it.below()).isFaceSturdy(body.level, it.below(), Direction.UP)
        } ?: return
        if (!placeBlock(slot, cell) || !mine(cell)) return
    }
}

/**
 * The best pickaxe carried: 0 none, 1 wood or gold, 2 stone, 3 iron, 4 diamond or netherite.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal fun Agent.pickaxeTier(): Int =
    (0 until Inventory.INVENTORY_SIZE).maxOf { Resource.pickaxeTier(body.player.inventory.getItem(it).item) }

/**
 * The nearest block of [resource] a player could see that [allows] lets it mine: ores and stone in a wall, logs of a
 * tree. Stone is only taken from close by, as it lies under any ground. Blocks by water are left alone, as in a
 * flooded cave the way there runs under water with no air above.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal fun Agent.findBlock(resource: Resource, skipped: Set<BlockPos>, allows: Predicate<BlockPos>): BlockPos? {
    val (radius, depth) = if (resource == Resource.STONE) 8 to 3 else 24 to 12
    return findBlocks(resource, radius, depth, skipped)
        .firstOrNull { allows.test(it) && (resource != Resource.LOGS || isTree(it)) }
}

/**
 * The ore or gravel in the caves farther off that it digs to soonest; null for logs and stone.
 *
 * @agent claude-opus-5-6
 */
internal fun Agent.findFarBlock(
    resource: Resource,
    skipped: Set<BlockPos>,
    allows: Predicate<BlockPos>,
): BlockPos? {
    if (resource == Resource.LOGS || resource == Resource.STONE) return null
    return findBlocks(resource, FAR, FAR_DEPTH, skipped).map { it to ticksToDig(it) }
        .filter { it.second < MAX_DIG_TICKS }.sortedBy { it.second }.take(CANDIDATES)
        .firstOrNull { allows.test(it.first) }?.first
}

private fun Agent.findBlocks(resource: Resource, radius: Int, depth: Int, skipped: Set<BlockPos>): List<BlockPos> {
    val level = body.level
    return level.nearestBlocks(body.player.blockPosition(), radius, depth, Int.MAX_VALUE) { pos, state ->
        resource.matches(state) && skipped.none { it.distChessboard(pos) <= SKIPPED_AROUND } &&
            level.isExposed(pos) && BlockPos.betweenClosed(pos.offset(-2, -2, -2), pos.offset(2, 2, 2))
                .all { level.getFluidState(it).isEmpty }
    }
}

/**
 * Whether the log at [pos] belongs to a tree, not a post or a house: leaves grow near the top of its trunk.
 *
 * @agent claude-opus-5-5
 */
internal fun Agent.isTree(pos: BlockPos): Boolean {
    val level = body.level
    var top = pos
    while (level.getBlockState(top.above()).`is`(BlockTags.LOGS)) top = top.above()
    return level.nearestBlocks(top, 2, 2, 1) { _, state -> state.`is`(BlockTags.LEAVES) }.isNotEmpty()
}

/**
 * Looks further where none of [resource] is in sight: walks to trees farther off or on to new ground for them, mines
 * down a staircase for stone and a shaft for ores above their height, and tunnels along at the ore's height until one
 * shows in a wall. It digs on the way it faces, as along the tunnel it dug before, and turns to another side where
 * that is blocked. Whether it got anywhere.
 *
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
internal suspend fun Agent.search(resource: Resource, allows: Predicate<BlockPos>): Boolean {
    val player = body.player
    val facing = Direction.fromYRot(player.yRot.toDouble())
    val directions = listOf(facing) + Direction.Plane.HORIZONTAL.filter { it != facing }.shuffled(navigator.random)
    val name = resource.name.lowercase(Locale.ROOT)
    val height = resource.depth
    return when {
        resource == Resource.GRAVEL && depth() <= SHALLOW ->
            walkToSurface("gravel", 3.0) { it.`is`(Blocks.GRAVEL) } || explore()
        resource == Resource.LOGS -> walkToSurface("trees", 8.0) { it.`is`(BlockTags.LEAVES) } || explore()
        resource == Resource.STONE -> directions.any { direction ->
            listener.step("mining down for stone towards $direction")
            digStairsDown(direction, 6) > 0
        }
        height != null && player.blockY > height + 4 -> {
            listener.step("mining down for $name from y=${player.blockY}")
            digShaft(player.blockY - height) { findBlock(resource, emptySet(), allows) == null } > 0 ||
                directions.any { digStairsDown(it, 6) > 0 } || directions.any { crossCave(it) }
        }
        else -> directions.any { direction ->
            listener.step("tunnelling for $name towards $direction at y=${player.blockY}")
            digTunnel(direction, 32) { findBlock(resource, emptySet(), allows) == null } > 0
        } || directions.any { crossCave(it) }
    }
}

/**
 * Crosses a cave that closes it in towards [direction], unless monsters are there: new rock is nearer than the surface.
 *
 * @agent claude-opus-5-6
 */
private suspend fun Agent.crossCave(direction: Direction): Boolean {
    val feet = body.player.blockPosition()
    val beyond = feet.relative(direction, CAVE_WIDTH)
    if (isHaunted(body.level, feet) || isHaunted(body.level, beyond)) return false
    listener.step("crossing a cave to ${beyond.toShortString()}")
    return goTo(Vec3.atBottomCenterOf(beyond), 4.0) == Ending.ARRIVED
}

/**
 * Less deep than this, new ground above shows more than a tunnel.
 */
private const val SHALLOW = 8

private const val CAVE_WIDTH = 16

private const val FAR = 40
private const val FAR_DEPTH = 80
private const val MAX_DIG_TICKS = 2_500.0

/**
 * How many blocks farther off, the soonest dug to first, it thinks about.
 */
private const val CANDIDATES = 48

/**
 * From this near, the way to a block is part of mining it.
 */
private const val NEAR = 6.0

/**
 * One gravel in ten drops flint, so this many nearly always do.
 */
private const val MAX_SIFTS = 40

/**
 * How many blocks out of reach it tries before it looks elsewhere.
 */
private const val MAX_SKIPPED = 2

/**
 * Blocks this near one out of reach are not tried either.
 */
private const val SKIPPED_AROUND = 2
