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
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.dig
import net.ccbluex.agent.skills.gear.GearScore
import net.ccbluex.agent.skills.goTo
import net.ccbluex.agent.skills.placeBlock
import net.ccbluex.agent.skills.standStill
import net.ccbluex.agent.skills.useBlock
import net.ccbluex.agent.tick.tickConditional
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.ContainerInput
import net.ccbluex.agent.world.ContainerMenu
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.entity.MobEffects
import net.ccbluex.agent.world.entity.Player
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.ItemStack
import net.ccbluex.agent.world.item.Items
import java.util.function.BooleanSupplier

/**
 * Summary of one automated backup PvP kit-shulker packing pass.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class KitPackResult @JvmOverloads constructor(
    public val shulkersPacked: Int = 0,
    public val itemsPacked: Int = 0,
    public val storedInEnderChest: Boolean = false,
) {
    /**
     * Whether a backup PvP kit shulker box was packed.
     */
    public val didPack: Boolean
        get() = shulkersPacked > 0 && itemsPacked > 0
}

/**
 * Automates packing surplus enchanted armor, totems, firework rockets, golden apples and brewed combat splash potions
 * into carried empty shulker boxes, depositing them into `/ec` when available and recording them in [ShulkerCatalog]
 * so [KitRenewal] can self-replenish full PvP kits without touching `/ah`.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public object KitShulkerPacker {

    private const val MIN_SURPLUS_SLOTS = 3
    private const val OPEN_TIMEOUT_TICKS = 40
    private const val PICKUP_WAIT_TICKS = 24

    /**
     * Inventory slot indices (`0..35`) holding surplus PvP kit items above [kitOptions] active thresholds that can be
     * safely packed into a backup kit shulker without reducing active combat readiness.
     */
    @JvmStatic
    @JvmOverloads
    public fun surplusKitSlots(player: Player, kitOptions: KitRenewalOptions = KitRenewalOptions()): List<Int> {
        if (!KitRenewal.assess(player, kitOptions).isCombatReady) return emptyList()
        val inv = player.inventory
        val t = kitOptions.thresholds
        val keptByItem = HashMap<Item, Int>()
        val result = ArrayList<Int>()
        for (slot in 0 until Inventory.INVENTORY_SIZE) {
            val stack = inv.getItem(slot)
            if (stack.isEmpty || ShulkerPacker.isShulkerBox(stack)) continue
            if (isSurplusKitStack(stack, t, keptByItem)) result += slot
        }
        return result
    }

    /**
     * Whether [player] is combat-ready, carries at least one empty shulker box, and holds enough surplus PvP kit
     * stacks to pack a backup kit shulker box.
     */
    @JvmStatic
    @JvmOverloads
    public fun canPackBackupKitShulker(
        player: Player,
        kitOptions: KitRenewalOptions = KitRenewalOptions(),
    ): Boolean {
        val inv = player.inventory
        val hasEmpty = (0 until Inventory.INVENTORY_SIZE).any { ShulkerPacker.isEmptyShulkerBox(inv.getItem(it)) }
        return hasEmpty && surplusKitSlots(player, kitOptions).size >= MIN_SURPLUS_SLOTS
    }

    /**
     * Packs surplus PvP kit gear and consumables into a carried empty shulker box, mines and recovers the filled kit
     * shulker box, deposits it into `/ec` when configured, and records its location in [catalog].
     */
    @JvmStatic
    @JvmOverloads
    public suspend fun packAndStoreBackupKit(
        agent: Agent,
        senses: Senses,
        kitOptions: KitRenewalOptions = KitRenewalOptions(),
        catalog: ShulkerCatalog? = null,
        nowTicks: Long = 0L,
        abort: BooleanSupplier = BooleanSupplier { false },
    ): KitPackResult {
        if (abort.asBoolean || senses.isCombatTagged) return KitPackResult()
        val player = agent.body.player
        val inv = player.inventory
        val surplus = surplusKitSlots(player, kitOptions)
        if (surplus.size < MIN_SURPLUS_SLOTS) return KitPackResult()
        val emptySlot = (0 until Inventory.INVENTORY_SIZE)
            .firstOrNull { ShulkerPacker.isEmptyShulkerBox(inv.getItem(it)) }
            ?: return KitPackResult()
        val spot = findAdjacentSolidSpot(agent, senses) ?: return KitPackResult()
        val totalShulkersBefore = countAllShulkers(inv)
        if (!agent.placeBlock(emptySlot, spot)) return KitPackResult()
        val packed = loadSurplusIntoShulker(agent, senses, spot, surplus.toSet(), abort)
        recoverShulker(agent, spot, totalShulkersBefore, abort)
        if (packed <= 0) return KitPackResult()
        val storedInEc = depositKitShulkerToEnderChest(agent, senses, abort)
        val label = "pvp-kit-${(catalog?.kitShulkers()?.size ?: 0) + 1}"
        catalog?.record(
            ShulkerEntry(
                label = label,
                kind = ShulkerKind.PVP_KIT,
                location = if (storedInEc) ShulkerLocation.ENDER_CHEST else ShulkerLocation.INVENTORY,
                dimensionId = agent.body.level.dimension(),
                pos = null,
                itemCount = packed,
                updatedAtTick = nowTicks,
            ),
        )
        return KitPackResult(shulkersPacked = 1, itemsPacked = packed, storedInEnderChest = storedInEc)
    }

    private fun isSurplusKitStack(
        stack: ItemStack,
        t: KitThresholds,
        keptByItem: MutableMap<Item, Int>,
    ): Boolean {
        if (GearScore.armorSlot(stack) != null) {
            return KitRenewal.durabilityRatio(stack) >= t.minArmorDurabilityRatio
        }
        if (isCombatBuffPotion(stack)) return true
        val minKeep = when (stack.item) {
            Items.TOTEM_OF_UNDYING -> t.minTotems
            Items.GOLDEN_APPLE -> t.minGoldenApples
            Items.FIREWORK_ROCKET -> t.minFireworkRockets
            Items.ENDER_PEARL -> t.minEnderPearls
            Items.OBSIDIAN -> t.minObsidian
            else -> return false
        }
        val alreadyKept = keptByItem[stack.item] ?: 0
        if (alreadyKept < minKeep) {
            keptByItem[stack.item] = alreadyKept + stack.count
            return false
        }
        return true
    }

    private fun isCombatBuffPotion(stack: ItemStack): Boolean =
        CombatBuffs.isPotionWith(stack, MobEffects.FIRE_RESISTANCE) ||
            CombatBuffs.isPotionWith(stack, MobEffects.STRENGTH) ||
            CombatBuffs.isPotionWith(stack, MobEffects.SPEED)

    private suspend fun loadSurplusIntoShulker(
        agent: Agent,
        senses: Senses,
        spot: BlockPos,
        surplusSlots: Set<Int>,
        abort: BooleanSupplier,
    ): Int {
        if (abort.asBoolean || senses.isCombatTagged) return 0
        if (!agent.useBlock(spot) { agent.body.containerMenu != null || abort.asBoolean }) return 0
        val menu = agent.body.containerMenu ?: return 0
        agent.standStill()
        var packed = 0
        try {
            val targets = menu.slots.filter {
                it.isPlayerInventory && it.containerSlot in surplusSlots && !it.item.isEmpty
            }
            for (slot in targets) {
                if (abort.asBoolean || senses.isCombatTagged || agent.body.containerMenu !== menu) break
                if (menu.slots.none { !it.isPlayerInventory && it.item.isEmpty }) break
                val before = slot.item.count
                agent.body.clickContainer(slot.index, 0, ContainerInput.QUICK_MOVE)
                waitTicks(1)
                val after = agent.body.player.inventory.getItem(slot.containerSlot).count
                packed += (before - after).coerceAtLeast(0)
            }
            waitTicks(1)
        } finally {
            if (agent.body.containerMenu != null) agent.body.closeContainer()
        }
        return packed
    }

    private suspend fun depositKitShulkerToEnderChest(
        agent: Agent,
        senses: Senses,
        abort: BooleanSupplier,
    ): Boolean {
        val ecCmd = senses.commands.utility.enderChest ?: return false
        if (abort.asBoolean || senses.isCombatTagged) return false
        val inv = agent.body.player.inventory
        val kitShulkerSlot = (0 until Inventory.INVENTORY_SIZE).firstOrNull { slot ->
            isBackupKitShulker(inv.getItem(slot))
        } ?: return false
        if (agent.body.containerMenu != null) agent.body.closeContainer()
        senses.sendCommand(ecCmd)
        val timedOut = tickConditional(OPEN_TIMEOUT_TICKS) {
            agent.takeMovement()
            abort.asBoolean || agent.body.containerMenu != null
        }
        val menu = if (timedOut) null else agent.body.containerMenu
        if (menu == null) return false
        return moveSlotIntoOpenStorage(agent, menu, kitShulkerSlot)
    }

    private suspend fun moveSlotIntoOpenStorage(agent: Agent, menu: ContainerMenu, invSlot: Int): Boolean {
        var moved = false
        try {
            if (menu.slots.any { !it.isPlayerInventory && it.item.isEmpty }) {
                val menuSlot = menu.slots.firstOrNull { it.isPlayerInventory && it.containerSlot == invSlot }
                if (menuSlot != null) {
                    val before = countAllShulkers(agent.body.player.inventory)
                    agent.body.clickContainer(menuSlot.index, 0, ContainerInput.QUICK_MOVE)
                    waitTicks(1)
                    moved = countAllShulkers(agent.body.player.inventory) < before
                }
            }
        } finally {
            if (agent.body.containerMenu != null) agent.body.closeContainer()
        }
        return moved
    }

    private fun isBackupKitShulker(stack: ItemStack): Boolean {
        if (!ShulkerPacker.isFilledShulkerBox(stack)) return false
        return stack.containerItems.any { inside ->
            GearScore.armorSlot(inside) != null ||
                inside.`is`(Items.TOTEM_OF_UNDYING) ||
                inside.`is`(Items.GOLDEN_APPLE) ||
                inside.`is`(Items.FIREWORK_ROCKET) ||
                isCombatBuffPotion(inside)
        }
    }

    private suspend fun recoverShulker(
        agent: Agent,
        spot: BlockPos,
        totalShulkersBefore: Int,
        abort: BooleanSupplier,
    ) {
        val inv = agent.body.player.inventory
        agent.dig(spot, forDrops = false)
        if (countAllShulkers(inv) < totalShulkersBefore && !abort.asBoolean) {
            agent.goTo(Vec3.atBottomCenterOf(spot), 0.6)
            tickConditional(PICKUP_WAIT_TICKS) {
                abort.asBoolean || countAllShulkers(inv) >= totalShulkersBefore
            }
        }
    }

    private fun countAllShulkers(inv: Inventory): Int =
        (0 until Inventory.INVENTORY_SIZE).count { ShulkerPacker.isShulkerBox(inv.getItem(it)) }

    private fun findAdjacentSolidSpot(agent: Agent, senses: Senses): BlockPos? {
        val level = agent.body.level
        val feet = agent.body.player.blockPosition()
        for (dir in Direction.Plane.HORIZONTAL) {
            val spot = feet.relative(dir)
            val below = spot.below()
            if (senses.canModify(spot) &&
                level.getBlockState(spot).canBeReplaced() &&
                level.getBlockState(spot.above()).canBeReplaced() &&
                level.getBlockState(below).isFaceSturdy(level, below, Direction.UP)
            ) {
                return spot
            }
        }
        return null
    }
}
