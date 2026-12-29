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
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.ItemMatch
import net.ccbluex.agent.skills.craft.GridRecipes
import net.ccbluex.agent.skills.craft.craft
import net.ccbluex.agent.skills.dig
import net.ccbluex.agent.skills.farm.Crops
import net.ccbluex.agent.skills.goTo
import net.ccbluex.agent.skills.hold
import net.ccbluex.agent.skills.slotOf
import net.ccbluex.agent.skills.standStill
import net.ccbluex.agent.skills.useItemOn
import net.ccbluex.agent.tick.tickConditional
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.ClipContext
import net.ccbluex.agent.world.HitResult
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.block.Block
import net.ccbluex.agent.world.block.BlockKind
import net.ccbluex.agent.world.block.Fluid
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.entity.Player
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Items
import java.util.function.BooleanSupplier
import kotlin.math.ceil

/**
 * Summary of one zero-cost brewing-supply preparation pass (glass bottle crafting, water-source filling and ripe
 * Nether wart harvesting & replanting).
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class BrewSupplyResult @JvmOverloads constructor(
    public val bottlesCrafted: Int = 0,
    public val bottlesFilled: Int = 0,
    public val wartHarvested: Int = 0,
    public val wartReplanted: Int = 0,
) {
    /**
     * Whether any bottles were crafted/filled or Nether wart was harvested.
     */
    public val didWork: Boolean
        get() = bottlesCrafted > 0 || bottlesFilled > 0 || wartHarvested > 0
}

/**
 * Zero-cost brewing supply chain for SMP sessions: crafts glass bottles from glass, fills carried glass bottles at
 * nearby water sources using source-fluid aim verification, and harvests + replants ripe Nether wart on soul sand so
 * [SmpBrewing] never buys water bottles or Nether wart off the market.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public object BrewSupply {

    @JvmField
    public val GLASS_BOTTLE: Item = Item.of("glass_bottle")

    @JvmField
    public val GLASS: Item = Item.of("glass")

    @JvmField
    public val SOUL_SAND: Block = Block.of("soul_sand")

    private const val SCAN_CAP = 16
    private const val SCAN_Y = 4
    private const val BOTTLES_PER_CRAFT = 3
    private const val AIM_TICKS = 24
    private const val PICKUP_TICKS = 20

    /**
     * Locates water source blocks around [center] within [range], nearest first.
     */
    @JvmStatic
    @JvmOverloads
    public fun findNearbyWater(level: Level, center: BlockPos, range: Double = 16.0): List<BlockPos> {
        val r = range.toInt().coerceIn(1, SCAN_CAP)
        val maxSqr = range * range
        val found = ArrayList<BlockPos>()
        for (dy in -SCAN_Y..SCAN_Y) {
            for (dx in -r..r) {
                for (dz in -r..r) {
                    val pos = center.offset(dx, dy, dz)
                    val fluid = level.getFluidState(pos)
                    if (pos.distSqr(center) <= maxSqr && fluid.type == Fluid.WATER && fluid.isSource) {
                        found += pos
                    }
                }
            }
        }
        found.sortBy { it.distSqr(center) }
        return found
    }

    /**
     * Locates mature Nether wart blocks around [center] within [range], nearest first.
     */
    @JvmStatic
    @JvmOverloads
    public fun findRipeNetherWart(level: Level, center: BlockPos, range: Double = 16.0): List<BlockPos> {
        val r = range.toInt().coerceIn(1, SCAN_CAP)
        val maxSqr = range * range
        val found = ArrayList<BlockPos>()
        for (dy in -SCAN_Y..SCAN_Y) {
            for (dx in -r..r) {
                for (dz in -r..r) {
                    val pos = center.offset(dx, dy, dz)
                    if (pos.distSqr(center) > maxSqr) continue
                    val state = level.getBlockState(pos)
                    if (state.`is`(BlockKind.NETHER_WART) && Crops.isRipe(level, pos, state)) found += pos
                }
            }
        }
        found.sortBy { it.distSqr(center) }
        return found
    }

    /**
     * Whether [player] carries glass bottles (or glass to craft them) near a reachable water source.
     */
    @JvmStatic
    @JvmOverloads
    public fun canFillWaterBottles(
        player: Player,
        level: Level,
        center: BlockPos = player.blockPosition(),
        range: Double = 16.0,
    ): Boolean {
        val inv = player.inventory
        val hasBottlesOrGlass = inv.countItem(GLASS_BOTTLE) > 0 || inv.countItem(GLASS) >= BOTTLES_PER_CRAFT
        return hasBottlesOrGlass && findNearbyWater(level, center, range).isNotEmpty()
    }

    /**
     * Crafts glass bottles from carried glass when needed and fills up to [maxBottles] water bottles at the nearest
     * water source block within [range].
     */
    @JvmStatic
    @JvmOverloads
    public suspend fun fillWaterBottles(
        agent: Agent,
        center: BlockPos = agent.body.player.blockPosition(),
        maxBottles: Int = 3,
        range: Double = 16.0,
        abort: BooleanSupplier = BooleanSupplier { false },
    ): BrewSupplyResult {
        if (maxBottles <= 0 || abort.asBoolean) return BrewSupplyResult()
        val inv = agent.body.player.inventory
        val crafted = craftMissingGlassBottles(agent, maxBottles, abort)
        if (abort.asBoolean || inv.countItem(GLASS_BOTTLE) <= 0) return BrewSupplyResult(bottlesCrafted = crafted)
        val water = findNearbyWater(agent.body.level, center, range).firstOrNull()
            ?: return BrewSupplyResult(bottlesCrafted = crafted)
        val waterCenter = Vec3.atCenterOf(water)
        if (agent.body.player.position().distanceTo(waterCenter) > 2.6) {
            agent.goTo(waterCenter, 2.4)
        }
        if (agent.body.player.position().distanceTo(waterCenter) > 4.2) {
            return BrewSupplyResult(bottlesCrafted = crafted)
        }
        agent.standStill()
        val filled = fillFromWaterSpot(agent, water, maxBottles, abort)
        return BrewSupplyResult(bottlesCrafted = crafted, bottlesFilled = filled)
    }

    /**
     * Harvests ripe Nether wart blocks around [center] within [range] and replants harvested wart back onto each
     * underlying soul-sand block so the farm regrows continuously.
     */
    @JvmStatic
    @JvmOverloads
    public suspend fun harvestAndReplantNetherWart(
        agent: Agent,
        senses: Senses,
        center: BlockPos = agent.body.player.blockPosition(),
        range: Double = 16.0,
        maxBlocks: Int = 8,
        abort: BooleanSupplier = BooleanSupplier { false },
    ): BrewSupplyResult {
        if (maxBlocks <= 0 || abort.asBoolean || senses.isCombatTagged) return BrewSupplyResult()
        val ripe = findRipeNetherWart(agent.body.level, center, range)
            .filter { senses.canModify(it) }
            .take(maxBlocks)
        if (ripe.isEmpty()) return BrewSupplyResult()
        var harvested = 0
        var replanted = 0
        for (pos in ripe) {
            if (abort.asBoolean || senses.isCombatTagged || !agent.body.player.isAlive) break
            val before = agent.body.player.inventory.countItem(Items.NETHER_WART)
            if (!agent.dig(pos, forDrops = true)) continue
            harvested++
            collectWartDrop(agent, pos, before, abort)
            if (replantWartAt(agent, pos, abort)) replanted++
        }
        return BrewSupplyResult(wartHarvested = harvested, wartReplanted = replanted)
    }

    /**
     * Prepares missing base water bottles and Nether wart ahead of [SmpBrewing.brewNextBatch].
     */
    internal suspend fun prepareSupplies(
        agent: Agent,
        senses: Senses,
        center: BlockPos,
        options: BrewOptions,
        abort: BooleanSupplier,
    ): BrewSupplyResult {
        val inv = agent.body.player.inventory
        val needBottles = (3 - countBaseBottles(inv)).coerceAtLeast(0)
        val canFill = needBottles > 0 && canFillWaterBottles(agent.body.player, agent.body.level, center, options.range)
        val bottleRes = if (canFill) {
            fillWaterBottles(agent, center, needBottles, options.range, abort)
        } else {
            BrewSupplyResult()
        }
        val wartRes = if (inv.countItem(Items.NETHER_WART) <= 0 && !abort.asBoolean) {
            harvestAndReplantNetherWart(agent, senses, center, options.range, maxBlocks = 4, abort = abort)
        } else {
            BrewSupplyResult()
        }
        return BrewSupplyResult(
            bottlesCrafted = bottleRes.bottlesCrafted,
            bottlesFilled = bottleRes.bottlesFilled,
            wartHarvested = wartRes.wartHarvested,
            wartReplanted = wartRes.wartReplanted,
        )
    }

    private suspend fun craftMissingGlassBottles(agent: Agent, wanted: Int, abort: BooleanSupplier): Int {
        val inv = agent.body.player.inventory
        val missing = (wanted - inv.countItem(GLASS_BOTTLE)).coerceAtLeast(0)
        if (missing <= 0 || abort.asBoolean) return 0
        val batches = minOf(
            inv.countItem(GLASS) / BOTTLES_PER_CRAFT,
            ceil(missing.toDouble() / BOTTLES_PER_CRAFT).toInt(),
        )
        if (batches <= 0) return 0
        val recipe = GridRecipes.of(GLASS_BOTTLE).firstOrNull() ?: return 0
        val made = agent.craft(recipe, batches) * BOTTLES_PER_CRAFT
        if (made > 0) waitTicks(4)
        return made
    }

    private suspend fun fillFromWaterSpot(
        agent: Agent,
        water: BlockPos,
        maxBottles: Int,
        abort: BooleanSupplier,
    ): Int {
        val inv = agent.body.player.inventory
        var filled = 0
        try {
            while (filled < maxBottles && !abort.asBoolean && agent.body.player.isAlive) {
                val bottleSlot = inv.slotOf(ItemMatch.of(GLASS_BOTTLE))
                if (bottleSlot < 0) break
                val hotbar = agent.hold(bottleSlot)
                if (!aimAtWaterSource(agent, water, hotbar, abort)) break
                val beforeWater = countBaseBottles(inv)
                val beforeGlass = inv.countItem(GLASS_BOTTLE)
                agent.body.selectHotbarSlot(hotbar)
                agent.body.useItem(InteractionHand.MAIN_HAND)
                agent.body.swing(InteractionHand.MAIN_HAND)
                val timedOut = tickConditional(10) {
                    agent.takeMovement()
                    agent.body.selectHotbarSlot(hotbar)
                    abort.asBoolean ||
                        countBaseBottles(inv) > beforeWater ||
                        inv.countItem(GLASS_BOTTLE) < beforeGlass
                }
                if (timedOut && countBaseBottles(inv) <= beforeWater) break
                filled += (countBaseBottles(inv) - beforeWater).coerceAtLeast(1)
                waitTicks(1)
            }
        } finally {
            agent.body.releaseHotbarSlot()
        }
        return filled
    }

    private suspend fun aimAtWaterSource(
        agent: Agent,
        water: BlockPos,
        hotbar: Int,
        abort: BooleanSupplier,
    ): Boolean {
        val target = Vec3(water.x + 0.5, water.y + 0.85, water.z + 0.5)
        var locked = false
        tickConditional(AIM_TICKS) {
            agent.takeMovement()
            agent.body.selectHotbarSlot(hotbar)
            val rot = ViewRotation.fromVector(target.subtract(agent.body.player.eyePosition))
            agent.body.look(rot, LookPurpose.AIM)
            locked = hitsWaterSource(agent, water)
            abort.asBoolean || locked
        }
        return locked
    }

    private fun hitsWaterSource(agent: Agent, water: BlockPos): Boolean {
        val player = agent.body.player
        val eye = player.eyePosition
        val end = eye.add(agent.body.sentRotation.viewVector.scale(player.blockInteractionRange()))
        val hit = agent.body.level.clip(
            ClipContext(eye, end, ClipContext.Block.OUTLINE, player, ClipContext.Fluid.SOURCE_ONLY),
        )
        return hit.type == HitResult.Type.BLOCK && hit.blockPos == water
    }

    private suspend fun collectWartDrop(agent: Agent, pos: BlockPos, before: Int, abort: BooleanSupplier) {
        val inv = agent.body.player.inventory
        if (inv.countItem(Items.NETHER_WART) > before) return
        agent.goTo(Vec3.atBottomCenterOf(pos), 0.7)
        tickConditional(PICKUP_TICKS) {
            abort.asBoolean || inv.countItem(Items.NETHER_WART) > before
        }
    }

    private suspend fun replantWartAt(agent: Agent, pos: BlockPos, abort: BooleanSupplier): Boolean {
        if (abort.asBoolean) return false
        val level = agent.body.level
        if (!level.getBlockState(pos).isAir || !level.getBlockState(pos.below()).`is`(SOUL_SAND)) return false
        val wartSlot = agent.body.player.inventory.slotOf(ItemMatch.of(Items.NETHER_WART))
        if (wartSlot < 0) return false
        return agent.useItemOn(wartSlot, pos.below(), Direction.UP) {
            level.getBlockState(pos).`is`(BlockKind.NETHER_WART) || abort.asBoolean
        }
    }

    private fun countBaseBottles(inv: Inventory): Int = (0 until Inventory.INVENTORY_SIZE).count { slot ->
        val stack = inv.getItem(slot)
        !stack.isEmpty && stack.`is`(SmpBrewing.POTION_ITEM) && stack.potionEffects.isNullOrEmpty()
    }
}
