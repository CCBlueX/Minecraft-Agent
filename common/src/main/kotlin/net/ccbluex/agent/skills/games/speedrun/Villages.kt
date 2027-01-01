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

package net.ccbluex.agent.skills.games.speedrun

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.math.AABB
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.math.copy
import net.ccbluex.agent.math.getDirectionalInputTowards
import net.ccbluex.agent.navigation.Ending
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.bestSlot
import net.ccbluex.agent.skills.dig
import net.ccbluex.agent.skills.dragon.DragonTactics
import net.ccbluex.agent.skills.eat.Eat
import net.ccbluex.agent.skills.gather.nearestBlocks
import net.ccbluex.agent.skills.gather.pickUpItems
import net.ccbluex.agent.skills.gear.GearScore
import net.ccbluex.agent.skills.goTo
import net.ccbluex.agent.skills.hold
import net.ccbluex.agent.skills.isBuildingBlock
import net.ccbluex.agent.skills.sentHit
import net.ccbluex.agent.skills.useBlock
import net.ccbluex.agent.tick.tickConditional
import net.ccbluex.agent.tick.tickUntil
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.BlockGetter
import net.ccbluex.agent.world.Input
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.block.BedPart
import net.ccbluex.agent.world.block.BlockEntityType
import net.ccbluex.agent.world.block.BlockKind
import net.ccbluex.agent.world.block.BlockStateProperties
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.entity.IronGolem
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.ItemStack
import net.ccbluex.agent.world.item.ItemTags
import net.ccbluex.agent.world.item.Items

private const val PILLAR_STEP_TIMEOUT = 35
private const val GOLEM_PILLAR_REACH = 4.6
private const val CHEST_TAKE_INTERVAL = 2

/**
 * Village features found near the player: hay bales for instant bread, beds for the End one-cycle, loot chests, and
 * iron golems for fast iron ingots.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class VillageSite(
    public val hayBlocks: List<BlockPos>,
    public val beds: List<BlockPos>,
    public val chests: List<BlockPos>,
    public val ironGolems: List<IronGolem>,
) {
    /**
     * What stands nearest to where the village was looked for.
     *
     * @agent claude-opus-5-6
     */
    public val center: BlockPos
        get() = (hayBlocks + beds + chests).firstOrNull() ?: ironGolems.first().blockPosition()
}

/**
 * Summary of items and kills obtained while looting a village.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class VillageLootResult(
    public val hayHarvested: Int,
    public val bedsCollected: Int,
    public val chestItemsTaken: Int,
    public val ironGolemsKilled: Int,
) {
    public val tookAnything: Boolean
        get() = hayHarvested + bedsCollected + chestItemsTaken + ironGolemsKilled > 0
}

/**
 * Scans Overworld structures (villages, shipwrecks, buried treasure, ruined portals) and prioritizes speedrun chest
 * loot.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public object OverworldStructures {

    private val HIGH_PRIORITY_LOOT: Set<Item> = setOf(
        Items.IRON_INGOT, Items.BUCKET, Items.WATER_BUCKET, Items.LAVA_BUCKET,
        Items.FLINT_AND_STEEL, Items.FIRE_CHARGE, Items.OBSIDIAN, Items.ENDER_PEARL, Items.DIAMOND, Items.TNT,
    )

    private val MEDIUM_PRIORITY_LOOT: Set<Item> = setOf(
        Items.GOLD_INGOT, Items.GOLD_BLOCK, Items.FLINT, Items.BREAD, Items.WHEAT, Items.HAY_BLOCK,
        Items.GOLDEN_APPLE, Items.ENCHANTED_GOLDEN_APPLE, Items.SHIELD, Items.BOW, Items.STRING,
        Items.EMERALD, Items.IRON_NUGGET, Items.GOLD_NUGGET, Items.POTION, Items.ARROW,
    )

    /**
     * Scans within [radius] horizontally and [depth] vertically of [center] for village structures (hay bales, beds,
     * chests, and iron golems); null when no village signature is present.
     */
    @JvmStatic
    @JvmOverloads
    public fun findVillage(
        level: Level,
        center: BlockPos,
        radius: Int = 48,
        depth: Int = 16,
    ): VillageSite? {
        val hay = level.nearestBlocks(center, radius, depth, 16) { _, state -> state.`is`(Blocks.HAY_BLOCK) }
        val beds = level.nearestBlocks(center, radius, depth, 16) { _, state ->
            state.`is`(BlockKind.BED) && state.getOptionalValue(BlockStateProperties.BED_PART) != BedPart.HEAD
        }
        val box = AABB(
            center.x - radius.toDouble(), center.y - depth.toDouble(), center.z - radius.toDouble(),
            center.x + radius.toDouble(), center.y + depth.toDouble(), center.z + radius.toDouble(),
        )
        val golems = level.getEntitiesOfClass(IronGolem::class.java, box) { it.isAlive && !it.isDeadOrDying }
            .sortedBy { it.distanceToSqr(Vec3.atCenterOf(center)) }
        if (hay.isEmpty() && beds.isEmpty() && golems.isEmpty()) return null
        val chests = findLootChests(level, center, radius, depth)
        return VillageSite(hay, beds, chests, golems)
    }

    /**
     * Finds lootable chest or container blocks (village, shipwreck, buried treasure, ruined portal) within [radius]
     * horizontally and [depth] vertically of [center].
     */
    @JvmStatic
    @JvmOverloads
    public fun findLootChests(
        level: BlockGetter,
        center: BlockPos,
        radius: Int = 32,
        depth: Int = 12,
    ): List<BlockPos> = level.nearestBlocks(center, radius, depth, 16) { pos, _ ->
        val type = level.getBlockEntity(pos)
        type == BlockEntityType.CHEST || type == BlockEntityType.CONTAINER
    }

    /**
     * Whether [stack] is valuable for an Any% speedrun (iron, gold, flint, buckets, obsidian, food, beds, emeralds,
     * weapons, or armour).
     */
    @JvmStatic
    public fun isSpeedrunLoot(stack: ItemStack): Boolean = lootPriority(stack) > 0

    /**
     * Priority score for looting [stack] from a speedrun chest; 0 when unwanted.
     */
    @JvmStatic
    public fun lootPriority(stack: ItemStack): Int {
        if (stack.isEmpty) return 0
        val item = stack.item
        return when {
            item in HIGH_PRIORITY_LOOT -> 100
            stack.`is`(ItemTags.BEDS) -> 90
            item in MEDIUM_PRIORITY_LOOT -> 70
            GearScore.weaponScore(stack) > 0.0 -> 60
            GearScore.armorSlot(stack) != null -> 55
            Eat.isFood(stack) -> 50
            else -> 0
        }
    }
}

/**
 * Pillars straight up [height] blocks by jumping and placing carried building blocks directly beneath the player's
 * feet; true once the player stands at least [height] blocks higher.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
@JvmOverloads
public suspend fun Agent.pillarUp(height: Int = 3): Boolean {
    if (height <= 0) return true
    val startY = body.player.blockY
    val targetY = startY + height
    val center = Vec3.atBottomCenterOf(body.player.blockPosition())
    if (body.player.position().distanceTo(center) > 0.25) {
        goTo(center, 0.2)
    }
    var placed = 0
    while (body.player.isAlive && body.player.blockY < targetY && placed < height + 2) {
        if (!pillarOneBlock()) break
        placed++
    }
    return body.player.blockY >= targetY
}

/**
 * Executes the speedrun three-block pillar iron-golem kill: walks near [golem], pillars [pillarHeight] blocks up so
 * the golem cannot reach the player, finishes it from above with the best melee weapon, then drops down safely and
 * collects the dropped iron ingots.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
@JvmOverloads
public suspend fun Agent.killIronGolemOnPillar(
    golem: IronGolem,
    pillarHeight: Int = 3,
    timeoutTicks: Int = 400,
): Boolean {
    if (!golem.isAlive) return true
    val spot = findGolemPillarSpot(golem.blockPosition(), pillarHeight)
    val reached = if (spot != null) {
        goTo(Vec3.atBottomCenterOf(spot), 0.35) == Ending.ARRIVED
    } else {
        body.player.distanceTo(golem) <= 2.4f || goTo(golem.position(), 2.0) == Ending.ARRIVED
    }
    if (!reached || !pillarUp(pillarHeight)) return false
    strikeGolemFromPillar(golem, timeoutTicks)
    if (golem.isAlive) return false
    stepOffPillar(golem.position())
    waitTicks(6)
    pickUpItems(golem.position())
    return true
}

private suspend fun Agent.strikeGolemFromPillar(golem: IronGolem, timeoutTicks: Int) {
    val weapon = body.player.inventory.bestSlot(GearScore::weaponScore)
    try {
        val hotbar = if (weapon >= 0) hold(weapon) else -1
        tickUntil { elapsed ->
            val player = body.player
            if (!golem.isAlive || golem.isDeadOrDying || !player.isAlive || elapsed >= timeoutTicks) {
                return@tickUntil true
            }
            takeMovement()
            if (hotbar >= 0) body.selectHotbarSlot(hotbar)
            val aimPoint = golem.boundingBox.center.add(0.0, 0.6, 0.0)
            body.look(ViewRotation.fromVector(aimPoint.subtract(player.eyePosition)), LookPurpose.AIM)
            if (body.attackStrength >= 0.95f && player.distanceTo(golem) <= GOLEM_PILLAR_REACH) body.attack(golem)
            false
        }
    } finally {
        body.releaseHotbarSlot()
    }
}

private fun Agent.findGolemPillarSpot(golemPos: BlockPos, pillarHeight: Int): BlockPos? {
    val level = body.level
    val playerPos = body.player.blockPosition()
    return Direction.Plane.HORIZONTAL.asSequence()
        .map { golemPos.relative(it, 2) }
        .filter { pos ->
            val floor = pos.below()
            level.getBlockState(floor).isFaceSturdy(level, floor, Direction.UP) &&
                (0..(pillarHeight + 1)).all { dy -> level.getBlockState(pos.above(dy)).canBeReplaced() }
        }
        .minByOrNull { it.distSqr(playerPos) }
}

/**
 * Opens the chest at [chestPos] and quickly takes every speedrun-useful item (iron, gold, flint, buckets, food,
 * emeralds, obsidian, beds); returns the number of stacks taken.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
@JvmOverloads
public suspend fun Agent.lootSpeedrunChest(chestPos: BlockPos, timeoutTicks: Int = 120): Int {
    val opened = useBlock(chestPos) { body.containerMenu != null }
    if (!opened) return 0
    var taken = 0
    try {
        tickUntil { elapsed ->
            val menu = body.containerMenu ?: return@tickUntil true
            if (!body.player.isAlive || elapsed >= timeoutTicks) return@tickUntil true
            takeMovement()
            if (elapsed % CHEST_TAKE_INTERVAL != 0) return@tickUntil false
            val bestSlot = menu.slots
                .filter { !it.isPlayerInventory && OverworldStructures.isSpeedrunLoot(it.item) }
                .maxByOrNull { OverworldStructures.lootPriority(it.item) }
                ?: return@tickUntil true
            body.takeFromContainer(bestSlot.index)
            taken++
            false
        }
    } finally {
        if (body.containerMenu != null) body.closeContainer()
    }
    return taken
}

/**
 * Fast village opening: harvests hay bales for bread, collects beds up to [targetBeds] for the End one-cycle, loots
 * village chests, and kills a nearby iron golem from a 3-block pillar when iron is still needed.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
@JvmOverloads
public suspend fun Agent.lootVillage(
    radius: Int = 48,
    targetBeds: Int = 5,
    targetHay: Int = 6,
): VillageLootResult {
    val site = OverworldStructures.findVillage(body.level, body.player.blockPosition(), radius)
        ?: return VillageLootResult(0, 0, 0, 0)
    val hayHarvested = harvestVillageBlocks(site.hayBlocks.take(targetHay)) { true }
    val bedsCollected = harvestVillageBlocks(site.beds) { DragonTactics.bedCount(body.player.inventory) < targetBeds }
    val chestItems = site.chests.take(4).sumOf { if (body.player.isAlive) lootSpeedrunChest(it) else 0 }
    return VillageLootResult(hayHarvested, bedsCollected, chestItems, killVillageGolemIfNeeded(site))
}

private suspend fun Agent.harvestVillageBlocks(blocks: List<BlockPos>, shouldContinue: () -> Boolean): Int {
    var harvested = 0
    for (pos in blocks) {
        if (!body.player.isAlive || !shouldContinue()) break
        if (dig(pos, forDrops = false)) {
            harvested++
            pickUpItems(Vec3.atCenterOf(pos))
        }
    }
    return harvested
}

private suspend fun Agent.killVillageGolemIfNeeded(site: VillageSite): Int {
    val inv = body.player.inventory
    val ironNeeded = inv.countItem(Items.IRON_INGOT) < 4 &&
        inv.countItem(Items.BUCKET) == 0 &&
        inv.countItem(Items.WATER_BUCKET) == 0
    if (!ironNeeded) return 0
    val golem = site.ironGolems.firstOrNull { it.isAlive } ?: return 0
    return if (killIronGolemOnPillar(golem)) 1 else 0
}

private suspend fun Agent.pillarOneBlock(): Boolean {
    val slot = (0 until Inventory.INVENTORY_SIZE).firstOrNull { isBuildingBlock(body.player.inventory.getItem(it)) }
        ?: return false
    val level = body.level
    val placePos = body.player.blockPosition()
    val support = placePos.below()
    if (!level.getBlockState(placePos.above(2)).canBeReplaced()) return false
    var placed = false
    try {
        val hotbar = hold(slot)
        tickUntil { elapsed ->
            val player = body.player
            if (!player.isAlive || elapsed >= PILLAR_STEP_TIMEOUT) return@tickUntil true
            body.selectHotbarSlot(hotbar)
            body.look(ViewRotation(player.yRot, 89f), LookPurpose.STEER)
            if (!level.getBlockState(placePos).canBeReplaced()) {
                placed = true
                takeMovement()
                return@tickUntil player.onGround() && player.blockY > placePos.y
            }
            press(Input.EMPTY.copy(jump = player.onGround() || player.deltaMovement.y > 0.0), exact = true)
            placeUnderFeet(placePos, support)
            false
        }
    } finally {
        body.releaseHotbarSlot()
    }
    return placed && !level.getBlockState(placePos).canBeReplaced()
}

private fun Agent.placeUnderFeet(placePos: BlockPos, support: BlockPos) {
    val player = body.player
    if (player.y < placePos.y + 1.01 || player.boundingBox.intersects(AABB(placePos))) return
    val hit = sentHit(support, Direction.UP) ?: return
    navigator.useItemOn(InteractionHand.MAIN_HAND, hit)
    body.swing(InteractionHand.MAIN_HAND)
}

private suspend fun Agent.stepOffPillar(target: Vec3) {
    val startY = body.player.blockY
    tickConditional(25) {
        val player = body.player
        if (!player.isAlive || (player.onGround() && player.blockY < startY)) return@tickConditional true
        val move = getDirectionalInputTowards(target.subtract(player.position()), body.inputYRot)
        press(move, exact = false)
        false
    }
}
