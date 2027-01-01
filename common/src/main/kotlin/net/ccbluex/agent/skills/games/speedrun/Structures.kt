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

/**
 * A structure a run can use.
 *
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public enum class StructureKind {
    VILLAGE,
    RUINED_PORTAL,
    BURIED_TREASURE,
    FORTRESS,
    BASTION,
    STRONGHOLD,
}

/**
 * Where a [kind] of structure stands; Overworld or Nether coordinates, as the kind has it.
 *
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public data class KnownStructure(public val kind: StructureKind, public val pos: BlockPos)

/**
 * Tells a run where structures are, as a host that knows the seed or the map can. A wrong place costs the walk there:
 * every place is visited once.
 *
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public fun interface StructureLocator {

    /**
     * The places of [kind] worth a look around [near], the nearest first.
     */
    public fun locate(kind: StructureKind, near: BlockPos): List<BlockPos>

    public companion object {

        @JvmField
        public val NONE: StructureLocator = StructureLocator { _, _ -> emptyList() }

        @JvmStatic
        public fun of(structures: Collection<KnownStructure>): StructureLocator = StructureLocator { kind, near ->
            structures.filter { it.kind == kind }.map { it.pos }.sortedBy { it.distSqr(near) }
        }
    }
}
