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
import java.lang.foreign.MemorySegment
import java.lang.foreign.ValueLayout.ADDRESS
import java.lang.foreign.ValueLayout.JAVA_BYTE
import java.lang.invoke.MethodHandle

private val NEW: MethodHandle by lazy {
    NativeLibrary.function("ma_terrain_new", ADDRESS, ADDRESS, JAVA_BYTE, JAVA_BYTE, ADDRESS)
}
private val FREE: MethodHandle by lazy { NativeLibrary.function("ma_terrain_free", ADDRESS) }

/**
 * The blocks of [region] as a search reads them under [rules], freed with [arena].
 *
 * @agent claude-opus-5-6
 */
internal fun newTerrain(
    arena: Arena,
    region: NativeRegion,
    rules: NativeRules,
    canOpenDoors: Boolean,
    canSprint: Boolean,
): MemorySegment = create(arena, FREE) { out ->
    val (doors, sprint) = listOf(canOpenDoors, canSprint).map { (if (it) 1 else 0).toByte() }
    NEW.invoke(region.segment, rules.segment, doors, sprint, out)
}
