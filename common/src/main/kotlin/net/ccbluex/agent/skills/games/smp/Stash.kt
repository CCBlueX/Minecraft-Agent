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
import net.ccbluex.agent.skills.slotOf
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.navigation.Ending
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.ItemMatch
import net.ccbluex.agent.skills.atContainer
import net.ccbluex.agent.skills.craft.placeNearby
import net.ccbluex.agent.skills.depositStacks
import net.ccbluex.agent.skills.eat.Eat
import net.ccbluex.agent.skills.gear.GearScore
import net.ccbluex.agent.skills.goTo
import net.ccbluex.agent.skills.isBuildingBlock
import net.ccbluex.agent.skills.itemId
import net.ccbluex.agent.skills.market.MenuOutcome
import net.ccbluex.agent.skills.market.depositToMenu
import net.ccbluex.agent.skills.night.canDigIn
import net.ccbluex.agent.skills.night.digIn
import net.ccbluex.agent.skills.night.isShutIn
import net.ccbluex.agent.skills.night.roomCells
import net.ccbluex.agent.skills.placeBlock
import net.ccbluex.agent.skills.standStill
import net.ccbluex.agent.world.Heightmap
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.ItemStack
import net.ccbluex.agent.world.item.ItemTags
import net.ccbluex.agent.world.item.Items
import java.util.function.BooleanSupplier
import kotlin.math.sqrt

private const val MAX_BASE_DISTANCE = 36

private val VALUABLES: Set<Item> = setOf(
    Items.DIAMOND, Items.EMERALD, Items.TOTEM_OF_UNDYING, Items.ENCHANTED_GOLDEN_APPLE,
    Items.OBSIDIAN, Items.END_CRYSTAL, Items.RESPAWN_ANCHOR, Items.ENDER_CHEST,
)

/**
 * @agent gemini-4-neon
 */
internal fun Session.isValuable(stack: ItemStack): Boolean = !stack.isEmpty && (
    stack.isShulkerBox || stack.item in VALUABLES || stack.enchantments.isNotEmpty() || isHeart(stack)
    )

/**
 * @agent claude-opus-5-6
 */
internal fun Session.isHeart(stack: ItemStack): Boolean = senses.heartItem?.matches(stack) == true

/**
 * The slots with valuables the bot does not need on it: one totem and its best tools stay, as does what its kit asks
 * for and what it bought to sell.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal fun Session.stashableSlots(): Set<Int> {
    val inventory = agent.body.player.inventory
    val kit = options.kit
    val kept = HashMap<Item, Int>()
    val offhand = inventory.getItem(Inventory.SLOT_OFFHAND)
    if (offhand.`is`(Items.TOTEM_OF_UNDYING)) kept[offhand.item] = 1
    return (0 until Inventory.INVENTORY_SIZE).filterTo(LinkedHashSet()) { slot ->
        val stack = inventory.getItem(slot)
        val needed = when {
            trader.isForSale(stack) -> Int.MAX_VALUE
            stack.`is`(Items.TOTEM_OF_UNDYING) -> maxOf(kit?.minTotems ?: 0, 1)
            stack.`is`(Items.OBSIDIAN) -> kit?.minObsidian ?: 0
            else -> 0
        }
        when {
            !isValuable(stack) -> false
            stack.isFilledShulkerBox || isHeart(stack) -> true
            (kept[stack.item] ?: 0) < needed -> {
                kept.merge(stack.item, stack.count, Int::plus)
                false
            }
            else -> !isPrimaryKitItem(stack, slot, inventory)
        }
    }
}

private fun isPrimaryKitItem(stack: ItemStack, slot: Int, inventory: Inventory): Boolean {
    val earlier = (0 until slot).map(inventory::getItem)
    val weapon = GearScore.weaponScore(stack)
    return when {
        weapon > 0.0 ->
            weapon >= GearScore.bestWeapon(inventory) && earlier.none { GearScore.weaponScore(it) >= weapon }
        stack.`is`(ItemTags.PICKAXES) || stack.itemId.endsWith("_shovel") -> earlier.none { it.item == stack.item }
        stack.`is`(Items.ENCHANTED_GOLDEN_APPLE) || stack.`is`(Items.OBSIDIAN) -> false
        else -> Eat.isFood(stack) || isBuildingBlock(stack) || stack.`is`(Items.ENDER_PEARL) ||
            stack.`is`(Items.SHIELD) || stack.`is`(Items.WATER_BUCKET)
    }
}

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal fun Session.canStash(): Boolean {
    if (senses.commands.utility.enderChest == null && stash.chest == null) return false
    val inventory = agent.body.player.inventory
    return stashableSlots().sumOf { inventory.getItem(it).count } >= options.stash.minStashItems
}

/**
 * Puts the valuables into the ender chest and what does not fit into [chest], and returns how many.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal suspend fun Session.stashValuables(
    chest: BlockPos?,
    abort: BooleanSupplier = this.abort,
): Int {
    val slots = stashableSlots()
    val inventory = agent.body.player.inventory
    fun carried() = slots.filter { !inventory.getItem(it).isEmpty }

    var moved = moveToEnderChest(carried().filter { inventory.getItem(it).isFilledShulkerBox }, abort)
    moved += moveToEnderChest(carried(), abort)
    if (chest != null && carried().isNotEmpty() && !senses.isCombatTagged) {
        moved += agent.atContainer(chest, abort) { menu ->
            agent.depositStacks(menu, abort) { it.containerSlot in slots }
        }
    }
    bases.stashed(moved)
    return moved
}

/**
 * @agent claude-opus-5-6
 */
internal suspend fun Session.moveToEnderChest(slots: Collection<Int>, abort: BooleanSupplier): Int {
    val command = senses.commands.utility.enderChest
    if (command == null || slots.isEmpty() || senses.isCombatTagged) return 0
    val outcome = agent.depositToMenu(
        openCommand = { senses.sendCommand(command) },
        spec = options.stash.enderChestMenu,
        abort = abort,
    ) { it.containerSlot in slots }
    return (outcome as? MenuOutcome.Succeeded)?.itemsMoved ?: 0
}

/**
 * @agent gemini-4-neon
 */
internal fun hiddenSite(
    level: Level,
    landing: BlockPos,
    minDistance: Double,
    canModify: (BlockPos) -> Boolean,
): BlockPos? {
    val steps = -MAX_BASE_DISTANCE..MAX_BASE_DISTANCE step 2
    return steps.flatMap { dx -> steps.map { dz -> dx to dz } }
        .map { (dx, dz) -> Triple(dx, dz, sqrt((dx * dx + dz * dz).toDouble())) }
        .filter { (_, _, distance) -> distance >= minDistance && distance <= MAX_BASE_DISTANCE }
        .sortedBy { (_, _, distance) -> distance }
        .firstNotNullOfOrNull { (dx, dz) ->
            val x = landing.x + dx
            val z = landing.z + dz
            val pos = BlockPos(x, level.getHeight(Heightmap.MOTION_BLOCKING_NO_LEAVES, x, z), z)
            pos.takeIf { canModify(it) && canDigIn(level, it) }
        }
}

/**
 * Digs a room near [landing] with a chest in its wall, closes it and makes it the server's home.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal suspend fun Session.buildHiddenBase(landing: BlockPos, abort: BooleanSupplier = this.abort): StashState? {
    val site = hiddenSite(agent.body.level, landing, options.stash.minBaseOffset, senses::canModify) ?: return null
    if (abort.asBoolean || agent.goTo(Vec3.atBottomCenterOf(site), 0.5) != Ending.ARRIVED) return null
    if (abort.asBoolean || !agent.digIn()) return null
    val room = agent.body.player.blockPosition()
    val chest = agent.placeHiddenChest(room)
    val isSealed = agent.isShutIn()
    setServerHome(room)
    return StashState(
        home = room,
        chest = chest,
        isSealed = isSealed,
        sealPos = if (isSealed) room.above(2) else null,
        dimensionId = agent.body.level.dimension(),
    )
}

private suspend fun Agent.placeHiddenChest(room: BlockPos): BlockPos? {
    val chest = ItemMatch.of(Items.CHEST)
    for (alcove in roomCells(body.level, listOf(room), navigator.options.breakableBlocks)) {
        if (body.player.inventory.slotOf(chest) < 0) return null
        if (!dig(alcove.above(), forDrops = false) || !dig(alcove, forDrops = false)) continue
        goTo(Vec3.atBottomCenterOf(room), 0.12)
        standStill()
        if (placeBlock(body.player.inventory.slotOf(chest), alcove)) return alcove
    }
    return placeNearby(Items.CHEST)
}
