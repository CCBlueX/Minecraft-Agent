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

import net.ccbluex.agent.math.AABB
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.market.Economy
import net.ccbluex.agent.skills.market.MenuButton
import net.ccbluex.agent.skills.market.Trading
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.block.Block
import net.ccbluex.agent.world.block.BlockStateProperties
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.block.Fluid
import net.ccbluex.agent.world.entity.EndCrystal
import net.ccbluex.agent.world.entity.Enemy
import net.ccbluex.agent.world.entity.Player
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Items
import kotlin.math.abs

/**
 * Portal-cage inspection, dimension-aware `/rtp` menu selection and Nether/End resource-node scanning helpers backing
 * [PortalSafety].
 *
 * @agent gemini-4-neon
 */
internal object DimensionLoops {

    private val NETHER_PORTAL: Block = Block.of("nether_portal")
    private val END_PORTAL: Block = Block.of("end_portal")
    private val CRYING_OBSIDIAN: Block = Block.of("crying_obsidian")
    private val NETHER_QUARTZ_ORE: Block = Block.of("nether_quartz_ore")
    private val NETHER_GOLD_ORE: Block = Block.of("nether_gold_ore")
    private val CHORUS_FLOWER: Block = Block.of("chorus_flower")
    private val CHORUS_PLANT: Block = Block.of("chorus_plant")
    private val QUARTZ: Item = Item.of("quartz")
    private val GOLD_NUGGET: Item = Item.of("gold_nugget")

    private const val CRYSTAL_AMBUSH_RANGE = 7.0
    private const val ANCHOR_AMBUSH_RADIUS = 5
    private const val MAX_CAGE_BFS_CELLS = 18
    private const val RESOURCE_SCAN_CAP = 16
    private const val RESOURCE_Y_RANGE = 6

    fun findNearbyPortal(level: Level, center: BlockPos, radius: Int): BlockPos? {
        val r = radius.coerceIn(1, 8)
        var best: BlockPos? = null
        var bestDist = Double.POSITIVE_INFINITY
        for (dy in -1..2) {
            for (dx in -r..r) {
                for (dz in -r..r) {
                    val pos = center.offset(dx, dy, dz)
                    val state = level.getBlockState(pos)
                    if (!state.`is`(NETHER_PORTAL) && !state.`is`(END_PORTAL)) continue
                    val dist = pos.distSqr(center)
                    if (dist < bestDist) {
                        best = pos
                        bestDist = dist
                    }
                }
            }
        }
        return best
    }

    fun detectCageBreakTarget(level: Level, feet: BlockPos, portal: BlockPos): BlockPos? {
        if (!isEnclosedByHardWalls(level, feet, portal)) return null
        return Direction.Plane.HORIZONTAL
            .flatMap { dir -> listOf(feet.relative(dir).above(), feet.relative(dir)) }
            .filter { pos -> !isPassable(level, pos) && level.getBlockState(pos).getDestroySpeed(level, pos) >= 0f }
            .minByOrNull { pos -> level.getBlockState(pos).getDestroySpeed(level, pos) }
    }

    private fun isEnclosedByHardWalls(level: Level, feet: BlockPos, portal: BlockPos): Boolean {
        val visited = LinkedHashSet<BlockPos>().apply { add(feet) }
        val queue = ArrayDeque<BlockPos>().apply { addLast(feet) }
        var hardWallSeen = false
        while (queue.isNotEmpty() && visited.size < MAX_CAGE_BFS_CELLS) {
            val cur = queue.removeFirst()
            if (maxOf(abs(cur.x - portal.x), abs(cur.z - portal.z)) >= 3) return false
            for (dir in Direction.Plane.HORIZONTAL) {
                val next = cur.relative(dir)
                val step = walkableNeighbor(level, cur, next)
                if (step != null) {
                    if (visited.add(step)) queue.addLast(step)
                } else if (isHardWall(level, next) || isHardWall(level, next.above())) {
                    hardWallSeen = true
                }
            }
        }
        return hardWallSeen
    }

    private fun walkableNeighbor(level: Level, cur: BlockPos, next: BlockPos): BlockPos? = when {
        isPassableCell(level, next) -> next
        isPassable(level, cur.above(2)) && isPassableCell(level, next.above()) -> next.above()
        else -> null
    }

    fun hasNearbyLava(level: Level, feet: BlockPos, portal: BlockPos): Boolean =
        scanAroundPair(feet, portal, 2) { pos ->
            level.getFluidState(pos).type == Fluid.LAVA || level.getBlockState(pos).`is`(Blocks.LAVA)
        }

    fun hasNearbyCobweb(level: Level, feet: BlockPos, portal: BlockPos): Boolean =
        scanAroundPair(feet, portal, 2) { pos -> level.getBlockState(pos).`is`(Blocks.COBWEB) }

    fun findCobwebPos(level: Level, feet: BlockPos): BlockPos? =
        BlockPos.betweenClosed(feet.offset(-1, 0, -1), feet.offset(1, 2, 1))
            .firstOrNull { level.getBlockState(it).`is`(Blocks.COBWEB) }
            ?.immutable()

    fun hasCrystalOrAnchorAmbush(level: Level, portal: BlockPos): Boolean {
        val box = AABB(portal).inflate(CRYSTAL_AMBUSH_RANGE)
        if (level.getEntitiesOfClass(EndCrystal::class.java, box) { it.isAlive }.isNotEmpty()) return true
        if (level.dimension() == Level.NETHER) return false
        return BlockPos.betweenClosed(
            portal.offset(-ANCHOR_AMBUSH_RADIUS, -2, -ANCHOR_AMBUSH_RADIUS),
            portal.offset(ANCHOR_AMBUSH_RADIUS, 3, ANCHOR_AMBUSH_RADIUS),
        ).any { pos ->
            val state = level.getBlockState(pos)
            state.`is`(Blocks.RESPAWN_ANCHOR) &&
                (state.getOptionalValue(BlockStateProperties.RESPAWN_ANCHOR_CHARGES) ?: 0) > 0
        }
    }

    fun findPortalCamper(agent: Agent, senses: Senses, portal: BlockPos, radius: Double): Player? {
        val self = agent.body.player
        return agent.body.players()
            .filter { other ->
                other !== self && other.isAlive && !other.isSpectator && senses.isOpponent(other) &&
                    portal.closerToCenterThan(other.position(), radius)
            }
            .minByOrNull { it.distanceTo(self) }
    }

    fun rtpPlan(senses: Senses, dimensionId: String): DimensionRtpPlan? {
        val tp = senses.commands.teleport
        val cmd = tp.randomTeleport?.takeIf { it.isNotBlank() } ?: return null
        val explicit = tp.dimensionRandomTeleport[dimensionId]
        if (explicit != null) return DimensionRtpPlan(dimensionId, cmd, explicit)
        if (tp.randomTeleportMenu.isEmpty()) return DimensionRtpPlan(dimensionId, cmd, emptyList())
        val steps = when (dimensionId) {
            Level.NETHER -> listOf(MenuButton.ByName("Nether"))
            Level.END -> listOf(MenuButton.ByName("End"))
            else -> tp.randomTeleportMenu
        }
        return DimensionRtpPlan(dimensionId, cmd, steps)
    }

    fun findResources(level: Level, center: BlockPos, range: Double): List<DimensionResourceTarget> =
        when (level.dimension()) {
            Level.NETHER -> scanNetherResources(level, center, range)
            Level.END -> scanEndResources(level, center, range)
            else -> SmpFarm.findHarvestableStalks(level, center, range).map { pos ->
                val block = level.getBlockState(pos).block
                DimensionResourceTarget(Level.OVERWORLD, DimensionResourceKind.OVERWORLD_CROPS, pos, block.asItem())
            }
        }

    fun recommendedKind(dimensionId: String, economy: Economy?): DimensionResourceKind = when (dimensionId) {
        Level.END -> DimensionResourceKind.END_CHORUS
        Level.NETHER -> bestNetherResourceKind(economy)
        else -> DimensionResourceKind.OVERWORLD_CROPS
    }

    private fun bestNetherResourceKind(economy: Economy?): DimensionResourceKind {
        if (economy == null) return DimensionResourceKind.NETHER_QUARTZ
        val quartzVal = maxUnitValue(economy, QUARTZ)
        val goldVal = maxUnitValue(economy, Items.GOLD_INGOT) * 0.5
        val blazeVal = maxUnitValue(economy, Items.BLAZE_ROD)
        return when {
            blazeVal > quartzVal && blazeVal > goldVal -> DimensionResourceKind.NETHER_BLAZE
            goldVal > quartzVal -> DimensionResourceKind.NETHER_GOLD
            else -> DimensionResourceKind.NETHER_QUARTZ
        }
    }

    private fun maxUnitValue(economy: Economy, item: Item): Double {
        val direct = Trading.directUnitPrice(economy, item)
        val order = Trading.bestOrderFor(economy, item, 64)?.unitPrice ?: 0.0
        return maxOf(direct, order)
    }

    private fun scanNetherResources(level: Level, center: BlockPos, range: Double): List<DimensionResourceTarget> {
        val out = ArrayList<DimensionResourceTarget>()
        val r = range.toInt().coerceIn(1, RESOURCE_SCAN_CAP)
        val maxDistSqr = range * range
        for (dy in -RESOURCE_Y_RANGE..RESOURCE_Y_RANGE) {
            for (dx in -r..r) {
                for (dz in -r..r) {
                    val pos = center.offset(dx, dy, dz)
                    if (pos.distSqr(center) > maxDistSqr) continue
                    val state = level.getBlockState(pos)
                    when {
                        state.`is`(NETHER_QUARTZ_ORE) -> out += DimensionResourceTarget(
                            Level.NETHER,
                            DimensionResourceKind.NETHER_QUARTZ,
                            pos,
                            QUARTZ,
                        )
                        state.`is`(NETHER_GOLD_ORE) -> out += DimensionResourceTarget(
                            Level.NETHER,
                            DimensionResourceKind.NETHER_GOLD,
                            pos,
                            GOLD_NUGGET,
                        )
                    }
                }
            }
        }
        val box = AABB(center).inflate(range, RESOURCE_Y_RANGE.toDouble(), range)
        val blazes = level.getEntitiesOfClass(Enemy::class.java, box) { it.isAlive && it.typeId == "minecraft:blaze" }
        for (mob in blazes) {
            out += DimensionResourceTarget(
                Level.NETHER,
                DimensionResourceKind.NETHER_BLAZE,
                mob.blockPosition(),
                Items.BLAZE_ROD,
            )
        }
        out.sortBy { it.pos.distSqr(center) }
        return out
    }

    private fun scanEndResources(level: Level, center: BlockPos, range: Double): List<DimensionResourceTarget> {
        val out = ArrayList<DimensionResourceTarget>()
        val r = range.toInt().coerceIn(1, RESOURCE_SCAN_CAP)
        val maxDistSqr = range * range
        for (dy in -2..RESOURCE_Y_RANGE) {
            for (dx in -r..r) {
                for (dz in -r..r) {
                    val pos = center.offset(dx, dy, dz)
                    if (pos.distSqr(center) > maxDistSqr) continue
                    val state = level.getBlockState(pos)
                    if (state.`is`(CHORUS_FLOWER) || state.`is`(CHORUS_PLANT)) {
                        out += DimensionResourceTarget(
                            Level.END,
                            DimensionResourceKind.END_CHORUS,
                            pos,
                            Items.CHORUS_FRUIT,
                        )
                    }
                }
            }
        }
        out.sortWith(
            compareByDescending<DimensionResourceTarget> { level.getBlockState(it.pos).`is`(CHORUS_FLOWER) }
                .thenBy { it.pos.distSqr(center) },
        )
        return out
    }

    private fun scanAroundPair(a: BlockPos, b: BlockPos, radius: Int, predicate: (BlockPos) -> Boolean): Boolean {
        val check = { origin: BlockPos ->
            BlockPos.betweenClosed(origin.offset(-radius, -1, -radius), origin.offset(radius, 2, radius)).any(predicate)
        }
        return check(a) || (a != b && check(b))
    }

    private fun isPassableCell(level: Level, feet: BlockPos): Boolean =
        isPassable(level, feet) && isPassable(level, feet.above())

    private fun isPassable(level: Level, pos: BlockPos): Boolean {
        val state = level.getBlockState(pos)
        return state.`is`(NETHER_PORTAL) || state.`is`(END_PORTAL) || state.getCollisionShape(level, pos).isEmpty
    }

    private fun isHardWall(level: Level, pos: BlockPos): Boolean {
        val state = level.getBlockState(pos)
        return state.`is`(Blocks.OBSIDIAN) || state.`is`(CRYING_OBSIDIAN) || state.`is`(Blocks.BEDROCK) ||
            state.getDestroySpeed(level, pos) >= 20f
    }
}
