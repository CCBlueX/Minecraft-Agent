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
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.skills.craft.Step
import net.ccbluex.agent.skills.nether.NetherStructure
import net.ccbluex.agent.skills.stronghold.StrongholdEstimate

/**
 * The parts of a run from spawn to the dead Ender Dragon, in order.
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
 * One thing to do next; [label] names it in logs.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public sealed interface SpeedrunGoal {

    public val label: String

    /**
     * What failed attempts count against: goals that differ only in how much they want share one.
     */
    public val key: Any
        get() = this::class

    /**
     * A place worth one visit; the same kind of place within [spacing] blocks of it counts as visited too.
     *
     * @agent claude-opus-5-6
     */
    public sealed interface Place : SpeedrunGoal {
        public val at: BlockPos
        public val spacing: Int

        override val key: Any
            get() = this::class to at
    }

    public data class Obtain(public val step: Step) : SpeedrunGoal {
        override val label: String
            get() = when (step) {
                is Step.Gather -> "Gather ${step.count} ${step.resource.name.lowercase()}"
                is Step.Craft -> "Craft ${step.recipe.result.id.removePrefix("minecraft:")}"
                is Step.Smelt -> "Smelt ${step.count} ${step.input.first().id.removePrefix("minecraft:")}"
                is Step.Hunt -> "Hunt for ${step.prey.name.lowercase()}"
                is Step.Stuck -> step.reason
            }

        override val key: Any
            get() = when (step) {
                is Step.Gather -> step.resource
                is Step.Craft -> step.recipe.result
                is Step.Smelt -> step.input
                is Step.Hunt -> step.prey
                is Step.Stuck -> step.reason
            }
    }

    public data class LootVillage(override val at: BlockPos) : Place {
        override val label: String get() = "Loot village at ${at.toShortString()}"
        override val spacing: Int get() = 64
    }

    public data class LootChest(override val at: BlockPos) : Place {
        override val label: String get() = "Loot chest at ${at.toShortString()}"
        override val spacing: Int get() = 0
    }

    public data class ExcavateBuriedTreasure(override val at: BlockPos) : Place {
        override val label: String get() = "Excavate buried treasure at ${at.x}, ${at.z}"
        override val spacing: Int get() = 8
    }

    /**
     * Walks to a structure the host knows of, so that it comes into sight.
     *
     * @agent claude-opus-5-6
     */
    public data class VisitStructure(public val kind: StructureKind, override val at: BlockPos) : Place {
        override val label: String get() = "Visit ${kind.name.lowercase().replace('_', ' ')} at ${at.x}, ${at.z}"
        override val spacing: Int get() = 16
    }

    /**
     * Walks on to new ground, which also gives goals dropped here another chance there.
     *
     * @agent claude-opus-5-6
     */
    public data object Explore : SpeedrunGoal {
        override val label: String get() = "Explore"
    }

    /**
     * Walks to a lava pool seen from afar, or on to new ground to look for one.
     *
     * @agent claude-opus-5-6
     */
    public data object FindLava : SpeedrunGoal {
        override val label: String get() = "Find lava pool"
    }

    public data object FillWater : SpeedrunGoal {
        override val label: String get() = "Fill water bucket"
    }

    public data object CastNetherPortal : SpeedrunGoal {
        override val label: String get() = "Cast Nether portal"
    }

    public data object EnterNetherPortal : SpeedrunGoal {
        override val label: String get() = "Enter Nether"
    }

    public data class SearchNether(public val structure: NetherStructure) : SpeedrunGoal {
        override val label: String get() = "Search ${structure.name.lowercase()}"
        override val key: Any get() = structure
    }

    public data class HuntBlazes(public val rods: Int) : SpeedrunGoal {
        override val label: String get() = "Hunt blazes for $rods rods"
    }

    public data class BarterPiglins(public val pearls: Int) : SpeedrunGoal {
        override val label: String get() = "Barter for $pearls pearls"
    }

    public data class BlindTravel(public val netherX: Int, public val netherZ: Int) : SpeedrunGoal {
        override val label: String get() = "Blind travel to $netherX, $netherZ"
    }

    public data object ReturnToOverworld : SpeedrunGoal {
        override val label: String get() = "Return to Overworld"
    }

    public data object LocateStronghold : SpeedrunGoal {
        override val label: String get() = "Locate stronghold"
    }

    public data class TravelToStronghold(public val estimate: StrongholdEstimate) : SpeedrunGoal {
        override val label: String get() = "Travel to ${estimate.staircaseX}, ${estimate.staircaseZ}"
    }

    public data class DescendToStronghold(public val estimate: StrongholdEstimate) : SpeedrunGoal {
        override val label: String get() = "Dig down into stronghold"
    }

    public data object SearchPortalRoom : SpeedrunGoal {
        override val label: String get() = "Search portal room"
    }

    public data object EnterEndPortal : SpeedrunGoal {
        override val label: String get() = "Fill and enter End portal"
    }

    public data object FightDragon : SpeedrunGoal {
        override val label: String get() = "Fight Ender Dragon"
    }

    public data object EnterReturnPortal : SpeedrunGoal {
        override val label: String get() = "Enter return portal"
    }

    public data object Done : SpeedrunGoal {
        override val label: String get() = "Complete"
    }
}

/**
 * A [goal] and the [split] it belongs to.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class SpeedrunStep(
    public val split: SpeedrunSplit,
    public val goal: SpeedrunGoal,
)

/**
 * How one attempt at a goal ended.
 *
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public sealed interface GoalResult {

    public data object Reached : GoalResult

    public data class Failed(public val reason: String) : GoalResult
}
