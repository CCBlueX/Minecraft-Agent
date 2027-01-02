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

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.world.BlockHitResult
import java.lang.foreign.FunctionDescriptor
import java.lang.foreign.MemorySegment
import java.lang.foreign.ValueLayout.ADDRESS
import java.lang.foreign.ValueLayout.JAVA_INT

/**
 * What a walk of the library does to blocks, on the thread and inside the call that ticks it. The host may refuse
 * any of it.
 *
 * @agent claude-opus-5-6
 */
internal interface BlockInteractions {
    /**
     * Holds the tool to break the block at [pos] with.
     */
    fun holdTool(pos: BlockPos)
    fun destroy(hit: BlockHitResult)
    fun stopDestroying()

    /**
     * Holds a block to place; whether there is one.
     */
    fun holdBlock(): Boolean
    fun useItemOn(hit: BlockHitResult): Boolean
}

/**
 * The table of a player's [BlockInteractions].
 *
 * @agent claude-opus-5-6
 */
internal object HandTable : Upcalls<BlockInteractions>() {

    @JvmStatic
    fun holdTool(pos: MemorySegment): Unit = act(Unit) { holdTool(pos.reinterpret(BLOCK_POS).blockPos(0)) }

    @JvmStatic
    fun destroy(hit: MemorySegment): Unit = act(Unit) { destroy(hit.reinterpret(HIT).blockHit()) }

    @JvmStatic
    fun stopDestroying(): Unit = act(Unit) { stopDestroying() }

    @JvmStatic
    fun holdBlock(): Int = act(0) { flag(holdBlock()) }

    @JvmStatic
    fun useItemOn(hit: MemorySegment): Int = act(0) { flag(useItemOn(hit.reinterpret(HIT).blockHit())) }

    /**
     * The table, as the library reads it.
     */
    val table: MemorySegment by lazy {
        table(
            stub("holdTool", FunctionDescriptor.ofVoid(ADDRESS)),
            stub("destroy", FunctionDescriptor.ofVoid(ADDRESS)),
            stub("stopDestroying", FunctionDescriptor.ofVoid()),
            stub("holdBlock", FunctionDescriptor.of(JAVA_INT)),
            stub("useItemOn", FunctionDescriptor.of(JAVA_INT, ADDRESS)),
        )
    }
}
