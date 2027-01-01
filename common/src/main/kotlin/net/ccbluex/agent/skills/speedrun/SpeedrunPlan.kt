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

package net.ccbluex.agent.skills.speedrun

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.skills.craft.Step
import net.ccbluex.agent.skills.craft.nextStep
import net.ccbluex.agent.skills.gather.Resource
import net.ccbluex.agent.skills.stronghold.StrongholdEstimate
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Items

/**
 * The ordered splits of an Any% Minecraft speedrun from spawn to defeating the Ender Dragon.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public enum class SpeedrunSplit {
    OVERWORLD_GEAR,
    NETHER_PORTAL,
    NETHER_RESOURCES,
    CRAFT_EYES,
    STRONGHOLD_SEARCH,
    END_PORTAL,
    ENDER_DRAGON,
    COMPLETE,
}

/**
 * Pure snapshot of run state used by [SpeedrunPlanner] to pick the shortest Any% action without touching the world.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class SpeedrunState(
    public val dimension: String = Level.OVERWORLD,
    public val items: Map<Item, Int> = emptyMap(),
    public val tableNear: Boolean = false,
    public val furnaceNear: Boolean = false,
    public val villageNear: Boolean = false,
    public val buriedTreasureNear: Boolean = false,
    public val lootChestNear: Boolean = false,
    public val ruinedPortalNear: Boolean = false,
    public val lavaPoolNear: Boolean = false,
    public val magmaRavineNear: Boolean = false,
    public val netherPortalLit: Boolean = false,
    public val fortressNear: Boolean = true,
    public val bastionNear: Boolean = true,
    public val netherBlindTarget: Pair<Int, Int>? = null,
    public val strongholdEstimate: StrongholdEstimate? = null,
    public val aboveStronghold: Boolean = false,
    public val inStronghold: Boolean = false,
    public val endPortalFound: Boolean = false,
    public val endPortalLit: Boolean = false,
    public val dragonAlive: Boolean = true,
    public val dragonBeaten: Boolean = false,
) {

    public fun count(item: Item): Int = items[item] ?: 0

    public fun count(matching: Collection<Item>): Int = matching.sumOf(::count)
}

/**
 * One concrete action planned for the current speedrun split.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public sealed interface SpeedrunGoal {
    public data class Obtain(public val step: Step) : SpeedrunGoal
    public data object LootVillage : SpeedrunGoal
    public data object ExcavateBuriedTreasure : SpeedrunGoal
    public data object LootChest : SpeedrunGoal
    public data object FillWater : SpeedrunGoal
    public data object FindLavaPool : SpeedrunGoal
    public data object CastAndLightNetherPortal : SpeedrunGoal
    public data object EnterNetherPortal : SpeedrunGoal
    public data object SearchNetherFortress : SpeedrunGoal
    public data object SearchBastion : SpeedrunGoal
    public data class HuntBlazes(public val targetRods: Int) : SpeedrunGoal
    public data class BarterPiglins(public val targetPearls: Int) : SpeedrunGoal
    public data class BlindTravelToStronghold(public val netherX: Int, public val netherZ: Int) : SpeedrunGoal
    public data object ReturnToOverworld : SpeedrunGoal
    public data object LocateStronghold : SpeedrunGoal
    public data class TravelToStronghold(public val estimate: StrongholdEstimate) : SpeedrunGoal
    public data class DescendToStronghold(public val estimate: StrongholdEstimate) : SpeedrunGoal
    public data object SearchStrongholdPortalRoom : SpeedrunGoal
    public data object FillAndEnterEndPortal : SpeedrunGoal
    public data class FightDragon(public val useOneCycleBeds: Boolean) : SpeedrunGoal
    public data object EnterReturnPortal : SpeedrunGoal
    public data object Done : SpeedrunGoal
}

/**
 * Paired [split] and next [goal] produced by [SpeedrunPlanner].
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class SpeedrunStep(
    public val split: SpeedrunSplit,
    public val goal: SpeedrunGoal,
)

/**
 * Pure Any% speedrun progression planner: takes the shortest path from spawn to the Ender Dragon by prioritizing
 * village/chest shortcuts over mining iron, casting a Nether portal inline on a lava pool or repairing a ruined
 * portal, searching fortresses/bastions, bartering for pearls, Nether `/8` blind-traveling when carrying obsidian,
 * triangulating the stronghold in two throws, digging 2x1 down into the stronghold, and one-cycling the dragon when
 * carrying five or more beds.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public object SpeedrunPlanner {

    private const val TARGET_EYES = 12
    private const val TARGET_BLAZE_RODS = 7
    private const val MIN_ONE_CYCLE_BEDS = 5
    private const val MIN_MOLD_BLOCKS = 12
    private const val MIN_BARTER_GOLD = 12
    private val WEAPONS = setOf(
        Items.STONE_AXE, Items.STONE_SWORD, Items.IRON_AXE, Items.IRON_SWORD,
        Items.DIAMOND_AXE, Items.DIAMOND_SWORD, Items.NETHERITE_AXE, Items.NETHERITE_SWORD,
    )
    private val BUCKETS = setOf(Items.BUCKET, Items.WATER_BUCKET, Items.LAVA_BUCKET)
    private val IGNITERS = setOf(Items.FLINT_AND_STEEL, Items.FIRE_CHARGE)
    private val MOLD_BLOCKS = setOf(Items.COBBLESTONE, Items.COBBLED_DEEPSLATE, Items.BLACKSTONE)
    private val FOODS = setOf(Items.BREAD, Items.HAY_BLOCK, Items.WHEAT, Items.GOLDEN_APPLE, Items.POTATO, Items.CARROT)

    /**
     * Plans the next speedrun action from [state].
     */
    @JvmStatic
    public fun plan(state: SpeedrunState): SpeedrunStep {
        if (state.dragonBeaten) return SpeedrunStep(SpeedrunSplit.COMPLETE, SpeedrunGoal.Done)
        return when (state.dimension) {
            Level.END -> planEnd(state)
            Level.NETHER -> planNether(state)
            else -> planOverworld(state)
        }
    }

    private fun planEnd(state: SpeedrunState): SpeedrunStep {
        if (!state.dragonAlive) return SpeedrunStep(SpeedrunSplit.ENDER_DRAGON, SpeedrunGoal.EnterReturnPortal)
        val beds = state.count(Items.BEDS)
        return SpeedrunStep(SpeedrunSplit.ENDER_DRAGON, SpeedrunGoal.FightDragon(beds >= MIN_ONE_CYCLE_BEDS))
    }

    private fun planNether(state: SpeedrunState): SpeedrunStep {
        val neededPowder = (TARGET_EYES - state.count(Items.ENDER_EYE)).coerceAtLeast(0)
        val powderEquivalent = state.count(Items.BLAZE_POWDER) + state.count(Items.BLAZE_ROD) * 2
        val canBuildExit = state.count(Items.OBSIDIAN) >= 10 && state.count(IGNITERS) > 0
        val blindTarget = state.strongholdEstimate?.let { it.netherX to it.netherZ } ?: state.netherBlindTarget
        return when {
            powderEquivalent < neededPowder && !state.fortressNear ->
                SpeedrunStep(SpeedrunSplit.NETHER_RESOURCES, SpeedrunGoal.SearchNetherFortress)
            powderEquivalent < neededPowder -> {
                val rodsNeeded = (neededPowder - state.count(Items.BLAZE_POWDER) + 1) / 2
                val targetRods = maxOf(rodsNeeded, TARGET_BLAZE_RODS)
                SpeedrunStep(SpeedrunSplit.NETHER_RESOURCES, SpeedrunGoal.HuntBlazes(targetRods))
            }
            state.count(Items.ENDER_PEARL) < neededPowder && !state.bastionNear &&
                state.count(Items.GOLD_INGOT) < MIN_BARTER_GOLD ->
                SpeedrunStep(SpeedrunSplit.NETHER_RESOURCES, SpeedrunGoal.SearchBastion)
            state.count(Items.ENDER_PEARL) < neededPowder ->
                SpeedrunStep(SpeedrunSplit.NETHER_RESOURCES, SpeedrunGoal.BarterPiglins(neededPowder))
            canBuildExit && blindTarget != null -> SpeedrunStep(
                SpeedrunSplit.CRAFT_EYES,
                SpeedrunGoal.BlindTravelToStronghold(blindTarget.first, blindTarget.second),
            )
            else -> SpeedrunStep(SpeedrunSplit.CRAFT_EYES, SpeedrunGoal.ReturnToOverworld)
        }
    }

    private fun planOverworld(state: SpeedrunState): SpeedrunStep {
        if (state.endPortalLit || state.endPortalFound && state.count(Items.ENDER_EYE) >= TARGET_EYES) {
            return SpeedrunStep(SpeedrunSplit.END_PORTAL, SpeedrunGoal.FillAndEnterEndPortal)
        }
        if (hasEyesOrMaterials(state)) return planStronghold(state)
        if (state.netherPortalLit) return SpeedrunStep(SpeedrunSplit.NETHER_PORTAL, SpeedrunGoal.EnterNetherPortal)
        overworldShortcutStep(state)?.let { return SpeedrunStep(SpeedrunSplit.OVERWORLD_GEAR, it) }
        overworldGearStep(state)?.let { return SpeedrunStep(SpeedrunSplit.OVERWORLD_GEAR, it) }
        val portalReady = state.ruinedPortalNear || state.lavaPoolNear ||
            state.magmaRavineNear || state.count(Items.OBSIDIAN) >= 10
        val portalGoal = if (portalReady) SpeedrunGoal.CastAndLightNetherPortal else SpeedrunGoal.FindLavaPool
        return SpeedrunStep(SpeedrunSplit.NETHER_PORTAL, portalGoal)
    }

    private fun overworldShortcutStep(state: SpeedrunState): SpeedrunGoal? {
        val needsBasicGear = state.count(BUCKETS) == 0 || state.count(IGNITERS) == 0
        val needsVillageLoot = needsBasicGear ||
            state.count(Items.BEDS) < MIN_ONE_CYCLE_BEDS ||
            state.count(FOODS) == 0
        return when {
            state.villageNear && needsVillageLoot -> SpeedrunGoal.LootVillage
            state.buriedTreasureNear && needsBasicGear -> SpeedrunGoal.ExcavateBuriedTreasure
            state.lootChestNear && needsBasicGear -> SpeedrunGoal.LootChest
            else -> null
        }
    }

    private fun overworldGearStep(state: SpeedrunState): SpeedrunGoal? = when {
        state.count(WEAPONS) == 0 -> obtain(setOf(Items.STONE_AXE), 1, state)
        state.count(BUCKETS) == 0 && !state.ruinedPortalNear -> obtain(setOf(Items.BUCKET), 1, state)
        state.count(IGNITERS) == 0 -> obtain(setOf(Items.FLINT_AND_STEEL), 1, state)
        state.count(Items.WATER_BUCKET) == 0 && !state.ruinedPortalNear &&
            !state.magmaRavineNear && state.count(Items.OBSIDIAN) < 10 ->
            SpeedrunGoal.FillWater
        state.count(MOLD_BLOCKS) < MIN_MOLD_BLOCKS && !state.ruinedPortalNear && state.count(Items.OBSIDIAN) < 10 ->
            obtain(Resource.STONE.drops, MIN_MOLD_BLOCKS, state)
        else -> null
    }

    private fun planStronghold(state: SpeedrunState): SpeedrunStep {
        val craftEye = if (state.count(Items.ENDER_EYE) < TARGET_EYES) {
            obtain(setOf(Items.ENDER_EYE), TARGET_EYES, state)
        } else {
            null
        }
        val estimate = state.strongholdEstimate
        return when {
            craftEye != null -> SpeedrunStep(SpeedrunSplit.CRAFT_EYES, craftEye)
            state.endPortalFound -> SpeedrunStep(SpeedrunSplit.END_PORTAL, SpeedrunGoal.FillAndEnterEndPortal)
            state.inStronghold -> SpeedrunStep(SpeedrunSplit.STRONGHOLD_SEARCH, SpeedrunGoal.SearchStrongholdPortalRoom)
            estimate == null -> SpeedrunStep(SpeedrunSplit.STRONGHOLD_SEARCH, SpeedrunGoal.LocateStronghold)
            state.aboveStronghold ->
                SpeedrunStep(SpeedrunSplit.STRONGHOLD_SEARCH, SpeedrunGoal.DescendToStronghold(estimate))
            else -> SpeedrunStep(SpeedrunSplit.STRONGHOLD_SEARCH, SpeedrunGoal.TravelToStronghold(estimate))
        }
    }

    private fun hasEyesOrMaterials(state: SpeedrunState): Boolean {
        val eyes = state.count(Items.ENDER_EYE)
        val craftable = minOf(
            state.count(Items.BLAZE_POWDER) + state.count(Items.BLAZE_ROD) * 2,
            state.count(Items.ENDER_PEARL),
        )
        return eyes + craftable >= TARGET_EYES
    }

    private fun obtain(items: Set<Item>, count: Int, state: SpeedrunState): SpeedrunGoal? {
        val step = nextStep(items, count, state.items, state.tableNear, state.furnaceNear) ?: return null
        return SpeedrunGoal.Obtain(step)
    }
}
