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

package net.ccbluex.agent.skills.gather

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.world.block.BlockTags
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Items
import net.ccbluex.agent.world.block.Block
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.block.BlockState

/**
 * A natural block a player mines for what it drops, never one a player could have placed: the height it is mined at
 * when none is in sight ([depth], null on the surface), how many are mined in one go when some are needed ([batch]),
 * and the items it gives ([drops]).
 *
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public enum class Resource(public val depth: Int?, public val batch: Int, internal val cost: Double) {
    LOGS(null, 6, 4.0),
    STONE(null, 16, 5.0),
    COAL(40, 8, 50.0),
    IRON(16, 3, 150.0),
    DIAMOND(-54, 1, 800.0),
    ;

    public fun matches(state: BlockState): Boolean = when (this) {
        LOGS -> state.`is`(BlockTags.OVERWORLD_NATURAL_LOGS)
        else -> state.block in blocks
    }

    private val blocks: Set<Block> by lazy {
        when (this) {
            LOGS -> emptySet()
            STONE -> setOf(Blocks.STONE, Blocks.DEEPSLATE)
            COAL -> setOf(Blocks.COAL_ORE, Blocks.DEEPSLATE_COAL_ORE)
            IRON -> setOf(Blocks.IRON_ORE, Blocks.DEEPSLATE_IRON_ORE)
            DIAMOND -> setOf(Blocks.DIAMOND_ORE, Blocks.DEEPSLATE_DIAMOND_ORE)
        }
    }

    /**
     * What a tool has to be right for; null where a bare hand does.
     */
    internal val state: BlockState? get() = blocks.firstOrNull()?.defaultBlockState()

    public val drops: Set<Item>
        get() = when (this) {
            LOGS -> Item.all().filterTo(HashSet()) { it.block?.defaultBlockState()?.let(::matches) == true }
            STONE -> setOf(Items.COBBLESTONE, Items.COBBLED_DEEPSLATE)
            COAL -> setOf(Items.COAL)
            IRON -> setOf(if (Items.RAW_IRON.isDefined) Items.RAW_IRON else Blocks.IRON_ORE.asItem())
            DIAMOND -> setOf(Items.DIAMOND)
        }
}
