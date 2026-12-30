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
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.navigation.Ending
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.gather.pickUpItems
import net.ccbluex.agent.skills.gather.pickaxeTier
import net.ccbluex.agent.skills.goTo
import net.ccbluex.agent.skills.hold
import net.ccbluex.agent.tick.tickConditional
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.entity.EquipmentSlot
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.entity.ItemEntity
import net.ccbluex.agent.world.entity.Piglin
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Items

private const val PIGLIN_SEARCH_RANGE = 32.0
private const val BARTER_INTERACT_RANGE = 4.4f
private const val ADMIRE_WAIT_TICKS = 135

/**
 * Target item counts for Nether piglin bartering.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class BarterGoals(
    public val enderPearls: Int = 12,
    public val obsidian: Int = 0,
    public val string: Int = 0,
) {
    /**
     * Whether [inventory] already holds every requested barter item count.
     */
    public fun isMet(inventory: Inventory): Boolean =
        inventory.countItem(Items.ENDER_PEARL) >= enderPearls &&
            inventory.countItem(Items.OBSIDIAN) >= obsidian &&
            inventory.countItem(Items.STRING) >= string
}

/**
 * A compact 2-deep Nether bartering pit at [pitBottom] with safe rim standing position [standPos] holding
 * [piglinCount] corralled adult piglins for parallel gold drops.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class BarterPit(
    public val pitBottom: BlockPos,
    public val standPos: BlockPos,
    public val piglinCount: Int,
)

/**
 * Whether [agent] currently wears any golden armour piece so nearby piglins remain neutral.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public fun Agent.isWearingGoldArmor(): Boolean =
    listOf(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET)
        .any { body.player.getItemBySlot(it).item in GOLD_ARMOR }

/**
 * Barters gold ingots in parallel with nearby adult piglins until [goals] are met, gold runs out, or [maxTrades]
 * trades finish. Uses continuous parallel pit gold drops when piglins occupy a pit, and rapid parallel feeding when
 * multiple piglins stand nearby so their 119-tick admire timers overlap instead of running serially.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
@JvmOverloads
public suspend fun Agent.barterWithPiglins(
    goals: BarterGoals = BarterGoals(),
    maxTrades: Int = 40,
): Boolean {
    if (goals.isMet(body.player.inventory)) return true
    val piglins = nearbyAdultPiglins(PIGLIN_SEARCH_RANGE)
    if (piglins.isEmpty()) return false
    detectExistingPit(piglins)?.let { return barterInPit(it, goals, maxTrades) }
    if (piglins.size >= 3 && pickaxeTier() >= 1 && body.player.inventory.countItem(Items.GOLD_INGOT) >= 6) {
        corralPiglinsInPit(targetPiglins = minOf(5, piglins.size))?.let { return barterInPit(it, goals, maxTrades) }
    }
    return barterParallelCluster(goals, maxTrades)
}

/**
 * Corrals up to [targetPiglins] nearby adult piglins into a compact 2-deep bartering pit: reuses an existing enclosed
 * hole when piglins are already inside one, else digs a safe 1x1x2 pit beside the player and drops a lure gold ingot
 * into the bottom until the piglins fall in.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
@JvmOverloads
public suspend fun Agent.corralPiglinsInPit(
    targetPiglins: Int = 5,
    searchRadius: Double = 16.0,
    lureTimeoutTicks: Int = 140,
): BarterPit? {
    val piglins = nearbyAdultPiglins(searchRadius)
    if (piglins.isEmpty()) return null
    detectExistingPit(piglins)?.let { if (it.piglinCount >= minOf(targetPiglins, piglins.size)) return it }
    val (pitTop, standPos) = findSafePitSpot(body.player.blockPosition()) ?: return null
    val pitBottom = pitTop.below()
    if (!digPitShaft(pitTop, pitBottom, standPos)) return null
    val inPit = lurePiglinsIntoPit(pitBottom, standPos, minOf(targetPiglins, piglins.size), lureTimeoutTicks)
    return if (inPit > 0) BarterPit(pitBottom, standPos, inPit) else null
}

/**
 * Runs continuous parallel bartering at a prepared [pit]: stands on the rim at [BarterPit.standPos], drops gold stacks
 * directly into the pit so all corralled piglins admire in parallel, re-feeds any piglin that finishes admiring, and
 * exits on the tick [goals] are met.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
@JvmOverloads
public suspend fun Agent.barterInPit(
    pit: BarterPit,
    goals: BarterGoals = BarterGoals(),
    maxTrades: Int = 48,
): Boolean {
    val inventory = body.player.inventory
    if (goals.isMet(inventory)) return true
    if (body.player.position().distanceTo(Vec3.atBottomCenterOf(pit.standPos)) > 1.35) {
        goTo(Vec3.atBottomCenterOf(pit.standPos), 0.75)
    }
    val pitCenter = Vec3.atCenterOf(pit.pitBottom)
    val pitMouth = Vec3(pit.pitBottom.x + 0.5, pit.pitBottom.y + 1.85, pit.pitBottom.z + 0.5)
    val trades = try {
        runPitBarterLoop(pitCenter, pitMouth, goals, maxTrades)
    } finally {
        body.releaseHotbarSlot()
    }
    if (!goals.isMet(inventory) && trades > 0) collectNearbyBarterLoot(pitCenter)
    return goals.isMet(inventory)
}

private suspend fun Agent.runPitBarterLoop(
    pitCenter: Vec3,
    pitMouth: Vec3,
    goals: BarterGoals,
    maxTrades: Int,
): Int {
    val inventory = body.player.inventory
    var trades = 0
    var idleTicks = 0
    var feedCooldown = 0
    var hotbar = goldIngotSlot()?.let { ensureHotbarGold(it) } ?: return 0
    while (body.player.isAlive && !goals.isMet(inventory)) {
        takeMovement()
        val piglins = piglinsNear(pitCenter, 3.2)
        if (piglins.isEmpty()) break
        val idle = piglins.filter { !it.isAdmiring }
        hotbar = ensureGoldHeld(hotbar)
        val fed = if (feedCooldown == 0) {
            tryFeedPitWave(pitCenter, pitMouth, idle, hotbar, maxTrades - trades)
        } else {
            0
        }
        if (fed > 0) {
            trades += fed
            idleTicks = 0
            feedCooldown = 4
        } else {
            feedCooldown = maxOf(0, feedCooldown - 1)
            val admiring = piglins.size - idle.size
            idleTicks = nextPitIdleTicks(admiring, idleTicks)
            if (shouldStopPitBarter(admiring, hotbar, trades, maxTrades, idleTicks)) break
        }
        waitTicks(1)
    }
    return trades
}

private fun nextPitIdleTicks(admiring: Int, idleTicks: Int): Int = if (admiring > 0) 0 else idleTicks + 1

private fun shouldStopPitBarter(
    admiring: Int,
    hotbar: Int,
    trades: Int,
    maxTrades: Int,
    idleTicks: Int,
): Boolean {
    val exhausted = admiring == 0 && (hotbar < 0 || trades >= maxTrades)
    return (exhausted && idleTicks >= 6) || idleTicks >= ADMIRE_WAIT_TICKS
}

private fun Agent.tryFeedPitWave(
    pitCenter: Vec3,
    pitMouth: Vec3,
    idle: List<Piglin>,
    hotbar: Int,
    remainingTrades: Int,
): Int {
    if (idle.isEmpty() || remainingTrades <= 0 || hotbar < 0 || hasLooseGoldInPit(pitCenter)) return 0
    return feedPitIdlePiglins(pitMouth, idle, hotbar, remainingTrades)
}

private fun Agent.feedPitIdlePiglins(pitMouth: Vec3, idle: List<Piglin>, hotbar: Int, remainingTrades: Int): Int {
    val inventory = body.player.inventory
    val goldBefore = inventory.countItem(Items.GOLD_INGOT)
    if (goldBefore <= 0 || remainingTrades <= 0) return 0
    body.selectHotbarSlot(hotbar)
    val (fed, remaining) = interactPitPiglins(idle, remainingTrades)
    val toDrop = minOf(remaining, remainingTrades - fed, inventory.countItem(Items.GOLD_INGOT))
    if (toDrop > 0) dropGoldIntoPit(pitMouth, hotbar, toDrop)
    return (goldBefore - inventory.countItem(Items.GOLD_INGOT)).coerceAtLeast(fed)
}

private fun Agent.interactPitPiglins(idle: List<Piglin>, remainingTrades: Int): Pair<Int, Int> {
    val inventory = body.player.inventory
    var fed = 0
    var remaining = 0
    for (piglin in idle) {
        if (fed >= remainingTrades || inventory.countItem(Items.GOLD_INGOT) <= 0) break
        if (tryInteractPitPiglin(piglin)) fed++ else remaining++
    }
    return fed to remaining
}

private fun Agent.tryInteractPitPiglin(piglin: Piglin): Boolean {
    if (body.player.distanceTo(piglin) > BARTER_INTERACT_RANGE) return false
    body.look(ViewRotation.fromVector(piglin.eyePosition.subtract(body.player.eyePosition)), LookPurpose.AIM)
    return body.interact(piglin, InteractionHand.MAIN_HAND) || piglin.isAdmiring
}

private fun Agent.dropGoldIntoPit(pitMouth: Vec3, hotbar: Int, count: Int) {
    body.look(ViewRotation.fromVector(pitMouth.subtract(body.player.eyePosition)), LookPurpose.AIM)
    if (count >= body.player.inventory.getItem(hotbar).count && count >= 4) {
        body.drop(hotbar, wholeStack = true)
    } else {
        repeat(count) { body.drop(hotbar, wholeStack = false) }
    }
}

private suspend fun Agent.barterParallelCluster(goals: BarterGoals, maxTrades: Int): Boolean {
    val inventory = body.player.inventory
    var trades = 0
    while (body.player.isAlive && !goals.isMet(inventory) && trades < maxTrades) {
        val piglins = nearbyAdultPiglins(PIGLIN_SEARCH_RANGE)
        if (piglins.isEmpty()) break
        val idle = piglins.filter { !it.isAdmiring }
        if (idle.isNotEmpty() && goldIngotSlot() != null) {
            val anchor = idle.first()
            if (body.player.distanceTo(anchor) > BARTER_INTERACT_RANGE &&
                goTo(anchor.position(), 3.2) != Ending.ARRIVED
            ) {
                break
            }
            trades += feedReachableIdlePiglins(goals, maxTrades - trades)
        } else if (piglins.any { it.isAdmiring }) {
            awaitAnyBarterDrop(piglins, goals)
        } else {
            break
        }
    }
    return goals.isMet(inventory)
}

private suspend fun Agent.feedReachableIdlePiglins(goals: BarterGoals, remainingTrades: Int): Int {
    val inventory = body.player.inventory
    var hotbar = goldIngotSlot()?.let { ensureHotbarGold(it) } ?: return 0
    var fed = 0
    try {
        for (piglin in nearbyAdultPiglins(BARTER_INTERACT_RANGE.toDouble() + 0.5).filter { !it.isAdmiring }) {
            if (!body.player.isAlive || goals.isMet(inventory) || fed >= remainingTrades) break
            hotbar = ensureGoldHeld(hotbar)
            if (hotbar < 0) break
            if (handGoldFast(piglin, hotbar)) fed++
        }
    } finally {
        body.releaseHotbarSlot()
    }
    return fed
}

private suspend fun Agent.handGoldFast(piglin: Piglin, hotbar: Int): Boolean {
    val inventory = body.player.inventory
    val before = inventory.countItem(Items.GOLD_INGOT)
    if (before <= 0 || piglin.isAdmiring) return false
    var acted = false
    tickConditional(6) {
        takeMovement()
        body.selectHotbarSlot(hotbar)
        body.look(ViewRotation.fromVector(piglin.eyePosition.subtract(body.player.eyePosition)), LookPurpose.AIM)
        if (body.player.distanceTo(piglin) > BARTER_INTERACT_RANGE) return@tickConditional true
        if (!body.interact(piglin, InteractionHand.MAIN_HAND) && inventory.countItem(Items.GOLD_INGOT) >= before) {
            body.drop(hotbar, wholeStack = false)
        }
        acted = inventory.countItem(Items.GOLD_INGOT) < before || piglin.isAdmiring
        acted
    }
    return acted
}

private suspend fun Agent.awaitAnyBarterDrop(piglins: List<Piglin>, goals: BarterGoals) {
    val inventory = body.player.inventory
    val focus = piglins.minByOrNull { it.distanceToSqr(body.player) } ?: return
    val beforeIds = nearbyBarterDrops(focus.position()).mapTo(HashSet()) { it.id }
    val admiringIds = piglins.filter { it.isAdmiring }.mapTo(HashSet()) { it.id }
    tickConditional(ADMIRE_WAIT_TICKS) {
        takeMovement()
        if (!body.player.isAlive || goals.isMet(inventory)) return@tickConditional true
        val live = nearbyAdultPiglins(PIGLIN_SEARCH_RANGE)
        live.any { it.id in admiringIds && !it.isAdmiring } ||
            nearbyBarterDrops(focus.position()).any { it.id !in beforeIds } ||
            live.none { it.isAdmiring }
    }
    if (!goals.isMet(inventory)) {
        waitTicks(2)
        if (!goals.isMet(inventory)) collectNearbyBarterLoot(focus.position())
    }
}

private suspend fun Agent.collectNearbyBarterLoot(center: Vec3) {
    val nearest = nearbyBarterDrops(center).minByOrNull { it.distanceToSqr(body.player) } ?: return
    if (nearest.distanceTo(body.player) > 1.6f) pickUpItems(nearest.position())
}

private suspend fun Agent.ensureGoldHeld(currentHotbar: Int): Int {
    val held = currentHotbar in 0 until Inventory.SELECTION_SIZE &&
        body.player.inventory.getItem(currentHotbar).`is`(Items.GOLD_INGOT)
    return if (held) currentHotbar else goldIngotSlot()?.let { ensureHotbarGold(it) } ?: -1
}

private suspend fun Agent.ensureHotbarGold(slot: Int): Int {
    if (slot in 0 until Inventory.SELECTION_SIZE) {
        body.selectHotbarSlot(slot)
        return slot
    }
    return hold(slot)
}

internal fun Agent.hasLooseGoldInPit(center: Vec3): Boolean =
    body.level.getEntitiesOfClass(ItemEntity::class.java, body.player.boundingBox.inflate(6.0)) {
        it.isAlive && it.item.`is`(Items.GOLD_INGOT) && it.position().distanceTo(center) <= 2.4
    }.isNotEmpty()

private fun Agent.nearbyAdultPiglins(radius: Double): List<Piglin> =
    body.level.getEntitiesOfClass(Piglin::class.java, body.player.boundingBox.inflate(radius)) {
        it.isAlive && !it.isBaby
    }.sortedBy { it.distanceToSqr(body.player) }

internal fun Agent.piglinsNear(center: Vec3, radius: Double): List<Piglin> =
    nearbyAdultPiglins(12.0).filter { it.position().distanceTo(center) <= radius }

private fun Agent.nearbyBarterDrops(center: Vec3): List<ItemEntity> =
    body.level.getEntitiesOfClass(ItemEntity::class.java, body.player.boundingBox.inflate(10.0)) {
        it.isAlive && !it.item.`is`(Items.GOLD_INGOT) && it.position().distanceTo(center) <= 6.5
    }

internal fun Agent.goldIngotSlot(): Int? =
    (0 until Inventory.INVENTORY_SIZE).firstOrNull { body.player.inventory.getItem(it).`is`(Items.GOLD_INGOT) }

private val GOLD_ARMOR: Set<Item> =
    setOf(Items.GOLDEN_HELMET, Items.GOLDEN_CHESTPLATE, Items.GOLDEN_LEGGINGS, Items.GOLDEN_BOOTS)
