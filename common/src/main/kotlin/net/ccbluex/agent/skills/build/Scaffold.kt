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

package net.ccbluex.agent.skills.build

import it.unimi.dsi.fastutil.longs.LongSet
import net.ccbluex.agent.math.AABB
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.navigation.Ending
import net.ccbluex.agent.navigation.PlaceableBlocks
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.ItemMatch
import net.ccbluex.agent.skills.count
import net.ccbluex.agent.skills.dig
import net.ccbluex.agent.skills.gather.pickUpItems
import net.ccbluex.agent.skills.placeBlock
import net.ccbluex.agent.tick.tickConditional
import net.ccbluex.agent.tick.tickUntil
import net.ccbluex.agent.world.block.BlockState
import net.ccbluex.agent.world.block.BlockStateProperties
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.entity.ItemEntity
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.ItemStack

/**
 * The spare blocks of a build, those carried beyond what is left to place, which the player stands on where no face
 * shows from the ground; [placed] keeps where they went, so one comes down again when a spot needs it and none is
 * carried, and all of them once the build is done.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal class Scaffold(
    private val agent: Agent,
    private val blueprint: Map<BlockPos, BlockState>,
    private val reserved: LongSet,
) : PlaceableBlocks {

    /**
     * How far above its feet the player has its eyes while it places.
     */
    val eyeHeight = agent.body.player.motionTraits().sneakingEyeHeight
    val placed = HashSet<BlockPos>()
    private val spareItems = HashSet<Item>()

    /**
     * Whether the block at [pos] is one put up as a spare: one [placed] knows, or of a kind put up as one before,
     * as walks outside [walkTo] may put one up too.
     */
    fun isOwn(pos: BlockPos): Boolean =
        pos in placed || agent.body.level.getBlockState(pos).block.asItem() in spareItems

    /**
     * Blocks of the build that had a spot to place them from only on a spare block, while none was carried.
     */
    val lacking = HashSet<BlockPos>()
    private val items = blueprint.values.mapTo(HashSet()) { it.block.asItem() }

    /**
     * Whether part of the build goes over [stand], up to a few blocks above the head.
     */
    fun isCovered(stand: Vec3): Boolean {
        val feet = BlockPos.containing(stand)
        return (2..6).any { feet.above(it) in blueprint }
    }

    /**
     * Whether [stand] is on top of a block of the build, where the walk to it is narrower than on the ground.
     */
    fun isOnBuild(stand: Vec3): Boolean = BlockPos.containing(stand).below() in blueprint

    /**
     * Whether [stack] is a block no part of the build takes.
     */
    fun isSpare(stack: ItemStack): Boolean = PlaceableBlocks.DEFAULT.isPlaceable(stack) && stack.item !in items

    override fun isPlaceable(stack: ItemStack): Boolean {
        if (!PlaceableBlocks.DEFAULT.isPlaceable(stack)) return false
        if (stack.item !in items) return true
        val needed = blueprint.count { (pos, state) ->
            state.block.asItem() == stack.item && !isBuilt(agent.body.level, pos, state)
        }
        return agent.body.player.inventory.count(ItemMatch.of(stack.item)) > needed
    }

    /**
     * Whether a spare block is carried.
     */
    fun carriesSpare(): Boolean {
        val inventory = agent.body.player.inventory
        return (0 until Inventory.INVENTORY_SIZE).any { isPlaceable(inventory.getItem(it)) }
    }

    /**
     * Whether a spare block is carried, or put up and free to come down again.
     */
    fun hasSpare(): Boolean =
        carriesSpare() || placed.any { it !in blueprint && !agent.body.level.getBlockState(it).canBeReplaced() }

    /**
     * Whether a spare block could go at [pos] to stand on: on solid ground, and nowhere the build keeps for itself.
     */
    fun canPlace(pos: BlockPos): Boolean {
        val level = agent.body.level
        return pos.asLong() !in reserved && level.getBlockState(pos).canBeReplaced() &&
            !level.getBlockState(pos.below()).getCollisionShape(level, pos.below()).isEmpty
    }

    /**
     * Puts a spare block at [pos] from beside it, stepping off the spot first; false when none is carried, there is
     * nowhere beside it to stand, or it did not stay.
     */
    suspend fun put(pos: BlockPos): Boolean {
        val player = agent.body.player
        val slot = (0 until Inventory.INVENTORY_SIZE).firstOrNull { isPlaceable(player.inventory.getItem(it)) }
            ?: return false
        if (!stepOff(pos)) return false
        if (!agent.placeBlock(slot, pos)) return false
        placed += pos
        spareItems += agent.body.level.getBlockState(pos).block.asItem()
        return true
    }

    /**
     * Steps out of [pos] onto a cell beside it when the player is in it; false when there is none to stand on.
     */
    suspend fun stepOff(pos: BlockPos): Boolean {
        if (!agent.body.player.boundingBox.intersects(AABB(pos))) return true
        val beside = Direction.Plane.HORIZONTAL.map(pos::relative)
            .firstOrNull { canPlace(it) && agent.body.level.getBlockState(it.above()).canBeReplaced() } ?: return false
        walkTo(Vec3.atBottomCenterOf(beside), 0.3)
        return true
    }

    /**
     * Spare blocks put up beside a block of the build with nothing else to place it against, by the block they hold
     * out a face to; they stay up until it stands.
     */
    val props = HashMap<BlockPos, BlockPos>()

    /**
     * Puts a spare block in the [propCell] of [pos], taking one put up elsewhere back first when none is carried;
     * false when it has none or none could be put.
     */
    suspend fun prop(pos: BlockPos): Boolean {
        val cell = propCell(pos) ?: return false
        if (!carriesSpare() && !free(cell)) return false
        if (!put(cell)) return false
        props[cell] = pos
        return true
    }

    /**
     * Where a spare block next to [pos] gives it a face to go against: first where the block faces, as a stair or
     * hopper takes its facing from the face it is placed against, then under it; outside the build first, else in a
     * cell of the build whose block comes later, such as a wire beside a piston walled in all round, never one below,
     * whose block comes first and gives the face itself. Null when no such cell has something to put one against.
     */
    fun propCell(pos: BlockPos): BlockPos? {
        val level = agent.body.level
        val facing = blueprint[pos]?.let { state ->
            state.getOptionalValue(BlockStateProperties.FACING)
                ?: state.getOptionalValue(BlockStateProperties.HORIZONTAL_FACING)
        }
        val sides = (listOfNotNull(facing) + Direction.DOWN + Direction.Plane.HORIZONTAL + Direction.UP)
            .distinct()
            .map(pos::relative)
        fun canHold(cell: BlockPos) = level.getBlockState(cell).canBeReplaced() && Direction.entries.any { side ->
            !level.getBlockState(cell.relative(side)).getCollisionShape(level, cell.relative(side)).isEmpty
        }
        fun isLater(cell: BlockPos) = cell.y >= pos.y &&
            blueprint[cell]?.let { !follows(it) && it.fluidState.isEmpty } == true
        return sides.firstOrNull { it.asLong() !in reserved && canHold(it) }
            ?: sides.firstOrNull { isLater(it) && canHold(it) }
    }

    /**
     * Walks to [spot], within [radius]; the walk may pillar or bridge on spare blocks, and [placed] keeps where. With
     * no way there, the spare blocks walls the player in with come down, and from under the build, where the nearest
     * the walk gets may be a pocket right below the spot, it walks out first; then it tries once more.
     */
    suspend fun walkTo(spot: Vec3, radius: Double) {
        if (walk(spot, radius) != Ending.UNREACHABLE || escaping) return
        escaping = true
        try {
            val feet = BlockPos.containing(agent.body.player.position())
            val walls = Direction.Plane.HORIZONTAL.flatMap { listOf(feet.relative(it).above(), feet.relative(it)) }
                .filter { isOwn(it) && mayComeDown(it) }
            walls.forEach { take(it) }
            val covered = isCovered(agent.body.player.position())
            if (walls.isEmpty() && !covered) return
            if (covered) outside()?.let { walk(Vec3.atBottomCenterOf(it), 0.5) }
            walk(spot, radius)
        } finally {
            escaping = false
        }
    }

    private var escaping = false

    /**
     * One walk to [spot]; one that got nowhere in eight seconds counts as [Ending.UNREACHABLE], as a jump the player
     * cannot make is tried again and again.
     */
    private suspend fun walk(spot: Vec3, radius: Double): Ending? {
        val navigator = agent.navigator
        val options = navigator.options
        val before = navigator.placement
        val start = agent.body.player.position()
        navigator.options = options.copy(canPlace = true, placeableBlocks = this)
        var ending: Ending? = null
        var stalled = false
        navigator.moveTo(spot, radius) { ending = it }
        try {
            tickUntil { ticks ->
                navigator.placement?.takeIf { it !== before }?.let {
                    placed += it.pos
                    spareItems += agent.body.level.getBlockState(it.pos).block.asItem()
                }
                ending != null || ticks >= 160 || !agent.body.player.isAlive
            }
            stalled = ending == null && agent.body.player.position().distanceTo(start) < 1.0
        } finally {
            if (ending == null) navigator.stop()
            navigator.options = options
        }
        return if (stalled) Ending.UNREACHABLE else ending
    }

    /**
     * The free spot on the ground right outside the build's bottom layer nearest the player, if any.
     */
    private fun outside(): BlockPos? {
        val level = agent.body.level
        val keys = blueprint.keys
        val minX = keys.minOf { it.x } - 1
        val maxX = keys.maxOf { it.x } + 1
        val minZ = keys.minOf { it.z } - 1
        val maxZ = keys.maxOf { it.z } + 1
        val y = keys.minOf { it.y }
        return BlockPos.betweenClosed(BlockPos(minX, y, minZ), BlockPos(maxX, y, maxZ)).map { it.immutable() }
            .filter { it.x == minX || it.x == maxX || it.z == minZ || it.z == maxZ }
            .filter {
                level.getBlockState(it).canBeReplaced() &&
                    level.getBlockState(it.above()).canBeReplaced() &&
                    !level.getBlockState(it.below()).canBeReplaced()
            }
            .minByOrNull { it.distToCenterSqr(agent.body.player.position()) }
    }

    /**
     * Digs out what was put up outside the build but the [props] whose block is still missing, nearest first and
     * each pillar top down, and picks the blocks up again; with [around], only what stands in the cell of one of
     * these blocks or where the player would stand to place it.
     *
     * @agent gemini-4-neon
     */
    suspend fun clear(around: Collection<BlockPos>? = null) {
        val failed = HashSet<BlockPos>()
        while (agent.body.player.isAlive) {
            val pos = nearest(null) { pos ->
                pos !in failed && (around == null || around.any { isInStand(pos, it) })
            } ?: return
            if (!take(pos)) failed += pos
        }
    }

    /**
     * Takes back the spare block nearest the player but [keep], not the one it stands on, when a spot needs one and
     * none is carried; digging all of them would cost seconds each. False when none is left.
     */
    suspend fun free(keep: BlockPos?): Boolean {
        val level = agent.body.level
        val player = agent.body.player
        val pos = nearest(keep) {
            !level.getBlockState(it).canBeReplaced() && !player.boundingBox.intersects(AABB(it.above()))
        } ?: return false
        return take(pos)
    }

    /**
     * The spare block nearest the player that may come down and [matches]: the top of its pillar, not [keep].
     */
    private fun nearest(keep: BlockPos?, matches: (BlockPos) -> Boolean): BlockPos? {
        val position = agent.body.player.position()
        return placed.filter { pos -> pos != keep && pos.above() !in placed && matches(pos) && mayComeDown(pos) }
            .minByOrNull { it.distToCenterSqr(position) }
    }

    /**
     * Whether the spare block at [pos] may come down: neither a prop whose block is still missing, nor one holding
     * back a liquid, which would flow where the player stands; the water in a waterlogged block stays in it.
     */
    private fun mayComeDown(pos: BlockPos): Boolean {
        val level = agent.body.level
        val held = props[pos]
        val holdsUnbuilt = held != null && blueprint[held]?.let { !isBuilt(level, held, it) } == true
        return pos !in blueprint && !holdsUnbuilt &&
            Direction.entries.none { it != Direction.DOWN && isLiquid(level.getBlockState(pos.relative(it))) }
    }

    /**
     * Digs the block at [pos], a spare one or one placed wrong, and picks it up; false when the dig failed.
     */
    suspend fun take(pos: BlockPos): Boolean {
        val level = agent.body.level
        val inventory = agent.body.player.inventory
        val state = level.getBlockState(pos)
        if (!state.canBeReplaced()) {
            val item = ItemMatch.of(state.block.asItem())
            val carried = inventory.count(item)
            if (!agent.dig(pos, forDrops = false)) {
                val spot = Direction.Plane.HORIZONTAL.asSequence().map(pos::relative)
                    .filter { level.getBlockState(it).getCollisionShape(level, it).isEmpty }
                    .flatMap { agent.standSpots(Vec3.atCenterOf(it), pos, this) }
                    .firstOrNull() ?: return false
                walkTo(spot, 0.3)
                if (!agent.dig(pos, forDrops = false)) return false
            }
            val center = Vec3.atCenterOf(pos)
            tickConditional(20) {
                val dropBox = AABB.ofSize(center, 3.0, 3.0, 3.0)
                inventory.count(item) > carried ||
                    level.getEntitiesOfClass(ItemEntity::class.java, dropBox).isNotEmpty()
            }
            if (inventory.count(item) <= carried) agent.pickUpItems(center, 1.5, 100)
        }
        props -= pos
        placed -= pos
        return true
    }
}

/**
 * Whether [cell] is [pos] or in a column [clicks] takes stand spots from to place [pos], feet to head.
 *
 * @agent claude-opus-5-5
 */
internal fun isInStand(cell: BlockPos, pos: BlockPos): Boolean {
    val x = cell.x - pos.x
    val z = cell.z - pos.z
    return (x in -1..1 && z in -3..3 || z in -1..1 && x in -3..3) && cell.y - pos.y in -3..3
}
