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
import net.ccbluex.agent.math.gaussianShare
import net.ccbluex.agent.math.right
import kotlin.math.abs

/**
 * The plane an arrow flying along [direction] crosses at a player, where it hits or misses. It spans from [across],
 * which is level, to [up], which leans back as far as the arrow comes down.
 *
 * From LiquidBounce: [AutoBowPredictedPath.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowPredictedPath.kt#L30-L40), [AutoBowAiMixtureProjection.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowAiMixtureProjection.kt#L37-L43)
 */
internal class ImpactPlane(val direction: Vec3) {

    val across: Vec3 = direction.right()
    val up: Vec3 = across.cross(direction)

    /**
     * How level and how steep the arrow comes in, as the cosine and the sine of its angle.
     */
    val level: Double = direction.horizontalDistance()
    val steep: Double = abs(direction.y)
}

/**
 * A player as an arrow sees it: a box that reaches [halfWidth] and [halfHeight] from its middle, which may be off from
 * where it is expected by about [deviationAcross] and [deviationUp].
 */
internal class Silhouette(
    val halfWidth: Double,
    val halfHeight: Double,
    val deviationAcross: Double,
    val deviationUp: Double,
) {
    /**
     * How likely an arrow hits that arrives [across] and [up] from where the middle is expected.
     */
    fun hitChance(across: Double, up: Double): Double =
        gaussianShare(across, halfWidth, deviationAcross) * gaussianShare(up, halfHeight, deviationUp)
}
