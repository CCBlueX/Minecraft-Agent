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

package net.ccbluex.agent.simulation

import net.ccbluex.agent.natives.PlayerState
import net.ccbluex.agent.world.Mechanics
import java.lang.foreign.Arena
import java.lang.foreign.MemorySegment
import java.lang.foreign.ValueLayout.JAVA_BYTE
import java.lang.foreign.ValueLayout.JAVA_DOUBLE
import java.lang.foreign.ValueLayout.JAVA_FLOAT
import java.lang.foreign.ValueLayout.JAVA_INT
import kotlin.math.floor

/**
 * The attributes and effects a player moves by, as the game computes them; [walkingSpeed] is without sprinting.
 * [jumpBoost] is the power the effect adds to a jump, [levitation] the amplifier of that effect, [itemUse] the item in
 * use. [sprintWindow] is how many ticks a second press of the forward key has to start a sprint, 0 for never.
 * [airPerTick] is how much air a tick under water costs.
 * [mechanics] picks the game version's movement formula.
 *
 * From LiquidBounce: [PlayerMotion.kt](https://github.com/CCBlueX/LiquidBounce/blob/fcbd131fe5a86aa31cb999a75abf563b4c35bf7e/src/main/kotlin/net/ccbluex/liquidbounce/utils/entity/PlayerMotion.kt#L537-L567)
 *
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
public data class MotionTraits(
    public val walkingSpeed: Float = 0.1f,
    public val sprintingSpeed: Float = (walkingSpeed * (1.0 + 0.3f)).toFloat(),
    public val sneakingSpeed: Float = 0.3f,
    public val jumpStrength: Float = 0.42f,
    public val jumpBoost: Float = 0f,
    public val stepHeight: Float = 0.6f,
    public val gravity: Double = 0.08,
    public val safeFallDistance: Double = 3.0,
    public val fallDamageMultiplier: Double = 1.0,
    public val frictionModifier: Float = 1f,
    public val airDragModifier: Float = 1f,
    public val waterEfficiency: Float = 0f,
    public val movementEfficiency: Float = 0f,
    public val bounciness: Double = 0.0,
    public val scale: Float = 1f,
    public val submergedMiningSpeed: Float = 0.2f,
    public val airPerTick: Float = 1f,
    public val levitation: Int? = null,
    public val hasSlowFalling: Boolean = false,
    public val hasDolphinsGrace: Boolean = false,
    public val hasWeaving: Boolean = false,
    public val walksOnPowderSnow: Boolean = false,
    public val canSprint: Boolean = true,
    public val sprintWindow: Int = 7,
    public val itemUse: ItemUse? = null,
    public val mechanics: Mechanics = Mechanics.MODERN,
) {

    /**
     * How a player moves while it uses an item.
     *
     * @agent claude-opus-5-6
     */
    public data class ItemUse(public val speed: Float = 0.2f, public val canSprint: Boolean = false)

    /**
     * The upward motion of a jump from flat ground.
     */
    public val jumpPower: Double get() = (jumpStrength + jumpBoost).toDouble()

    /**
     * How high a jump from flat ground gets the feet.
     */
    public val jumpHeight: Double = rise(jumpPower)

    internal val airDrag: Float get() = modified(0.91f, airDragModifier)

    internal val verticalDrag: Float get() = modified(0.98f, airDragModifier)

    internal val resetsFall: Boolean get() = hasSlowFalling || levitation != null

    private val impulses by lazy(LazyThreadSafetyMode.PUBLICATION) {
        listOf(1f, sneakingSpeed).map { Impulses(itemUse?.speed ?: 1f, it) }
    }

    /**
     * How much slower a player gets that falls at [deltaY] every tick.
     *
     * @agent claude-opus-5-6
     */
    public fun effectiveGravity(deltaY: Double): Double =
        if (hasSlowFalling && deltaY <= 0.0) minOf(gravity, 0.01) else gravity

    /**
     * The speed after a tick in the air at [deltaY].
     *
     * @agent claude-opus-5-6
     */
    internal fun fall(deltaY: Double): Double = when (levitation) {
        null -> sink(deltaY)
        else -> (deltaY + (0.05 * (levitation + 1) - deltaY) * 0.2) * verticalDrag
    }

    /**
     * @agent claude-opus-5-6
     */
    private fun sink(deltaY: Double): Double = (deltaY - effectiveGravity(deltaY)) * verticalDrag

    /**
     * How high the feet get from moving up at [deltaY] until it is used up.
     *
     * @agent claude-opus-5-6
     */
    public fun rise(deltaY: Double): Double {
        var motion = deltaY
        var height = 0.0
        var ticks = 0
        while (motion > 0.0 && ticks++ < 200) {
            height += motion
            motion = sink(motion)
        }
        return height
    }

    /**
     * How fast a player walks out of a vanilla one.
     *
     * @agent claude-opus-5-6
     */
    internal val pace: Double get() = pace(walkingSpeed)

    /**
     * How much stronger than in vanilla a jump is.
     *
     * @agent claude-opus-5-6
     */
    internal val jumpShare: Double get() = jumpPower / DEFAULT.jumpPower

    /**
     * The highest step a player gets onto with a jump.
     *
     * @agent claude-opus-5-6
     */
    internal val maxRise: Double get() = 1.25 + (jumpHeight - DEFAULT.jumpHeight)

    /**
     * How many blocks a fall may be deep without hurting.
     *
     * @agent claude-opus-5-6
     */
    internal val safeFall: Int
        get() = if (fallDamageMultiplier > 0.0) floor(safeFallDistance).toInt().coerceIn(0, 1024) else 1024

    /**
     * How far above its feet a sneaking player has its eyes.
     *
     * @agent claude-opus-5-6
     */
    internal val sneakingEyeHeight: Double
        get() = if (mechanics == Mechanics.V1_8) 1.54 else (1.27f * scale).toDouble()

    internal fun impulses(isSlow: Boolean): Impulses = impulses[if (isSlow) 1 else 0]

    /**
     * How far a sprint jump gets at most, from middle to middle, to a block [rise] higher.
     */
    internal fun jumpReach(rise: Double): Double {
        val climb = rise - (jumpHeight - DEFAULT.jumpHeight)
        return when {
            climb > 0.0 -> 5.1
            climb > -1.0 -> 5.8
            else -> 5.8 - climb * 0.5
        }
    }

    /**
     * The friction of a block for a player of these traits.
     *
     * @agent claude-opus-5-6
     */
    internal fun friction(ofBlock: Float): Float = modified(ofBlock, frictionModifier)

    private fun modified(friction: Float, modifier: Float) = (1f - (1f - friction) * modifier).coerceIn(0f, 1f)

    internal fun write(arena: Arena): MemorySegment =
        arena.allocate(SIZE, PlayerState.ALIGNMENT).also(::write)

    /**
     * @agent claude-opus-5-6
     */
    internal fun write(to: MemorySegment) {
        doubleArrayOf(gravity, bounciness, safeFallDistance, fallDamageMultiplier)
            .forEachIndexed { index, value -> to.setAtIndex(JAVA_DOUBLE, index.toLong(), value) }
        floatArrayOf(
            walkingSpeed, sprintingSpeed, sneakingSpeed, jumpStrength, jumpBoost, stepHeight, frictionModifier,
            airDragModifier, waterEfficiency, movementEfficiency, scale, itemUse?.speed ?: 1f, submergedMiningSpeed,
            airPerTick,
        ).forEachIndexed { index, value -> to.set(JAVA_FLOAT, 32L + index * Float.SIZE_BYTES, value) }
        to.set(JAVA_INT, 88, levitation ?: 0)
        booleanArrayOf(
            levitation != null, hasSlowFalling, hasDolphinsGrace, hasWeaving, walksOnPowderSnow, canSprint,
        ).forEachIndexed { index, value -> to.set(JAVA_BYTE, 92L + index, if (value) 1 else 0) }
        to.set(JAVA_BYTE, 98, sprintWindow.toByte())
        to.set(JAVA_BYTE, 99, if (itemUse != null) 1 else 0)
        to.set(JAVA_BYTE, 100, if (itemUse?.canSprint == true) 1 else 0)
    }

    public companion object {
        internal const val SIZE = 104L

        @JvmField
        public val DEFAULT: MotionTraits = MotionTraits()

        /**
         * @agent claude-opus-5-6
         */
        internal fun pace(walkingSpeed: Float): Double =
            (walkingSpeed.toDouble() / DEFAULT.walkingSpeed).coerceAtLeast(0.05)
    }

}
