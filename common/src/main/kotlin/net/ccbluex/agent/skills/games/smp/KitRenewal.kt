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

import net.ccbluex.agent.skills.ItemMatch
import net.ccbluex.agent.skills.atContainer
import net.ccbluex.agent.skills.craft.GridRecipes
import net.ccbluex.agent.skills.craft.craft
import net.ccbluex.agent.skills.freeSlots
import net.ccbluex.agent.skills.gear.GearScore
import net.ccbluex.agent.skills.market.Listing
import net.ccbluex.agent.skills.market.ListingSource
import net.ccbluex.agent.skills.market.MenuOutcome
import net.ccbluex.agent.skills.market.inMenu
import net.ccbluex.agent.skills.market.openedMenu
import net.ccbluex.agent.skills.stacks
import net.ccbluex.agent.skills.withdrawStacks
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.ContainerMenu
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.ItemStack
import net.ccbluex.agent.world.item.Items

private const val RETRY_TICKS = 60

/**
 * Restores the combat kit: mends the armor, then takes what is missing from storage and carried shulker boxes, crafts
 * it, and buys the rest.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal val renewKit: Task = task(
    Tasks.RENEW_KIT,
    retryTicks = RETRY_TICKS,
    canUse = {
        val kit = options.kit
        kit != null && !senses.isCombatTagged && (!isCombatReady() || canMend(kit))
    },
) {
    val kit = options.kit ?: return@task 0
    val thrown = if (canMend(kit)) mendArmor(kit) else 0
    agent.wearHealthyArmor(kit.minArmorDurabilityRatio)
    val restored = restoreFromEnderChest(kit) + restoreFromChests(kit) + restoreFromShulkers(kit)
    val crafted = craftSupplies()
    val bought = buyMissing(kit)
    record(Stat.KIT_RESTORED, restored)
    record(Stat.KIT_CRAFTED, crafted)
    if (!isCombatReady()) rest(Tasks.RENEW_KIT, RETRY_TICKS)
    thrown + restored + crafted + bought
}

private fun Session.canMend(kit: KitOptions): Boolean =
    kit.mendWithXpBottles && agent.body.player.needsMending(kit.mendTriggerRatio) &&
        (carried(Items.EXPERIENCE_BOTTLE) > 0 || kitOffer(kit, ItemMatch.of(Items.EXPERIENCE_BOTTLE)) != null)

private suspend fun Session.restoreFromEnderChest(kit: KitOptions): Int {
    val command = senses.commands.utility.enderChest
    if (command == null || isCombatReady()) return 0
    val spec = options.stash.enderChestMenu
    var taken = 0
    agent.inMenu({ senses.sendCommand(command) }, spec, abort) {
        taken = takeKit(agent.openedMenu(spec, abort), kit)
        MenuOutcome.Succeeded(taken, taken)
    }
    agent.wearHealthyArmor(kit.minArmorDurabilityRatio)
    return taken
}

private suspend fun Session.restoreFromChests(kit: KitOptions): Int {
    var taken = 0
    for (chest in setOfNotNull(stash.chest, config.party.sharedChest)) {
        if (isCombatReady()) break
        if (!agent.body.level.getBlockState(chest).`is`(Blocks.CHEST)) continue
        taken += agent.atContainer(chest, abort) { takeKit(it, kit) }
        agent.wearHealthyArmor(kit.minArmorDurabilityRatio)
    }
    return taken
}

private suspend fun Session.restoreFromShulkers(kit: KitOptions): Int {
    val inventory = agent.body.player.inventory
    var restored = 0
    while (!abort.asBoolean && inventory.freeSlots > 0) {
        val needs = missingKit().keys
        val slot = inventory.stacks.indexOfFirst { it.holdsAny(needs, kit) }
        if (slot < 0) break
        val taken = atPlacedShulker(slot) { takeKit(it, kit, keepFree = 1) }
        if (taken == 0) break
        restored += taken
        agent.wearHealthyArmor(kit.minArmorDurabilityRatio)
    }
    return restored
}

private suspend fun Session.takeKit(menu: ContainerMenu, kit: KitOptions, keepFree: Int = 0): Int {
    val needs = missingKit()
    val unmet = needs.toMutableMap()
    for ((need, missing) in needs) {
        var left = missing
        while (left > 0) {
            val moved = agent.withdrawStacks(
                menu = menu,
                abort = abort,
                limit = left,
                keepFree = keepFree,
                priority = { (GearScore.armorScore(it) * 10).toInt() },
                wanted = { need.matches(it.item, kit) },
            )
            if (moved == 0) break
            left -= moved
        }
        unmet[need] = left
    }
    val shulkerNeeds = unmet.filterValues { it > 0 }.keys
    agent.withdrawStacks(menu, abort, limit = 1) { it.item.holdsAny(shulkerNeeds, kit) }
    return needs.values.sum() - unmet.values.sum()
}

private fun ItemStack.holdsAny(needs: Set<KitNeed>, kit: KitOptions): Boolean =
    isFilledShulkerBox && containerItems.any { inside -> needs.any { it.matches(inside, kit) } }

private suspend fun Session.craftSupplies(): Int {
    val missing = missingKit()
    val rockets = missing[KitNeed.FIREWORK_ROCKETS] ?: 0
    val apples = minOf(missing[KitNeed.GOLDEN_APPLES] ?: 0, carried(Item.of("apple")))
    craftUpTo(Items.PAPER, minOf((rockets + 2) / 3, carried(Items.GUNPOWDER)))
    craftUpTo(Items.GOLD_INGOT, apples * 8)
    return craftUpTo(Items.FIREWORK_ROCKET, carried(Items.FIREWORK_ROCKET) + rockets) +
        craftUpTo(Items.GOLDEN_APPLE, carried(Items.GOLDEN_APPLE) + apples)
}

private suspend fun Session.craftUpTo(item: Item, amount: Int): Int {
    val recipe = GridRecipes.of(item).firstOrNull() ?: return 0
    val wanted = (amount - carried(item) + recipe.count - 1) / recipe.count
    val times = minOf(wanted, recipe.timesFrom(agent.body.player.inventory.stacks))
    if (times <= 0 || abort.asBoolean) return 0
    return (agent.craft(recipe, times) * recipe.count).also { waitTicks(4) }
}

private suspend fun Session.buyMissing(kit: KitOptions): Int {
    var bought = 0
    repeat(8) {
        if (abort.asBoolean) return bought
        val offer = missingKit().keys.firstNotNullOfOrNull { need ->
            kitOffer(kit) { need.matches(it, kit) }
        } ?: return bought
        val amount = buyForKit(offer)
        if (amount == 0) return bought
        bought += amount
        agent.wearHealthyArmor(kit.minArmorDurabilityRatio)
    }
    return bought
}

/**
 * Buys [listing] and counts it for the kit; how many items came in.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal suspend fun Session.buyForKit(listing: Listing): Int {
    val before = carried(listing.stack.item)
    if (!buy(listing)) return 0
    return (carried(listing.stack.item) - before).also { record(Stat.KIT_BOUGHT, it) }
}

/**
 * The best armor, or the cheapest of anything else, that [match]es and is affordable. Auctions count only with a
 * known fair price.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal fun Session.kitOffer(kit: KitOptions, match: ItemMatch): Listing? {
    val offers = affordableListings().filter { match.matches(it.stack) }
    val shopPrice = offers.filter { it.source == ListingSource.SHOP }.minOfOrNull { it.unitPrice }
    val fairValue = trader.fairValue
    return offers
        .filter {
            it.source == ListingSource.SHOP ||
                (shopPrice == null || it.unitPrice <= shopPrice * kit.maxAuctionOverpayRatio) &&
                fairValue.estimate(it.stack.item)?.isConfident == true &&
                !fairValue.isOverpriced(it, kit.maxAuctionOverpayRatio)
        }
        .minWithOrNull(
            compareBy({ -GearScore.armorScore(it.stack) }, { it.unitPrice }, { it.source }, { it.price }),
        )
}
