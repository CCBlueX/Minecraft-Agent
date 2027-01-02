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

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.skills.atContainer
import net.ccbluex.agent.skills.craft.groundSpots
import net.ccbluex.agent.skills.depositStacks
import net.ccbluex.agent.skills.dig
import net.ccbluex.agent.skills.freeSlots
import net.ccbluex.agent.skills.gather.nearestBlocks
import net.ccbluex.agent.skills.gear.GearScore
import net.ccbluex.agent.skills.goTo
import net.ccbluex.agent.skills.itemId
import net.ccbluex.agent.skills.market.Trading
import net.ccbluex.agent.skills.placeBlock
import net.ccbluex.agent.skills.stacks
import net.ccbluex.agent.skills.withdrawStacks
import net.ccbluex.agent.tick.tickConditional
import net.ccbluex.agent.world.ContainerMenu
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.entity.MobEffects
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.ItemStack
import net.ccbluex.agent.world.item.ItemTags
import net.ccbluex.agent.world.item.Items
import java.util.EnumSet
import java.util.function.BooleanSupplier
import net.ccbluex.agent.world.item.durabilityRatio

private const val MIN_STACKS = 3
private val COMBAT_POTIONS = setOf("potion", "splash_potion")
private val COMBAT_EFFECTS = setOf(MobEffects.FIRE_RESISTANCE, MobEffects.STRENGTH, MobEffects.SPEED)

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal val ItemStack.isShulkerBox: Boolean get() = !isEmpty && `is`(ItemTags.SHULKER_BOXES)

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal val ItemStack.isFilledShulkerBox: Boolean get() = isShulkerBox && containerItems.isNotEmpty()

/**
 * The first slot with an empty shulker box, or -1.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal fun Inventory.emptyShulkerSlot(): Int = stacks.indexOfFirst { it.isShulkerBox && !it.isFilledShulkerBox }

/**
 * The chests around [stash], nearest first.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal fun Session.vaultChests(stash: StashState): List<BlockPos> {
    val level = agent.body.level
    val anchor = stash.home ?: stash.chest ?: return emptyList()
    val around = level.nearestBlocks(anchor, 6, 2, Int.MAX_VALUE) { _, state -> state.`is`(Blocks.CHEST) }
    val own = stash.chest?.takeIf { level.isLoaded(it) && level.getBlockState(it).`is`(Blocks.CHEST) }
    return (around + listOfNotNull(own)).distinct().sortedBy { it.distSqr(agent.body.player.blockPosition()) }
}

/**
 * Places the shulker box in [slot] nearby, opens it for [use] and takes it back; what [use] returned.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal suspend fun Session.atPlacedShulker(
    slot: Int,
    abort: BooleanSupplier = this.abort,
    use: suspend (ContainerMenu) -> Int,
): Int {
    val inventory = agent.body.player.inventory
    fun boxes() = inventory.stacks.count { it.isShulkerBox }

    val level = agent.body.level
    val spot = agent.groundSpots().firstOrNull {
        senses.canModify(it) && level.getBlockState(it.above()).canBeReplaced()
    }
    if (slot < 0 || spot == null || abort.asBoolean) return 0
    val before = boxes()
    if (!agent.placeBlock(slot, spot)) return 0
    val moved = agent.atContainer(spot, abort, use)
    agent.dig(spot, forDrops = false)
    if (boxes() < before && !abort.asBoolean) {
        agent.goTo(Vec3.atBottomCenterOf(spot), 0.6)
        tickConditional(24) { abort.asBoolean || boxes() >= before }
    }
    return moved
}

/**
 * Packs the carried valuables into an empty shulker box, those of the highest [priority] first; how many items.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal suspend fun Session.packValuables(abort: BooleanSupplier, priority: (ItemStack) -> Int): Int {
    val inventory = agent.body.player.inventory
    fun packable() = stashableSlots().filter { !inventory.getItem(it).isShulkerBox }

    if (senses.isCombatTagged || packable().size < MIN_STACKS) return 0
    return atPlacedShulker(inventory.emptyShulkerSlot(), abort) { menu ->
        packable().sortedByDescending { priority(inventory.getItem(it)) }
            .sumOf { slot -> agent.depositStacks(menu, abort) { it.containerSlot == slot } }
    }
}

/**
 * Packs what the kit has to spare into a shulker box for the ender chest.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal val packKitShulker: Task = task(
    "PackingKitShulker",
    retryTicks = 80,
    canUse = {
        options.stash.packShulkers && !senses.isCombatTagged &&
            agent.body.player.inventory.emptyShulkerSlot() >= 0 && spareKitSlots().size >= MIN_STACKS
    },
) {
    val inventory = agent.body.player.inventory
    val packed = atPlacedShulker(inventory.emptyShulkerSlot()) { menu ->
        val spare = spareKitSlots()
        agent.depositStacks(menu, abort) { it.containerSlot in spare }
    }
    if (packed == 0) return@task 0
    val box = inventory.stacks.indexOfFirst { it.isFilledShulkerBox && it.containerItems.any(::isKitItem) }
    val isStored = box >= 0 && moveToEnderChest(listOf(box), abort) > 0
    shulkers.record(
        ShulkerEntry(
            label = "pvp-kit-${shulkers.kitShulkers().size + 1}",
            kind = ShulkerKind.PVP_KIT,
            location = if (isStored) ShulkerLocation.ENDER_CHEST else ShulkerLocation.INVENTORY,
            dimensionId = bases.dimension,
            itemCount = packed,
            updatedAtTick = ticks,
        ),
    )
    record(Stat.ITEMS_STASHED, packed)
    1
}

private fun Session.spareKitSlots(): Set<Int> {
    val kit = options.kit
    if (kit == null || !isCombatReady()) return emptySet()
    val kept = HashMap<Item, Int>()
    return agent.body.player.inventory.stacks.withIndex().filter { (_, stack) ->
        val minimum = kit.minimumOf(stack.item)
        when {
            GearScore.armorSlot(stack) != null -> stack.durabilityRatio >= kit.minArmorDurabilityRatio
            minimum == null -> stack.isCombatPotion
            (kept[stack.item] ?: 0) >= minimum -> true
            else -> {
                kept.merge(stack.item, stack.count, Int::plus)
                false
            }
        }
    }.mapTo(HashSet()) { it.index }
}

private fun KitOptions.minimumOf(item: Item): Int? = when (item) {
    Items.TOTEM_OF_UNDYING -> minTotems
    Items.GOLDEN_APPLE -> minGoldenApples
    Items.FIREWORK_ROCKET -> minFireworkRockets
    Items.ENDER_PEARL -> minEnderPearls
    Items.OBSIDIAN -> minObsidian
    else -> null
}

private fun isKitItem(stack: ItemStack): Boolean = GearScore.armorSlot(stack) != null || stack.isCombatPotion ||
    stack.item in setOf(Items.TOTEM_OF_UNDYING, Items.GOLDEN_APPLE, Items.FIREWORK_ROCKET)

private val ItemStack.isCombatPotion: Boolean
    get() = itemId in COMBAT_POTIONS && potionEffects?.any { it.effect in COMBAT_EFFECTS } == true

/**
 * Unpacks a carried shulker box of goods that sell well right now.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal val unpackShulker: Task = task(
    "UnpackingShulker",
    retryTicks = 40,
    roles = EnumSet.complementOf(EnumSet.of(Role.WATCHER)),
    canUse = {
        val market = senses.commands.market
        val canSell = market.sell != null || market.orders != null || senses.commands.sellAuction(1L) != null
        val isForTeam = role == Role.FARMER && bases.teamChest != null
        canSell && !isForTeam && !senses.isCombatTagged && !isHoldingShulkers() &&
            agent.body.player.inventory.freeSlots >= 2 && wantedShulkerSlot() >= 0
    },
) {
    val taken = atPlacedShulker(wantedShulkerSlot()) { menu ->
        agent.withdrawStacks(menu, abort, keepFree = 1) { isInDemand(it.item) }
    }
    if (taken > 0) 1 else 0
}

private fun Session.isHoldingShulkers(): Boolean = ticks - farming.packedAt < 200L &&
    trader.market.multiplierShifts == farming.shiftsWhenPacked

private fun Session.wantedShulkerSlot(): Int = agent.body.player.inventory.stacks.indexOfFirst { box ->
    box.isFilledShulkerBox && box.containerItems.none(::isValuable) && box.containerItems.any(::isInDemand)
}

private fun Session.isInDemand(stack: ItemStack): Boolean {
    val economy = economy ?: return false
    if (stack.item !in GOODS) return false
    val quote = economy.sellQuotes.firstOrNull { it.item == stack.item }
    if (quote != null && economy.sellMultiplier(quote.category) >= 1.5) return true
    val order = Trading.bestOrderFor(economy, stack.item, stack.count) ?: return false
    return order.unitPrice >= Trading.directUnitPrice(economy, stack.item) * 1.25
}
