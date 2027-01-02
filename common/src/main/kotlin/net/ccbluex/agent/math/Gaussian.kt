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

import kotlin.math.abs
import kotlin.math.exp

private const val INV_SQRT_2 = 0.7071067811865475
private const val INV_SQRT_2PI = 0.3989422804014327

/**
 * How much of a normal distribution with the deviation [sigma] lies within [halfExtent] of a point [delta] off its
 * middle.
 *
 * From LiquidBounce: [GaussianMath.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/utils/math/GaussianMath.kt#L27-L30)
 */
internal fun gaussianShare(delta: Double, halfExtent: Double, sigma: Double): Double {
    val scale = INV_SQRT_2 / maxOf(sigma, 1.0E-4)
    return 0.5 * (erf((delta + halfExtent) * scale) - erf((delta - halfExtent) * scale))
}

/**
 * How fast [gaussianShare] grows with [delta].
 *
 * From LiquidBounce: [AutoBowAiMixtureProjection.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowAiMixtureProjection.kt#L110-L138)
 */
internal fun gaussianSlope(delta: Double, halfExtent: Double, sigma: Double): Double =
    (density((delta + halfExtent) / sigma) - density((delta - halfExtent) / sigma)) / sigma

/**
 * How fast [gaussianSlope] falls with [delta].
 *
 * From LiquidBounce: [AutoBowAiMixtureProjection.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowAiMixtureProjection.kt#L110-L138)
 */
internal fun gaussianBend(delta: Double, halfExtent: Double, sigma: Double): Double {
    val high = (delta + halfExtent) / sigma
    val low = (delta - halfExtent) / sigma
    return (high * density(high) - low * density(low)) / (sigma * sigma)
}

private fun density(deviations: Double): Double = INV_SQRT_2PI * exp(-0.5 * deviations * deviations)

/**
 * The error function by Abramowitz and Stegun's approximation 7.1.26, off by less than 1.5e-7.
 *
 * From LiquidBounce: [GaussianMath.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/utils/math/GaussianMath.kt#L32-L38)
 */
private fun erf(x: Double): Double {
    val magnitude = abs(x)
    val t = 1.0 / (1.0 + 0.3275911 * magnitude)
    val poly = ((((1.061405429 * t - 1.453152027) * t + 1.421413741) * t - 0.284496736) * t + 0.254829592) * t
    val value = 1.0 - poly * exp(-magnitude * magnitude)
    return if (x >= 0.0) value else -value
}
