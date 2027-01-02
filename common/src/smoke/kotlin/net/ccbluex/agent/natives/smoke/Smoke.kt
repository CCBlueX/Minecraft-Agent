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

package net.ccbluex.agent.natives.smoke

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.natives.NativeBlock
import net.ccbluex.agent.natives.NativeFlag
import net.ccbluex.agent.natives.NativeInput
import net.ccbluex.agent.natives.NativeLibrary
import net.ccbluex.agent.natives.NativeMechanics
import net.ccbluex.agent.natives.NativePlayer
import net.ccbluex.agent.natives.NativeRegistry
import net.ccbluex.agent.natives.NativeShape
import net.ccbluex.agent.natives.NativeState
import net.ccbluex.agent.natives.NativeWorld
import net.ccbluex.agent.simulation.MotionTraits
import net.ccbluex.agent.world.Input
import net.ccbluex.agent.world.block.FluidState
import org.slf4j.LoggerFactory
import kotlin.io.path.Path

/**
 * @agent claude-opus-5-6
 */
fun main(arguments: Array<String>) {
    check(NativeLibrary.load(Path(arguments.single()))) { "The library did not load" }
    val walked = walk()
    check(walked == Vec3(0.5, 1.0, 0.5980000033676625)) { "The player went to $walked" }
    LoggerFactory.getLogger("Agent/Smoke").info("SMOKE PASS one tick to {}", walked)
}

/**
 * @agent claude-opus-5-6
 */
private fun walk(): Vec3 {
    val block = NativeBlock(emptySet(), emptySet(), 0.6f, 1f, 1f, 0f, 1f, "stone")
    val cube = NativeShape(doubleArrayOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0))
    val air = NativeState(
        0, 0, NativeShape.EMPTY, NativeShape.EMPTY, setOf(NativeFlag.AIR), FluidState.EMPTY, emptySet(), null, 0f,
    )
    val stone = NativeState(1, 1, cube, cube, emptySet(), FluidState.EMPTY, emptySet(), null, 1.5f)
    val registry = NativeRegistry(NativeMechanics.V26_4_1, listOf(block, block), listOf(air, stone), emptyList())
    val player = NativePlayer().apply {
        pos = Vec3(0.5, 1.0, 0.5)
        onGround = true
    }
    NativeWorld(registry, 0, 16).use { world ->
        world.putStates(0, 0, 0, CharArray(4096) { if (it < 256) '\u0001' else '\u0000' }, emptyList())
        world.region(BlockPos(0, 0, 0), BlockPos(15, 15, 15)).use { region ->
            val forward = Input(
                forward = true,
                backward = false,
                left = false,
                right = false,
                jump = false,
                shift = false,
                sprint = false,
            )
            region.tick(player, MotionTraits.DEFAULT, listOf(NativeInput(forward, 0f)))
        }
    }
    return player.pos
}
