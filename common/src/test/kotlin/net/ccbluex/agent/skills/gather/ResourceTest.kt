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

@file:OptIn(ExperimentalAgentApi::class)

package net.ccbluex.agent.skills.gather

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.world.block.Block
import net.ccbluex.agent.world.item.Item
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * What the blocks are that a player mines.
 *
 * @agent claude-opus-5-6
 */
class ResourceTest {

    init {
        MinecraftBootstrap.ensureInitialized()
    }

    @Test
    fun `logs are those a tree grows`() {
        val blocks = listOf(
            "oak_log", "crimson_stem", "warped_stem", "stripped_crimson_stem", "crimson_hyphae",
            "stripped_warped_hyphae", "stripped_oak_log", "oak_wood",
        )
        val grown = blocks.filter { Resource.LOGS.matches(Block.of("minecraft:$it").defaultBlockState()) }
        assertEquals(listOf("oak_log"), grown)
        val dropped = blocks.filter { Item.of("minecraft:$it") in Resource.LOGS.drops }
        assertEquals(grown, dropped)
    }
}
