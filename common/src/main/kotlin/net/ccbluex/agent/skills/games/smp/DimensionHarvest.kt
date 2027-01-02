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

import net.ccbluex.agent.skills.dig
import net.ccbluex.agent.math.AABB
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.bestSlot
import net.ccbluex.agent.skills.freeSlots
import net.ccbluex.agent.skills.gather.isSafeToDig
import net.ccbluex.agent.skills.gather.nearestBlocks
import net.ccbluex.agent.skills.gear.GearScore
import net.ccbluex.agent.skills.goTo
import net.ccbluex.agent.skills.hold
import net.ccbluex.agent.tick.tickConditional
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.block.Block
import net.ccbluex.agent.world.entity.Enemy
import net.ccbluex.agent.world.entity.MobEffects
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Items

private const val BLAZE = "minecraft:blaze"
private const val BLAZE_FIGHT_HEALTH = 10f

/**
 * What a bot gathers in the Nether and the End, which drops the [item].
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal enum class DimensionResource(val item: Item, vararg val blocks: Block) {
    NETHER_QUARTZ(Item.of("quartz"), Block.of("nether_quartz_ore")),
    NETHER_GOLD(Item.of("gold_nugget"), Block.of("nether_gold_ore")),
    NETHER_BLAZE(Items.BLAZE_ROD),
    END_CHORUS(Items.CHORUS_FRUIT, Block.of("chorus_flower"), Block.of("chorus_plant")),
}

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal class ResourceSpot(val resource: DimensionResource, val pos: BlockPos)

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal fun Level.findResources(center: BlockPos, range: Double): List<ResourceSpot> = when (dimension()) {
    Level.NETHER -> findOres(center, range, DimensionResource.NETHER_QUARTZ, DimensionResource.NETHER_GOLD) +
        blazesNear(AABB(center).inflate(range, 6.0, range))
            .map { ResourceSpot(DimensionResource.NETHER_BLAZE, it.blockPosition()) }
    Level.END -> findOres(center, range, DimensionResource.END_CHORUS)
    else -> emptyList()
}

private fun Level.findOres(center: BlockPos, range: Double, vararg resources: DimensionResource): List<ResourceSpot> {
    val kinds = resources.flatMap { resource -> resource.blocks.map { it to resource } }.toMap()
    val radius = range.toInt().coerceIn(1, 16)
    return nearestBlocks(center = center, radius = radius, depth = 6, limit = Int.MAX_VALUE) { pos, state ->
        state.block in kinds && pos.distSqr(center) <= range * range
    }.map { ResourceSpot(kinds.getValue(getBlockState(it).block), it) }
}

private fun Level.blazesNear(area: AABB): List<Enemy> =
    getEntitiesOfClass(Enemy::class.java, area) { it.isAlive && it.typeId == BLAZE }

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal fun Session.hasDimensionResources(): Boolean =
    bases.dimension != Level.OVERWORLD && agent.body.player.inventory.freeSlots > 2 &&
        agent.body.level.findResources(center, options.farm.range).isNotEmpty()

/**
 * Whether only blazes are around, so the danger reflex is to leave them to the hunt.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal fun Session.shouldHuntBlazes(): Boolean {
    val player = agent.body.player
    val isReady = bases.dimension == Level.NETHER && player.health >= BLAZE_FIGHT_HEALTH &&
        player.inventory.bestSlot(GearScore::weaponScore) >= 0
    if (!isReady) return false
    val near = agent.body.level
        .getEntitiesOfClass(Enemy::class.java, player.boundingBox.inflate(10.0)) { it.isAlive }
    return near.isNotEmpty() && near.all { it.typeId == BLAZE }
}

/**
 * The Nether resource that sells best; a gold ingot takes more nuggets than an ore drops.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal fun Session.bestResource(dimension: String): DimensionResource? = when (dimension) {
    Level.END -> DimensionResource.END_CHORUS
    Level.NETHER -> mapOf(
        DimensionResource.NETHER_QUARTZ to trader.unitPrice(DimensionResource.NETHER_QUARTZ.item),
        DimensionResource.NETHER_GOLD to trader.unitPrice(Items.GOLD_INGOT) * 0.5,
        DimensionResource.NETHER_BLAZE to trader.unitPrice(Items.BLAZE_ROD),
    ).maxBy { it.value }.key
    else -> null
}

/**
 * Gathers what the Nether or the End has near the base, the best seller first; the items gained.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal suspend fun Session.harvestDimension(): Int {
    val best = bestResource(bases.dimension)
    val feet = agent.body.player.blockPosition()
    val spots = agent.body.level.findResources(center, options.farm.range)
        .sortedWith(compareByDescending<ResourceSpot> { it.resource == best }.thenBy { it.pos.distSqr(feet) })
    var gathered = 0
    var harvested = 0
    for (spot in spots) {
        if (harvested >= 6 || abort.asBoolean) break
        val gained = if (spot.resource == DimensionResource.NETHER_BLAZE) huntBlaze(spot.pos) else dig(spot)
        gathered += gained
        if (gained > 0) harvested++
    }
    return gathered
}

private suspend fun Session.dig(spot: ResourceSpot): Int {
    val level = agent.body.level
    val inventory = agent.body.player.inventory
    val isInEnd = spot.resource == DimensionResource.END_CHORUS
    val isSafe = if (isInEnd) !level.isOverVoid(spot.pos) else isSafeToDig(level, listOf(spot.pos), spot.pos.below())
    if (!isSafe || !senses.canModify(spot.pos)) return 0
    if (isInEnd) {
        defense.isHarvestingEnd = true
        agent.safeWalk = true
    }
    try {
        if (!walkUpTo(spot.pos)) return 0
        val before = inventory.countItem(spot.resource.item)
        if (!agent.dig(spot.pos, forDrops = !isInEnd)) return 0
        waitTicks(2)
        return maxOf(inventory.countItem(spot.resource.item) - before, 1)
    } finally {
        if (isInEnd) defense.isHarvestingEnd = false
    }
}

private suspend fun Session.walkUpTo(pos: BlockPos): Boolean {
    val player = agent.body.player
    if (pos.closerToCenterThan(player.position(), 3.6)) return true
    if (abort.asBoolean) return false
    agent.goTo(Vec3.atCenterOf(pos), 2.8)
    return !abort.asBoolean && pos.closerToCenterThan(player.position(), 4.2)
}

private suspend fun Session.huntBlaze(pos: BlockPos): Int {
    val player = agent.body.player
    val inventory = player.inventory
    if (player.health < BLAZE_FIGHT_HEALTH) return 0
    val protection = Buff.againstFire(player)
    tickConditional(4) {
        if (protection != null && !player.hasEffect(MobEffects.FIRE_RESISTANCE)) agent.take(protection)
        protection == null || player.hasEffect(MobEffects.FIRE_RESISTANCE)
    }
    val blaze = agent.body.level.blazesNear(AABB(pos).inflate(10.0, 6.0, 10.0))
        .minByOrNull { it.distanceTo(player) } ?: return 0
    val before = inventory.countItem(Items.BLAZE_ROD)
    val weapon = inventory.bestSlot(GearScore::weaponScore)
    try {
        if (weapon >= 0) agent.body.hold(weapon)
        tickConditional(60) {
            val isOver = abort.asBoolean || player.health < BLAZE_FIGHT_HEALTH || !blaze.isAlive
            if (!isOver) agent.attackBlaze(blaze)
            isOver
        }
    } finally {
        agent.body.releaseHotbarSlot()
    }
    val gained = inventory.countItem(Items.BLAZE_ROD) - before
    return if (gained > 0 || blaze.isAlive) maxOf(gained, 0) else 1
}

private fun Agent.attackBlaze(blaze: Enemy) {
    if (blaze.distanceTo(body.player) > 3.2) {
        walkTo(blaze.position(), 2.2)
        return
    }
    body.look(body.player.eyePosition.rotationTo(blaze.eyePosition), LookPurpose.AIM)
    val isReady = body.isCombat1_8 || body.attackStrength >= 0.9f
    if (!isReady || !navigator.canHit(blaze)) return
    body.attack(blaze)
    body.swing(InteractionHand.MAIN_HAND)
}
