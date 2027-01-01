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

import it.unimi.dsi.fastutil.longs.LongOpenHashSet
import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.math.AABB
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.navigation.Ending
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.buildingSlot
import net.ccbluex.agent.skills.gather.canSeeFluidFromHere
import net.ccbluex.agent.skills.gather.isSafeToOpen
import net.ccbluex.agent.skills.gather.pourBucket
import net.ccbluex.agent.skills.gather.scoopFluidAt
import net.ccbluex.agent.skills.gather.slotOfItem
import net.ccbluex.agent.skills.goTo
import net.ccbluex.agent.skills.seenPoint
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.ClipContext
import net.ccbluex.agent.world.HitResult
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.block.Fluid
import net.ccbluex.agent.world.item.Items

/**
 * Casts the missing obsidian of [site] from lava within [lavaRadius] blocks, one bucket a block: lava poured next to
 * flowing water cools where it stands.
 *
 * @agent claude-opus-5-6
 */
@OptIn(ExperimentalAgentApi::class)
internal abstract class PortalCast(
    protected val agent: Agent,
    protected val site: PortalSite,
    protected val lavaRadius: Int,
) {

    protected val level get() = agent.body.level
    protected val feet get() = agent.body.player.blockPosition()

    /**
     * Casts the whole frame; why it failed, or null.
     */
    abstract suspend fun cast(): String?

    protected fun isCast(cell: BlockPos): Boolean = level.getBlockState(cell).`is`(Blocks.OBSIDIAN)

    /**
     * The blocks of the mold and the cells it leaves open, which no walk breaks or fills.
     */
    protected var mold: Collection<BlockPos> = emptyList()

    protected suspend fun walk(pos: BlockPos, radius: Double): Boolean {
        val options = agent.navigator.options
        val reserved = LongOpenHashSet(mold.size).apply { mold.forEach { add(it.asLong()) } }
        agent.navigator.options = options.copy(reserved = reserved)
        var ending: Ending? = null
        try {
            for (attempt in 1..STOPPED_WALKS) {
                ending = agent.goTo(Vec3.atBottomCenterOf(pos), radius)
                if (ending != Ending.STOPPED) break
                waitTicks(10)
            }
        } finally {
            agent.navigator.options = options
        }
        if (ending != Ending.ARRIVED) {
            agent.listener.step("walk to ${pos.toShortString()} ended $ending at ${agent.body.player.position()}")
        }
        return ending == Ending.ARRIVED
    }

    /**
     * [walk] as a step of a cast that goes on wherever it ends.
     */
    protected suspend fun walked(pos: BlockPos): String? = null.also { walk(pos, 0.4) }

    protected fun checkSupplies(blocks: Int): String? =
        if (agent.countBuildingBlocks() < blocks) "fewer than $blocks building blocks" else null

    /**
     * Fills the open ones of [cells] with building blocks, stepping to [aside] where the player stands in one.
     */
    protected suspend fun build(cells: List<BlockPos>, aside: BlockPos): String? {
        for (cell in cells.filter { level.getBlockState(it).canBeReplaced() }) {
            val slot = agent.buildingSlot() ?: return "out of building blocks"
            if (agent.body.player.boundingBox.intersects(AABB(cell))) walk(aside, 0.3)
            if (agent.placePortalBlock(slot, cell)) continue
            walk(aside, 0.3)
            if (!agent.placePortalBlock(slot, cell)) return "could not place a block at ${cell.toShortString()}"
        }
        return null
    }

    protected suspend fun pourWater(into: BlockPos, against: BlockPos, face: Direction): String? {
        val poured = agent.pourBucket(Items.WATER_BUCKET, against, face) {
            level.getFluidState(into).type == Fluid.WATER
        }
        return if (poured) null else "could not pour water at ${into.toShortString()}"
    }

    /**
     * Pours carried lava into [cell] against the first of [sides] in sight; [climb] finds a better stand when none is.
     */
    protected suspend fun pourLava(cell: BlockPos, sides: List<Direction>, climb: suspend () -> Unit): String? {
        repeat(2) { attempt ->
            val click = clickFor(cell, sides)
            if (click == null || attempt > 0 || agent.seenPoint(click.first, click.second) == null) climb()
            val (against, face) = clickFor(cell, sides) ?: return "nothing to pour against at ${cell.toShortString()}"
            if (agent.pourBucket(Items.LAVA_BUCKET, against, face) { isCast(cell) }) return null
        }
        return "no obsidian at ${cell.toShortString()}"
    }

    protected fun clickFor(cell: BlockPos, sides: List<Direction>): Pair<BlockPos, Direction>? {
        val solid = sides.map { cell.relative(it) to it.opposite }
            .filter { (pos, _) -> !level.getBlockState(pos).getCollisionShape(level, pos).isEmpty }
        return solid.firstOrNull { (pos, face) -> agent.seenPoint(pos, face) != null } ?: solid.firstOrNull()
    }

    /**
     * Fills the empty bucket with lava in sight, else from the dry shore nearest to both the player and [cell].
     */
    protected suspend fun fetchLava(cell: BlockPos): Boolean {
        if (agent.slotOfItem(Items.LAVA_BUCKET) != null) return true
        val bucket = agent.slotOfItem(Items.BUCKET) ?: return false
        val sources = PortalFrames.lavaSources(level, site.standPos, lavaRadius)
            .filter { it !in site.frame && level.getBlockState(it.above()).isAir }
        return scoopInSight(bucket, sources) || scoopFromShore(bucket, sources, cell)
    }

    private suspend fun scoopInSight(bucket: Int, sources: List<BlockPos>): Boolean {
        val near = sources.filter { agent.canSeeFluidFromHere(it) }.minByOrNull { it.distSqr(feet) } ?: return false
        return agent.scoopFluidAt(bucket, near, Items.LAVA_BUCKET)
    }

    protected open suspend fun leave(towards: BlockPos) {}

    private suspend fun scoopFromShore(bucket: Int, sources: List<BlockPos>, cell: BlockPos): Boolean {
        val start = feet
        val shores = sources.mapNotNull { source -> shoreOf(source, start, cell)?.let { source to it } }
            .sortedBy { (_, shore) -> shore.distSqr(start) + shore.distSqr(cell) * CELL_WEIGHT }
            .distinctBy { (_, shore) -> shore }.take(6)
        for ((source, shore) in shores) {
            leave(shore)
            agent.listener.step("fetching lava at ${source.toShortString()} from ${shore.toShortString()}")
            walk(shore, 0.3)
            if (scoopInSight(bucket, sources)) return true
        }
        return false
    }

    private fun shoreOf(source: BlockPos, near: BlockPos, cell: BlockPos): BlockPos? =
        (-3..3).flatMap { dx -> (-3..3).map { dz -> source.offset(dx, 1, dz) } }
            .filter { it != site.standPos && it !in site.interior && it !in site.frame && it.below() !in mold }
            .filter { isShore(it, source) || isNiche(it, source) }
            .minByOrNull { it.distSqr(near) + it.distSqr(cell) * CELL_WEIGHT + if (isByLava(it)) LAVA_PENALTY else 0.0 }

    private fun isByLava(stand: BlockPos): Boolean =
        BlockPos.betweenClosed(stand.offset(-1, -1, -1), stand.offset(1, 0, 1))
            .any { level.getFluidState(it).type == Fluid.LAVA }

    private fun isShore(stand: BlockPos, source: BlockPos): Boolean {
        val isClear = isDrySturdyFloor(level, stand.below()) && isClearPortalCell(level, stand) &&
            isClearPortalCell(level, stand.above())
        return isClear && canScoopFrom(stand, source) && Direction.Plane.HORIZONTAL.count { side ->
            val beside = stand.relative(side)
            isClearPortalCell(level, beside) && isClearPortalCell(level, beside.above())
        } >= 2
    }

    /**
     * Whether [stand] is rock right at the edge of [source], where it can dig itself room, as in a cave all lava.
     */
    private fun isNiche(stand: BlockPos, source: BlockPos): Boolean =
        stand.distSqr(source.above()) == 1.0 && level.getBlockState(source.above()).isAir &&
            isDrySturdyFloor(level, stand.below()) && isSafeToOpen(level, listOf(stand, stand.above())) &&
            level.getBlockState(stand).isFaceSturdy(level, stand, Direction.UP)

    private fun canScoopFrom(stand: BlockPos, source: BlockPos): Boolean {
        val eye = Vec3(stand.x + 0.5, stand.y + 1.62, stand.z + 0.5)
        val target = Vec3(source.x + 0.5, source.y + 0.7, source.z + 0.5)
        if (eye.distanceTo(target) > SCOOP_REACH) return false
        val player = agent.body.player
        val clip = ClipContext(eye, target, ClipContext.Block.OUTLINE, player, ClipContext.Fluid.SOURCE_ONLY)
        val hit = level.clip(clip)
        return hit.type == HitResult.Type.BLOCK && hit.blockPos == source
    }

    private companion object {
        const val CELL_WEIGHT = 0.65
        const val LAVA_PENALTY = 40.0
        const val SCOOP_REACH = 4.2
    }
}

private const val STOPPED_WALKS = 3
