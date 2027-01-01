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

import net.ccbluex.agent.math.Vec3
import java.lang.foreign.Arena
import java.lang.foreign.MemorySegment
import java.lang.foreign.ValueLayout.ADDRESS
import java.lang.foreign.ValueLayout.JAVA_BYTE
import java.lang.foreign.ValueLayout.JAVA_DOUBLE

/**
 * The library's watch over a player near the void. What it does besides moving goes through [actions].
 *
 * @agent claude-opus-5-6
 */
internal class NativeRescuer(val senses: NativeSenses, private val actions: NativeActions) {
    private val arena = Arena.ofAuto()
    private val home = arena.allocate(JAVA_DOUBLE, 3)
    private val keys = arena.allocate(NativeInput.SIZE, Int.SIZE_BYTES.toLong())
    val body = NativeBody()
    private val segment: MemorySegment =
        create(Arena.ofAuto(), FREE) { out -> NEW.invoke(senses.segment, ActionTable.table, out) }

    /**
     * Whether the player falls into the void; its keys and look for this tick are in [body] then. [spawn] is where
     * else than to the last safe ground it may get back to.
     */
    fun tick(terrain: MemorySegment, isUsingItem: Boolean, spawn: Vec3?): Boolean {
        spawn?.let { home.setVector(0, it) }
        val status = ActionTable.during(actions) {
            NativeLibrary.check(
                TICK.invoke(
                    segment, senses.segment, terrain, body.traits, body.player.segment, body.view,
                    (if (isUsingItem) 1 else 0).toByte(), if (spawn == null) MemorySegment.NULL else home, body.pressed,
                ) as Int,
            )
        }
        return status != 0
    }

    /**
     * What to press instead of [input] to stay out of the void, [input] itself if that does.
     */
    fun guard(terrain: MemorySegment, input: NativeInput): NativeInput {
        input.write(keys, 0)
        val status = GUARD.invoke(segment, terrain, body.traits, body.player.segment, body.view, keys) as Int
        return if (NativeLibrary.check(status) == 0) input else NativeInput.read(keys, 0)
    }

    private companion object {
        val NEW = NativeLibrary.function("ma_void_rescue_new", ADDRESS, ADDRESS, ADDRESS)
        val FREE = NativeLibrary.function("ma_void_rescue_free", ADDRESS)
        val TICK = NativeLibrary.function(
            "ma_void_rescue_tick",
            ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS, JAVA_BYTE, ADDRESS, ADDRESS,
        )
        val GUARD =
            NativeLibrary.critical("ma_void_rescue_guard", ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS)
    }
}
