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

package net.ccbluex.agent.natives

import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestWorld
import net.minecraft.world.item.DyeColor
import net.minecraft.world.level.block.BasePressurePlateBlock
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.TripWireBlock
import net.minecraft.world.level.block.piston.MovingPistonBlock
import net.minecraft.world.level.block.state.BlockState
import kotlin.random.Random

/**
 * What a random course is made of, one list per thing the movement has a rule for.
 *
 * @agent claude-opus-5-6
 */
enum class Course(blocks: () -> List<Block>) {
    STEPS({
        listOf(
            Blocks.STONE,
            Blocks.STONE_SLAB,
            Blocks.STONE_STAIRS,
            Blocks.MOSS_CARPET,
            Blocks.SNOW,
            Blocks.OAK_TRAPDOOR,
            Blocks.DAYLIGHT_DETECTOR,
            Blocks.DIRT_PATH,
        )
    }),
    FENCES({
        listOf(
            Blocks.OAK_FENCE,
            Blocks.COBBLESTONE_WALL,
            Blocks.OAK_FENCE_GATE,
            Blocks.IRON_BARS,
            Blocks.OAK_DOOR,
        )
    }),
    ICE({
        listOf(
            Blocks.ICE,
            Blocks.PACKED_ICE,
            Blocks.BLUE_ICE,
            Blocks.STONE_SLAB,
        )
    }),
    BOUNCE({
        listOf(
            Blocks.SLIME_BLOCK,
            Blocks.BED.pick(DyeColor.WHITE),
            Blocks.STONE,
            Blocks.MOSS_CARPET,
        )
    }),
    SLOW_GROUND({
        listOf(
            Blocks.SOUL_SAND,
            Blocks.HONEY_BLOCK,
            Blocks.SOUL_SOIL,
            Blocks.STONE,
        )
    }),
    STICKY({
        listOf(
            Blocks.COBWEB,
            Blocks.SWEET_BERRY_BUSH,
            Blocks.POWDER_SNOW,
            Blocks.STONE,
        )
    }),
    CLIMB({
        listOf(
            Blocks.LADDER,
            Blocks.VINE,
            Blocks.TWISTING_VINES,
            Blocks.SCAFFOLDING,
            Blocks.OAK_TRAPDOOR,
            Blocks.STONE,
        )
    }),
    WATER({
        listOf(
            Blocks.WATER,
            Blocks.KELP,
            Blocks.ICE,
            Blocks.STONE,
            Blocks.STONE_SLAB,
            Blocks.OAK_FENCE,
        )
    }),
    LAVA({
        listOf(
            Blocks.LAVA,
            Blocks.STONE,
            Blocks.STONE_SLAB,
        )
    }),
    BUBBLES({
        listOf(
            Blocks.BUBBLE_COLUMN,
            Blocks.WATER,
            Blocks.STONE,
        )
    }),
    PLACED({
        listOf(
            Blocks.BAMBOO,
            Blocks.POINTED_DRIPSTONE,
            Blocks.STONE,
        )
    }),
    EVERYTHING({ emptyList() }),
    ;

    /**
     * The states of the blocks, or of all but those that look for entities or collide by their block entity.
     */
    private val states: List<BlockState> by lazy {
        MinecraftBootstrap.ensureInitialized()
        blocks().flatMap { it.stateDefinition.possibleStates }
            .ifEmpty { Block.BLOCK_STATE_REGISTRY.filter { !needsLevel(it.block) } }
    }

    /**
     * Columns of two to four blocks on a floor, some with walls of the same blocks above, in a fenced square.
     */
    fun world(random: Random): TestWorld {
        val world = TestWorld().fill(-SIZE, 0, -SIZE, SIZE, 0, SIZE)
        val picked = List(KINDS) { states.random(random) }
        for (x in -SIZE..SIZE) {
            for (z in -SIZE..SIZE) {
                val isFence = maxOf(x, -x, z, -z) == SIZE
                if (isFence) world.fill(x, 1, z, x, FENCE, z) else world.column(x, z, picked, random)
            }
        }
        return world
    }

    private fun TestWorld.column(x: Int, z: Int, picked: List<BlockState>, random: Random) {
        if (random.nextInt(3) == 0) set(x, 1, z, picked.random(random))
        if (random.nextInt(5) == 0) set(x, 2, z, picked.random(random))
        if (random.nextInt(12) == 0) for (y in 1..WALL) set(x, y, z, picked.random(random))
    }

    private fun needsLevel(block: Block) = block is BasePressurePlateBlock || block is TripWireBlock ||
        block is MovingPistonBlock

    private companion object {
        const val SIZE = 7
        const val WALL = 5
        const val FENCE = 30
        const val KINDS = 6
    }
}
