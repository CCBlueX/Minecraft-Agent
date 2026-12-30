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

package net.ccbluex.agent.skills.stronghold

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.math.Vec3
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * One horizontal bearing observed from a thrown eye of ender starting at ([originX], [originZ]) along unit direction
 * ([dirX], [dirZ]).
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class EyeThrow(
    public val originX: Double,
    public val originZ: Double,
    public val dirX: Double,
    public val dirZ: Double,
    public val weight: Double = 1.0,
) {

    public companion object {
        private const val MIN_HORIZONTAL_DISPLACEMENT = 0.5
        private const val OVERHEAD_HORIZONTAL_LIMIT = 3.0
        private const val OVERHEAD_DROP_LIMIT = -0.5
        private const val FAST_OVERHEAD_HORIZONTAL_LIMIT = 0.8
        private const val FAST_OVERHEAD_DROP_LIMIT = -0.25

        /**
         * Builds a bearing from two positions along an eye's flight; null when the eye moved almost purely vertically.
         */
        @JvmStatic
        @JvmOverloads
        public fun fromPositions(start: Vec3, end: Vec3, weight: Double = 1.0): EyeThrow? {
            val dx = end.x - start.x
            val dz = end.z - start.z
            val length = hypot(dx, dz)
            if (length < MIN_HORIZONTAL_DISPLACEMENT) return null
            return EyeThrow(start.x, start.z, dx / length, dz / length, weight)
        }

        /**
         * Fits a high-precision horizontal bearing from multiple position [samples] along an eye's early flight using
         * 2D total-least-squares (principal axis) regression; null when horizontal travel is below threshold.
         */
        @JvmStatic
        @JvmOverloads
        public fun fromSamples(samples: List<Vec3>, weight: Double = 1.0): EyeThrow? {
            if (samples.size < 2) return null
            val first = samples.first()
            val last = samples.last()
            val netDx = last.x - first.x
            val netDz = last.z - first.z
            if (hypot(netDx, netDz) < MIN_HORIZONTAL_DISPLACEMENT) return null
            val meanX = samples.sumOf { it.x } / samples.size
            val meanZ = samples.sumOf { it.z } / samples.size
            var sxx = 0.0
            var szz = 0.0
            var sxz = 0.0
            for (p in samples) {
                val dx = p.x - meanX
                val dz = p.z - meanZ
                sxx += dx * dx
                szz += dz * dz
                sxz += dx * dz
            }
            val angle = 0.5 * atan2(2.0 * sxz, sxx - szz)
            var ux = cos(angle)
            var uz = sin(angle)
            if (ux * netDx + uz * netDz < 0.0) {
                ux = -ux
                uz = -uz
            }
            return EyeThrow(meanX, meanZ, ux, uz, weight)
        }

        /**
         * Measures the RMS angular scatter in degrees of [samples] around their fitted horizontal bearing, clamped
         * into a practical sub-pixel sigma range (`0.0007..1.0` degrees) for single-eye Bayesian triangulation.
         */
        @JvmStatic
        public fun angularScatterDegrees(samples: List<Vec3>): Double {
            val bearing = fromSamples(samples) ?: return 1.0
            val span = hypot(samples.last().x - samples.first().x, samples.last().z - samples.first().z)
                .coerceAtLeast(MIN_HORIZONTAL_DISPLACEMENT)
            val meanSqPerp = samples.sumOf { p ->
                val perp = -bearing.dirZ * (p.x - bearing.originX) + bearing.dirX * (p.z - bearing.originZ)
                perp * perp
            } / samples.size
            val sigmaDeg = Math.toDegrees(sqrt(meanSqPerp) / span)
            return sigmaDeg.coerceIn(0.0007, 1.0)
        }

        /**
         * Builds a bearing from a throw origin and Minecraft horizontal yaw [yRot] in degrees (0 south, -90 east).
         */
        @JvmStatic
        @JvmOverloads
        public fun fromYaw(originX: Double, originZ: Double, yRot: Float, weight: Double = 1.0): EyeThrow {
            val rad = Math.toRadians(yRot.toDouble())
            return EyeThrow(originX, originZ, -sin(rad), cos(rad), weight)
        }

        /**
         * Whether the eye's flight from [start] to [end] plunged into the ground directly over the stronghold.
         */
        @JvmStatic
        public fun isOverhead(start: Vec3, end: Vec3): Boolean {
            val horizontal = hypot(end.x - start.x, end.z - start.z)
            return horizontal < OVERHEAD_HORIZONTAL_LIMIT || end.y - start.y < OVERHEAD_DROP_LIMIT
        }

        /**
         * Whether an early flight window [samples] (ticks 4..16) shows the eye plunging downward over the stronghold.
         */
        @JvmStatic
        public fun isOverheadFlight(samples: List<Vec3>): Boolean {
            if (samples.size < 2) return false
            val first = samples.first()
            val last = samples.last()
            val horizontal = hypot(last.x - first.x, last.z - first.z)
            return horizontal < FAST_OVERHEAD_HORIZONTAL_LIMIT || last.y - first.y < FAST_OVERHEAD_DROP_LIMIT
        }
    }
}

/**
 * Triangulated stronghold position, chunk coordinates, starter staircase target (`chunk * 16 + 4`), matching nether
 * travel coordinates, and estimated uncertainty radius in blocks.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class StrongholdEstimate(
    public val x: Double,
    public val z: Double,
    public val chunkX: Int,
    public val chunkZ: Int,
    public val errorRadius: Double,
    public val parallaxDegrees: Double,
    public val throwsUsed: Int,
) {

    public val staircaseX: Int get() = (chunkX shl 4) + 4
    public val staircaseZ: Int get() = (chunkZ shl 4) + 4
    public val netherX: Int get() = Mth.floor(x / 8.0)
    public val netherZ: Int get() = Mth.floor(z / 8.0)
    public val isConverged: Boolean get() = errorRadius <= CONVERGED_RADIUS

    /**
     * Block position of the starter staircase at height [y].
     */
    public fun targetPos(y: Int): BlockPos = BlockPos(staircaseX, y, staircaseZ)

    private companion object {
        const val CONVERGED_RADIUS = 32.0
    }
}

/**
 * Two-throw ray intersection, multi-throw weighted least-squares triangulation, and Bayesian stronghold ring-prior
 * inference for locating strongholds with minimal eyes of ender.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public object StrongholdTriangulation {

    private const val MIN_DET = 1.0E-9
    private const val DEFAULT_MIN_PARALLAX_DEGREES = 1.5
    private const val DEFAULT_ANGULAR_SIGMA_DEGREES = 0.02
    private const val MAX_RANGE = 30000.0

    /**
     * All eight Java Edition stronghold rings (128 strongholds total; first ring 1280..2816 blocks).
     */
    @JvmField
    public val RINGS: List<StrongholdRing> = StrongholdRingPrior.rings

    /**
     * The stronghold ring containing radial distance [radius] from world origin, or null between rings.
     */
    @JvmStatic
    public fun ringForRadius(radius: Double): StrongholdRing? = StrongholdRingPrior.ringForRadius(radius)

    /**
     * Prior probability density at Overworld coordinates ([x], [z]) from the eight concentric stronghold rings.
     */
    @JvmStatic
    public fun ringPriorDensity(x: Double, z: Double): Double = StrongholdRingPrior.ringPriorDensity(x, z)

    /**
     * Intersects [throws] by weighted least squares to estimate the stronghold coordinates. Returns null when fewer
     * than two throws are supplied, the parallax angle is below [minParallaxDegrees], or the intersection lies behind
     * any throw.
     */
    @JvmStatic
    @JvmOverloads
    public fun estimate(
        throws: List<EyeThrow>,
        minParallaxDegrees: Double = DEFAULT_MIN_PARALLAX_DEGREES,
        angularSigmaDegrees: Double = DEFAULT_ANGULAR_SIGMA_DEGREES,
    ): StrongholdEstimate? {
        if (throws.size < 2) return null
        val parallax = maxParallaxDegrees(throws)
        if (parallax < minParallaxDegrees) return null
        val (x, z) = leastSquaresIntersection(throws) ?: return null
        if (!isInFrontOfAll(throws, x, z)) return null
        val maxDistance = throws.maxOf { hypot(x - it.originX, z - it.originZ) }
        if (maxDistance > MAX_RANGE) return null
        val error = estimateError(throws, x, z, maxDistance, parallax, angularSigmaDegrees)
        return StrongholdEstimate(x, z, Mth.floor(x / 16.0), Mth.floor(z / 16.0), error, parallax, throws.size)
    }

    /**
     * Narrows a single [first] eye throw using the concentric stronghold ring prior and nearest-stronghold distance
     * weighting, returning a ring-calibrated initial estimate before walking perpendicular for a second throw.
     */
    @JvmStatic
    public fun estimateFromSingleThrow(first: EyeThrow): StrongholdEstimate? =
        StrongholdRingPrior.estimateFromSingleThrow(first)

    /**
     * Evaluates a sub-pixel single-eye Bayesian posterior over every chunk `(4, 4)` starter staircase inside the eight
     * concentric stronghold rings along [first]; sets [SingleEyePosterior.isConfident] when the top chunk exceeds
     * [minConfidence] and Shannon entropy stays at or below [maxEntropyBits].
     */
    @JvmStatic
    @JvmOverloads
    public fun estimateSingleEyePosterior(
        first: EyeThrow,
        angularSigmaDegrees: Double = 0.0007,
        minConfidence: Double = 0.72,
        maxEntropyBits: Double = 1.15,
    ): SingleEyePosterior? = StrongholdRingPrior.estimateSingleEyePosterior(
        first, angularSigmaDegrees, minConfidence, maxEntropyBits,
    )

    /**
     * Bayesian posterior stronghold estimate combining the ring prior with [throws]: narrows a single throw along the
     * stronghold rings, keeps exact WLS coordinates when two or more throws are crisp, and snaps noisy multi-throw
     * intersections to the highest-posterior stronghold chunk when certainty reaches threshold.
     */
    @JvmStatic
    @JvmOverloads
    public fun estimateBayesian(
        throws: List<EyeThrow>,
        minParallaxDegrees: Double = DEFAULT_MIN_PARALLAX_DEGREES,
        angularSigmaDegrees: Double = DEFAULT_ANGULAR_SIGMA_DEGREES,
    ): StrongholdEstimate? {
        if (throws.isEmpty()) return null
        if (throws.size == 1) return StrongholdRingPrior.estimateFromSingleThrow(throws.first())
        val wls = estimate(throws, minParallaxDegrees, angularSigmaDegrees) ?: return null
        return StrongholdRingPrior.snapWithPosterior(throws, wls, angularSigmaDegrees)
    }

    /**
     * Ranks candidate stronghold chunks around [throws] by combining the concentric ring prior with Gaussian angular
     * likelihood across every throw.
     */
    @JvmStatic
    @JvmOverloads
    public fun bayesianCandidates(
        throws: List<EyeThrow>,
        angularSigmaDegrees: Double = 0.08,
        maxResults: Int = 5,
    ): List<StrongholdCandidate> {
        if (throws.size < 2) return emptyList()
        val (x, z) = leastSquaresIntersection(throws) ?: return emptyList()
        return StrongholdRingPrior.bayesianCandidates(throws, x, z, angularSigmaDegrees, maxResults)
    }

    /**
     * Optimal perpendicular sprint distance for the second throw based on the single-throw ring-prior distance
     * estimate, guaranteeing [targetParallaxDegrees] without walking farther than necessary.
     */
    @JvmStatic
    @JvmOverloads
    public fun optimalSecondThrowOffset(
        first: EyeThrow,
        targetParallaxDegrees: Double = 2.0,
        minOffset: Double = 24.0,
        maxOffset: Double = 64.0,
    ): Double = StrongholdRingPrior.optimalSecondThrowOffset(first, targetParallaxDegrees, minOffset, maxOffset)

    /**
     * Optimal position for a second eye throw: [offsetDistance] blocks perpendicular to [first]'s ray, maximising the
     * parallax angle for the distance walked.
     */
    @JvmStatic
    @JvmOverloads
    public fun secondThrowTarget(
        first: EyeThrow,
        y: Double,
        offsetDistance: Double = 48.0,
        turnRight: Boolean = true,
    ): Vec3 {
        val sign = if (turnRight) 1.0 else -1.0
        val targetX = first.originX - first.dirZ * sign * offsetDistance
        val targetZ = first.originZ + first.dirX * sign * offsetDistance
        return Vec3(targetX, y, targetZ)
    }

    /**
     * Both perpendicular candidate targets (right and left of [first]'s ray) at [offsetDistance].
     */
    @JvmStatic
    @JvmOverloads
    public fun secondThrowCandidates(first: EyeThrow, y: Double, offsetDistance: Double = 48.0): List<Vec3> = listOf(
        secondThrowTarget(first, y, offsetDistance, turnRight = true),
        secondThrowTarget(first, y, offsetDistance, turnRight = false),
    )

    private fun leastSquaresIntersection(throws: List<EyeThrow>): Pair<Double, Double>? {
        var a00 = 0.0
        var a01 = 0.0
        var a11 = 0.0
        var b0 = 0.0
        var b1 = 0.0
        for (eye in throws) {
            val nx = -eye.dirZ
            val nz = eye.dirX
            val w = eye.weight
            val rhs = nx * eye.originX + nz * eye.originZ
            a00 += w * nx * nx
            a01 += w * nx * nz
            a11 += w * nz * nz
            b0 += w * nx * rhs
            b1 += w * nz * rhs
        }
        val det = a00 * a11 - a01 * a01
        if (det <= MIN_DET) return null
        return ((a11 * b0 - a01 * b1) / det) to ((-a01 * b0 + a00 * b1) / det)
    }

    private fun maxParallaxDegrees(throws: List<EyeThrow>): Double {
        var best = 0.0
        for (i in throws.indices) {
            for (j in i + 1 until throws.size) {
                val dot = (throws[i].dirX * throws[j].dirX + throws[i].dirZ * throws[j].dirZ).coerceIn(-1.0, 1.0)
                val angle = Math.toDegrees(acos(dot))
                val acute = if (angle > 90.0) 180.0 - angle else angle
                if (acute > best) best = acute
            }
        }
        return best
    }

    private fun isInFrontOfAll(throws: List<EyeThrow>, x: Double, z: Double): Boolean = throws.all { eye ->
        (x - eye.originX) * eye.dirX + (z - eye.originZ) * eye.dirZ > 0.0
    }

    private fun estimateError(
        throws: List<EyeThrow>,
        x: Double,
        z: Double,
        maxDistance: Double,
        parallaxDegrees: Double,
        angularSigmaDegrees: Double,
    ): Double {
        val sinParallax = sin(Math.toRadians(parallaxDegrees)).coerceAtLeast(1.0E-4)
        val angularError = maxDistance * sin(Math.toRadians(angularSigmaDegrees)) / sinParallax
        val meanSqResidual = throws.sumOf { eye ->
            val perp = -eye.dirZ * (x - eye.originX) + eye.dirX * (z - eye.originZ)
            perp * perp
        } / throws.size
        return max(angularError, sqrt(meanSqResidual))
    }
}
