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
import org.slf4j.LoggerFactory
import java.io.IOException
import java.lang.foreign.Arena
import java.lang.foreign.FunctionDescriptor
import java.lang.foreign.Linker
import java.lang.foreign.MemoryLayout
import java.lang.foreign.MemorySegment
import java.lang.foreign.SymbolLookup
import java.lang.foreign.ValueLayout
import java.lang.invoke.MethodHandle
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.io.path.Path

/**
 * The library written in Rust.
 *
 * @agent claude-opus-5-6
 */
public object NativeLibrary {
    private const val ABI = 13
    private val LOGGER = LoggerFactory.getLogger("Agent/NativeLibrary")

    @Volatile
    private var symbols: SymbolLookup? = null
    private val isRequested = AtomicBoolean()
    private val isAccessLogged = AtomicBoolean()

    /**
     * Whether the library is loaded.
     */
    @JvmStatic
    public val isAvailable: Boolean get() = symbols != null

    /**
     * @agent claude-opus-5-6
     */
    @JvmStatic
    @JvmOverloads
    public fun load(
        directory: Path,
        canDownload: Boolean = LibraryRelease.CURRENT.canDownload,
        listener: LibraryListener = LibraryListener.NONE,
    ): Boolean {
        isRequested.set(true)
        val file = synchronized(this) {
            if (isAvailable) return true
            try {
                find(directory.toAbsolutePath().resolve("natives"), canDownload, listener).also { symbols = open(it) }
            } catch (e: Exception) {
                val reason = e.message ?: e.toString()
                LOGGER.warn("Minecraft Agent runs without its native library: {}", reason)
                listener.failed(reason)
                return false
            }
        }
        listener.loaded(file)
        return true
    }

    /**
     * Loads the library unless the host did, and has [prepare] make ahead what the first use needs.
     *
     * @agent claude-opus-5-6
     */
    @InternalAgentApi
    public fun loadInBackground(directory: Path, prepare: () -> Unit = {}) {
        val isLoading = isRequested.getAndSet(true)
        Thread.ofPlatform().daemon().name("Agent/NativeLibrary").start {
            if (!isLoading) load(directory)
            if (!isAvailable) return@start
            try {
                prepare()
            } catch (e: NativeException) {
                LOGGER.warn("The native library was not prepared", e)
            }
        }
    }

    private fun find(directory: Path, canDownload: Boolean, listener: LibraryListener): Path {
        System.getProperty(PROPERTY)?.let { return Path(it).toAbsolutePath() }
        val release = LibraryRelease.CURRENT
        val target = LibraryTarget.current
        val file = release.file(target)
            ?: throw IOException("version ${release.version} has none for $target, build it and add -D$PROPERTY=<file>")
        val cache = LibraryCache(directory)
        val sources = if (canDownload) listOf(Bundled, Download(release, listener)) else listOf(Bundled)
        val found = cache.find(file, sources)
            ?: throw IOException("add net.ccbluex:minecraft-agent-natives:${release.version} next to the other modules")
        try {
            cache.removeOld(found)
        } catch (e: IOException) {
            LOGGER.debug("Old native libraries stay in {}", directory, e)
        }
        return found
    }

    private fun open(file: Path): SymbolLookup {
        if (!NativeLibrary::class.java.module.isNativeAccessEnabled && !isAccessLogged.getAndSet(true)) {
            LOGGER.warn("Start Java with --enable-native-access=ALL-UNNAMED, Minecraft Agent loads a native library")
        }
        val symbols = try {
            SymbolLookup.libraryLookup(file, Arena.global())
        } catch (e: IllegalArgumentException) {
            throw IOException("$file does not open, its folder may be mounted noexec or an antivirus may block it", e)
        }
        val version = FunctionDescriptor.of(ValueLayout.JAVA_INT)
        val abi = Linker.nativeLinker().downcallHandle(symbols.findOrThrow("ma_abi_version"), version).invoke() as Int
        check(abi == ABI) { "$file has ABI $abi, this version needs $ABI" }
        return symbols
    }

    private const val PROPERTY = "net.ccbluex.agent.native"

    private fun link(name: String, descriptor: FunctionDescriptor, vararg options: Linker.Option): MethodHandle {
        val symbols = checkNotNull(symbols) { "The native library is not loaded" }
        return Linker.nativeLinker().downcallHandle(symbols.findOrThrow(name), descriptor, *options)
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
