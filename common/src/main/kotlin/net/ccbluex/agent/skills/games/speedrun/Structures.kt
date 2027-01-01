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
import net.ccbluex.agent.skills.nether.NetherRegion
import net.ccbluex.agent.skills.nether.NetherRegions
import net.ccbluex.agent.skills.nether.NetherStructure
import java.util.Random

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

        /**
         * The fortresses and bastions of the world with [seed]; the other kinds depend on its biomes too.
         */
        @JvmStatic
        public fun fromSeed(seed: Long): StructureLocator = NetherComplexes(seed)

        @JvmStatic
        public fun of(structures: Collection<KnownStructure>): StructureLocator = StructureLocator { kind, near ->
            structures.filter { it.kind == kind }.map { it.pos }.sortedBy { it.distSqr(near) }
        }
    }
}

/**
 * Where the game generates fortresses and bastions: one of them in every square of 27 chunks, two fortresses to three
 * bastions.
 *
 * @agent claude-opus-5-6
 */
@OptIn(ExperimentalAgentApi::class)
private class NetherComplexes(private val seed: Long) : StructureLocator {

    override fun locate(kind: StructureKind, near: BlockPos): List<BlockPos> {
        val wanted = when (kind) {
            StructureKind.FORTRESS -> NetherStructure.FORTRESS
            StructureKind.BASTION -> NetherStructure.BASTION
            else -> return emptyList()
        }
        val home = NetherRegions.regionOf(near)
        return (-REGIONS..REGIONS).flatMap { dx ->
            (-REGIONS..REGIONS).map { dz -> complex(NetherRegion(home.regionX + dx, home.regionZ + dz)) }
        }.mapNotNull { (found, x, z) -> BlockPos(x, near.y, z).takeIf { found == wanted } }
            .sortedBy { it.distSqr(near) }
    }

    private fun complex(region: NetherRegion): Triple<NetherStructure, Int, Int> {
        val band = NetherRegions.SPACING_CHUNKS - NetherRegions.SEPARATION_CHUNKS
        val place = Random(region.regionX * REGION_X + region.regionZ * REGION_Z + seed + SALT)
        val chunkX = region.regionX * NetherRegions.SPACING_CHUNKS + place.nextInt(band)
        val chunkZ = region.regionZ * NetherRegions.SPACING_CHUNKS + place.nextInt(band)
        val world = Random(seed)
        val choice = Random(chunkX * world.nextLong() xor chunkZ * world.nextLong() xor seed)
        val kind = if (choice.nextInt(5) < 2) NetherStructure.FORTRESS else NetherStructure.BASTION
        return Triple(kind, chunkX * 16 + 8, chunkZ * 16 + 8)
    }

    private companion object {
        const val REGIONS = 2
        const val REGION_X = 341873128712L
        const val REGION_Z = 132897987541L
        const val SALT = 30084232L
    }
}
