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

package net.ccbluex.agent.pathfinder.records

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.pathfinder.TestWorld.Companion.AIR
import net.minecraft.core.Direction
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.DoorBlock
import net.minecraft.world.level.block.FenceGateBlock
import net.minecraft.world.level.block.HorizontalDirectionalBlock
import net.minecraft.world.level.block.LadderBlock
import net.minecraft.world.level.block.LiquidBlock
import net.minecraft.world.level.block.SlabBlock
import net.minecraft.world.level.block.SnowLayerBlock
import net.minecraft.world.level.block.StairBlock
import net.minecraft.world.level.block.TrapDoorBlock
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf
import net.minecraft.world.level.block.state.properties.SlabType
import java.util.Random
import kotlin.math.PI
import kotlin.math.cos

/**
 * Random places of [width] by [width] blocks from the origin, one kind of ground each.
 *
 * @agent claude-opus-5-6
 */
@Suppress("TooManyFunctions")
internal class Places(private val random: Random, private val width: Int) {

    private val last = width - 1

    private fun at() = random.nextInt(width)

    private fun between(from: Int, to: Int) = from + random.nextInt(to - from + 1)

    private fun chance(share: Double) = random.nextDouble() < share

    private fun <T> pick(all: List<T>): T = all[random.nextInt(all.size)]

    private fun ground() = TestWorld().fill(0, 0, 0, last, 0, last)

    fun walls(): TestWorld = ground().apply {
        repeat(width * width / 40) {
            val x = at()
            val z = at()
            val length = between(2, width / 3)
            val isAlongX = random.nextBoolean()
            val endX = if (isAlongX) minOf(x + length, last) else x
            val endZ = if (isAlongX) z else minOf(z + length, last)
            fill(x, 1, z, endX, between(1, 3), endZ)
        }
    }

    fun hills(height: Int): TestWorld = TestWorld().apply {
        val waves = List(5) {
            val length = 6.0 + random.nextDouble() * width / 2
            val turn = random.nextDouble() * 2 * PI
            Triple(cos(turn) * 2 * PI / length, cos(turn + PI / 2) * 2 * PI / length, random.nextDouble() * 2 * PI)
        }
        for (x in 0..last) for (z in 0..last) {
            val wave = waves.sumOf { (alongX, alongZ, shift) -> cos(x * alongX + z * alongZ + shift) }
            val top = ((wave / 5 + 0.5) * height).toInt().coerceIn(0, height)
            fill(x, 0, z, x, top, z)
            if (chance(0.3)) decorate(x, top, z)
        }
    }

    private fun TestWorld.decorate(x: Int, top: Int, z: Int) {
        val floors = listOf(
            Blocks.SOUL_SAND, Blocks.FARMLAND, Blocks.ICE, Blocks.DIRT_PATH, Blocks.HONEY_BLOCK, Blocks.SLIME_BLOCK,
        )
        val things = listOf(
            Blocks.STONE_SLAB, Blocks.CARPET.red(), Blocks.OAK_FENCE,
            Blocks.COBBLESTONE_WALL, Blocks.OAK_LEAVES, Blocks.SHORT_GRASS, Blocks.SAND,
        )
        when (random.nextInt(4)) {
            0 -> set(x, top, z, pick(floors).defaultBlockState())
            1 -> set(x, top + 1, z, pick(things).defaultBlockState())
            2 -> set(x, top + 1, z, Blocks.OAK_STAIRS.defaultBlockState().setValue(StairBlock.FACING, side()))
            else -> set(x, top + 1, z, Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, between(1, 8)))
        }
    }

    private fun side(): Direction = pick(listOf(Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST))

    fun rooms(): TestWorld = ground().apply {
        for (wall in 0..last step ROOM) {
            fill(wall, 1, 0, wall, 3, last)
            fill(0, 1, wall, last, 3, wall)
        }
        for (wall in 0..last step ROOM) for (room in 0..last - ROOM step ROOM) {
            if (wall in 1 until last) {
                opening(wall, room + between(2, ROOM - 2), Direction.EAST)
                opening(room + between(2, ROOM - 2), wall, Direction.SOUTH)
            }
        }
        repeat(width / 4) {
            set(at(), 1, at(), pick(listOf(Blocks.OAK_TRAPDOOR, Blocks.COMPOSTER, Blocks.HOPPER)).defaultBlockState())
        }
        repeat(width / 6) { climb(between(1, last - 1), between(0, (last - 1) / ROOM) * ROOM + 1) }
    }

    private fun TestWorld.opening(x: Int, z: Int, facing: Direction) {
        val isOpen = chance(0.3)
        when (random.nextInt(8)) {
            0 -> fill(x, 1, z, x, 2, z, AIR)
            1, 2 -> door(x, z, Blocks.OAK_DOOR, facing, isOpen)
            3 -> door(x, z, Blocks.IRON_DOOR, facing, isOpen)
            4 -> set(x, 2, z, AIR).set(
                x, 1, z,
                Blocks.OAK_FENCE_GATE.defaultBlockState().setValue(HorizontalDirectionalBlock.FACING, facing)
                    .setValue(FenceGateBlock.OPEN, isOpen),
            )
            5 -> set(x, 1, z, AIR).set(
                x, 2, z, Blocks.OAK_TRAPDOOR.defaultBlockState().setValue(TrapDoorBlock.OPEN, isOpen),
            )
            6 -> set(x, 1, z, AIR).set(x, 2, z, TOP_SLAB)
            else -> Unit
        }
    }

    private fun TestWorld.door(x: Int, z: Int, block: Block, facing: Direction, isOpen: Boolean) {
        val lower = block.defaultBlockState().setValue(DoorBlock.FACING, facing).setValue(DoorBlock.OPEN, isOpen)
        set(x, 1, z, lower)
        set(x, 2, z, lower.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER))
    }

    private fun TestWorld.climb(x: Int, z: Int) {
        val block = if (chance(0.7)) ladder(Direction.SOUTH) else Blocks.VINE.defaultBlockState()
        fill(x, 1, z, x, 3, z, block)
    }

    private fun ladder(facing: Direction) = Blocks.LADDER.defaultBlockState().setValue(LadderBlock.FACING, facing)

    fun pools(): TestWorld = TestWorld().fill(0, -5, 0, last, 0, last).apply {
        val water = Blocks.WATER.defaultBlockState()
        val pools = List(width / 4) {
            val x = between(1, width - 6)
            val z = between(1, width - 6)
            val bottom = -between(0, 4)
            val surface = if (chance(0.3)) bottom.coerceAtLeast(-1) else 0
            fill(x, bottom, z, x + between(1, 4), 0, z + between(1, 4), AIR)
            val level = if (chance(0.2)) water.setValue(LiquidBlock.LEVEL, between(1, 6)) else water
            fill(x, bottom, z, x + 1, surface, z + 1, water)
            fill(x, bottom, z, x + between(1, 4), surface, z + between(1, 4), level)
            BlockPos(x, bottom, z)
        }
        for ((from, to) in pools.zipWithNext()) {
            if (chance(0.6)) {
                fill(from.x, from.y, from.z, to.x, from.y, from.z, water)
                fill(to.x, from.y, from.z, to.x, from.y, to.z, water)
            }
        }
        if (chance(0.6)) {
            fill(width / 2, 1, 0, width / 2, 4, last)
        }
    }

    fun caves(height: Int): TestWorld = TestWorld().apply {
        var rock = Array(width) { Array(height) { BooleanArray(width) { chance(0.46) } } }
        repeat(3) {
            rock = Array(width) { x ->
                Array(height) { y -> BooleanArray(width) { z -> rock.around(x, y, z, height) >= 14 } }
            }
        }
        between(BlockPos(0, 0, 0), BlockPos(last, height - 1, last))
            .filter { rock[it.x][it.y][it.z] || it.y == 0 }
            .forEach { set(it.x, it.y, it.z, STONE) }
    }

    private fun Array<Array<BooleanArray>>.around(x: Int, y: Int, z: Int, height: Int): Int {
        var count = 0
        for (dx in -1..1) for (dy in -1..1) for (dz in -1..1) {
            val isInside = x + dx in 0..last && y + dy in 0 until height && z + dz in 0..last
            if (!isInside || this[x + dx][y + dy][z + dz]) count++
        }
        return count
    }

    fun hazards(): TestWorld = ground().apply {
        val floors = listOf(Blocks.LAVA, Blocks.MAGMA_BLOCK, Blocks.POWDER_SNOW)
        val things = listOf(
            Blocks.COBWEB, Blocks.CACTUS, Blocks.CAMPFIRE, Blocks.FIRE, Blocks.SWEET_BERRY_BUSH, Blocks.WITHER_ROSE,
            Blocks.LAVA, Blocks.STONE,
        )
        repeat(width * width / 30) {
            val x = at()
            val z = at()
            val endX = minOf(x + between(0, 3), last)
            val endZ = minOf(z + between(0, 3), last)
            fill(x, 0, z, endX, 0, endZ, pick(floors).defaultBlockState())
        }
        repeat(width * width / 8) { set(at(), 1, at(), pick(things).defaultBlockState()) }
    }

    fun ledges(): TestWorld = TestWorld().apply {
        for (x in 0..last step 5) for (z in 0..last step 5) {
            val top = between(0, 8)
            val endX = minOf(x + 4, last)
            val endZ = minOf(z + 4, last)
            if (top == 0) {
                fill(x, 0, z, endX, 0, endZ).fill(x, 1, z, endX, 1, endZ, Blocks.WATER.defaultBlockState())
            } else {
                fill(x, 0, z, endX, top, endZ)
            }
        }
        if (chance(0.5)) {
            val x = between(0, last / 5) * 5
            val z = between(1, last / 5) * 5
            fill(x, 1, z - 1, x, between(3, 9), z - 1, ladder(Direction.NORTH))
        }
    }

    /**
     * A course of jumps from the origin in the sky, with a floor three blocks below it when [hasFloor].
     */
    fun course(hasFloor: Boolean): TestWorld = TestWorld().apply {
        var x = 1
        var y = 8
        var z = width / 2
        if (hasFloor) fill(0, y - 3, 0, last, y - 3, last)
        island(x, y, z)
        while (x < width - 4) {
            x += between(1, 4)
            z = (z + between(-3, 3)).coerceIn(0, last)
            y = if (hasFloor) 8 else (y + between(-2, 1)).coerceIn(1, 14)
            island(x, y, z)
            if (chance(0.3)) island((x + between(-3, 3)).coerceIn(0, last), y, (z + between(-4, 4)).coerceIn(0, last))
        }
    }

    /**
     * Single blocks scattered over the void.
     */
    fun islands(): TestWorld = TestWorld().apply {
        for (x in 0..last step 3) for (z in 0..last step 3) {
            val isCorner = (x < 3 || x > last - 3) && (z < 3 || z > last - 3)
            if (isCorner || chance(0.6)) {
                val islandX = (x + random.nextInt(2)).coerceAtMost(last)
                val islandZ = (z + random.nextInt(2)).coerceAtMost(last)
                set(islandX, 8 + random.nextInt(2), islandZ, STONE)
            }
        }
    }

    private fun TestWorld.island(x: Int, y: Int, z: Int) {
        val tops = listOf(
            Blocks.STONE_SLAB, Blocks.GLASS_PANE, Blocks.COBBLESTONE_WALL, Blocks.SLIME_BLOCK, Blocks.ICE,
            Blocks.SOUL_SAND, Blocks.OAK_FENCE,
        )
        when {
            chance(0.15) -> set(x, y, z, pick(tops).defaultBlockState())
            chance(0.2) -> fill(x, y, z, x + between(0, 1), y, z + between(0, 2))
            chance(0.1) -> set(x, y, z, STONE).set(x, y + 1, z, pick(tops).defaultBlockState())
            else -> set(x, y, z, STONE)
        }
    }

    fun labyrinth(): TestWorld = ground().fill(0, 1, 0, last, 3, last).apply {
        val cells = (width - 1) / 2
        val isOpen = Array(cells) { BooleanArray(cells) }
        val way = ArrayDeque(listOf(0 to 0))
        isOpen[0][0] = true
        fill(1, 1, 1, 1, 3, 1, AIR)
        while (way.isNotEmpty()) {
            val (x, z) = way.last()
            val sides = listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1).filter { (dx, dz) ->
                x + dx in 0 until cells && z + dz in 0 until cells && !isOpen[x + dx][z + dz]
            }
            if (sides.isEmpty()) {
                way.removeLast()
                continue
            }
            val (dx, dz) = pick(sides)
            isOpen[x + dx][z + dz] = true
            fill(x * 2 + 1, 1, z * 2 + 1, (x + dx) * 2 + 1, 3, (z + dz) * 2 + 1, AIR)
            way += x + dx to z + dz
        }
    }

    private companion object {
        const val ROOM = 6
        val STONE: BlockState get() = Blocks.STONE.defaultBlockState()
        val TOP_SLAB: BlockState
            get() = Blocks.STONE_SLAB.defaultBlockState().setValue(SlabBlock.TYPE, SlabType.TOP)
    }
}
