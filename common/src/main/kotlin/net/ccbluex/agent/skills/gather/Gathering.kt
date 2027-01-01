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
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.world.block.BlockTags
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.entity.Inventory
import java.util.Locale
import java.util.function.Predicate

/**
 * Mines [count] blocks of [resource] in sight that [allows] lets it, nearest first, and picks up what they drop; with
 * none in sight it looks further, see [search]. Stops once it no longer carries a pickaxe that mines it, as one that
 * broke on the way. Whether it mined any, or got somewhere new to look.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
@JvmOverloads
public suspend fun Agent.gather(
    resource: Resource,
    count: Int,
    allows: Predicate<BlockPos> = Predicate { true },
): Boolean {
    val skipped = HashSet<BlockPos>()
    var mined = 0
    while (body.player.isAlive && mined < count && skipped.size < MAX_SKIPPED) {
        if (pickaxeTier() < resource.tier) return mined > 0
        val target = findBlock(resource, skipped, allows) ?: break
        if (!mine(target)) {
            skipped += target
            continue
        }
        mined++
    }
    if (mined > 0) {
        listener.step("gathered ${resource.name.lowercase(Locale.ROOT)} x$mined")
        return true
    }
    return body.player.isAlive && pickaxeTier() >= resource.tier && search(resource, allows)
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
    val level = body.level
    val (radius, depth) = if (resource == Resource.STONE) 8 to 3 else 24 to 12
    return level.nearestBlocks(body.player.blockPosition(), radius, depth, 16) { pos, state ->
        val dry = BlockPos.betweenClosed(pos.offset(-2, -2, -2), pos.offset(2, 2, 2))
            .none { !level.getFluidState(it).isEmpty }
        resource.matches(state) && skipped.none { it.distChessboard(pos) <= SKIPPED_AROUND } &&
            level.isExposed(pos) && allows.test(pos) && dry
    }.firstOrNull { resource != Resource.LOGS || isTree(it) }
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
                directions.any { digStairsDown(it, 6) > 0 }
        }
        else -> directions.any { direction ->
            listener.step("tunnelling for $name towards $direction at y=${player.blockY}")
            digTunnel(direction, 32) { findBlock(resource, emptySet(), allows) == null } > 0
        }
    }
}

/**
 * Less deep than this, new ground above shows more than a tunnel.
 */
private const val SHALLOW = 8

/**
 * How many blocks out of reach it tries before it looks elsewhere.
 */
private const val MAX_SKIPPED = 2

/**
 * Blocks this near one out of reach are not tried either.
 */
private const val SKIPPED_AROUND = 2
