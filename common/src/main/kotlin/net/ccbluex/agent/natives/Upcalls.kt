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

import java.lang.foreign.Arena
import java.lang.foreign.FunctionDescriptor
import java.lang.foreign.Linker
import java.lang.foreign.MemorySegment
import java.lang.foreign.ValueLayout.ADDRESS
import java.lang.invoke.MethodHandles

/**
 * The functions behind a table the library calls. All players share them: they act for the one whose [during] the
 * thread is in. Nothing may throw into the library, so an exception waits until the call is back.
 *
 * @agent claude-opus-5-6
 */
internal abstract class Upcalls<T : Any> {
    private class Call<T>(val actions: T) {
        var thrown: Throwable? = null
    }

    private val current = ThreadLocal<Call<T>>()

    /**
     * Runs [call] of the library with [actions] for what it asks.
     */
    fun <R> during(actions: T, call: () -> R): R {
        val outer = current.get()
        val own = Call(actions)
        current.set(own)
        val result = try {
            call()
        } finally {
            if (outer == null) current.remove() else current.set(outer)
        }
        own.thrown?.let { throw it }
        return result
    }

    protected fun <R> act(none: R, act: T.() -> R): R {
        val call = current.get()
        if (call == null || call.thrown != null) return none
        return try {
            call.actions.act()
        } catch (@Suppress("TooGenericExceptionCaught") e: Throwable) {
            call.thrown = e
            none
        }
    }

    protected fun flag(value: Boolean): Int = if (value) 1 else 0

    /**
     * The table of [stubs], as the library reads it.
     */
    protected fun table(vararg stubs: MemorySegment): MemorySegment =
        Arena.global().allocate(ADDRESS, stubs.size + 1L).also { table ->
            stubs.forEachIndexed { index, stub -> table.setAtIndex(ADDRESS, index + 1L, stub) }
        }

    /**
     * The static function [name] of this object as the library calls it, with the table's context first.
     */
    protected fun stub(name: String, descriptor: FunctionDescriptor): MemorySegment {
        val function = MethodHandles.lookup().findStatic(javaClass, name, descriptor.toMethodType())
        val called = MethodHandles.dropArguments(function, 0, MemorySegment::class.java)
        return Linker.nativeLinker().upcallStub(called, descriptor.insertArgumentLayouts(0, ADDRESS), Arena.global())
    }
}
