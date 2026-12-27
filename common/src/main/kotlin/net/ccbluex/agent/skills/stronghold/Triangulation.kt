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

    /**
     * Starter staircase X coordinate where eyes of ender point in modern Java Edition (`chunkX * 16 + 4`).
     */
    public val staircaseX: Int
        get() = (chunkX shl 4) + 4

    /**
     * Starter staircase Z coordinate where eyes of ender point in modern Java Edition (`chunkZ * 16 + 4`).
     */
    public val staircaseZ: Int
        get() = (chunkZ shl 4) + 4

    /**
     * Corresponding Nether X coordinate (`floor(x / 8)`) for fast Nether portal travel.
     */
    public val netherX: Int
        get() = Mth.floor(x / 8.0)

    /**
     * Corresponding Nether Z coordinate (`floor(z / 8)`) for fast Nether portal travel.
     */
    public val netherZ: Int
        get() = Mth.floor(z / 8.0)

    /**
     * Whether the estimated error radius is within two chunks, ready to travel and descend.
     */
    public val isConverged: Boolean
        get() = errorRadius <= CONVERGED_RADIUS

    /**
     * Block position of the starter staircase at height [y].
     */
    public fun targetPos(y: Int): BlockPos = BlockPos(staircaseX, y, staircaseZ)

    private companion object {
        const val CONVERGED_RADIUS = 32.0
    }
}

/**
 * Two-throw ray intersection and multi-throw weighted least-squares triangulation for finding strongholds with minimal
 * eyes of ender.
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
        val point = leastSquaresIntersection(throws) ?: return null
        val (x, z) = point
        if (!isInFrontOfAll(throws, x, z)) return null
        val maxDistance = throws.maxOf { hypot(x - it.originX, z - it.originZ) }
        if (maxDistance > MAX_RANGE) return null
        val error = estimateError(throws, x, z, maxDistance, parallax, angularSigmaDegrees)
        return StrongholdEstimate(
            x = x,
            z = z,
            chunkX = Mth.floor(x / 16.0),
            chunkZ = Mth.floor(z / 16.0),
            errorRadius = error,
            parallaxDegrees = parallax,
            throwsUsed = throws.size,
        )
    }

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
        val perpX = -first.dirZ * sign
        val perpZ = first.dirX * sign
        return Vec3(first.originX + perpX * offsetDistance, y, first.originZ + perpZ * offsetDistance)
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
        val x = (a11 * b0 - a01 * b1) / det
        val z = (-a01 * b0 + a00 * b1) / det
        return x to z
    }

    private fun maxParallaxDegrees(throws: List<EyeThrow>): Double {
        var best = 0.0
        for (i in throws.indices) {
            for (j in i + 1 until throws.size) {
                val a = throws[i]
                val b = throws[j]
                val dot = (a.dirX * b.dirX + a.dirZ * b.dirZ).coerceIn(-1.0, 1.0)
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
