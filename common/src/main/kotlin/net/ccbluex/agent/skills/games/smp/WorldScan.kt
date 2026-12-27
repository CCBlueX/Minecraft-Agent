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
import net.ccbluex.agent.skills.games.LoadedBlocks
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.block.Block
import net.ccbluex.agent.world.block.BlockKind
import net.ccbluex.agent.world.block.BlockState
import net.ccbluex.agent.world.block.BlockStateProperties
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.entity.EndCrystal
import net.ccbluex.agent.world.entity.Enemy
import net.ccbluex.agent.world.entity.Player
import java.util.function.Predicate

/**
 * Nearby players, hostiles and crystal hazards perceived by [LevelSenses] on its latest level scan.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class EntityScan @JvmOverloads constructor(
    public val players: List<Player> = emptyList(),
    public val opponents: List<Player> = emptyList(),
    public val teammates: List<Player> = emptyList(),
    public val hostiles: List<Enemy> = emptyList(),
    public val crystals: List<EndCrystal> = emptyList(),
)

/**
 * Utility, storage, smelter, crop and anchor blocks perceived by [LevelSenses] on its latest level scan.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class BlockScan @JvmOverloads constructor(
    public val chests: List<BlockPos> = emptyList(),
    public val furnaces: List<BlockPos> = emptyList(),
    public val enderChests: List<BlockPos> = emptyList(),
    public val crops: List<BlockPos> = emptyList(),
    public val chargedAnchors: List<BlockPos> = emptyList(),
    public val hoppers: List<BlockPos> = emptyList(),
)

/**
 * Snapshot of entities and SMP utility blocks perceived from a [Level] by [LevelSenses].
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class WorldScan @JvmOverloads constructor(
    public val entities: EntityScan = EntityScan(),
    public val blocks: BlockScan = BlockScan(),
)

internal object LevelScanner {

    private val HOPPER_BLOCK: Block = Block.of("hopper")
    private val BLAST_FURNACE_BLOCK: Block = Block.of("blast_furnace")

    fun scanBlocks(level: Level, center: BlockPos, blocks: LoadedBlocks): BlockScan {
        val found = blocks.find(level, center, Predicate(::isTrackedBlock))
        val chests = ArrayList<BlockPos>()
        val furnaces = ArrayList<BlockPos>()
        val enderChests = ArrayList<BlockPos>()
        val crops = ArrayList<BlockPos>()
        val chargedAnchors = ArrayList<BlockPos>()
        val hoppers = ArrayList<BlockPos>()
        for (pos in found) {
            val state = level.getBlockState(pos)
            when {
                state.`is`(BlockKind.CHEST) -> chests += pos
                state.`is`(Blocks.ENDER_CHEST) -> enderChests += pos
                isFurnaceState(state) -> furnaces += pos
                state.block == HOPPER_BLOCK -> hoppers += pos
                isChargedAnchor(state) -> chargedAnchors += pos
                isCropState(state) -> crops += pos
            }
        }
        return BlockScan(chests, furnaces, enderChests, crops, chargedAnchors, hoppers)
    }

    private fun isTrackedBlock(state: BlockState): Boolean =
        !state.isAir && (isStorageOrStation(state) || state.`is`(Blocks.RESPAWN_ANCHOR) || isCropState(state))

    private fun isStorageOrStation(state: BlockState): Boolean =
        state.`is`(BlockKind.CHEST) || state.`is`(Blocks.ENDER_CHEST) ||
            isFurnaceState(state) || state.block == HOPPER_BLOCK

    private fun isFurnaceState(state: BlockState): Boolean =
        state.`is`(Blocks.FURNACE) || state.`is`(Blocks.SMOKER) || state.block == BLAST_FURNACE_BLOCK

    private fun isChargedAnchor(state: BlockState): Boolean =
        state.`is`(Blocks.RESPAWN_ANCHOR) &&
            (state.getOptionalValue(BlockStateProperties.RESPAWN_ANCHOR_CHARGES) ?: 0) > 0

    private fun isCropState(state: BlockState): Boolean = isStalkCrop(state) || isPlantedCrop(state)

    private fun isStalkCrop(state: BlockState): Boolean =
        state.`is`(BlockKind.BAMBOO) || state.`is`(BlockKind.SUGAR_CANE) ||
            state.`is`(BlockKind.CACTUS) || state.`is`(Blocks.KELP) || state.`is`(BlockKind.KELP_PLANT)

    private fun isPlantedCrop(state: BlockState): Boolean =
        state.`is`(BlockKind.CROP) || state.`is`(BlockKind.NETHER_WART)
}
