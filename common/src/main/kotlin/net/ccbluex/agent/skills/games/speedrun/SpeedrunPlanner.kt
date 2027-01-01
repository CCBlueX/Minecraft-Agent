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
package net.ccbluex.agent.skills.games.speedrun

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.navigation.FED
import net.ccbluex.agent.skills.craft.nextStep
import net.ccbluex.agent.skills.craft.GridRecipes
import net.ccbluex.agent.skills.eat.Eat
import net.ccbluex.agent.skills.gather.Prey
import net.ccbluex.agent.skills.gather.Resource
import net.ccbluex.agent.skills.nether.NetherStructure
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Items
import net.ccbluex.agent.skills.craft.Step as CraftStep

/**
 * Chooses what a run does next.
 *
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public fun interface SpeedrunPlanner {

    /**
     * What to do in [state], the best first. The run plays the first one it has not dropped; with none left it ends.
     */
    public fun plan(state: SpeedrunState): List<SpeedrunStep>

    public companion object {

        /**
         * The shortest way to the dragon; the list it returns can be added to, thinned out or put in another order.
         */
        @JvmField
        public val ANY_PERCENT: SpeedrunPlanner = SpeedrunPlanner { AnyPercentPlan(it).steps() }
    }
}

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
@OptIn(ExperimentalAgentApi::class)
private class AnyPercentPlan(private val state: SpeedrunState) {

    private val eyes = state.count(Items.ENDER_EYE)
    private val powder = state.count(Items.BLAZE_POWDER) + state.count(Items.BLAZE_ROD) * 2
    private val pearls = state.count(Items.ENDER_PEARL)
    private val hasBucket = state.count(BUCKETS) > 0
    private val hasIgniter = state.count(IGNITERS) > 0
    private val hasPortalObsidian = state.count(Items.OBSIDIAN) >= state.obsidianMissing

    /**
     * A second pickaxe for the iron and a third for the way down to the lava and the frame, as soon as it has the stone.
     */
    private val sparePickaxe = (if (hasIgniter) 3 else 2).let { wanted ->
        obtain(setOf(Items.STONE_PICKAXE), wanted).takeIf {
            state.count(GOOD_PICKAXES) < wanted && (it as? SpeedrunGoal.Obtain)?.step is CraftStep.Craft
        }
    }

    private val isOnLastPickaxe get() = state.count(GOOD_PICKAXES) < 2 && wood() < SPARE_WOOD

    fun steps(): List<SpeedrunStep> = when {
        state.dragonBeaten -> SpeedrunSplit.COMPLETE.of(SpeedrunGoal.Done)
        state.dimension == Level.END -> end()
        state.dimension == Level.NETHER -> nether()
        else -> overworld()
    }

    private fun end() = SpeedrunSplit.ENDER_DRAGON.of(
        if (state.dragonAlive) SpeedrunGoal.FightDragon else SpeedrunGoal.EnterReturnPortal,
    )

    private fun nether(): List<SpeedrunStep> {
        val missing = (EYES - eyes).coerceAtLeast(0)
        return when {
            powder < missing && !state.fortressNear ->
                SpeedrunSplit.NETHER_RESOURCES.of(
                    known(StructureKind.FORTRESS), SpeedrunGoal.SearchNether(NetherStructure.FORTRESS),
                    SpeedrunGoal.Explore,
                )
            powder < missing -> {
                val rods = (missing - state.count(Items.BLAZE_POWDER) + 1) / 2
                SpeedrunSplit.NETHER_RESOURCES.of(
                    SpeedrunGoal.HuntBlazes(maxOf(rods, BLAZE_RODS)), SpeedrunGoal.Explore,
                )
            }
            pearls < missing -> SpeedrunSplit.NETHER_RESOURCES.of(
                SpeedrunGoal.BarterPiglins(missing).takeIf {
                    state.bastionNear || state.count(Items.GOLD_INGOT) >= BARTER_GOLD
                },
                known(StructureKind.BASTION),
                SpeedrunGoal.SearchNether(NetherStructure.BASTION),
                SpeedrunGoal.Explore,
            )
            else -> SpeedrunSplit.CRAFT_EYES.of(blindTravel(), SpeedrunGoal.ReturnToOverworld, SpeedrunGoal.Explore)
        }
    }

    private fun blindTravel(): SpeedrunGoal? {
        if (!hasPortalObsidian || !hasIgniter) return null
        val target = state.strongholdEstimate?.let { it.netherX to it.netherZ } ?: state.netherBlindTarget
        return target?.let { (x, z) -> SpeedrunGoal.BlindTravel(x, z) }
    }

    private fun overworld(): List<SpeedrunStep> {
        val explore = SpeedrunSplit.OVERWORLD_GEAR.of(SpeedrunGoal.Explore)
        if (state.endPortalLit) return SpeedrunSplit.END_PORTAL.of(SpeedrunGoal.EnterEndPortal) + explore
        if (eyes + minOf(powder, pearls) >= EYES) return stronghold() + explore
        val gear = gear()
        val next = when {
            state.netherPortalLit && hasIgniter && state.count(WEAPONS) > 0 ->
                SpeedrunSplit.NETHER_PORTAL.of(SpeedrunGoal.EnterNetherPortal)
            gear != null -> SpeedrunSplit.OVERWORLD_GEAR.of(gear)
            else -> SpeedrunSplit.NETHER_PORTAL.of(
                SpeedrunGoal.CastNetherPortal.takeIf {
                    state.portalSiteNear || hasPortalObsidian
                },
                known(StructureKind.RUINED_PORTAL),
                SpeedrunGoal.FindLava,
            )
        }
        return SpeedrunSplit.OVERWORLD_GEAR.of(food(), *shortcuts(), flint()) + next + explore
    }

    /**
     * Gravel it comes by before it needs the flint, as it is rare where it digs for iron.
     *
     * @agent claude-opus-5-6
     */
    private fun flint(): SpeedrunGoal? = obtain(setOf(Items.FLINT), 1).takeIf {
        state.gravelNear && !hasIgniter && state.count(GOOD_PICKAXES) > 0 && state.count(WEAPONS) > 0
    }

    private val cannotHeal get() = state.isBadlyHurt && state.foodLevel < FED

    private fun food(): SpeedrunGoal? = when {
        state.food >= MEALS -> null
        state.count(Items.HAY_BLOCK) > 0 -> obtain(setOf(Items.BREAD), BREAD_PER_HAY)
        state.preyNear && state.count(WEAPONS) > 0 ||
            state.food == 0 && !state.isNight && (state.foodLevel <= Eat.HUNGRY || cannotHeal) ->
            SpeedrunGoal.Obtain(CraftStep.Hunt(Prey.FOOD))
        else -> null
    }

    private fun shortcuts(): Array<SpeedrunGoal?> {
        val needsGear = !hasBucket || !hasIgniter
        if (!needsGear && state.count(Items.BEDS) >= ONE_CYCLE_BEDS && state.food > 0) return emptyArray()
        return arrayOf(
            state.village?.let(SpeedrunGoal::LootVillage),
            state.lootChest?.takeIf { needsGear }?.let(SpeedrunGoal::LootChest),
            known(StructureKind.VILLAGE).takeIf { needsGear },
        )
    }

    private fun gear(): SpeedrunGoal? = when {
        state.count(PICKAXES) == 0 && wood() < WOOD ->
            SpeedrunGoal.Obtain(CraftStep.Gather(Resource.LOGS, WOOD - wood()))
        state.count(WEAPONS) == 0 -> obtain(setOf(Items.STONE_SWORD), 1)
        sparePickaxe != null -> sparePickaxe
        ironMissing() > 0 -> iron(ironMissing())
        state.count(Items.SHIELD) == 0 -> obtain(setOf(Items.SHIELD), 1)
        !hasBucket && !hasPortalObsidian -> obtain(setOf(Items.BUCKET), 1)
        !hasIgniter -> obtain(setOf(Items.FLINT_AND_STEEL), 1)
        hasPortalObsidian -> null
        isOnLastPickaxe && !state.portalSiteNear ->
            SpeedrunGoal.Obtain(CraftStep.Gather(Resource.LOGS, SPARE_WOOD - wood()))
        state.count(Items.WATER_BUCKET) == 0 -> SpeedrunGoal.FillWater
        state.count(MOLD_BLOCKS) < MOLD_BLOCK_COUNT -> obtain(Resource.STONE.drops, MOLD_BLOCK_COUNT)
        else -> null
    }

    /**
     * Waits for no more iron than it needs, however much it mined.
     *
     * @agent claude-opus-5-6
     */
    private fun iron(needed: Int): SpeedrunGoal? {
        val goal = obtain(setOf(Items.IRON_INGOT), needed)
        val smelt = (goal as? SpeedrunGoal.Obtain)?.step as? CraftStep.Smelt ?: return goal
        return SpeedrunGoal.Obtain(smelt.copy(count = minOf(smelt.count, needed - state.count(Items.IRON_INGOT))))
    }

    private fun wood(): Int {
        val crafted = state.count(Items.STICK) + if (state.tableNear) TABLE_PLANKS else 0
        return state.count(GridRecipes.logs) + (state.count(GridRecipes.planks) + crafted + 2) / 4
    }

    private fun ironMissing(): Int {
        val bucket = if (hasBucket || hasPortalObsidian) 0 else 3
        val needed = bucket + (if (state.count(Items.SHIELD) > 0) 0 else 1) + if (hasIgniter) 0 else 1
        return if (state.count(Items.IRON_INGOT) < needed) needed else 0
    }

    private fun stronghold(): List<SpeedrunStep> {
        if (eyes < EYES) obtain(setOf(Items.ENDER_EYE), EYES)?.let { return SpeedrunSplit.CRAFT_EYES.of(it) }
        if (state.endPortalFound) return SpeedrunSplit.END_PORTAL.of(SpeedrunGoal.EnterEndPortal)
        val estimate = state.strongholdEstimate
        return SpeedrunSplit.STRONGHOLD_SEARCH.of(
            when {
                state.inStronghold -> SpeedrunGoal.SearchPortalRoom
                estimate == null -> SpeedrunGoal.LocateStronghold
                state.aboveStronghold -> SpeedrunGoal.DescendToStronghold(estimate)
                else -> SpeedrunGoal.TravelToStronghold(estimate)
            },
        )
    }

    private fun known(kind: StructureKind): SpeedrunGoal? =
        state.knownStructures.firstOrNull { it.kind == kind }?.let { SpeedrunGoal.VisitStructure(kind, it.pos) }

    private fun obtain(items: Set<Item>, count: Int): SpeedrunGoal? =
        nextStep(items, count, state.items, state.tableNear, state.furnaceNear)?.let(SpeedrunGoal::Obtain)

    private fun SpeedrunSplit.of(vararg goals: SpeedrunGoal?): List<SpeedrunStep> =
        goals.filterNotNull().map { SpeedrunStep(this, it) }

    private companion object {
        const val EYES = 12
        const val BLAZE_RODS = 7
        const val ONE_CYCLE_BEDS = 5
        const val MOLD_BLOCK_COUNT = 12
        const val BARTER_GOLD = 12
        const val BREAD_PER_HAY = 3
        const val MEALS = 4
        const val WOOD = 12
        const val SPARE_WOOD = 3
        const val TABLE_PLANKS = 4
        val GOOD_PICKAXES = setOf(Items.STONE_PICKAXE, Items.IRON_PICKAXE)
        val PICKAXES = GOOD_PICKAXES + Items.WOODEN_PICKAXE
        val WEAPONS = setOf(
            Items.STONE_AXE, Items.STONE_SWORD, Items.IRON_AXE, Items.IRON_SWORD,
            Items.DIAMOND_AXE, Items.DIAMOND_SWORD, Items.NETHERITE_AXE, Items.NETHERITE_SWORD,
        )
        val BUCKETS = setOf(Items.BUCKET, Items.WATER_BUCKET, Items.LAVA_BUCKET)
        val IGNITERS = setOf(Items.FLINT_AND_STEEL, Items.FIRE_CHARGE)
        val MOLD_BLOCKS = setOf(Items.COBBLESTONE, Items.COBBLED_DEEPSLATE, Items.BLACKSTONE)
    }
}
