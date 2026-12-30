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
package net.ccbluex.agent.skills.shoot

import net.ccbluex.agent.math.Vec3

/**
 * Where a player goes next as something outside this library sees it, such as a neural network. All ways start where
 * the player was when that was asked, and their ticks count from then.
 */
public interface LearnedMotion {

    /**
     * Where the player was then, as the server had sent it.
     */
    public val origin: Vec3

    /**
     * Ticks since then.
     */
    public val age: Int

    /**
     * Ticks the server has not sent a new position of the player for.
     */
    public val packetAge: Int

    /**
     * The ways it may go.
     */
    public val ways: List<Way>

    /**
     * How far from [origin] it is after [ticks] when only one place is asked for.
     */
    public fun offsetAt(ticks: Double): Vec3

    /**
     * One way the player may go, as likely as its [weight] says; those of all ways add up to 1.
     */
    public interface Way {

        public val weight: Double

        /**
         * How far from [origin] the player is after [ticks] on this way.
         */
        public fun offsetAt(ticks: Double): Vec3

        /**
         * How far off from there it may be.
         */
        public fun spreadAt(ticks: Double): Spread
    }

    /**
     * A normal distribution: its deviation along each axis in blocks, and how much [x] and [z] go together, from -1 to
     * 1.
     */
    public class Spread(
        public val x: Double,
        public val y: Double,
        public val z: Double,
        public val correlation: Double,
    ) {
        /**
         * How far it spreads along the unit vector [direction], as a variance.
         *
         * From LiquidBounce: [AutoBowAiMixtureProjection.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowAiMixtureProjection.kt#L427-L443)
         */
        internal fun varianceAlong(direction: Vec3): Double {
            val alongX = direction.x * x.coerceAtLeast(0.05)
            val alongY = direction.y * y.coerceAtLeast(0.05)
            val alongZ = direction.z * z.coerceAtLeast(0.05)
            return alongX * alongX + alongY * alongY + alongZ * alongZ +
                2.0 * alongX * alongZ * correlation.coerceIn(-0.98, 0.98)
        }
    }
}
