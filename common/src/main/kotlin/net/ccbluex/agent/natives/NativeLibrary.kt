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
import java.lang.foreign.FunctionDescriptor
import java.lang.foreign.Linker
import java.lang.foreign.MemoryLayout
import java.lang.foreign.MemorySegment
import java.lang.foreign.SymbolLookup
import java.lang.foreign.ValueLayout
import java.lang.invoke.MethodHandle
import java.lang.invoke.MethodHandles
import java.nio.file.Path

/**
 * The library written in Rust, loaded on first use.
 *
 * @agent claude-opus-5-6
 */
@InternalAgentApi
public object NativeLibrary {
    private const val ABI = 3

    private val file: Path? by lazy { listOf(NamedFile, Bundled).firstNotNullOfOrNull(NativeSource::find) }

    private val symbols: SymbolLookup by lazy {
        SymbolLookup.libraryLookup(checkNotNull(file), Arena.global())
    }

    /**
     * Whether there is a library file for this machine.
     */
    public val isAvailable: Boolean get() = file != null

    /**
     * Without the library the handle fails once it is called, so classes that hold one still load.
     */
    private fun link(name: String, descriptor: FunctionDescriptor, vararg options: Linker.Option): MethodHandle {
        if (isAvailable) {
            return Linker.nativeLinker().downcallHandle(symbols.findOrThrow(name), descriptor, *options)
        }
        val type = descriptor.toMethodType()
        val missing = MethodHandles.throwException(type.returnType(), IllegalStateException::class.java)
            .bindTo(IllegalStateException("No native library for this system on the class path"))
        return MethodHandles.dropArguments(missing, 0, type.parameterList())
    }

    /**
     * A function that returns a status and takes native memory only.
     */
    internal fun function(name: String, vararg parameters: MemoryLayout): MethodHandle =
        link(name, FunctionDescriptor.of(ValueLayout.JAVA_INT, *parameters))

    /**
     * A short function that also takes arrays of the JVM; the garbage collector waits for it.
     */
    internal fun critical(name: String, vararg parameters: MemoryLayout): MethodHandle =
        link(name, FunctionDescriptor.of(ValueLayout.JAVA_INT, *parameters), Linker.Option.critical(true))

    private val lastError: MethodHandle by lazy {
        critical("ma_last_error", ValueLayout.ADDRESS, ValueLayout.JAVA_INT)
    }

    /**
     * The [status] of a call, or what went wrong as an exception.
     */
    internal fun check(status: Int): Int {
        if (status >= 0) return status
        val text = ByteArray(MESSAGE)
        val length = lastError.invoke(MemorySegment.ofArray(text), MESSAGE) as Int
        throw NativeException(status, text.decodeToString(0, length.coerceIn(0, MESSAGE)))
    }

    init {
        if (isAvailable) {
            val abi = function("ma_abi_version").invoke() as Int
            check(abi == ABI) { "The native library has ABI $abi, this version needs $ABI" }
        }
    }

    private const val MESSAGE = 512
}

/**
 * A call the native library refused.
 *
 * @agent claude-opus-5-6
 */
@InternalAgentApi
public class NativeException internal constructor(public val status: Int, message: String) :
    IllegalArgumentException(message)

/**
 * The object a constructor of the library writes its pointer to; [free] gets it back once [arena] closes.
 *
 * @agent claude-opus-5-6
 */
internal inline fun create(arena: Arena, free: MethodHandle, construct: (out: MemorySegment) -> Any?): MemorySegment {
    val out = Arena.ofConfined().use { local ->
        val pointer = local.allocate(ValueLayout.ADDRESS)
        NativeLibrary.check(construct(pointer) as Int)
        pointer.get(ValueLayout.ADDRESS, 0)
    }
    return out.reinterpret(arena) { free.invoke(it) }
}
