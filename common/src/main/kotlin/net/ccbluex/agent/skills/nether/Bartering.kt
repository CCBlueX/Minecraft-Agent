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
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.navigation.Ending
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.gather.pickUpItems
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
private const val BARTER_APPROACH_RADIUS = 3.5
private const val ADMIRE_WAIT_TICKS = 140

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
 * Whether [agent] currently wears any golden armour piece so nearby piglins remain neutral.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public fun Agent.isWearingGoldArmor(): Boolean {
    val player = body.player
    val slots = listOf(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET)
    return slots.any { player.getItemBySlot(it).item in GOLD_ARMOR }
}

/**
 * Barters gold ingots with the nearest adult piglin within 32 blocks until [goals] are met, gold runs out, or
 * [maxTrades] trades finish. Hands gold directly via interaction when possible, falling back to tossing a single
 * ingot, then waits for the piglin to finish admiring and collects the dropped barter loot.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
@JvmOverloads
public suspend fun Agent.barterWithPiglins(
    goals: BarterGoals = BarterGoals(),
    maxTrades: Int = 40,
): Boolean {
    val inventory = body.player.inventory
    if (goals.isMet(inventory)) return true
    var trades = 0
    while (body.player.isAlive && !goals.isMet(inventory) && trades < maxTrades) {
        val outcome = barterStep()
        if (outcome == BarterStepResult.STOP) break
        if (outcome == BarterStepResult.TRADED) trades++
    }
    return goals.isMet(inventory)
}

private enum class BarterStepResult { TRADED, WAITED, STOP }

private suspend fun Agent.barterStep(): BarterStepResult {
    val goldSlot = goldIngotSlot() ?: return BarterStepResult.STOP
    val piglin = nearestAdultPiglin() ?: return BarterStepResult.STOP
    return when {
        goTo(piglin.position(), BARTER_APPROACH_RADIUS) != Ending.ARRIVED -> BarterStepResult.STOP
        piglin.isAdmiring -> {
            awaitBarterDrop(piglin)
            BarterStepResult.WAITED
        }
        giveGold(piglin, goldSlot) -> {
            awaitBarterDrop(piglin)
            BarterStepResult.TRADED
        }
        else -> BarterStepResult.STOP
    }
}

private suspend fun Agent.giveGold(piglin: Piglin, goldSlot: Int): Boolean {
    val before = body.player.inventory.countItem(Items.GOLD_INGOT)
    try {
        val hotbar = hold(goldSlot)
        tickConditional(8) {
            takeMovement()
            body.selectHotbarSlot(hotbar)
            val aim = ViewRotation.fromVector(piglin.eyePosition.subtract(body.player.eyePosition))
            body.look(aim, LookPurpose.AIM)
            body.player.distanceTo(piglin) <= 4.5f
        }
        body.selectHotbarSlot(hotbar)
        val handed = body.interact(piglin, InteractionHand.MAIN_HAND)
        if (!handed && body.player.inventory.countItem(Items.GOLD_INGOT) >= before) {
            body.drop(hotbar, wholeStack = false)
        }
        waitTicks(2)
    } finally {
        body.releaseHotbarSlot()
    }
    return body.player.inventory.countItem(Items.GOLD_INGOT) < before || piglin.isAdmiring
}

private suspend fun Agent.awaitBarterDrop(piglin: Piglin) {
    val beforeIds = nearbyDrops(piglin).mapTo(HashSet()) { it.id }
    var sawAdmiring = piglin.isAdmiring
    tickConditional(ADMIRE_WAIT_TICKS) {
        takeMovement()
        if (!body.player.isAlive || !piglin.isAlive) return@tickConditional true
        if (piglin.isAdmiring) sawAdmiring = true
        val newDrop = nearbyDrops(piglin).any { it.id !in beforeIds }
        newDrop || (sawAdmiring && !piglin.isAdmiring)
    }
    waitTicks(4)
    pickUpItems(piglin.position())
}

private fun Agent.nearestAdultPiglin(): Piglin? {
    val player = body.player
    return body.level.getEntitiesOfClass(Piglin::class.java, player.boundingBox.inflate(PIGLIN_SEARCH_RANGE)) {
        it.isAlive && !it.isBaby
    }.minByOrNull { it.distanceToSqr(player) }
}

private fun Agent.nearbyDrops(piglin: Piglin): List<ItemEntity> =
    body.level.getEntitiesOfClass(ItemEntity::class.java, piglin.boundingBox.inflate(6.0)) { it.isAlive }

private fun Agent.goldIngotSlot(): Int? =
    (0 until Inventory.INVENTORY_SIZE).firstOrNull { body.player.inventory.getItem(it).`is`(Items.GOLD_INGOT) }

private val GOLD_ARMOR: Set<Item> = setOf(
    Items.GOLDEN_HELMET,
    Items.GOLDEN_CHESTPLATE,
    Items.GOLDEN_LEGGINGS,
    Items.GOLDEN_BOOTS,
)
