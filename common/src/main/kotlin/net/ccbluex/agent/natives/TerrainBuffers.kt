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

private val NEW = NativeLibrary.function("ma_terrain_new", ADDRESS, ADDRESS, JAVA_BYTE, JAVA_BYTE, ADDRESS)
private val UPDATE = NativeLibrary.function("ma_terrain_update", ADDRESS, ADDRESS)
private val FREE = NativeLibrary.function("ma_terrain_free", ADDRESS)

/**
 * What a route search asks about these blocks, gone once [arena] closes.
 *
 * @agent claude-opus-5-6
 */
internal fun SharedSnapshot.toTerrain(
    arena: Arena,
    canOpenDoors: Boolean = false,
    canSprint: Boolean = false,
    rules: BlockUseRules = registry.rules,
): MemorySegment = toNative().use { region ->
    create(arena, FREE) { out ->
        NEW.invoke(region.segment, rules.segment, byte(canOpenDoors), byte(canSprint), out)
    }
}

/**
 * Makes [terrain] answer for these blocks, which costs only what changed.
 *
 * @agent claude-opus-5-6
 */
internal fun SharedSnapshot.updateTerrain(terrain: MemorySegment) {
    toNative().use { region -> NativeLibrary.check(UPDATE.invoke(terrain, region.segment) as Int) }
}
