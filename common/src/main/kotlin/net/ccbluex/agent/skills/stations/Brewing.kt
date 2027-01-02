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

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.math.AABB
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.ItemMatch
import net.ccbluex.agent.skills.craft.countCraftable
import net.ccbluex.agent.skills.craft.craftUpTo
import net.ccbluex.agent.skills.farm.Crops
import net.ccbluex.agent.skills.farm.Farm
import net.ccbluex.agent.skills.farm.farm
import net.ccbluex.agent.skills.gather.blocksNear
import net.ccbluex.agent.skills.gather.meetsSource
import net.ccbluex.agent.skills.goTo
import net.ccbluex.agent.skills.hold
import net.ccbluex.agent.skills.slotOf
import net.ccbluex.agent.skills.stacks
import net.ccbluex.agent.skills.standStill
import net.ccbluex.agent.tick.tickConditional
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.BrewingStandMenu
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.block.Block
import net.ccbluex.agent.world.block.BlockKind
import net.ccbluex.agent.world.block.Fluid
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.entity.MobEffect
import net.ccbluex.agent.world.entity.MobEffects
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.ItemStack
import net.ccbluex.agent.world.item.Items
import java.util.function.BooleanSupplier
import java.util.function.Predicate
import net.ccbluex.agent.world.item.isPotionOf

/**
 * Brews potions of the [targets] it carries fewer than [minPerTarget] of, at a brewing stand. Fills bottles at water
 * and harvests ripe nether wart nearby, where [canModify] lets it, when it lacks them.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public class Brewing @JvmOverloads constructor(
    private val targets: List<MobEffect> =
        listOf(MobEffects.FIRE_RESISTANCE, MobEffects.STRENGTH, MobEffects.SPEED),
    private val minPerTarget: Int = 1,
    private val preferSplash: Boolean = true,
    private val preferExtended: Boolean = true,
    private val preferStrong: Boolean = true,
    private val range: Double = 16.0,
    private val canModify: Predicate<BlockPos> = Predicate { true },
) : Station {
    override val name: String = "Brewing"

    private val block = StationBlock(setOf(Block.of("brewing_stand")), range, BrewingStandMenu.FUEL_SLOT) {
        it as? BrewingStandMenu
    }

    /**
     * Whether the stand last opened had no fuel left, which only its menu tells.
     */
    private var isOutOfFuel = false

    private val brewed = HashMap<Item, ItemStack>()

    override fun canUse(agent: Agent, center: BlockPos): Boolean {
        val stacks = agent.body.player.inventory.stacks
        return nextTarget(agent) != null &&
            (stacks.any { it.isBaseBottle } || agent.canFillBottles(center, range)) &&
            (stacks.any { it.`is`(Items.NETHER_WART) || it.isAwkward } || ripeWart(agent, center).isNotEmpty()) &&
            block.isAvailable(agent, center)
    }

    override suspend fun use(agent: Agent, center: BlockPos, abort: BooleanSupplier): Int {
        if (abort.asBoolean || !canUse(agent, center)) return 0
        val target = nextTarget(agent) ?: return 0
        val inventory = agent.body.player.inventory
        agent.fillBottles(center, range, 3 - inventory.stacks.count { it.isBaseBottle }, abort)
        if (inventory.countItem(Items.NETHER_WART) <= 0) harvestWart(agent, center, abort)
        agent.craftUpTo(Items.BLAZE_POWDER, powderFor(target), abort)
        return block.use(agent, center, abort) { brew(inventory, target) }
    }

    private suspend fun StationMenu<BrewingStandMenu>.brew(inventory: Inventory, target: MobEffect): Int {
        fun bottles() = BOTTLE_SLOTS.map(::item).filter { !it.isEmpty }
        fun isBrewed() = bottles().any { it.isPotionOf(target) }

        isOutOfFuel = menu.fuel == 0 && item(BrewingStandMenu.FUEL_SLOT).isEmpty
        if (inventory.countItem(Items.BLAZE_POWDER) < powderFor(target)) return 0
        if (isOutOfFuel) {
            val powder = inventory.slotOf(ItemMatch.of(Items.BLAZE_POWDER))
            place(powder, BrewingStandMenu.FUEL_SLOT, isSingle = true)
            isOutOfFuel = false
        }
        for (slot in BOTTLE_SLOTS) {
            if (item(slot).isEmpty) place(inventory.slotOf { it.isBaseBottle }, slot, isSingle = true)
        }
        if (bottles().any { it.isBaseBottle && !it.isAwkward }) addReagent(inventory, Items.NETHER_WART)
        if (!isBrewed()) reagentFor(inventory, target)?.let { addReagent(inventory, it) }
        bottles().firstOrNull { it.isPotionOf(target) }
            ?.let { modifierFor(inventory, it) }?.let { addReagent(inventory, it) }
        if (isBrewed() && preferSplash) addReagent(inventory, Items.GUNPOWDER)
        return BOTTLE_SLOTS.count { slot ->
            val isWanted = item(slot).isPotionOf(target)
            !item(slot).isEmpty && take(slot) && isWanted
        }
    }

    private suspend fun StationMenu<BrewingStandMenu>.addReagent(inventory: Inventory, reagent: Item) {
        val source = inventory.slotOf(ItemMatch.of(reagent))
        if (!isOpen || source < 0 || BOTTLE_SLOTS.all { item(it).isEmpty }) return
        place(source, BrewingStandMenu.REAGENT_SLOT, isSingle = true)
        fun isDone() = item(BrewingStandMenu.REAGENT_SLOT).isEmpty
        if (!await(20) { menu.brewingTicks > 0 || isDone() }) return
        if (await(menu.totalBrewingTicks + 20) { isDone() }) waitTicks(4)
    }

    private fun modifierFor(inventory: Inventory, potion: ItemStack): Item? =
        listOfNotNull(GLOWSTONE_DUST.takeIf { preferStrong }, REDSTONE.takeIf { preferExtended })
            .firstOrNull { inventory.countItem(it) > 0 && !potion.brewedWith(it).isEmpty }

    private fun nextTarget(agent: Agent): MobEffect? {
        val inventory = agent.body.player.inventory
        val powder = inventory.countCraftable(Items.BLAZE_POWDER)
        return targets.firstOrNull { target ->
            inventory.stacks.count { it.isPotionOf(target) } < minPerTarget &&
                powder >= powderFor(target) && reagentFor(inventory, target) != null
        }
    }

    /**
     * What it carries, or powder it can craft, that turns an awkward potion into one with the effect of [target].
     */
    private fun reagentFor(inventory: Inventory, target: MobEffect): Item? =
        (inventory.stacks.map { it.item } + Items.BLAZE_POWDER).firstOrNull { item ->
            brewed(item).isPotionOf(target) && inventory.countCraftable(item) > 0
        }

    private fun brewed(reagent: Item): ItemStack = brewed.getOrPut(reagent) {
        Items.POTION.getDefaultInstance().brewedWith(Items.NETHER_WART).brewedWith(reagent)
    }

    private fun powderFor(target: MobEffect): Int =
        (if (isOutOfFuel) 1 else 0) + if (brewed(Items.BLAZE_POWDER).isPotionOf(target)) 1 else 0

    private suspend fun harvestWart(agent: Agent, center: BlockPos, abort: BooleanSupplier): Int {
        val inventory = agent.body.player.inventory
        val farm = Farm(
            area = AABB(center).inflate(range, 4.0, range),
            pickUp = ItemMatch.of(Items.NETHER_WART),
            canHarvest = { pos, state ->
                state.`is`(BlockKind.NETHER_WART) && canModify.test(pos) && !abort.asBoolean &&
                    inventory.countItem(Items.NETHER_WART) < 4
            },
        )
        return agent.farm(farm)
    }

    private fun ripeWart(agent: Agent, center: BlockPos): List<BlockPos> =
        agent.body.level.ripeWart(center, range).filter(canModify::test)

    private companion object {
        private val BOTTLE_SLOTS = 0..2

        private val GLOWSTONE_DUST = Item.of("glowstone_dust")
        private val REDSTONE = Item.of("redstone")
    }
}

/** @agent gemini-4-neon */
private val ItemStack.isBaseBottle: Boolean
    get() = `is`(Items.POTION) && (potionId == "minecraft:water" || potionId == "minecraft:awkward")

/** @agent gemini-4-neon */
private val ItemStack.isAwkward: Boolean
    get() = `is`(Items.POTION) && potionId == "minecraft:awkward"

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
private fun Level.ripeWart(center: BlockPos, range: Double): List<BlockPos> =
    blocksNear(center, range) { pos, state -> state.`is`(BlockKind.NETHER_WART) && Crops.isRipe(this, pos, state) }

private fun Level.waterNear(center: BlockPos, range: Double): BlockPos? =
    blocksNear(center, range, limit = 1) { pos, _ ->
        getFluidState(pos).let { it.type == Fluid.WATER && it.isSource }
    }.firstOrNull()

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
private fun Agent.canFillBottles(center: BlockPos, range: Double): Boolean {
    val inventory = body.player.inventory
    return inventory.countCraftable(Items.GLASS_BOTTLE) > 0 && body.level.waterNear(center, range) != null
}

/**
 * Fills up to [wanted] glass bottles at the nearest water source, and crafts the bottles it lacks from glass.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
private suspend fun Agent.fillBottles(center: BlockPos, range: Double, wanted: Int, abort: BooleanSupplier) {
    val water = body.level.waterNear(center, range)
    if (wanted <= 0 || water == null || abort.asBoolean) return
    val inventory = body.player.inventory
    craftUpTo(Items.GLASS_BOTTLE, wanted, abort)
    val point = Vec3.atCenterOf(water)
    if (inventory.countItem(Items.GLASS_BOTTLE) <= 0 || abort.asBoolean) return
    if (body.player.position().distanceTo(point) > 2.6) goTo(point, 2.4)
    try {
        var filled = 0
        while (filled < wanted && fillBottle(water, abort)) filled++
    } finally {
        body.releaseHotbarSlot()
    }
}

private suspend fun Agent.fillBottle(water: BlockPos, abort: BooleanSupplier): Boolean {
    val inventory = body.player.inventory
    val bottle = inventory.slotOf(ItemMatch.of(Items.GLASS_BOTTLE))
    if (bottle < 0 || abort.asBoolean || !body.player.isAlive) return false
    standStill()
    val hotbar = hold(bottle)
    val point = Vec3(water.x + 0.5, water.y + 0.85, water.z + 0.5)
    val isOffTarget = tickConditional(24) {
        takeMovement()
        body.selectHotbarSlot(hotbar)
        body.look(ViewRotation.fromVector(point.subtract(body.player.eyePosition)), LookPurpose.AIM)
        abort.asBoolean || meetsSource(water)
    }
    if (isOffTarget || abort.asBoolean) return false
    val before = inventory.countItem(Items.GLASS_BOTTLE)
    body.useItem(InteractionHand.MAIN_HAND)
    body.swing(InteractionHand.MAIN_HAND)
    tickConditional(10) {
        takeMovement()
        body.selectHotbarSlot(hotbar)
        abort.asBoolean || inventory.countItem(Items.GLASS_BOTTLE) < before
    }
    waitTicks(1)
    return inventory.countItem(Items.GLASS_BOTTLE) < before
}
