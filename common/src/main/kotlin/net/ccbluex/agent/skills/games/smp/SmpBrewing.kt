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
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.craft.clearCarried
import net.ccbluex.agent.skills.craft.openStation
import net.ccbluex.agent.skills.standStill
import net.ccbluex.agent.skills.useBlock
import net.ccbluex.agent.tick.tickConditional
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.ContainerInput
import net.ccbluex.agent.world.ContainerMenu
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.block.Block
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.entity.MobEffect
import net.ccbluex.agent.world.entity.MobEffects
import net.ccbluex.agent.world.entity.Player
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.ItemStack
import net.ccbluex.agent.world.item.Items
import java.util.function.BooleanSupplier

/**
 * Autonomous SMP brewing-stand operator: fuels stands with blaze powder (crafting from carried blaze rods when
 * needed), runs multi-stage brewing (nether wart -> awkward -> magma cream / blaze powder / sugar -> optional
 * redstone or glowstone -> optional gunpowder splash) and extracts finished combat potions into inventory.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public object SmpBrewing {

    @JvmField
    public val BREWING_STAND_BLOCK: Block = Block.of("brewing_stand")

    @JvmField
    public val BREWING_STAND_ITEM: Item = Item.of("brewing_stand")

    @JvmField
    public val POTION_ITEM: Item = Item.of("potion")

    @JvmField
    public val MAGMA_CREAM: Item = Item.of("magma_cream")

    @JvmField
    public val SUGAR: Item = Item.of("sugar")

    @JvmField
    public val REDSTONE: Item = Item.of("redstone")

    @JvmField
    public val GLOWSTONE_DUST: Item = Item.of("glowstone_dust")

    private val BOTTLE_SLOTS = listOf(0, 1, 2)
    private const val INGREDIENT_SLOT = 3
    private const val FUEL_SLOT = 4
    private const val STAND_SLOTS = 5
    private const val STAGE_TIMEOUT_TICKS = 460
    private const val SCAN_CAP = 16
    private const val SCAN_Y = 4

    /**
     * Locates brewing-stand blocks around [center] within [range], nearest first.
     */
    @JvmStatic
    @JvmOverloads
    public fun findNearbyBrewingStands(level: Level, center: BlockPos, range: Double = 16.0): List<BlockPos> {
        val r = range.toInt().coerceIn(1, SCAN_CAP)
        val maxSqr = range * range
        val found = ArrayList<BlockPos>()
        for (dy in -SCAN_Y..SCAN_Y) {
            for (dx in -r..r) {
                for (dz in -r..r) {
                    val pos = center.offset(dx, dy, dz)
                    if (pos.distSqr(center) <= maxSqr && level.getBlockState(pos).`is`(BREWING_STAND_BLOCK)) {
                        found += pos
                    }
                }
            }
        }
        found.sortBy { it.distSqr(center) }
        return found
    }

    /**
     * Targets from [options] whose carried potion count on [player] is currently below [BrewOptions.minPerTarget].
     */
    @JvmStatic
    @JvmOverloads
    public fun missingTargets(player: Player, options: BrewOptions = BrewOptions(enabled = true)): List<BrewTarget> {
        if (!options.enabled || options.minPerTarget <= 0) return emptyList()
        val inv = player.inventory
        return options.targets.filter { target -> countCarriedPotions(inv, target) < options.minPerTarget }
    }

    /**
     * Whether [player] has an accessible brewing stand, fuel (or craftable blaze rods), base bottles and reagents to
     * brew at least one missing [BrewTarget].
     */
    @JvmStatic
    @JvmOverloads
    public fun canBrew(
        player: Player,
        level: Level,
        center: BlockPos = player.blockPosition(),
        options: BrewOptions = BrewOptions(enabled = true),
    ): Boolean {
        if (!options.enabled) return false
        val inv = player.inventory
        val hasStand = inv.countItem(BREWING_STAND_ITEM) > 0 ||
            findNearbyBrewingStands(level, center, options.range).isNotEmpty()
        if (!hasStand) return false
        val hasFuel = inv.countItem(KitCrafting.BLAZE_POWDER) > 0 || inv.countItem(Items.BLAZE_ROD) > 0
        if (!hasFuel || !hasBaseBottle(inv)) return false
        return selectBrewableTarget(inv, missingTargets(player, options)) != null
    }

    /**
     * Runs one complete multi-stage brewing cycle for the highest-priority missing [BrewTarget] and extracts finished
     * combat potions into player inventory.
     */
    @JvmStatic
    @JvmOverloads
    public suspend fun brewNextBatch(
        agent: Agent,
        senses: Senses,
        center: BlockPos = agent.body.player.blockPosition(),
        options: BrewOptions = BrewOptions(enabled = true),
        abort: BooleanSupplier = BooleanSupplier { false },
    ): BrewResult {
        val player = agent.body.player
        val blocked = !options.enabled || abort.asBoolean || senses.isCombatTagged
        val target = if (blocked) null else selectBrewableTarget(player.inventory, missingTargets(player, options))
        if (target == null) return BrewResult()
        ensureFuelPowder(agent, target, abort)
        val ready = !abort.asBoolean && !senses.isCombatTagged && openBrewingStand(agent, center, options)
        val menu = if (ready) agent.body.containerMenu?.takeIf(::isBrewingMenu) else null
        return if (menu == null) BrewResult() else runBrewBatchInMenu(agent, menu, target, options, abort)
    }

    private suspend fun ensureFuelPowder(agent: Agent, target: BrewTarget, abort: BooleanSupplier) {
        val minPowder = if (target == BrewTarget.STRENGTH) 2 else 1
        if (agent.body.player.inventory.countItem(KitCrafting.BLAZE_POWDER) < minPowder) {
            if (KitCrafting.craftBlazePowder(agent, minPowder = minPowder, abort = abort) > 0) waitTicks(4)
        }
    }

    private suspend fun runBrewBatchInMenu(
        agent: Agent,
        menu: ContainerMenu,
        target: BrewTarget,
        options: BrewOptions,
        abort: BooleanSupplier,
    ): BrewResult {
        agent.standStill()
        var fuelLoaded = 0
        var stages = 0
        var brewed = 0
        try {
            waitTicks(2)
            fuelLoaded = loadFuelIfEmpty(agent, menu)
            loadBaseBottles(agent, menu)
            if (loadedBottles(menu).isNotEmpty()) {
                stages = runBrewStages(agent, menu, target, options, abort)
                brewed = extractFinishedPotions(agent, menu, effectFor(target))
                waitTicks(2)
            }
        } finally {
            agent.clearCarried(menu)
            if (agent.body.containerMenu != null) agent.body.closeContainer()
        }
        return BrewResult(target, brewed, fuelLoaded, stages)
    }

    private suspend fun runBrewStages(
        agent: Agent,
        menu: ContainerMenu,
        target: BrewTarget,
        options: BrewOptions,
        abort: BooleanSupplier,
    ): Int {
        val inv = agent.body.player.inventory
        val effect = effectFor(target)
        var stages = 0
        if (needsAwkwardStage(menu) && inv.countItem(Items.NETHER_WART) > 0 &&
            runBrewStage(agent, menu, Items.NETHER_WART, abort)
        ) {
            stages++
        }
        if (!bottlesHaveEffect(menu, effect) && !abort.asBoolean &&
            runBrewStage(agent, menu, reagentFor(target), abort)
        ) {
            stages++
        }
        val modifier = if (bottlesHaveEffect(menu, effect) && !abort.asBoolean) {
            selectModifier(inv, target, options)
        } else {
            null
        }
        if (modifier != null && runBrewStage(agent, menu, modifier, abort)) stages++
        val wantsSplash = bottlesHaveEffect(menu, effect) &&
            options.preferSplash &&
            inv.countItem(KitCrafting.GUNPOWDER) > 0 &&
            !abort.asBoolean
        if (wantsSplash && runBrewStage(agent, menu, KitCrafting.GUNPOWDER, abort)) stages++
        return stages
    }

    private suspend fun openBrewingStand(agent: Agent, center: BlockPos, options: BrewOptions): Boolean {
        val near = findNearbyBrewingStands(agent.body.level, center, options.range).firstOrNull()
        if (near != null) {
            if (agent.body.containerMenu?.let(::isBrewingMenu) == true) return true
            if (agent.body.containerMenu != null) agent.body.closeContainer()
            return agent.useBlock(near) { agent.body.containerMenu?.let(::isBrewingMenu) == true }
        }
        return agent.openStation(BREWING_STAND_BLOCK, BREWING_STAND_ITEM) { isBrewingMenu(it) } != null
    }

    private fun isBrewingMenu(menu: ContainerMenu): Boolean =
        menu.slots.count { !it.isPlayerInventory } == STAND_SLOTS

    private suspend fun loadFuelIfEmpty(agent: Agent, menu: ContainerMenu): Int {
        val fuelSlot = menu.slots.firstOrNull { it.index == FUEL_SLOT } ?: return 0
        if (!fuelSlot.item.isEmpty) return 0
        val source = findPlayerSlot(menu, KitCrafting.BLAZE_POWDER) ?: return 0
        val before = agent.body.player.inventory.countItem(KitCrafting.BLAZE_POWDER)
        placeSingleItem(agent, menu, source.index, FUEL_SLOT)
        waitTicks(4)
        val consumed = (before - agent.body.player.inventory.countItem(KitCrafting.BLAZE_POWDER)).coerceAtLeast(0)
        return if (consumed > 0 || !menu.slots[FUEL_SLOT].item.isEmpty) 1 else 0
    }

    private suspend fun loadBaseBottles(agent: Agent, menu: ContainerMenu) {
        for (slotIdx in BOTTLE_SLOTS) {
            if (!menu.slots[slotIdx].item.isEmpty) continue
            val bottle = menu.slots.firstOrNull {
                it.isPlayerInventory && it.containerSlot < Inventory.INVENTORY_SIZE && isBaseBottle(it.item)
            } ?: break
            agent.body.clickContainer(bottle.index, 0, ContainerInput.QUICK_MOVE)
            waitTicks(2)
            if (menu.slots[slotIdx].item.isEmpty && isBaseBottle(menu.slots[bottle.index].item)) {
                placeSingleItem(agent, menu, bottle.index, slotIdx)
                waitTicks(2)
            }
        }
    }

    private suspend fun runBrewStage(
        agent: Agent,
        menu: ContainerMenu,
        reagent: Item,
        abort: BooleanSupplier,
    ): Boolean {
        if (abort.asBoolean || agent.body.containerMenu !== menu) return false
        if (!menu.slots[INGREDIENT_SLOT].item.isEmpty) return false
        val source = findPlayerSlot(menu, reagent) ?: return false
        placeSingleItem(agent, menu, source.index, INGREDIENT_SLOT)
        waitTicks(2)
        val timedOut = tickConditional(STAGE_TIMEOUT_TICKS) {
            abort.asBoolean ||
                agent.body.containerMenu !== menu ||
                menu.slots[INGREDIENT_SLOT].item.isEmpty
        }
        val ok = !timedOut && agent.body.containerMenu === menu && menu.slots[INGREDIENT_SLOT].item.isEmpty
        if (ok) waitTicks(4)
        return ok
    }

    private suspend fun extractFinishedPotions(agent: Agent, menu: ContainerMenu, effect: MobEffect): Int {
        var count = 0
        for (slotIdx in BOTTLE_SLOTS) {
            val stack = menu.slots[slotIdx].item
            if (stack.isEmpty) continue
            val matches = CombatBuffs.isPotionWith(stack, effect)
            agent.body.clickContainer(slotIdx, 0, ContainerInput.QUICK_MOVE)
            waitTicks(2)
            if (matches && menu.slots[slotIdx].item.isEmpty) count++
        }
        return count
    }

    private fun placeSingleItem(agent: Agent, menu: ContainerMenu, fromIndex: Int, toIndex: Int) {
        agent.body.clickContainer(fromIndex, 0, ContainerInput.PICKUP)
        agent.body.clickContainer(toIndex, 1, ContainerInput.PICKUP)
        if (!menu.carried.isEmpty) agent.body.clickContainer(fromIndex, 0, ContainerInput.PICKUP)
    }

    private fun findPlayerSlot(menu: ContainerMenu, item: Item) = menu.slots.firstOrNull {
        it.isPlayerInventory && it.containerSlot < Inventory.INVENTORY_SIZE && it.item.`is`(item)
    }

    private fun loadedBottles(menu: ContainerMenu): List<ItemStack> =
        BOTTLE_SLOTS.map { menu.slots[it].item }.filter { !it.isEmpty }

    private fun bottlesHaveEffect(menu: ContainerMenu, effect: MobEffect): Boolean =
        loadedBottles(menu).any { CombatBuffs.isPotionWith(it, effect) }

    private fun needsAwkwardStage(menu: ContainerMenu): Boolean =
        loadedBottles(menu).any { stack ->
            stack.`is`(POTION_ITEM) &&
                stack.potionEffects.isNullOrEmpty() &&
                stack.hoverName?.contains("Awkward", ignoreCase = true) != true
        }

    private fun selectBrewableTarget(inv: Inventory, missing: List<BrewTarget>): BrewTarget? {
        val hasWart = inv.countItem(Items.NETHER_WART) > 0
        val hasAwkward = hasAwkwardBottle(inv)
        if (!hasWart && !hasAwkward) return null
        val effectivePowder = inv.countItem(KitCrafting.BLAZE_POWDER) + inv.countItem(Items.BLAZE_ROD) * 2
        return missing.firstOrNull { target ->
            when (target) {
                BrewTarget.FIRE_RESISTANCE -> inv.countItem(MAGMA_CREAM) > 0
                BrewTarget.STRENGTH -> effectivePowder >= 2
                BrewTarget.SPEED -> inv.countItem(SUGAR) > 0
            }
        }
    }

    private fun selectModifier(inv: Inventory, target: BrewTarget, options: BrewOptions): Item? = when {
        options.preferStrong && target != BrewTarget.FIRE_RESISTANCE && inv.countItem(GLOWSTONE_DUST) > 0 ->
            GLOWSTONE_DUST
        options.preferExtended && inv.countItem(REDSTONE) > 0 -> REDSTONE
        else -> null
    }

    private fun reagentFor(target: BrewTarget): Item = when (target) {
        BrewTarget.FIRE_RESISTANCE -> MAGMA_CREAM
        BrewTarget.STRENGTH -> KitCrafting.BLAZE_POWDER
        BrewTarget.SPEED -> SUGAR
    }

    private fun effectFor(target: BrewTarget): MobEffect = when (target) {
        BrewTarget.FIRE_RESISTANCE -> MobEffects.FIRE_RESISTANCE
        BrewTarget.STRENGTH -> MobEffects.STRENGTH
        BrewTarget.SPEED -> MobEffects.SPEED
    }

    private fun countCarriedPotions(inv: Inventory, target: BrewTarget): Int {
        val effect = effectFor(target)
        return (0 until Inventory.INVENTORY_SIZE).count { CombatBuffs.isPotionWith(inv.getItem(it), effect) }
    }

    private fun hasBaseBottle(inv: Inventory): Boolean =
        (0 until Inventory.INVENTORY_SIZE).any { isBaseBottle(inv.getItem(it)) }

    private fun hasAwkwardBottle(inv: Inventory): Boolean = (0 until Inventory.INVENTORY_SIZE).any { slot ->
        val s = inv.getItem(slot)
        s.`is`(POTION_ITEM) && s.potionEffects.isNullOrEmpty() &&
            s.hoverName?.contains("Awkward", ignoreCase = true) == true
    }

    private fun isBaseBottle(stack: ItemStack): Boolean =
        !stack.isEmpty && stack.`is`(POTION_ITEM) && stack.potionEffects.isNullOrEmpty()
}
