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
import net.ccbluex.agent.simulation.MotionTraits
import java.lang.foreign.Arena
import java.lang.foreign.MemorySegment
import java.lang.foreign.ValueLayout.ADDRESS
import java.lang.foreign.ValueLayout.JAVA_BYTE
import java.lang.foreign.ValueLayout.JAVA_DOUBLE
import java.lang.foreign.ValueLayout.JAVA_FLOAT
import java.lang.foreign.ValueLayout.JAVA_INT

private val NEW = NativeLibrary.function(
    "ma_terrain_new", ADDRESS, ADDRESS, JAVA_BYTE, JAVA_BYTE, JAVA_FLOAT, JAVA_FLOAT, ADDRESS,
)
private val UPDATE = NativeLibrary.function("ma_terrain_update", ADDRESS, ADDRESS)
private val BUILD = NativeLibrary.function("ma_terrain_build", ADDRESS)
private val FREE = NativeLibrary.function("ma_terrain_free", ADDRESS)
private val IS_STRAIGHT_WALK_BLOCKED = NativeLibrary.critical(
    "ma_terrain_is_straight_walk_blocked", ADDRESS, ADDRESS, ADDRESS, JAVA_DOUBLE, JAVA_INT,
)

/**
 * What a route search for a player of [traits] asks about these blocks, gone once [arena] closes.
 *
 * @agent claude-opus-5-6
 */
internal fun SharedSnapshot.toTerrain(
    arena: Arena,
    traits: MotionTraits,
    canOpenDoors: Boolean = false,
    rules: BlockUseRules = registry.rules,
): MemorySegment = toNative().use { it.toTerrain(arena, traits, canOpenDoors, rules) }

/**
 * @agent claude-opus-5-6
 */
internal fun LevelRegion.toTerrain(
    arena: Arena,
    traits: MotionTraits,
    canOpenDoors: Boolean,
    rules: BlockUseRules,
): MemorySegment = create(arena, FREE) { out ->
    NEW.invoke(
        segment, rules.segment, byte(canOpenDoors), byte(traits.canSprint), traits.scale, traits.stepHeight, out,
    )
}

/**
 * Makes [terrain] answer for these blocks, which costs only what changed.
 *
 * @agent claude-opus-5-6
 */
internal fun SharedSnapshot.updateTerrain(terrain: MemorySegment) {
    toNative().use { it.updateTerrain(terrain) }
}

/**
 * @agent claude-opus-5-6
 */
internal fun LevelRegion.updateTerrain(terrain: MemorySegment) {
    NativeLibrary.check(UPDATE.invoke(terrain, segment) as Int)
}

/**
 * Works out all of [terrain] now, which the first look at each chunk does otherwise.
 *
 * @agent claude-opus-5-6
 */
internal fun buildTerrain(terrain: MemorySegment) {
    NativeLibrary.check(BUILD.invoke(terrain) as Int)
}

/**
 * Whether nobody walks straight from [from] to within [stopDistance] of [to] over these blocks, as far as they are
 * known.
 *
 * @agent claude-opus-5-6
 */
internal fun MemorySegment.isStraightWalkBlocked(from: Vec3, to: Vec3, stopDistance: Double, safeFall: Int): Boolean {
    val start = MemorySegment.ofArray(doubleArrayOf(from.x, from.y, from.z))
    val goal = MemorySegment.ofArray(doubleArrayOf(to.x, to.y, to.z))
    return NativeLibrary.check(IS_STRAIGHT_WALK_BLOCKED.invoke(this, start, goal, stopDistance, safeFall) as Int) != 0
}
