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

package net.ccbluex.agent.skills.nether

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.world.BlockGetter
import net.ccbluex.agent.world.block.Blocks

/**
 * One `27 x 27`-chunk (`432 x 432`-block) Minecraft `NETHER_COMPLEXES` structure region (`spacing=27`,
 * `separation=4`). Each region contains at most one structure (either a Nether Fortress or a Bastion Remnant,
 * mutually exclusive) inside local chunks `0..22`.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class NetherRegion(
    public val regionX: Int,
    public val regionZ: Int,
) {
    /**
     * Minimum X block coordinate of this region's spawnable `0..22`-chunk band.
     */
    public val minBlockX: Int get() = regionX * NetherRegions.REGION_BLOCKS

    /**
     * Minimum Z block coordinate of this region's spawnable `0..22`-chunk band.
     */
    public val minBlockZ: Int get() = regionZ * NetherRegions.REGION_BLOCKS

    /**
     * Maximum X block coordinate of this region's spawnable `0..22`-chunk band (`+367` blocks).
     */
    public val maxSpawnBlockX: Int get() = minBlockX + NetherRegions.SPAWNABLE_BAND_BLOCKS - 1

    /**
     * Maximum Z block coordinate of this region's spawnable `0..22`-chunk band (`+367` blocks).
     */
    public val maxSpawnBlockZ: Int get() = minBlockZ + NetherRegions.SPAWNABLE_BAND_BLOCKS - 1

    /**
     * Center X coordinate of this region's spawnable band.
     */
    public val centerX: Int get() = minBlockX + NetherRegions.SPAWNABLE_BAND_BLOCKS / 2

    /**
     * Center Z coordinate of this region's spawnable band.
     */
    public val centerZ: Int get() = minBlockZ + NetherRegions.SPAWNABLE_BAND_BLOCKS / 2
}

/**
 * Pure 27-chunk `NETHER_COMPLEXES` region-quadrant exclusion math: once either a Bastion Remnant or a Nether Fortress
 * is discovered inside a 27-chunk region, that entire region is mutually exclusive and skipped when routing toward
 * the complementary structure.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public object NetherRegions {

    public const val SPACING_CHUNKS: Int = 27
    public const val SEPARATION_CHUNKS: Int = 4
    public const val REGION_BLOCKS: Int = SPACING_CHUNKS * 16
    public const val SPAWNABLE_BAND_BLOCKS: Int = (SPACING_CHUNKS - SEPARATION_CHUNKS) * 16

    /**
     * Maps world coordinates ([blockX], [blockZ]) to their containing 27-chunk `NETHER_COMPLEXES` [NetherRegion].
     */
    @JvmStatic
    public fun regionOf(blockX: Int, blockZ: Int): NetherRegion = NetherRegion(
        regionX = Math.floorDiv(Math.floorDiv(blockX, 16), SPACING_CHUNKS),
        regionZ = Math.floorDiv(Math.floorDiv(blockZ, 16), SPACING_CHUNKS),
    )

    /**
     * Maps [pos] to its containing 27-chunk `NETHER_COMPLEXES` [NetherRegion].
     */
    @JvmStatic
    public fun regionOf(pos: BlockPos): NetherRegion = regionOf(pos.x, pos.z)

    /**
     * Checks whether the opposite Nether complex (Bastion when seeking Fortress, Fortress when seeking Bastion) is
     * already present near [center], marking the current 27-chunk region as excluded for [wanted].
     */
    @JvmStatic
    @JvmOverloads
    public fun detectExcludedRegion(
        level: BlockGetter,
        center: BlockPos,
        wanted: NetherStructure,
        radius: Int = 48,
        depth: Int = STRUCTURE_DEPTH,
    ): NetherRegion? {
        val opposite = if (wanted == NetherStructure.FORTRESS) NetherStructure.BASTION else NetherStructure.FORTRESS
        val hit = NetherStructures.detect(level, center, opposite, radius, depth) ?: return null
        return regionOf(hit)
    }

    /**
     * The middle of the grid cell of [stepDistance] blocks nearest to [origin] that is not yet [searched] and lies
     * outside the [excluded] regions.
     *
     * @agent claude-opus-5-6
     */
    internal fun nextSearchPoint(
        origin: BlockPos,
        searched: Collection<BlockPos>,
        excluded: Set<NetherRegion>,
        stepDistance: Int,
    ): BlockPos? {
        fun middle(block: Int, cell: Int) =
            (Math.floorDiv(block, stepDistance) + cell) * stepDistance + stepDistance / 2
        val reach = stepDistance * stepDistance / 4.0
        return (-CELLS..CELLS).flatMap { dx ->
            (-CELLS..CELLS).map { dz -> BlockPos(middle(origin.x, dx), origin.y, middle(origin.z, dz)) }
        }.filter { point ->
            regionOf(point) !in excluded && searched.none { BlockPos(it.x, origin.y, it.z).distSqr(point) < reach }
        }.minByOrNull { it.distSqr(origin) }
    }

    private const val CELLS = 6
}

/**
 * The four Java Edition Bastion Remnant structural archetypes (plus [UNKNOWN] when signatures are insufficient).
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public enum class BastionArchetype {
    TREASURE,
    BRIDGE,
    STABLES,
    HOUSING,
    UNKNOWN,
}

/**
 * Classification result for a Bastion Remnant: identified [archetype], heuristic [confidence] in `0.0..1.0`, and
 * whether gold blocks should be prioritized before chest looting ([prioritizeGoldBlocks]).
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class BastionClassification(
    public val archetype: BastionArchetype,
    public val confidence: Double,
    public val prioritizeGoldBlocks: Boolean,
)

/**
 * Classifies Bastion Remnant archetypes (`TREASURE`, `BRIDGE`, `STABLES`, `HOUSING`) from exposed Minecraft 26.3
 * block signatures (`gold_block`, `gilded_blackstone`, `magma_block`, `soul_sand`, `lava`, `glowstone`,
 * `crying_obsidian`, `polished_blackstone_bricks`) so gold routing heads straight to guaranteed gold piles.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public object BastionRegions {

    /**
     * Scans within [radius] horizontally and [depth] vertically of [center] to classify the Bastion Remnant
     * archetype from its exposed block signature.
     */
    @JvmStatic
    @JvmOverloads
    public fun classifyArchetype(
        level: BlockGetter,
        center: BlockPos,
        radius: Int = 24,
        depth: Int = 12,
    ): BastionClassification {
        val counts = scanSignatureCounts(level, center, radius, depth)
        val total = counts.gold + counts.gilded + counts.magma + counts.soulSand +
            counts.blackstoneBricks + counts.glowstone + counts.cryingObsidian
        if (total < 3) return BastionClassification(BastionArchetype.UNKNOWN, 0.0, prioritizeGoldBlocks = true)
        val treasureScore = counts.magma * 3.0 + counts.lava * 1.5 + counts.gold * 2.5
        val bridgeScore = counts.gold * 3.0 + counts.glowstone * 3.5 + counts.cryingObsidian * 2.5 +
            counts.gilded * 1.2
        val stablesScore = counts.gilded * 3.0 + counts.soulSand * 1.5 + counts.gold * 1.8
        val housingScore = counts.soulSand * 3.5 + counts.blackstoneBricks * 0.8 + counts.gilded * 1.0
        val ranked = listOf(
            BastionArchetype.TREASURE to treasureScore,
            BastionArchetype.BRIDGE to bridgeScore,
            BastionArchetype.STABLES to stablesScore,
            BastionArchetype.HOUSING to housingScore,
        ).sortedByDescending { it.second }
        val (best, bestScore) = ranked.first()
        val sum = ranked.sumOf { it.second }.coerceAtLeast(1.0)
        val confidence = (bestScore / sum).coerceIn(0.0, 1.0)
        if (bestScore < 4.0) return BastionClassification(BastionArchetype.UNKNOWN, 0.0, prioritizeGoldBlocks = true)
        val goldFirst = best == BastionArchetype.TREASURE || best == BastionArchetype.BRIDGE || counts.gold >= 2
        return BastionClassification(best, confidence, prioritizeGoldBlocks = goldFirst)
    }

    private fun scanSignatureCounts(level: BlockGetter, center: BlockPos, radius: Int, depth: Int): SignatureCounts {
        var gold = 0
        var gilded = 0
        var magma = 0
        var soulSand = 0
        var lava = 0
        var glowstone = 0
        var cryingObsidian = 0
        var bricks = 0
        val step = if (radius > 16) 2 else 1
        var dx = -radius
        while (dx <= radius) {
            var dz = -radius
            while (dz <= radius) {
                var dy = -depth
                while (dy <= depth) {
                    val state = level.getBlockState(center.offset(dx, dy, dz))
                    when {
                        state.`is`(Blocks.GOLD_BLOCK) -> gold++
                        state.`is`(Blocks.GILDED_BLACKSTONE) -> gilded++
                        state.`is`(Blocks.MAGMA_BLOCK) -> magma++
                        state.`is`(Blocks.SOUL_SAND) -> soulSand++
                        state.`is`(Blocks.LAVA) -> lava++
                        state.`is`(Blocks.GLOWSTONE) -> glowstone++
                        state.`is`(Blocks.CRYING_OBSIDIAN) -> cryingObsidian++
                        state.`is`(Blocks.POLISHED_BLACKSTONE_BRICKS) -> bricks++
                    }
                    dy += step
                }
                dz += step
            }
            dx += step
        }
        return SignatureCounts(gold, gilded, magma, soulSand, lava, glowstone, cryingObsidian, bricks)
    }

    private data class SignatureCounts(
        val gold: Int,
        val gilded: Int,
        val magma: Int,
        val soulSand: Int,
        val lava: Int,
        val glowstone: Int,
        val cryingObsidian: Int,
        val blackstoneBricks: Int,
    )
}
