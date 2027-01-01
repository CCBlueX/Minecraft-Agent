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
import net.ccbluex.agent.math.AABB
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.navigation.Ending
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.aimAt
import net.ccbluex.agent.skills.canHarvest
import net.ccbluex.agent.skills.craft.GridRecipes
import net.ccbluex.agent.skills.craft.craft
import net.ccbluex.agent.skills.dig
import net.ccbluex.agent.skills.gather.nearestBlocks
import net.ccbluex.agent.skills.gather.pickUpItems
import net.ccbluex.agent.skills.goTo
import net.ccbluex.agent.skills.hold
import net.ccbluex.agent.skills.isBuildingBlock
import net.ccbluex.agent.skills.seenPoint
import net.ccbluex.agent.skills.games.speedrun.OverworldStructures
import net.ccbluex.agent.skills.games.speedrun.lootSpeedrunChest
import net.ccbluex.agent.tick.tickConditional
import net.ccbluex.agent.world.BlockGetter
import net.ccbluex.agent.world.ClipContext
import net.ccbluex.agent.world.HitResult
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.block.BlockEntityType
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.entity.Mob
import net.ccbluex.agent.world.entity.Piglin
import net.ccbluex.agent.world.entity.PiglinBrute
import net.ccbluex.agent.world.entity.Player
import net.ccbluex.agent.world.item.Items
import kotlin.math.abs

private const val DEFAULT_THREAT_RADIUS = 16.0

/**
 * Detected Bastion Remnant resources and guards: [goldBlocks], [gildedBlackstone], loot [chests], nearby [piglins],
 * and hostile [brutes].
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class BastionSite(
    public val goldBlocks: List<BlockPos>,
    public val gildedBlackstone: List<BlockPos>,
    public val chests: List<BlockPos>,
    public val piglins: List<Piglin>,
    public val brutes: List<PiglinBrute>,
) {
    public val isEmpty: Boolean
        get() = goldBlocks.isEmpty() && gildedBlackstone.isEmpty() && chests.isEmpty()
}

/**
 * Outcome of routing gold blocks, gilded blackstone, and chests inside a Bastion Remnant.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class BastionLootResult(
    public val goldBlocksMined: Int,
    public val gildedMined: Int,
    public val chestsLooted: Int,
    public val goldIngotsGained: Int,
    public val boxedUp: Boolean,
)

/**
 * Pure bastion scanning, piglin/brute line-of-sight checks, and aggro-blocking enclosure geometry for safe gold mining
 * and chest looting inside Bastion Remnants.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public object BastionRouting {

    /**
     * Scans within [radius] horizontally and [depth] vertically of [center] for gold blocks, gilded blackstone,
     * bastion chests, piglins, and piglin brutes; null when no bastion loot blocks are present.
     */
    @JvmStatic
    @JvmOverloads
    public fun scan(level: Level, center: BlockPos, radius: Int = 32, depth: Int = 16): BastionSite? {
        val goldBlocks = level.nearestBlocks(center, radius, depth, 16) { _, s -> s.`is`(Blocks.GOLD_BLOCK) }
        val gilded = level.nearestBlocks(center, radius, depth, 16) { _, s -> s.`is`(Blocks.GILDED_BLACKSTONE) }
        val chests = OverworldStructures.findLootChests(level, center, radius, depth)
        if (goldBlocks.isEmpty() && gilded.isEmpty() && chests.isEmpty()) return null
        val box = AABB(
            center.x - radius.toDouble(), center.y - depth.toDouble(), center.z - radius.toDouble(),
            center.x + radius.toDouble(), center.y + depth.toDouble(), center.z + radius.toDouble(),
        )
        val piglins = level.getEntitiesOfClass(Piglin::class.java, box) { it.isAlive && !it.isDeadOrDying }
        val brutes = level.getEntitiesOfClass(PiglinBrute::class.java, box) { it.isAlive && !it.isDeadOrDying }
        return BastionSite(goldBlocks, gilded, chests, piglins, brutes)
    }

    /**
     * All alive piglins and piglin brutes within [radius] of [center].
     */
    @JvmStatic
    @JvmOverloads
    public fun nearbyThreats(level: Level, center: Vec3, radius: Double = DEFAULT_THREAT_RADIUS): List<Mob> {
        val box = AABB(
            center.x - radius, center.y - radius, center.z - radius,
            center.x + radius, center.y + radius, center.z + radius,
        )
        return level.getEntitiesOfClass(Piglin::class.java, box) { it.isAlive && !it.isDeadOrDying } +
            level.getEntitiesOfClass(PiglinBrute::class.java, box) { it.isAlive && !it.isDeadOrDying }
    }

    /**
     * Whether any alive piglin or piglin brute within [radius] currently has unobstructed line of sight to [player].
     */
    @JvmStatic
    @JvmOverloads
    public fun hasThreatLineOfSight(level: Level, player: Player, radius: Double = DEFAULT_THREAT_RADIUS): Boolean {
        val eye = player.eyePosition
        return nearbyThreats(level, player.position(), radius).any { threat ->
            level.clip(ClipContext(threat.eyePosition, eye, ClipContext.Block.COLLIDER, threat)).type ==
                HitResult.Type.MISS
        }
    }

    /**
     * Computes 2-high enclosure wall blocks (plus overhead cap when a threat stands above) around [playerFeet] that
     * block sightlines and melee approaches from [threatPositions] while keeping [targetPos] reachable from inside.
     */
    @JvmStatic
    public fun boxWallCells(
        playerFeet: BlockPos,
        targetPos: BlockPos,
        threatPositions: List<Vec3>,
    ): List<BlockPos> {
        val cells = LinkedHashSet<BlockPos>()
        val targetFoot = BlockPos(targetPos.x, playerFeet.y, targetPos.z)
        for (dir in Direction.Plane.HORIZONTAL) {
            val side = playerFeet.relative(dir)
            if (side == targetPos || side == targetFoot) continue
            cells += side
            cells += side.above()
        }
        val playerEye = playerFeet.y + 1.8
        if (threatPositions.any { it.y > playerEye }) {
            cells += playerFeet.above(2)
        }
        return cells.toList()
    }
}

/**
 * Boxes up in place around the player's current position to hide line of sight and physically block nearby piglins
 * and piglin brutes before opening a bastion chest or mining gold blocks/gilded blackstone at [targetPos]. Returns
 * true when an enclosure was placed or no threats have line of sight.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
@JvmOverloads
public suspend fun Agent.boxUpForBastionAction(
    targetPos: BlockPos,
    threatRadius: Double = DEFAULT_THREAT_RADIUS,
): Boolean {
    val threats = BastionRouting.nearbyThreats(body.level, body.player.position(), threatRadius)
    if (threats.isEmpty()) return false
    val walls = BastionRouting.boxWallCells(body.player.blockPosition(), targetPos, threats.map { it.eyePosition })
    var placedAny = false
    for (cell in walls) {
        if (!body.level.getBlockState(cell).canBeReplaced()) continue
        if (body.level.getBlockEntity(cell.below()) == BlockEntityType.CHEST) continue
        val slot = bastionBuildingSlot() ?: break
        if (placeBoxBlockInPlace(slot, cell)) placedAny = true
    }
    return placedAny || !BastionRouting.hasThreatLineOfSight(body.level, body.player, threatRadius)
}

/**
 * Safely loots a Bastion Remnant chest at [chestPos]: approaches adjacent to it, boxes up to block piglin and brute
 * line of sight before opening, then takes all speedrun-priority items. Returns stacks taken.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
@JvmOverloads
public suspend fun Agent.lootBastionChestSafely(
    chestPos: BlockPos,
    threatRadius: Double = DEFAULT_THREAT_RADIUS,
): Int {
    if (!approachBastionTarget(chestPos)) return 0
    boxUpForBastionAction(chestPos, threatRadius)
    return lootSpeedrunChest(chestPos)
}

/**
 * Mines up to [targetBlocks] Bastion gold blocks (or gilded blackstone when gold blocks are absent or unharvestable)
 * within [radius], boxing up to block piglin and brute line of sight before breaking any gold block. Returns the
 * number of gold blocks and gilded blackstone mined.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
@JvmOverloads
public suspend fun Agent.mineBastionGold(
    targetBlocks: Int = 4,
    radius: Int = 24,
    threatRadius: Double = DEFAULT_THREAT_RADIUS,
): Int {
    val level = body.level
    val center = body.player.blockPosition()
    val gold = level.nearestBlocks(center, radius, 12, targetBlocks) { _, s ->
        s.`is`(Blocks.GOLD_BLOCK) && canHarvest(s)
    }
    val gilded = if (gold.size < targetBlocks) {
        level.nearestBlocks(center, radius, 12, targetBlocks - gold.size) { _, s ->
            s.`is`(Blocks.GILDED_BLACKSTONE) && canHarvest(s)
        }
    } else {
        emptyList()
    }
    val (mined, _) = mineBastionBatch(gold + gilded, Int.MAX_VALUE, threatRadius, targetBlocks)
    craftGoldBlocksToIngots()
    return mined
}

/**
 * Full Bastion Remnant gold-routing split: classifies the Bastion archetype via [BastionRegions.classifyArchetype],
 * safely boxes up against nearby piglins and brutes, prioritizes gold piles on Treasure/Bridge bastions or chests on
 * Stables/Housing bastions, mines gilded blackstone if needed, and crafts mined gold blocks into gold ingots up to
 * [targetGoldIngots].
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
@JvmOverloads
public suspend fun Agent.raidBastionForGold(
    targetGoldIngots: Int = 24,
    radius: Int = 32,
    threatRadius: Double = DEFAULT_THREAT_RADIUS,
): BastionLootResult {
    val inv = body.player.inventory
    val ingotsBefore = totalGoldIngotEquivalent(inv)
    val origin = body.player.blockPosition()
    val site = BastionRouting.scan(body.level, origin, radius)
        ?: return BastionLootResult(0, 0, 0, 0, boxedUp = false)
    val classification = BastionRegions.classifyArchetype(body.level, origin, radius)
    val harvestableGold = site.goldBlocks.filter { canHarvest(body.level.getBlockState(it)) }
    val (goldMined, goldBoxed) = if (classification.prioritizeGoldBlocks) {
        mineBastionBatch(harvestableGold, targetGoldIngots, threatRadius)
    } else { 0 to false }
    val (chestsLooted, chestBoxed) = lootBastionChests(site.chests.take(3), targetGoldIngots, threatRadius)
    val (extraGold, extraGoldBoxed) = if (!classification.prioritizeGoldBlocks) {
        mineBastionBatch(harvestableGold, targetGoldIngots, threatRadius)
    } else { 0 to false }
    val (gildedMined, gildedBoxed) = mineBastionBatch(site.gildedBlackstone.take(6), targetGoldIngots, threatRadius)
    craftGoldBlocksToIngots()
    val gained = (inv.countItem(Items.GOLD_INGOT) - ingotsBefore).coerceAtLeast(0)
    val boxed = goldBoxed || chestBoxed || extraGoldBoxed || gildedBoxed
    return BastionLootResult(goldMined + extraGold, gildedMined, chestsLooted, gained, boxed)
}

private suspend fun Agent.mineBastionBatch(
    targets: List<BlockPos>,
    targetGoldIngots: Int,
    threatRadius: Double,
    limit: Int = Int.MAX_VALUE,
): Pair<Int, Boolean> {
    val inv = body.player.inventory
    var mined = 0
    var boxed = false
    for (pos in targets) {
        if (!body.player.isAlive || mined >= limit || totalGoldIngotEquivalent(inv) >= targetGoldIngots) break
        if (!approachBastionTarget(pos, threatRadius)) continue
        if (boxUpForBastionAction(pos, threatRadius)) boxed = true
        if (dig(pos, forDrops = true)) {
            mined++
            pickUpItems(Vec3.atCenterOf(pos))
        }
    }
    return mined to boxed
}

private suspend fun Agent.lootBastionChests(
    chests: List<BlockPos>,
    targetGoldIngots: Int,
    threatRadius: Double,
): Pair<Int, Boolean> {
    val inv = body.player.inventory
    var looted = 0
    var boxed = false
    for (chest in chests) {
        if (!body.player.isAlive || totalGoldIngotEquivalent(inv) >= targetGoldIngots) break
        if (!approachBastionTarget(chest, threatRadius)) continue
        if (boxUpForBastionAction(chest, threatRadius)) boxed = true
        if (lootSpeedrunChest(chest) > 0) looted++
    }
    return looted to boxed
}

private suspend fun Agent.approachBastionTarget(
    targetPos: BlockPos,
    threatRadius: Double = DEFAULT_THREAT_RADIUS,
): Boolean {
    val feet = body.player.blockPosition()
    if (abs(feet.x - targetPos.x) + abs(feet.z - targetPos.z) == 1 && abs(feet.y - targetPos.y) <= 1) return true
    val threats = BastionRouting.nearbyThreats(body.level, Vec3.atCenterOf(targetPos), threatRadius)
    val stand = findAdjacentBastionStand(body.level, targetPos, feet, threats)
    val goal = if (stand != null) Vec3.atBottomCenterOf(stand) to 0.35 else Vec3.atCenterOf(targetPos) to 2.2
    if (goTo(goal.first, goal.second) == Ending.ARRIVED) return true
    openBoxExitToward(stand ?: targetPos)
    return goTo(goal.first, goal.second) == Ending.ARRIVED
}

private suspend fun Agent.openBoxExitToward(destination: BlockPos) {
    val feet = body.player.blockPosition()
    val dir = Direction.Plane.HORIZONTAL.minByOrNull { feet.relative(it).distSqr(destination) } ?: return
    for (cell in listOf(feet.relative(dir), feet.relative(dir).above())) {
        val state = body.level.getBlockState(cell)
        val isProtected = body.level.getBlockEntity(cell) == BlockEntityType.CHEST || state.`is`(Blocks.GOLD_BLOCK)
        if (!isProtected && !state.canBeReplaced() && state.getDestroySpeed(body.level, cell) in 0f..19.9f) {
            dig(cell, forDrops = false)
        }
    }
}

private suspend fun Agent.placeBoxBlockInPlace(slot: Int, pos: BlockPos): Boolean {
    val level = body.level
    if (!level.getBlockState(pos).canBeReplaced() || body.player.boundingBox.intersects(AABB(pos))) return false
    val support = (listOf(Direction.DOWN) + Direction.Plane.HORIZONTAL + Direction.UP)
        .filter { !level.getBlockState(pos.relative(it)).getCollisionShape(level, pos.relative(it)).isEmpty }
        .firstOrNull { seenPoint(pos.relative(it), it.opposite) != null } ?: return false
    try {
        val hotbar = hold(slot)
        val hit = aimAt(pos.relative(support), support.opposite, hotbar) ?: return false
        body.selectHotbarSlot(hotbar)
        navigator.useItemOn(InteractionHand.MAIN_HAND, hit)
        body.swing(InteractionHand.MAIN_HAND)
        return !tickConditional(10) { takeMovement(); !level.getBlockState(pos).canBeReplaced() }
    } finally {
        body.releaseHotbarSlot()
    }
}

private fun findAdjacentBastionStand(
    level: BlockGetter,
    target: BlockPos,
    near: BlockPos,
    threats: List<Mob>,
): BlockPos? {
    val candidates = Direction.Plane.HORIZONTAL.flatMap { listOf(target.relative(it), target.relative(it).below()) }
        .filter { stand ->
            level.getBlockState(stand.below()).isFaceSturdy(level, stand.below(), Direction.UP) &&
                level.getFluidState(stand.below()).isEmpty &&
                level.getBlockState(stand).getCollisionShape(level, stand).isEmpty &&
                level.getBlockState(stand.above()).getCollisionShape(level, stand.above()).isEmpty
        }
    if (threats.isEmpty()) return candidates.minByOrNull { it.distSqr(near) }
    return candidates.maxByOrNull { stand ->
        val minThreatDist = threats.minOf { it.position().distanceTo(Vec3.atCenterOf(stand)) }
        minThreatDist * 4.0 - stand.distSqr(near) * 0.25
    }
}

private suspend fun Agent.craftGoldBlocksToIngots() {
    val blocks = body.player.inventory.countItem(Items.GOLD_BLOCK)
    if (blocks <= 0) return
    val recipe = GridRecipes.of(Items.GOLD_INGOT)
        .firstOrNull { it.cells.size == 1 && it.cells.first()?.contains(Items.GOLD_BLOCK) == true } ?: return
    craft(recipe, blocks)
}

private fun totalGoldIngotEquivalent(inv: Inventory): Int =
    inv.countItem(Items.GOLD_INGOT) + inv.countItem(Items.GOLD_BLOCK) * 9

private fun Agent.bastionBuildingSlot(): Int? = (0 until Inventory.INVENTORY_SIZE).firstOrNull { slot ->
    val stack = body.player.inventory.getItem(slot)
    !stack.`is`(Items.GOLD_BLOCK) && !stack.`is`(Items.OBSIDIAN) && isBuildingBlock(stack)
}
