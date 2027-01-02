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

package net.ccbluex.agent.skills.stations

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.SCRATCH_SLOT
import net.ccbluex.agent.skills.craft.GridRecipes
import net.ccbluex.agent.skills.craft.clearCarried
import net.ccbluex.agent.skills.craft.craft
import net.ccbluex.agent.skills.craft.openStation
import net.ccbluex.agent.skills.craft.putBack
import net.ccbluex.agent.skills.craft.take
import net.ccbluex.agent.skills.gather.nearestBlocks
import net.ccbluex.agent.skills.gear.GearScore
import net.ccbluex.agent.skills.stacks
import net.ccbluex.agent.skills.standStill
import net.ccbluex.agent.skills.useBlock
import net.ccbluex.agent.tick.tickConditional
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.ContainerInput
import net.ccbluex.agent.world.ContainerMenu
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.block.Block
import net.ccbluex.agent.world.block.BlockState
import net.ccbluex.agent.world.entity.EquipmentSlot
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.ItemStack
import java.util.function.BiPredicate
import java.util.function.BooleanSupplier

internal val ENCHANTED_BOOK: Item = Item.of("enchanted_book")
internal val NETHERITE_INGOT: Item = Item.of("netherite_ingot")
internal val NETHERITE_UPGRADE_TEMPLATE: Item = Item.of("netherite_upgrade_smithing_template")

/**
 * The slots gear is looked for in, worn armor first.
 *
 * @agent gemini-4-neon
 */
internal val GEAR_SLOTS: List<Int> =
    listOf(EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.HEAD, EquipmentSlot.FEET).map(GearScore::wornIndex) +
        (0 until Inventory.INVENTORY_SIZE)

/**
 * One of [blocks] within [range], or carried and placed, whose menu [asMenu] knows by its first [inputs] slots.
 *
 * @agent claude-opus-5-6
 */
internal class StationBlock<M : ContainerMenu>(
    private val blocks: Set<Block>,
    private val range: Double,
    private val inputs: Int,
    private val asMenu: (ContainerMenu) -> M?,
) {
    private val item = Item.of(blocks.first().id)

    fun isAvailable(agent: Agent, center: BlockPos): Boolean =
        agent.body.player.inventory.countItem(item) > 0 || find(agent.body.level, center) != null

    /**
     * Opens the station, does [work] in its menu and always closes it with nothing left behind.
     */
    suspend fun use(
        agent: Agent,
        center: BlockPos,
        abort: BooleanSupplier,
        work: suspend StationMenu<M>.() -> Int,
    ): Int {
        if (abort.asBoolean) return 0
        val menu = open(agent, center, abort) ?: return 0
        val station = StationMenu(agent, menu, abort)
        return try {
            agent.standStill()
            waitTicks(2)
            station.work()
        } finally {
            station.close(inputs)
        }
    }

    private suspend fun open(agent: Agent, center: BlockPos, abort: BooleanSupplier): M? {
        val body = agent.body
        fun menu() = body.containerMenu?.let(asMenu)
        val near = find(body.level, center)
        if (near == null) {
            agent.openStation(blocks.first(), item) { asMenu(it) != null }
        } else if (menu() == null) {
            if (body.containerMenu != null) body.closeContainer()
            agent.useBlock(near) { menu() != null || abort.asBoolean }
        }
        return menu()
    }

    private fun find(level: Level, center: BlockPos): BlockPos? =
        level.blocksNear(center, range, 1) { _, state -> state.block in blocks }.firstOrNull()
}

/**
 * An open [menu] the bot works in until [abort].
 *
 * @agent claude-opus-5-6
 */
internal class StationMenu<M : ContainerMenu>(
    private val agent: Agent,
    val menu: M,
    private val abort: BooleanSupplier,
) {
    val isOpen: Boolean get() = !abort.asBoolean && agent.body.containerMenu === menu

    fun item(slot: Int): ItemStack = menu.slots.getOrNull(slot)?.item ?: ItemStack.EMPTY

    /**
     * Puts the stack of [inventorySlot] into [slot], or a single item of it with [isSingle].
     */
    suspend fun place(inventorySlot: Int, slot: Int, isSingle: Boolean = false) {
        val source = menu.slots.firstOrNull { it.isPlayerInventory && it.containerSlot == inventorySlot } ?: return
        agent.body.clickContainer(source.index, 0, ContainerInput.PICKUP)
        agent.body.clickContainer(slot, if (isSingle) 1 else 0, ContainerInput.PICKUP)
        agent.putBack(menu, source)
        waitTicks(2)
    }

    suspend fun await(ticks: Int = 12, isDone: () -> Boolean): Boolean =
        !tickConditional(ticks) { !isOpen || isDone() } && isOpen

    /**
     * Moves what is in [slot] into the inventory; whether the server let it go.
     */
    suspend fun take(slot: Int): Boolean {
        agent.body.clickContainer(slot, 0, ContainerInput.QUICK_MOVE)
        waitTicks(3)
        return item(slot).isEmpty
    }

    /**
     * Takes the result of [slot] once, where a shift click takes it as often as the inputs allow.
     *
     * @agent gemini-4-neon
     * @agent claude-opus-5-6
     */
    suspend fun takeOnce(slot: Int) {
        agent.take(menu, slot)
        waitTicks(3)
    }

    /**
     * Moves what is left in the first [inputs] slots back into the inventory.
     *
     * @agent gemini-4-neon
     * @agent claude-opus-5-6
     */
    suspend fun clear(inputs: Int) {
        returnInputs(inputs)
        waitTicks(2)
    }

    private fun returnInputs(inputs: Int) {
        for (slot in 0 until inputs) {
            if (!item(slot).isEmpty) agent.body.clickContainer(slot, 0, ContainerInput.QUICK_MOVE)
        }
    }

    fun press(button: Int): Unit = agent.body.clickMenuButton(button)

    fun select(offer: Int): Unit = agent.body.selectMerchantTrade(offer)

    fun close(inputs: Int) {
        if (agent.body.containerMenu === menu) {
            returnInputs(inputs)
            agent.clearCarried(menu)
        }
        if (agent.body.containerMenu != null) agent.body.closeContainer()
    }
}

/**
 * The blocks matching [match] within [range] of [center] and a few blocks up and down, nearest first.
 *
 * @agent claude-opus-5-6
 */
internal fun Level.blocksNear(
    center: BlockPos,
    range: Double,
    limit: Int = Int.MAX_VALUE,
    match: BiPredicate<BlockPos, BlockState>,
): List<BlockPos> = nearestBlocks(center, range.toInt().coerceIn(1, 16), 4, limit) { pos, state ->
    pos.distSqr(center) <= range * range && match.test(pos, state)
}

/**
 * Crafts [item] up to [times] times with its first recipe; how many times it crafted.
 *
 * @agent claude-opus-5-6
 */
internal suspend fun Agent.craftTimes(item: Item, times: Int): Int {
    if (times <= 0) return 0
    val recipe = GridRecipes.of(item).firstOrNull() ?: return 0
    return craft(recipe, times).also { if (it > 0) waitTicks(4) }
}

/**
 * Runs [work] with the gear of [slot] in the inventory, where it takes worn armor off and puts it back on after.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal suspend fun Agent.withGear(slot: Int, work: suspend (Int) -> Int): Int {
    val armorSlot = GearScore.ARMOR_SLOTS.firstOrNull { GearScore.wornIndex(it) == slot } ?: return work(slot)
    val free = body.player.inventory.stacks.indexOfFirst { it.isEmpty }
    if (free < 0) return 0
    val worn = body.player.inventory.getItem(slot).item
    return try {
        swapWorn(slot, free)
        waitTicks(2)
        work(free).also { waitTicks(4) }
    } finally {
        val stacks = body.player.inventory.stacks
        val fitting = stacks.indices.filter { stacks[it].equipmentSlot == armorSlot }
        val back = free.takeIf { it in fitting }
            ?: fitting.maxWithOrNull(compareBy({ stacks[it].`is`(worn) }, { GearScore.armorScore(stacks[it]) }))
        if (back != null) swapWorn(slot, back)
    }
}

private fun Agent.swapWorn(wornSlot: Int, slot: Int) {
    val isHotbarSlot = Inventory.isHotbarSlot(slot)
    if (!isHotbarSlot) body.swapWithHotbar(slot, SCRATCH_SLOT)
    body.swapWithHotbar(wornSlot, if (isHotbarSlot) slot else SCRATCH_SLOT)
    if (!isHotbarSlot) body.swapWithHotbar(slot, SCRATCH_SLOT)
}
