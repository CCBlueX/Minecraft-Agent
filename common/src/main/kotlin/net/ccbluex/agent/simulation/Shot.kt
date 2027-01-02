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

import net.ccbluex.agent.InternalAgentApi
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.world.Mechanics
import kotlin.math.pow

/**
 * How something shot or thrown flies: it leaves with [speed] in blocks a tick, keeps the share [drag] of its velocity
 * each tick and loses [gravity]. What [slowsFirst] does so before it moves, as thrown things do since 1.21.2.
 *
 * From LiquidBounce: [AutoBowArrowSolver.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowArrowSolver.kt#L211-L262), [AutoBowAiBallistics.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowAiBallistics.kt#L103-L112)
 *
 * @agent claude-opus-5-6
 * @agent gemini-4-neon
 */
public class Shot @JvmOverloads constructor(
    public val speed: Double,
    public val gravity: Double = 0.05000000074505806,
    public val drag: Double = 0.99,
    public val slowsFirst: Boolean = false,
) {

    init {
        require(speed.isFinite() && speed > 0.0) { "speed must be positive and finite, not $speed" }
        require(gravity.isFinite() && gravity >= 0.0) { "gravity must be non-negative and finite, not $gravity" }
        require(drag.isFinite() && drag > 0.0 && drag <= 1.0) { "drag must be in (0, 1], not $drag" }
    }

    internal fun slow(velocity: Vec3): Vec3 = Vec3(velocity.x * drag, velocity.y * drag - fall, velocity.z * drag)

    internal fun start(velocity: Vec3): Vec3 = if (slowsFirst) slow(velocity) else velocity

    /**
     * How far it gets in [ticks] for each block a tick it starts with.
     *
     * @agent gemini-4-neon
     */
    internal fun reach(ticks: Double): Double =
        if (drag == 1.0) ticks else (1.0 - drag.pow(ticks)) / (1.0 - drag)

    internal fun offsetAfter(ticks: Double, velocity: Vec3): Vec3 =
        start(velocity).scale(reach(ticks)).subtract(0.0, drop(ticks), 0.0)

    internal fun velocityAfter(ticks: Double, velocity: Vec3): Vec3 =
        start(velocity).scale(drag.pow(ticks)).subtract(0.0, fall * reach(ticks), 0.0)

    /**
     * The velocity to start with that brings it [offset] away in [ticks].
     */
    internal fun velocityFor(offset: Vec3, ticks: Double): Vec3 {
        val start = offset.add(0.0, drop(ticks), 0.0).scale(1.0 / reach(ticks))
        return if (slowsFirst) start.add(0.0, fall, 0.0).scale(1.0 / drag) else start
    }

    /**
     * What gravity takes of its velocity in the end of a tick.
     */
    private val fall: Double get() = if (slowsFirst) gravity * drag else gravity

    /**
     * @agent gemini-4-neon
     */
    private fun drop(ticks: Double): Double =
        if (drag == 1.0) 0.5 * fall * ticks * (ticks - 1.0) else fall * (ticks - reach(ticks)) / (1.0 - drag)

    public companion object {
        internal val ARROW = Shot(speed = 3.0)

        @JvmField
        public val CROSSBOW: Shot = Shot(speed = 3.15)

        private var bowPower: ((Int) -> Float)? = null
        private var pearlPower: Float? = null
        private var tridentPower: Float? = null
        private var windChargePower: Float? = null

        @InternalAgentApi
        public fun define(
            bowPower: (Int) -> Float,
            pearlPower: Float,
            tridentPower: Float?,
            windChargePower: Float?,
        ) {
            this.bowPower = bowPower
            this.pearlPower = pearlPower
            this.tridentPower = tridentPower
            this.windChargePower = windChargePower
        }

        @JvmStatic
        public fun trident(): Shot? = tridentPower?.let { Shot(speed = it.toDouble()) }

        @JvmStatic
        public fun pearl(mechanics: Mechanics): Shot {
            val speed = defined(pearlPower).toDouble()
            return Shot(speed, gravity = 0.03, slowsFirst = mechanics != Mechanics.V1_8)
        }

        internal fun windCharge(): Shot? =
            windChargePower?.let { Shot(speed = it.toDouble(), gravity = 0.0, drag = 1.0) }

        /**
         * A fishing hook that was cast. On 1.8 the drag of a tick slows the fall of that tick as well.
         *
         * @agent claude-opus-5-6
         */
        internal fun hook(mechanics: Mechanics): Shot = when (mechanics) {
            Mechanics.MODERN -> Shot(speed = 1.1, gravity = 0.03, drag = 0.92)
            Mechanics.V1_8 -> Shot(speed = 1.5, gravity = 0.04 * 0.92, drag = 0.92)
        }

        /**
         * An arrow of a bow that was drawn for [drawTicks], null when that is too short to shoot.
         */
        @JvmStatic
        public fun bow(drawTicks: Int): Shot? {
            val power = defined(bowPower)(drawTicks)
            return if (power < 0.1f) null else Shot(speed = power * 3.0)
        }

        private fun <T : Any> defined(power: T?): T =
            checkNotNull(power) { "shots have no power; no game adapter defined them" }
    }
}
