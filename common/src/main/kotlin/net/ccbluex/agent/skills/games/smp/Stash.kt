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

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.navigation.Ending
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.ItemMatch
import net.ccbluex.agent.skills.craft.placeNearby
import net.ccbluex.agent.skills.dig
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
import net.ccbluex.agent.skills.useBlock
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.ContainerInput
import net.ccbluex.agent.world.Heightmap
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.ItemStack
import net.ccbluex.agent.world.item.ItemTags
import net.ccbluex.agent.world.item.Items
import java.util.function.BooleanSupplier
import java.util.function.Predicate
import kotlin.math.sqrt

/**
 * Known concealed base and stash progress for an SMP session.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class StashState @JvmOverloads constructor(
    public val home: BlockPos? = null,
    public val chest: BlockPos? = null,
    public val isSealed: Boolean = false,
    public val stashedItems: Int = 0,
    public val sealPos: BlockPos? = null,
)

/**
 * Concealed underground base setup away from random-teleport landing points and valuables stashing into virtual ender
 * chests or physical chests while keeping an operational survival loadout on the player.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public object Stash {

    private val HIGH_VALUE_ITEMS: Set<Item> = setOf(
        Items.DIAMOND,
        Items.EMERALD,
        Items.TOTEM_OF_UNDYING,
        Items.ENCHANTED_GOLDEN_APPLE,
        Items.OBSIDIAN,
        Items.END_CRYSTAL,
        Items.RESPAWN_ANCHOR,
        Items.ENDER_CHEST,
    )

    /**
     * Whether [stack] is a durable high-value asset worth securing in a stash or ender chest rather than risking on
     * death.
     */
    @JvmStatic
    public fun isValuable(stack: ItemStack, senses: Senses): Boolean {
        if (stack.isEmpty) return false
        if (ShulkerPacker.isShulkerBox(stack)) return true
        if (senses.heartItem?.matches(stack) == true) return true
        if (stack.item in HIGH_VALUE_ITEMS) return true
        return stack.enchantments.isNotEmpty()
    }

    /**
     * Whether [slot] should be moved into safe storage rather than kept in the player's active survival kit.
     */
    @JvmStatic
    public fun shouldStash(stack: ItemStack, slot: Int, inventory: Inventory, senses: Senses): Boolean {
        if (!isValuable(stack, senses)) return false
        if (ShulkerPacker.isFilledShulkerBox(stack)) return true
        if (senses.heartItem?.matches(stack) == true) return true
        if (stack.`is`(Items.TOTEM_OF_UNDYING)) {
            return hasPriorMatch(inventory, slot) { it.`is`(Items.TOTEM_OF_UNDYING) } ||
                inventory.getItem(Inventory.SLOT_OFFHAND).`is`(Items.TOTEM_OF_UNDYING)
        }
        if (isPrimaryKitItem(stack, slot, inventory)) return false
        return true
    }

    /**
     * Finds a dry, solid, diggable surface site at least [minOffset] blocks away from [landing] within [maxRange]
     * where [canModify] permits digging.
     */
    @JvmStatic
    @JvmOverloads
    public fun findHiddenSite(
        level: Level,
        landing: BlockPos,
        minOffset: Double,
        maxRange: Int = 36,
        canModify: Predicate<BlockPos> = Predicate { true },
    ): BlockPos? {
        var best: BlockPos? = null
        var bestScore = Double.POSITIVE_INFINITY
        val step = 2
        for (dx in -maxRange..maxRange step step) {
            for (dz in -maxRange..maxRange step step) {
                val dist = sqrt((dx * dx + dz * dz).toDouble())
                if (dist < minOffset || dist > maxRange) continue
                val x = landing.x + dx
                val z = landing.z + dz
                val y = level.getHeight(Heightmap.MOTION_BLOCKING_NO_LEAVES, x, z)
                val pos = BlockPos(x, y, z)
                if (canModify.test(pos) && canDigIn(level, pos) && dist < bestScore) {
                    best = pos
                    bestScore = dist
                }
            }
        }
        return best
    }

    /**
     * Moves away from [landing], digs a sealed underground shelter, optionally places a chest if carried, and sets
     * the server home inside the concealed room.
     */
    @JvmStatic
    @JvmOverloads
    public suspend fun buildHiddenBase(
        agent: Agent,
        senses: Senses,
        landing: BlockPos,
        options: Options = Options(),
        abort: BooleanSupplier = BooleanSupplier { false },
    ): StashState? {
        if (abort.asBoolean || senses.isCombatTagged) return null
        val site = findHiddenSite(
            level = agent.body.level,
            landing = landing,
            minOffset = options.stash.minBaseOffset,
            canModify = Predicate(senses::canModify),
        ) ?: return null
        val ending = agent.goTo(Vec3.atBottomCenterOf(site), 0.5)
        if (ending != Ending.ARRIVED || abort.asBoolean || senses.isCombatTagged) return null
        if (!agent.digIn()) return null
        val roomFeet = agent.body.player.blockPosition()
        val chestPos = placeHiddenChest(agent, roomFeet)
        val sealed = agent.isShutIn()
        Teleports.setServerHome(senses, roomFeet)
        return StashState(
            home = roomFeet,
            chest = chestPos,
            isSealed = sealed,
            sealPos = if (sealed) roomFeet.above(2) else null,
        )
    }

    private suspend fun placeHiddenChest(agent: Agent, roomFeet: BlockPos): BlockPos? {
        val chestSlot = (0 until Inventory.INVENTORY_SIZE).firstOrNull {
            agent.body.player.inventory.getItem(it).`is`(Items.CHEST)
        } ?: return null
        val breakable = agent.navigator.options.breakableBlocks
        val alcove = roomCells(agent.body.level, listOf(roomFeet), breakable).firstOrNull()
        if (alcove != null && agent.dig(alcove.above(), forDrops = false) && agent.dig(alcove, forDrops = false)) {
            if (agent.placeBlock(chestSlot, alcove)) return alcove
        }
        return agent.placeNearby(Items.CHEST)
    }

    /**
     * Stashes valuables into the virtual ender chest (when configured and out of combat) first, prioritizing filled
     * shulker boxes so every 27-slot container secures maximum wealth, then into [chest] when reachable; returns how
     * many items were secured.
     */
    @JvmStatic
    @JvmOverloads
    public suspend fun stashValuables(
        agent: Agent,
        senses: Senses,
        chest: BlockPos?,
        options: Options = Options(),
        abort: BooleanSupplier = BooleanSupplier { false },
    ): Int {
        if (abort.asBoolean || senses.isCombatTagged) return 0
        var moved = 0
        val ecCommand = senses.commands.utility.enderChest
        if (ecCommand != null && hasStashableItems(agent, senses)) {
            moved += depositToEnderChest(agent, senses, ecCommand, options, abort)
        }
        if (chest != null && !abort.asBoolean && !senses.isCombatTagged && hasStashableItems(agent, senses)) {
            moved += depositToPhysicalChest(agent, senses, chest, abort)
        }
        return moved
    }

    private suspend fun depositToEnderChest(
        agent: Agent,
        senses: Senses,
        ecCommand: String,
        options: Options,
        abort: BooleanSupplier,
    ): Int {
        val inventory = agent.body.player.inventory
        val menuAbort = BooleanSupplier { abort.asBoolean || senses.isCombatTagged }
        var moved = 0
        val hasShulkers = (0 until Inventory.INVENTORY_SIZE).any {
            ShulkerPacker.isFilledShulkerBox(inventory.getItem(it))
        }
        if (hasShulkers) {
            val shulkerOutcome = agent.depositToMenu(
                openCommand = { senses.sendCommand(ecCommand) },
                items = ItemMatch(ShulkerPacker::isFilledShulkerBox),
                spec = options.stash.enderChestMenu,
                abort = menuAbort,
            )
            if (shulkerOutcome is MenuOutcome.Succeeded) moved += shulkerOutcome.itemsMoved
        }
        if (!menuAbort.asBoolean && hasStashableItems(agent, senses)) {
            val outcome = agent.depositToMenu(
                openCommand = { senses.sendCommand(ecCommand) },
                items = ItemMatch { stack -> shouldStashAny(stack, inventory, senses) },
                spec = options.stash.enderChestMenu,
                abort = menuAbort,
            )
            if (outcome is MenuOutcome.Succeeded) moved += outcome.itemsMoved
        }
        return moved
    }

    /**
     * Counts how many items currently carried qualify for stashing.
     */
    @JvmStatic
    public fun countStashable(agent: Agent, senses: Senses): Int {
        val inventory = agent.body.player.inventory
        var total = 0
        for (slot in 0 until Inventory.INVENTORY_SIZE) {
            val stack = inventory.getItem(slot)
            if (shouldStash(stack, slot, inventory, senses)) total += stack.count
        }
        return total
    }

    /**
     * Counts how many items currently carried qualify for stashing while keeping [keepCounts] per item in inventory
     * (e.g. active combat-kit reserves or sniped items awaiting `/ah` relisting).
     */
    internal fun countStashable(agent: Agent, senses: Senses, keepCounts: Map<Item, Int>): Int {
        if (keepCounts.isEmpty()) return countStashable(agent, senses)
        val inventory = agent.body.player.inventory
        val kept = HashMap<Item, Int>()
        var total = 0
        for (slot in 0 until Inventory.INVENTORY_SIZE) {
            val stack = inventory.getItem(slot)
            if (!shouldStash(stack, slot, inventory, senses)) continue
            val reserve = keepCounts[stack.item] ?: 0
            val alreadyKept = kept[stack.item] ?: 0
            if (alreadyKept < reserve) {
                kept[stack.item] = alreadyKept + stack.count
            } else {
                total += stack.count
            }
        }
        return total
    }

    internal suspend fun stashValuables(
        agent: Agent,
        senses: Senses,
        chest: BlockPos?,
        options: Options,
        keepCounts: Map<Item, Int>,
        abort: BooleanSupplier,
    ): Int {
        if (keepCounts.isEmpty()) return stashValuables(agent, senses, chest, options, abort)
        if (abort.asBoolean || senses.isCombatTagged) return 0
        val inventory = agent.body.player.inventory
        val stashableSlots = stashableSlotSet(inventory, senses, keepCounts)
        if (stashableSlots.isEmpty()) return 0
        var moved = 0
        val ecCommand = senses.commands.utility.enderChest
        if (ecCommand != null) {
            val allowedItems = stashableSlots.map { inventory.getItem(it).item }.toHashSet()
            val outcome = agent.depositToMenu(
                openCommand = { senses.sendCommand(ecCommand) },
                items = ItemMatch { it.item in allowedItems && shouldStashAny(it, inventory, senses) },
                maxCount = countStashable(agent, senses, keepCounts),
                spec = options.stash.enderChestMenu,
                abort = BooleanSupplier { abort.asBoolean || senses.isCombatTagged },
            )
            if (outcome is MenuOutcome.Succeeded) moved += outcome.itemsMoved
        }
        if (chest != null && !abort.asBoolean && !senses.isCombatTagged &&
            countStashable(agent, senses, keepCounts) > 0
        ) {
            moved += depositToPhysicalChest(agent, senses, chest, abort, keepCounts)
        }
        return moved
    }

    private fun stashableSlotSet(inventory: Inventory, senses: Senses, keepCounts: Map<Item, Int>): Set<Int> {
        val kept = HashMap<Item, Int>()
        val slots = HashSet<Int>()
        for (slot in 0 until Inventory.INVENTORY_SIZE) {
            val stack = inventory.getItem(slot)
            if (!shouldStash(stack, slot, inventory, senses)) continue
            val reserve = keepCounts[stack.item] ?: 0
            val alreadyKept = kept[stack.item] ?: 0
            if (alreadyKept < reserve) {
                kept[stack.item] = alreadyKept + stack.count
            } else {
                slots += slot
            }
        }
        return slots
    }

    private fun hasStashableItems(agent: Agent, senses: Senses): Boolean = countStashable(agent, senses) > 0

    private suspend fun depositToPhysicalChest(
        agent: Agent,
        senses: Senses,
        chest: BlockPos,
        abort: BooleanSupplier,
        keepCounts: Map<Item, Int> = emptyMap(),
    ): Int {
        if (!agent.useBlock(chest) { agent.body.containerMenu != null || abort.asBoolean }) return 0
        val menu = agent.body.containerMenu ?: return 0
        agent.standStill()
        var moved = 0
        val inventory = agent.body.player.inventory
        val allowed = if (keepCounts.isEmpty()) null else stashableSlotSet(inventory, senses, keepCounts)
        try {
            val targets = menu.slots.filter { slot ->
                slot.isPlayerInventory && slot.containerSlot < Inventory.INVENTORY_SIZE &&
                    (allowed == null || slot.containerSlot in allowed) &&
                    shouldStash(slot.item, slot.containerSlot, inventory, senses)
            }
            for (slot in targets) {
                if (abort.asBoolean || senses.isCombatTagged || agent.body.containerMenu !== menu) break
                val before = slot.item.count
                agent.body.clickContainer(slot.index, 0, ContainerInput.QUICK_MOVE)
                waitTicks(1)
                val after = inventory.getItem(slot.containerSlot).count
                moved += (before - after).coerceAtLeast(0)
            }
            waitTicks(2)
        } finally {
            if (agent.body.containerMenu != null) agent.body.closeContainer()
        }
        return moved
    }

    private fun shouldStashAny(stack: ItemStack, inventory: Inventory, senses: Senses): Boolean {
        val slot = (0 until Inventory.INVENTORY_SIZE).firstOrNull { inventory.getItem(it) == stack }
            ?: (0 until Inventory.INVENTORY_SIZE).firstOrNull {
                ItemStack.isSameItemSameComponents(inventory.getItem(it), stack)
            }
            ?: return isValuable(stack, senses)
        return shouldStash(stack, slot, inventory, senses)
    }

    private fun isPrimaryKitItem(stack: ItemStack, slot: Int, inventory: Inventory): Boolean = when {
        GearScore.weaponScore(stack) > 0.0 -> GearScore.weaponScore(stack) >= GearScore.bestWeapon(inventory) &&
            !hasPriorMatch(inventory, slot) { GearScore.weaponScore(it) >= GearScore.weaponScore(stack) }
        stack.`is`(ItemTags.PICKAXES) || stack.itemId.endsWith("_shovel") ->
            !hasPriorMatch(inventory, slot) { it.item == stack.item }
        Eat.isFood(stack) && !stack.`is`(Items.ENCHANTED_GOLDEN_APPLE) -> true
        isBuildingBlock(stack) && !stack.`is`(Items.OBSIDIAN) -> true
        stack.`is`(Items.ENDER_PEARL) || stack.`is`(Items.SHIELD) || stack.`is`(Items.WATER_BUCKET) -> true
        else -> false
    }

    private fun hasPriorMatch(inventory: Inventory, slot: Int, predicate: (ItemStack) -> Boolean): Boolean =
        (0 until slot).any { predicate(inventory.getItem(it)) }
}
