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
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.ItemMatch
import net.ccbluex.agent.skills.dig
import net.ccbluex.agent.skills.farm.Crops
import net.ccbluex.agent.skills.goTo
import net.ccbluex.agent.skills.hold
import net.ccbluex.agent.skills.slotOf
import net.ccbluex.agent.skills.stacks
import net.ccbluex.agent.skills.standStill
import net.ccbluex.agent.skills.useItemOn
import net.ccbluex.agent.tick.tickConditional
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.ClipContext
import net.ccbluex.agent.world.ContainerMenu
import net.ccbluex.agent.world.HitResult
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.Mechanics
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

private val POTION = Item.of("potion")
private val GLASS = Item.of("glass")
private val GLASS_BOTTLE = Item.of("glass_bottle")
private val SOUL_SAND = Block.of("soul_sand")

/**
 * Brews potions of the [targets] it carries fewer than [minPerTarget] of, at a brewing stand. Fills bottles at water
 * and harvests ripe nether wart nearby, where [canModify] lets it, when it lacks them.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public class Brewing @JvmOverloads constructor(
    private val targets: List<MobEffect> = REAGENTS.keys.toList(),
    private val minPerTarget: Int = 1,
    private val preferSplash: Boolean = true,
    private val preferExtended: Boolean = true,
    private val preferStrong: Boolean = true,
    private val range: Double = 16.0,
    private val canModify: Predicate<BlockPos> = Predicate { true },
) : Station {
    override val name: String = "Brewing"

    private val block = StationBlock(setOf(Block.of("brewing_stand")), range, FUEL_SLOT) { menu ->
        menu.takeIf { menu.slots.count { !it.isPlayerInventory } in FUEL_SLOT..FUEL_SLOT + 1 }
    }

    init {
        require(REAGENTS.keys.containsAll(targets)) { "Can only brew ${REAGENTS.keys}, not $targets" }
    }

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
        if (inventory.countItem(Items.NETHER_WART) <= 0) agent.harvestWart(ripeWart(agent, center).take(4), abort)
        val missingPowder = powderFor(agent.body.level, target) - inventory.countItem(BLAZE_POWDER)
        if (!abort.asBoolean) {
            agent.craftTimes(BLAZE_POWDER, minOf((missingPowder + 1) / 2, inventory.countItem(Items.BLAZE_ROD)))
        }
        return block.use(agent, center, abort) { brew(inventory, target) }
    }

    private suspend fun StationMenu<ContainerMenu>.brew(inventory: Inventory, target: MobEffect): Int {
        fun bottles() = BOTTLE_SLOTS.map(::item).filter { !it.isEmpty }
        fun isBrewed() = bottles().any { it.grants(target) }

        if (menu.slots.getOrNull(FUEL_SLOT)?.isPlayerInventory == false && item(FUEL_SLOT).isEmpty) {
            place(inventory.slotOf(ItemMatch.of(BLAZE_POWDER)), FUEL_SLOT, isSingle = true)
        }
        for (slot in BOTTLE_SLOTS) {
            if (item(slot).isEmpty) place(inventory.slotOf { it.isBaseBottle }, slot, isSingle = true)
        }
        if (bottles().any { it.isBaseBottle && !it.isAwkward }) addReagent(inventory, Items.NETHER_WART)
        if (!isBrewed()) addReagent(inventory, REAGENTS.getValue(target))
        if (isBrewed()) modifierFor(inventory, target)?.let { addReagent(inventory, it) }
        if (isBrewed() && preferSplash) addReagent(inventory, GUNPOWDER)
        return BOTTLE_SLOTS.count { slot ->
            val isWanted = item(slot).grants(target)
            !item(slot).isEmpty && take(slot) && isWanted
        }
    }

    private suspend fun StationMenu<ContainerMenu>.addReagent(inventory: Inventory, reagent: Item) {
        val source = inventory.slotOf(ItemMatch.of(reagent))
        if (!isOpen || source < 0 || BOTTLE_SLOTS.all { item(it).isEmpty }) return
        place(source, REAGENT_SLOT, isSingle = true)
        if (await(460) { item(REAGENT_SLOT).isEmpty }) waitTicks(4)
    }

    private fun modifierFor(inventory: Inventory, target: MobEffect): Item? = when {
        preferStrong && target != MobEffects.FIRE_RESISTANCE && inventory.countItem(GLOWSTONE_DUST) > 0 ->
            GLOWSTONE_DUST
        preferExtended && inventory.countItem(REDSTONE) > 0 -> REDSTONE
        else -> null
    }

    private fun nextTarget(agent: Agent): MobEffect? {
        val inventory = agent.body.player.inventory
        val powder = inventory.countItem(BLAZE_POWDER) + inventory.countItem(Items.BLAZE_ROD) * 2
        return targets.firstOrNull { target ->
            val reagent = REAGENTS.getValue(target)
            inventory.stacks.count { it.grants(target) } < minPerTarget &&
                powder >= powderFor(agent.body.level, target) &&
                (reagent == BLAZE_POWDER || inventory.countItem(reagent) > 0)
        }
    }

    private fun powderFor(level: Level, target: MobEffect): Int =
        (if (level.mechanics == Mechanics.V1_8) 0 else 1) + if (REAGENTS[target] == BLAZE_POWDER) 1 else 0

    private fun ripeWart(agent: Agent, center: BlockPos): List<BlockPos> =
        agent.body.level.ripeWart(center, range).filter(canModify::test)

    private companion object {
        private const val REAGENT_SLOT = 3
        private const val FUEL_SLOT = 4

        private val BOTTLE_SLOTS = 0..2

        private val BLAZE_POWDER = Item.of("blaze_powder")
        private val GLOWSTONE_DUST = Item.of("glowstone_dust")
        private val GUNPOWDER = Item.of("gunpowder")
        private val REDSTONE = Item.of("redstone")

        private val REAGENTS = linkedMapOf(
            MobEffects.FIRE_RESISTANCE to Item.of("magma_cream"),
            MobEffects.STRENGTH to BLAZE_POWDER,
            MobEffects.SPEED to Item.of("sugar"),
        )
    }
}

/** @agent gemini-4-neon */
private val ItemStack.isBaseBottle: Boolean
    get() = `is`(POTION) && (potionId == "minecraft:water" || potionId == "minecraft:awkward")

/** @agent gemini-4-neon */
private val ItemStack.isAwkward: Boolean
    get() = `is`(POTION) && potionId == "minecraft:awkward"

/**
 * @agent claude-opus-5-6
 */
private fun ItemStack.grants(effect: MobEffect): Boolean =
    (`is`(POTION) || `is`(Items.SPLASH_POTION)) && potionEffects?.any { it.effect == effect } == true

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
private fun Level.ripeWart(center: BlockPos, range: Double): List<BlockPos> =
    blocksNear(center, range) { pos, state -> state.`is`(BlockKind.NETHER_WART) && Crops.isRipe(this, pos, state) }

private fun Level.waterNear(center: BlockPos, range: Double): BlockPos? = blocksNear(center, range, 1) { pos, _ ->
    getFluidState(pos).let { it.type == Fluid.WATER && it.isSource }
}.firstOrNull()

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
private fun Agent.canFillBottles(center: BlockPos, range: Double): Boolean {
    val inventory = body.player.inventory
    return (inventory.countItem(GLASS_BOTTLE) > 0 || inventory.countItem(GLASS) >= 3) &&
        body.level.waterNear(center, range) != null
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
    val missing = wanted - inventory.countItem(GLASS_BOTTLE)
    craftTimes(GLASS_BOTTLE, minOf((missing + 2) / 3, inventory.countItem(GLASS) / 3))
    val point = Vec3.atCenterOf(water)
    if (inventory.countItem(GLASS_BOTTLE) <= 0 || abort.asBoolean) return
    if (body.player.position().distanceTo(point) > 2.6) goTo(point, 2.4)
    if (body.player.position().distanceTo(point) > 4.2) return
    try {
        var filled = 0
        while (filled < wanted && fillBottle(water, abort)) filled++
    } finally {
        body.releaseHotbarSlot()
    }
}

private suspend fun Agent.fillBottle(water: BlockPos, abort: BooleanSupplier): Boolean {
    val inventory = body.player.inventory
    val bottle = inventory.slotOf(ItemMatch.of(GLASS_BOTTLE))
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
    val before = inventory.countItem(GLASS_BOTTLE)
    body.useItem(InteractionHand.MAIN_HAND)
    body.swing(InteractionHand.MAIN_HAND)
    tickConditional(10) {
        takeMovement()
        body.selectHotbarSlot(hotbar)
        abort.asBoolean || inventory.countItem(GLASS_BOTTLE) < before
    }
    waitTicks(1)
    return inventory.countItem(GLASS_BOTTLE) < before
}

private fun Agent.meetsSource(pos: BlockPos): Boolean {
    val player = body.player
    val eye = player.eyePosition
    val end = eye.add(body.sentRotation.viewVector.scale(player.blockInteractionRange()))
    val hit = body.level.clip(ClipContext(eye, end, ClipContext.Block.OUTLINE, player, ClipContext.Fluid.SOURCE_ONLY))
    return hit.type == HitResult.Type.BLOCK && hit.blockPos == pos
}

/**
 * Digs the [ripe] nether wart, picks it up and plants it again.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
private suspend fun Agent.harvestWart(ripe: List<BlockPos>, abort: BooleanSupplier) {
    val inventory = body.player.inventory
    val level = body.level
    for (pos in ripe) {
        if (abort.asBoolean || !body.player.isAlive) return
        val before = inventory.countItem(Items.NETHER_WART)
        if (!dig(pos, forDrops = true)) continue
        fun hasPickedUp() = inventory.countItem(Items.NETHER_WART) > before
        if (!hasPickedUp()) {
            goTo(Vec3.atBottomCenterOf(pos), 0.7)
            tickConditional(20) { abort.asBoolean || hasPickedUp() }
        }
        val slot = inventory.slotOf(ItemMatch.of(Items.NETHER_WART))
        val canPlant = level.getBlockState(pos).isAir && level.getBlockState(pos.below()).`is`(SOUL_SAND)
        if (slot < 0 || !canPlant || abort.asBoolean) continue
        useItemOn(slot, pos.below(), Direction.UP) {
            level.getBlockState(pos).`is`(BlockKind.NETHER_WART) || abort.asBoolean
        }
    }
}
