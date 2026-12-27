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
import net.ccbluex.agent.math.AABB
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.ItemMatch
import net.ccbluex.agent.skills.craft.SMELT_TICKS
import net.ccbluex.agent.skills.craft.burnTicks
import net.ccbluex.agent.skills.craft.clearCarried
import net.ccbluex.agent.skills.craft.countOf
import net.ccbluex.agent.skills.craft.openStation
import net.ccbluex.agent.skills.dig
import net.ccbluex.agent.skills.farm.Crops
import net.ccbluex.agent.skills.farm.Farm
import net.ccbluex.agent.skills.farm.farm
import net.ccbluex.agent.skills.market.Economy
import net.ccbluex.agent.skills.market.TradePlan
import net.ccbluex.agent.skills.market.Trading
import net.ccbluex.agent.skills.slotOf
import net.ccbluex.agent.skills.standStill
import net.ccbluex.agent.skills.useItemOn
import net.ccbluex.agent.tick.tickConditional
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.BlockGetter
import net.ccbluex.agent.world.FurnaceMenu
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.block.BlockKind
import net.ccbluex.agent.world.block.BlockState
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Items
import java.util.function.BooleanSupplier
import kotlin.math.ceil

/**
 * Scalable SMP cash-crop automation: multi-row bamboo, sugar-cane, kelp and cactus harvesting that strictly preserves
 * bottom stalks for continuous regrowth, row gap replanting and profit-checked smoker/furnace kelp drying.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public object SmpFarm {

    private const val INPUT_SLOT = 0
    private const val FUEL_SLOT = 1
    private const val RESULT_SLOT = 2

    private val DRYING_FUELS: List<Item> = listOf(
        Items.DRIED_KELP_BLOCK,
        Items.COAL,
        Items.CHARCOAL,
        Items.BAMBOO_BLOCK,
        Items.BAMBOO,
        Items.STICK,
    )

    private val CASH_CROPS: List<Item> = listOf(
        Items.BAMBOO,
        Items.SUGAR_CANE,
        Items.KELP,
        Items.CACTUS,
    )

    /**
     * Whether [state] at [pos] is the bottom stalk of bamboo, sugar cane, cactus or kelp and must never be broken.
     */
    @JvmStatic
    public fun isPreservedBaseStalk(level: BlockGetter, pos: BlockPos, state: BlockState): Boolean {
        val isKelp = state.`is`(Blocks.KELP) || state.`is`(BlockKind.KELP_PLANT)
        if (isKelp) {
            val below = level.getBlockState(pos.below())
            return !below.`is`(Blocks.KELP) && !below.`is`(BlockKind.KELP_PLANT)
        }
        val isStalk = state.`is`(BlockKind.BAMBOO) || state.`is`(BlockKind.SUGAR_CANE) || state.`is`(BlockKind.CACTUS)
        if (!isStalk) return false
        return level.getBlockState(pos.below()).block !== state.block
    }

    /**
     * Finds all ripe stalk-crop blocks around [center] within [range] that can be broken while leaving every base
     * stalk intact, nearest first.
     */
    @JvmStatic
    public fun findHarvestableStalks(level: Level, center: BlockPos, range: Double): List<BlockPos> {
        val area = AABB(center).inflate(range, 6.0, range)
        val min = BlockPos.containing(area.minX, area.minY, area.minZ)
        val max = BlockPos.containing(area.maxX, area.maxY, area.maxZ)
        val stalks = ArrayList<BlockPos>()
        for (pos in BlockPos.betweenClosed(min, max)) {
            val state = level.getBlockState(pos)
            if (state.isAir || isPreservedBaseStalk(level, pos, state)) continue
            if (isStalkCrop(state) && Crops.isRipe(level, pos, state)) stalks += pos.immutable()
        }
        stalks.sortBy { it.distSqr(center) }
        return stalks
    }

    /**
     * Whether any ripe cash-crop stalk or standard crop sits within [range] of [center].
     */
    @JvmStatic
    public fun hasRipeCrops(level: Level, center: BlockPos, range: Double): Boolean {
        val area = AABB(center).inflate(range, 6.0, range)
        val min = BlockPos.containing(area.minX, area.minY, area.minZ)
        val max = BlockPos.containing(area.maxX, area.maxY, area.maxZ)
        return BlockPos.betweenClosed(min, max).any { pos ->
            val state = level.getBlockState(pos)
            !state.isAir && !isPreservedBaseStalk(level, pos, state) && Crops.isRipe(level, pos, state)
        }
    }

    /**
     * Returns true only when [Trading.bestSalePlan] proves drying raw kelp into dried kelp / dried kelp blocks beats
     * selling raw kelp after fuel/processing costs.
     */
    @JvmStatic
    public fun shouldDryKelp(economy: Economy, kelpCount: Int): Boolean {
        if (kelpCount <= 0) return false
        val plan = Trading.bestSalePlan(economy, Items.KELP, kelpCount)
        return plan is TradePlan.ProcessAndSell && plan.conversion.input == Items.KELP
    }

    /**
     * Picks the highest-value cash crop among bamboo, sugar cane, kelp and cactus for [economy].
     */
    @JvmStatic
    public fun bestCashCrop(economy: Economy): Item? =
        Trading.bestCropToFarm(economy, CASH_CROPS)

    /**
     * Finds valid empty planting blocks adjacent to existing rows of [crop] within [range] of [center].
     *
     * @agent gemini-4-neon
     */
    @JvmStatic
    public fun findExpansionSpots(level: Level, center: BlockPos, range: Double, crop: Item): List<BlockPos> =
        SmpFarmExpansion.findExpansionSpots(level, center, range, crop)

    /**
     * Expands bamboo, sugar-cane and cactus rows around [center] by planting surplus carried stalks onto adjacent
     * valid soil or sand blocks; returns how many new stalks were planted.
     *
     * @agent gemini-4-neon
     */
    @JvmStatic
    @JvmOverloads
    public suspend fun expandCrops(
        agent: Agent,
        center: BlockPos,
        options: FarmOptions = FarmOptions(),
        abort: BooleanSupplier = BooleanSupplier { false },
    ): Int = SmpFarmExpansion.expandRows(agent, center, options, abort)

    /**
     * Deposits overflow farm crops into [chest] (or the nearest chest within [range]) when inventory slots run low;
     * returns how many items were stored.
     *
     * @agent gemini-4-neon
     */
    @JvmStatic
    @JvmOverloads
    public suspend fun depositOverflow(
        agent: Agent,
        center: BlockPos,
        range: Double,
        chest: BlockPos? = null,
        abort: BooleanSupplier = BooleanSupplier { false },
    ): Int = SmpFarmExpansion.depositOverflow(agent, center, range, chest, abort)

    /**
     * Finds chests or barrels within [range] of [center] that are fed by an adjacent hopper pointing into them.
     *
     * @agent gemini-4-neon
     */
    @JvmStatic
    public fun findHopperCollectionChests(level: Level, center: BlockPos, range: Double): List<BlockPos> =
        SmpSmelter.findHopperCollectionChests(level, center, range)

    /**
     * Harvests finished smelted goods and farm outputs from hopper-fed collection chests around [center]; returns
     * how many items were collected.
     *
     * @agent gemini-4-neon
     */
    @JvmStatic
    @JvmOverloads
    public suspend fun collectHopperChests(
        agent: Agent,
        center: BlockPos,
        range: Double,
        abort: BooleanSupplier = BooleanSupplier { false },
    ): Int = SmpSmelter.collectHopperChests(agent, center, range, abort)

    /**
     * Collects from hopper-fed output chests, pulls finished stacks from smokers and furnaces around [center],
     * auto-refuels stations below [minFuelItems], and feeds carried raw smeltables cleanly.
     *
     * @agent gemini-4-neon
     */
    @JvmStatic
    @JvmOverloads
    public suspend fun serviceSmelters(
        agent: Agent,
        center: BlockPos,
        range: Double,
        minFuelItems: Int = 4,
        abort: BooleanSupplier = BooleanSupplier { false },
    ): SmelterServiceResult = SmpSmelter.serviceSmelters(agent, center, range, minFuelItems, abort)

    /**
     * Harvests ripe bamboo, sugar-cane, kelp and cactus rows around [center] while strictly preserving every base
     * stalk, replants missing row gaps when [options.replantGaps] is enabled, and tends any remaining tilled crops.
     * Returns how many crops were harvested.
     */
    @JvmStatic
    @JvmOverloads
    public suspend fun harvestAndReplant(
        agent: Agent,
        center: BlockPos,
        options: FarmOptions = FarmOptions(),
        chest: BlockPos? = null,
        abort: BooleanSupplier = BooleanSupplier { false },
    ): Int {
        var harvested = 0
        val stalks = findHarvestableStalks(agent.body.level, center, options.range)
        for (pos in stalks) {
            if (abort.asBoolean || !agent.body.player.isAlive) break
            val state = agent.body.level.getBlockState(pos)
            if (state.isAir || isPreservedBaseStalk(agent.body.level, pos, state)) continue
            if (agent.dig(pos, forDrops = false)) {
                harvested++
                waitTicks(1)
            }
        }
        if (options.replantGaps && !abort.asBoolean && agent.body.player.isAlive) {
            replantRowGaps(agent, center, options.range, abort)
        }
        if (!abort.asBoolean && hasNonStalkRipe(agent.body.level, center, options.range)) {
            val farm = Farm(
                area = AABB(center).inflate(options.range, 4.0, options.range),
                chest = chest,
                delayTicks = 1..2,
            )
            harvested += agent.farm(farm)
        }
        return harvested
    }

    /**
     * Dries up to [count] raw kelp in a nearby smoker (preferred) or furnace, loading carried fuel and taking out
     * dried kelp cleanly on completion or abort; returns how many dried kelp were collected.
     */
    @JvmStatic
    @JvmOverloads
    public suspend fun dryKelp(
        agent: Agent,
        count: Int,
        abort: BooleanSupplier = BooleanSupplier { false },
    ): Int {
        if (count <= 0 || abort.asBoolean) return 0
        val carriedKelp = agent.body.player.inventory.countItem(Items.KELP)
        val batch = minOf(count, carriedKelp)
        if (batch <= 0) return 0
        val station = agent.openStation(Blocks.SMOKER, Items.SMOKER) { it is FurnaceMenu }
            ?: agent.openStation(Blocks.FURNACE, Items.FURNACE) { it is FurnaceMenu }
            ?: return 0
        val isSmoker = agent.body.level.getBlockState(station).`is`(Blocks.SMOKER)
        val menu = agent.body.containerMenu as? FurnaceMenu ?: return 0
        return runDryingSession(agent, menu, batch, if (isSmoker) SMELT_TICKS / 2 else SMELT_TICKS, abort)
    }

    private suspend fun runDryingSession(
        agent: Agent,
        menu: FurnaceMenu,
        batch: Int,
        ticksPerItem: Int,
        abort: BooleanSupplier,
    ): Int = try {
        agent.standStill()
        var taken = SmpSmelter.takeResult(agent, menu)
        val loaded = loadKelpAndFuel(agent, menu, batch, ticksPerItem)
        if (loaded > 0) {
            waitForDriedOutput(agent, menu, ticksPerItem, abort)
            waitTicks(1)
            taken += SmpSmelter.takeResult(agent, menu)
        }
        taken
    } finally {
        (agent.body.containerMenu as? FurnaceMenu)?.let { agent.clearCarried(it) }
        if (agent.body.containerMenu != null) agent.body.closeContainer()
    }

    private fun loadKelpAndFuel(agent: Agent, menu: FurnaceMenu, batch: Int, ticksPerItem: Int): Int {
        val existing = menu.slots[INPUT_SLOT].item
        if (existing.isEmpty) {
            SmpSmelter.moveInto(agent, menu, setOf(Items.KELP), INPUT_SLOT, batch)
        } else if (!existing.`is`(Items.KELP)) {
            return 0
        }
        val queued = menu.slots[INPUT_SLOT].item.count
        if (queued <= 0) return 0
        val fuel = DRYING_FUELS.firstOrNull { burnTicks(it) > 0 && agent.countOf(setOf(it)) > 0 }
        val burning = menu.slots[FUEL_SLOT].item.let { if (it.isEmpty) 0 else it.count * burnTicks(it.item) }
        if (burning == 0 && fuel == null) return 0
        if (fuel != null) {
            val needed = ceil((queued * ticksPerItem - burning).toDouble() / burnTicks(fuel)).toInt()
            if (needed > 0) SmpSmelter.moveInto(agent, menu, setOf(fuel), FUEL_SLOT, needed)
        }
        return queued
    }

    private suspend fun waitForDriedOutput(
        agent: Agent,
        menu: FurnaceMenu,
        ticksPerItem: Int,
        abort: BooleanSupplier,
    ) {
        while (agent.body.player.isAlive && !abort.asBoolean &&
            agent.body.containerMenu === menu && !menu.slots[INPUT_SLOT].item.isEmpty
        ) {
            val remaining = menu.slots[INPUT_SLOT].item.count
            val beforeResult = menu.slots[RESULT_SLOT].item.count
            val timedOut = tickConditional(ticksPerItem + 40) {
                agent.takeMovement()
                abort.asBoolean || !agent.body.player.isAlive || agent.body.containerMenu !== menu ||
                    menu.slots[INPUT_SLOT].item.count < remaining ||
                    menu.slots[RESULT_SLOT].item.count > beforeResult
            }
            if (timedOut || abort.asBoolean) break
        }
    }

    private suspend fun replantRowGaps(agent: Agent, center: BlockPos, range: Double, abort: BooleanSupplier) {
        val level = agent.body.level
        val area = AABB(center).inflate(range, 3.0, range)
        val min = BlockPos.containing(area.minX, area.minY, area.minZ)
        val max = BlockPos.containing(area.maxX, area.maxY, area.maxZ)
        for (pos in BlockPos.betweenClosed(min, max)) {
            if (abort.asBoolean || !agent.body.player.isAlive) break
            tryReplantGap(agent, level, pos)
        }
    }

    private suspend fun tryReplantGap(agent: Agent, level: Level, pos: BlockPos) {
        if (!level.getBlockState(pos).isAir) return
        val crop = rowCropNeighbor(level, pos) ?: return
        if (!SmpFarmExpansion.canExpandCropAt(level, pos, crop)) return
        val slot = agent.body.player.inventory.slotOf(ItemMatch.of(crop))
        if (slot >= 0) {
            agent.useItemOn(slot, pos.below(), Direction.UP) { !level.getBlockState(pos).isAir }
        }
    }

    private fun rowCropNeighbor(level: Level, pos: BlockPos): Item? {
        val ns = listOf(level.getBlockState(pos.north()), level.getBlockState(pos.south()))
        val ew = listOf(level.getBlockState(pos.east()), level.getBlockState(pos.west()))
        return when {
            ns.all { it.`is`(BlockKind.SUGAR_CANE) } || ew.all { it.`is`(BlockKind.SUGAR_CANE) } -> Items.SUGAR_CANE
            ns.all { it.`is`(BlockKind.BAMBOO) } || ew.all { it.`is`(BlockKind.BAMBOO) } -> Items.BAMBOO
            else -> null
        }
    }

    private fun isStalkCrop(state: BlockState): Boolean =
        state.`is`(BlockKind.BAMBOO) || state.`is`(BlockKind.SUGAR_CANE) ||
            state.`is`(BlockKind.CACTUS) || state.`is`(Blocks.KELP) || state.`is`(BlockKind.KELP_PLANT)

    private fun hasNonStalkRipe(level: Level, center: BlockPos, range: Double): Boolean {
        val area = AABB(center).inflate(range, 4.0, range)
        val min = BlockPos.containing(area.minX, area.minY, area.minZ)
        val max = BlockPos.containing(area.maxX, area.maxY, area.maxZ)
        return BlockPos.betweenClosed(min, max).any { pos ->
            val state = level.getBlockState(pos)
            !state.isAir && !isStalkCrop(state) && Crops.isRipe(level, pos, state)
        }
    }
}
