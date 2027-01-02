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

import net.ccbluex.agent.InternalAgentApi
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.simulation.MotionTraits
import java.lang.foreign.Arena
import java.lang.foreign.MemorySegment
import java.lang.foreign.ValueLayout.ADDRESS
import java.lang.foreign.ValueLayout.JAVA_INT

/**
 * A part of a [NativeWorld] as it was when this was made, for any thread.
 *
 * @agent claude-opus-5-6
 */
@InternalAgentApi
public class NativeRegion internal constructor(world: NativeWorld, min: BlockPos, max: BlockPos) : AutoCloseable {

    private val arena = Arena.ofShared()

    internal val segment: MemorySegment = Arena.ofConfined().use { local ->
        val low = local.allocateFrom(JAVA_INT, min.x, min.y, min.z)
        val high = local.allocateFrom(JAVA_INT, max.x, max.y, max.z)
        create(arena, FREE) { out -> NEW.invoke(world.segment, low, high, out) }
    }

    /**
     * Moves [player] by one tick per input.
     */
    public fun tick(player: NativePlayer, traits: MotionTraits, inputs: List<NativeInput>) {
        tick(player, traits, inputs, MemorySegment.NULL)
    }

    /**
     * Moves [player] by one tick per input and returns it as it was after each of them.
     */
    public fun path(player: NativePlayer, traits: MotionTraits, inputs: List<NativeInput>): List<NativePlayer> {
        val path = Arena.ofAuto().allocate(NativePlayer.SIZE * inputs.size, NativePlayer.ALIGNMENT)
        tick(player, traits, inputs, path)
        return List(inputs.size) { NativePlayer(path.asSlice(it * NativePlayer.SIZE, NativePlayer.SIZE)) }
    }

    private fun tick(player: NativePlayer, traits: MotionTraits, inputs: List<NativeInput>, path: MemorySegment) {
        Arena.ofConfined().use { local ->
            val keys = local.allocate(NativeInput.SIZE * inputs.size, NativePlayer.ALIGNMENT)
            inputs.forEachIndexed { index, input -> input.write(keys, index * NativeInput.SIZE) }
            NativeLibrary.check(
                TICK.invoke(segment, traits.write(local), player.segment, keys, inputs.size, path) as Int,
            )
        }
    }

    override fun close() {
        arena.close()
    }

    private companion object {
        val NEW = NativeLibrary.function("ma_region_new", ADDRESS, ADDRESS, ADDRESS, ADDRESS)
        val FREE = NativeLibrary.function("ma_region_free", ADDRESS)
        val TICK = NativeLibrary.function("ma_player_tick", ADDRESS, ADDRESS, ADDRESS, ADDRESS, JAVA_INT, ADDRESS)
    }
}
