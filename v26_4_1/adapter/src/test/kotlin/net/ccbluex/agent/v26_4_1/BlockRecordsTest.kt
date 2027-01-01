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
package net.ccbluex.agent.v26_4_1

import net.ccbluex.agent.natives.NativeBlock
import net.ccbluex.agent.natives.NativeFlag
import net.ccbluex.agent.natives.NativeShape
import net.ccbluex.agent.natives.NativeState
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.world.block.BlockKind
import net.minecraft.core.registries.BuiltInRegistries
import org.junit.jupiter.api.Test
import java.nio.file.Path
import kotlin.io.path.readLines
import kotlin.io.path.writeLines
import kotlin.test.assertEquals

/**
 * Keeps `native/azalea/testdata/blocks.txt`, which the blocks built from azalea's tables are compared with, equal to
 * the game, without the facts the library does not read yet. The environment variable `BLOCK_RECORDS` names a folder
 * to write it to, with every state behind it.
 *
 * @agent claude-opus-5-6
 */
class BlockRecordsTest {
    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }

        private val UNREAD = setOf(NativeFlag.SOLID_RENDER, NativeFlag.OCCLUDES, NativeFlag.MAX_AGE)
    }

    @Test
    fun `the recorded blocks are those of the game`() {
        val states = nativeStates().groupBy(NativeState::block, ::text)
        val blocks = BuiltInRegistries.BLOCK.mapIndexed { index, block ->
            val name = BuiltInRegistries.BLOCK.getKey(block).path
            "$name ${text(nativeBlock(block))} ${"%016x".format(digest(states.getValue(index)))}"
        }
        System.getenv("BLOCK_RECORDS")?.let { folder ->
            Path.of(folder, "blocks.txt").writeLines(blocks)
            Path.of(folder, "states.txt").writeLines(states.toSortedMap().values.flatten())
        }
        assertEquals(Path.of(System.getProperty("blockRecords")).readLines(), blocks)
    }

    private fun text(block: NativeBlock): String {
        val kinds = (block.kinds - BlockKind.ENTITY_BLOCK).sumOf { 1L shl it.ordinal } +
            block.nativeKinds.sumOf { 1L shl BlockKind.entries.size + it.ordinal }
        val numbers = listOf(
            block.friction, block.speedFactor, block.jumpFactor, block.bounceRestitution, block.fallDistanceReduction,
        )
        return "%x ".format(kinds) + numbers.joinToString(" ", transform = ::text)
    }

    private fun text(state: NativeState) = listOf(
        state.toggled,
        "%x".format((state.flags - UNREAD).sumOf { 1 shl it.ordinal }),
        "${state.fluid.type.ordinal}:${state.fluid.amount}:${state.fluid.isSource}",
        "%x".format(state.sturdyFaces.sumOf { 1 shl it.ordinal }),
        state.facing?.ordinal ?: "-",
        text(state.destroySpeed),
        text(state.collisionShape),
        text(state.outlineShape),
    ).joinToString(" ")

    private fun text(shape: NativeShape): String {
        val full = shape.coords.map { axis -> axis.toList().zipWithNext { from, to -> (from + to) / 2 } }
            .let { (xs, ys, zs) -> xs.flatMap { x -> ys.flatMap { y -> zs.map { z -> shape.contains(x, y, z) } } } }
        val coords = shape.coords.joinToString("/") { axis -> axis.joinToString(",") { "%x".format(it.toRawBits()) } }
        return coords + "/" + full.joinToString("") { if (it) "1" else "0" }
    }

    private fun NativeShape.contains(x: Double, y: Double, z: Double) = boxes.toList().chunked(6)
        .any { (x0, y0, z0, x1, y1, z1) -> x > x0 && x < x1 && y > y0 && y < y1 && z > z0 && z < z1 }

    private operator fun List<Double>.component6() = this[5]

    private fun text(number: Float) = "%x".format(number.toRawBits())

    private fun digest(lines: List<String>) = lines.joinToString("\n").encodeToByteArray()
        .fold(-0x340d631b7bdddcdbL) { hash, byte -> (hash xor byte.toLong()) * 0x100000001b3L }
}
