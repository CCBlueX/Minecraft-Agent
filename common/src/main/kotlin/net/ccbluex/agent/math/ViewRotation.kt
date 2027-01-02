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

package net.ccbluex.agent.math

import kotlin.math.atan2

/**
 * A view direction in degrees, as Entity.yRot ([yRot]) and Entity.xRot ([xRot]) hold it.
 *
 * From LiquidBounce: [Rotation.kt](https://github.com/CCBlueX/LiquidBounce/blob/fcbd131fe5a86aa31cb999a75abf563b4c35bf7e/src/main/kotlin/net/ccbluex/liquidbounce/utils/aiming/data/Rotation.kt#L70-L71)
 *
 * @agent claude-opus-5-5
 * @agent claude-sonnet-5-5
 */
public data class ViewRotation(public val yRot: Float, public val xRot: Float) {

    /**
     * The unit vector this rotation looks along, as the server's pick has it: `Entity.calculateViewVector` of the
     * angles wrapped as a movement packet stores them. Another formula rounds differently and can hit the other face
     * where a look grazes an edge.
     */
    public val viewVector: Vec3
        get() {
            val x = Mth.wrapDegrees(xRot) * Mth.DEG_TO_RAD
            val y = -Mth.wrapDegrees(yRot) * Mth.DEG_TO_RAD
            val xCos = Mth.cos(x.toDouble())
            return Vec3(
                (Mth.sin(y.toDouble()) * xCos).toDouble(),
                (-Mth.sin(x.toDouble())).toDouble(),
                (Mth.cos(y.toDouble()) * xCos).toDouble(),
            )
        }

    /**
     * The angle to the way [other] looks, in degrees.
     *
     * From LiquidBounce: [Rotation.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/utils/aiming/data/Rotation.kt#L120-L128)
     */
    internal fun degreesTo(other: ViewRotation): Double = Math.toDegrees(viewVector.angleTo(other.viewVector))

    public companion object {
        @JvmField
        public val ZERO: ViewRotation = ViewRotation(0f, 0f)

        /**
         * The rotation that looks along [vector], both angles wrapped to -180 to 180.
         */
        @JvmStatic
        public fun fromVector(vector: Vec3): ViewRotation {
            val horizontal = Mth.length(vector.x, vector.z)
            val yRot = atan2(vector.z, vector.x).toDegrees().toFloat() - 90f
            val xRot = -atan2(vector.y, horizontal).toDegrees().toFloat()
            return ViewRotation(Mth.wrapDegrees(yRot), Mth.wrapDegrees(xRot))
        }
    }
}
