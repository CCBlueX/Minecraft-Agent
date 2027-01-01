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
import net.ccbluex.agent.math.Vec3
import java.lang.foreign.Arena
import java.lang.foreign.MemorySegment
import java.lang.foreign.ValueLayout.JAVA_BYTE
import java.lang.foreign.ValueLayout.JAVA_DOUBLE
import java.lang.foreign.ValueLayout.JAVA_INT
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

/**
 * The pose of a simulated player, in the library's order.
 *
 * @agent claude-opus-5-6
 */
@InternalAgentApi
public enum class NativePose { STANDING, CROUCHING, SWIMMING }

/**
 * What a simulated player is stuck in until its next move, in the library's order.
 *
 * @agent claude-opus-5-6
 */
@InternalAgentApi
public enum class NativeStuck { FREE, COBWEB, COBWEB_WEAVING, SWEET_BERRY_BUSH, POWDER_SNOW }

/**
 * Everything one tick of a simulated player hands to the next.
 *
 * @agent claude-opus-5-6
 */
@InternalAgentApi
public class NativePlayer internal constructor(internal val segment: MemorySegment) {

    public constructor() : this(Arena.ofAuto().allocate(SIZE, ALIGNMENT))

    public var pos: Vec3 by VectorAt(0)
    public var deltaMovement: Vec3 by VectorAt(24)

    public var fallDistance: Double
        get() = segment.get(JAVA_DOUBLE, 48)
        set(value) = segment.set(JAVA_DOUBLE, 48, value)

    /**
     * The block the player stands on.
     */
    public var support: BlockPos?
        get() = if (segment.get(JAVA_BYTE, 76).toInt() == 0) null else BlockPos(part(56), part(60), part(64))
        set(value) {
            segment.set(JAVA_BYTE, 76, if (value == null) 0 else 1)
            segment.set(JAVA_INT, 56, value?.x ?: 0)
            segment.set(JAVA_INT, 60, value?.y ?: 0)
            segment.set(JAVA_INT, 64, value?.z ?: 0)
        }

    public var jumpDelay: Int by NumberAt(77)

    public var pose: NativePose
        get() = NativePose.entries[segment.get(JAVA_BYTE, 79).toInt()]
        set(value) = segment.set(JAVA_BYTE, 79, value.ordinal.toByte())

    public var stuck: NativeStuck
        get() = NativeStuck.entries[segment.get(JAVA_BYTE, 80).toInt()]
        set(value) = segment.set(JAVA_BYTE, 80, value.ordinal.toByte())

    public var onGround: Boolean by FlagAt(81)
    public var onGroundWithoutBlocks: Boolean by FlagAt(82)
    public var horizontalCollision: Boolean by FlagAt(83)
    public var minorHorizontalCollision: Boolean by FlagAt(84)
    public var isSprinting: Boolean by FlagAt(85)
    public var isSwimming: Boolean by FlagAt(86)
    public var wasSneaking: Boolean by FlagAt(87)
    public var hadForward: Boolean by FlagAt(88)
    public var isEyeInWater: Boolean by FlagAt(89)
    public var isInPowderSnow: Boolean by FlagAt(90)

    private fun part(offset: Long): Int = segment.get(JAVA_INT, offset)

    private class VectorAt(private val offset: Long) : ReadWriteProperty<NativePlayer, Vec3> {
        override fun getValue(thisRef: NativePlayer, property: KProperty<*>): Vec3 = Vec3(
            thisRef.segment.get(JAVA_DOUBLE, offset),
            thisRef.segment.get(JAVA_DOUBLE, offset + 8),
            thisRef.segment.get(JAVA_DOUBLE, offset + 16),
        )

        override fun setValue(thisRef: NativePlayer, property: KProperty<*>, value: Vec3) {
            thisRef.segment.set(JAVA_DOUBLE, offset, value.x)
            thisRef.segment.set(JAVA_DOUBLE, offset + 8, value.y)
            thisRef.segment.set(JAVA_DOUBLE, offset + 16, value.z)
        }
    }

    private class NumberAt(private val offset: Long) : ReadWriteProperty<NativePlayer, Int> {
        override fun getValue(thisRef: NativePlayer, property: KProperty<*>): Int =
            thisRef.segment.get(JAVA_BYTE, offset).toInt()

        override fun setValue(thisRef: NativePlayer, property: KProperty<*>, value: Int) {
            thisRef.segment.set(JAVA_BYTE, offset, value.toByte())
        }
    }

    private class FlagAt(private val offset: Long) : ReadWriteProperty<NativePlayer, Boolean> {
        override fun getValue(thisRef: NativePlayer, property: KProperty<*>): Boolean =
            thisRef.segment.get(JAVA_BYTE, offset).toInt() != 0

        override fun setValue(thisRef: NativePlayer, property: KProperty<*>, value: Boolean) {
            thisRef.segment.set(JAVA_BYTE, offset, if (value) 1 else 0)
        }
    }

    internal companion object {
        const val SIZE = 96L
        const val ALIGNMENT = 8L
    }
}
