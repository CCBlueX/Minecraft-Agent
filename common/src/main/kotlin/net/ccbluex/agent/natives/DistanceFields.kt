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
import java.lang.foreign.Arena
import java.lang.foreign.MemorySegment
import java.lang.foreign.ValueLayout.ADDRESS
import java.lang.foreign.ValueLayout.JAVA_BYTE
import java.lang.foreign.ValueLayout.JAVA_INT
import java.lang.foreign.ValueLayout.JAVA_LONG
import kotlin.time.Duration
import kotlin.time.Duration.Companion.nanoseconds

/**
 * What computes the distance fields of flight searches, in the library's order: [AUTO] takes the graphics card where
 * it is clearly faster, and every setting falls back to the processor.
 *
 * @agent claude-opus-5-6
 */
@InternalAgentApi
public enum class FieldChoice { CPU, GPU, AUTO }

/**
 * @agent claude-opus-5-6
 */
@InternalAgentApi
public enum class FieldBackend { CPU, GPU }

/**
 * Why a field came from its [FieldBackend], in the library's order.
 *
 * @agent claude-opus-5-6
 */
@InternalAgentApi
public enum class FieldReason { ASKED, SMALL, FASTER, SLOWER, STARTING, MISSING, BUSY, LATE, LOST }

/**
 * Which backend computed a field of [cells] blocks, why, and the times expected before.
 *
 * @agent claude-opus-5-6
 */
@InternalAgentApi
public data class FieldReport(
    val backend: FieldBackend,
    val reason: FieldReason,
    val expectedOnCpu: Duration,
    val expectedOnGpu: Duration,
    val took: Duration,
    val cells: Long,
    val levels: Int,
) {
    internal companion object {
        const val SIZE = 40L

        fun read(from: MemorySegment): FieldReport = FieldReport(
            FieldBackend.entries[from.get(JAVA_BYTE, 36).toInt()],
            FieldReason.entries[from.get(JAVA_BYTE, 37).toInt()],
            from.get(JAVA_LONG, 0).nanoseconds,
            from.get(JAVA_LONG, 8).nanoseconds,
            from.get(JAVA_LONG, 16).nanoseconds,
            from.get(JAVA_LONG, 24),
            from.get(JAVA_INT, 32),
        )
    }
}

/**
 * The distance fields of flight searches, which learn how fast this machine computes them. A host may choose them before
 * the library is loaded.
 *
 * @agent claude-opus-5-6
 */
@InternalAgentApi
public class DistanceFields(choice: FieldChoice, withSoftware: Boolean = false, withIntegrated: Boolean = false) {

    internal val segment: MemorySegment by lazy {
        create(Arena.ofAuto(), Functions.FREE) { out ->
            Functions.NEW.invoke(choice.ordinal.toByte(), byte(withSoftware), byte(withIntegrated), out)
        }
    }

    private object Functions {
        val NEW = NativeLibrary.function("ma_fields_new", JAVA_BYTE, JAVA_BYTE, JAVA_BYTE, ADDRESS)
        val FREE = NativeLibrary.function("ma_fields_free", ADDRESS)
        val STOP = NativeLibrary.function("ma_gpu_stop")

        init {
            // A driver cleans up when the process exits, which may crash while another thread still uses it
            try {
                Runtime.getRuntime().addShutdownHook(Thread({ STOP.invoke() }, "Agent GPU stop"))
            } catch (_: IllegalStateException) {
                STOP.invoke()
            }
        }
    }

    @InternalAgentApi
    public companion object {
        /**
         * The fields of every search; `-Dnet.ccbluex.agent.fields=cpu|gpu|auto` or the host sets the backend.
         */
        @JvmStatic
        @Volatile
        public var shared: DistanceFields = DistanceFields(
            System.getProperty("net.ccbluex.agent.fields")?.let { FieldChoice.valueOf(it.uppercase()) }
                ?: FieldChoice.AUTO,
        )
    }
}

/**
 * @agent claude-opus-5-6
 */
internal fun byte(flag: Boolean): Byte = if (flag) 1 else 0
