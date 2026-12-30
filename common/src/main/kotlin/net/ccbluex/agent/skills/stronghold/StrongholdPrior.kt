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
import net.ccbluex.agent.math.Mth
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * One concentric Java Edition stronghold generation ring spanning [minRadius]..[maxRadius] blocks with [count]
 * strongholds.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class StrongholdRing(
    public val index: Int,
    public val minRadius: Int,
    public val maxRadius: Int,
    public val count: Int,
) {
    /**
     * Spatial prior density of strongholds per square block inside this ring.
     */
    public val areaDensity: Double
        get() = count.toDouble() / (PI * (maxRadius.toDouble() * maxRadius - minRadius.toDouble() * minRadius))
}

/**
 * Ranked candidate stronghold chunk ([chunkX], [chunkZ]) with normalized Bayesian posterior [probability].
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class StrongholdCandidate(
    public val chunkX: Int,
    public val chunkZ: Int,
    public val probability: Double,
) {
    public val staircaseX: Int get() = (chunkX shl 4) + 4
    public val staircaseZ: Int get() = (chunkZ shl 4) + 4
}

/**
 * Single-eye sub-pixel ring posterior combining a single [EyeThrow] with Java Edition's eight concentric stronghold
 * rings: holds the snapped starter-staircase [estimate], highest-posterior [topCandidate], ranked [candidates],
 * Shannon [entropyBits], and whether posterior confidence is high enough ([isConfident]) to skip a second throw.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class SingleEyePosterior(
    public val estimate: StrongholdEstimate,
    public val topCandidate: StrongholdCandidate,
    public val candidates: List<StrongholdCandidate>,
    public val entropyBits: Double,
    public val isConfident: Boolean,
)

/**
 * Concentric Java Edition stronghold ring prior and Bayesian chunk-posterior calculations backing
 * [StrongholdTriangulation].
 *
 * @agent gemini-4-neon
 */
@OptIn(ExperimentalAgentApi::class)
internal object StrongholdRingPrior {

    private const val OFF_RING_FLOOR = 1.0E-11
    private const val NEAREST_DECAY_SCALE = 3200.0
    private const val BAYESIAN_SNAP_CERTAINTY = 0.55
    private const val SINGLE_EYE_STEP = 8.0
    private const val SINGLE_EYE_MAX_T = 6500.0
    private const val LN2 = 0.6931471805599453

    val rings: List<StrongholdRing> = listOf(3, 6, 10, 15, 21, 28, 36, 9).mapIndexed { i, count ->
        StrongholdRing(index = i + 1, minRadius = 1280 + i * 3072, maxRadius = 2816 + i * 3072, count = count)
    }

    fun ringForRadius(radius: Double): StrongholdRing? =
        rings.firstOrNull { radius >= it.minRadius && radius <= it.maxRadius }

    fun ringPriorDensity(x: Double, z: Double): Double =
        ringForRadius(hypot(x, z))?.areaDensity ?: OFF_RING_FLOOR

    fun estimateFromSingleThrow(first: EyeThrow): StrongholdEstimate? {
        val ringSums = HashMap<Int, DoubleArray>()
        var t = 64.0
        while (t <= 25000.0) {
            val px = first.originX + first.dirX * t
            val pz = first.originZ + first.dirZ * t
            val ring = ringForRadius(hypot(px, pz))
            if (ring != null) {
                val w = ring.areaDensity * exp(-t / NEAREST_DECAY_SCALE)
                val acc = ringSums.computeIfAbsent(ring.index) { DoubleArray(3) }
                acc[0] += w
                acc[1] += w * t
                acc[2] += w * t * t
            }
            t += 16.0
        }
        val best = ringSums.values.maxByOrNull { it[0] } ?: return null
        if (best[0] <= 0.0) return null
        val meanT = best[1] / best[0]
        val variance = (best[2] / best[0] - meanT * meanT).coerceAtLeast(0.0)
        val estX = first.originX + first.dirX * meanT
        val estZ = first.originZ + first.dirZ * meanT
        return StrongholdEstimate(
            x = estX,
            z = estZ,
            chunkX = Mth.floor(estX / 16.0),
            chunkZ = Mth.floor(estZ / 16.0),
            errorRadius = sqrt(variance).coerceAtLeast(64.0),
            parallaxDegrees = 0.0,
            throwsUsed = 1,
        )
    }

    fun estimateSingleEyePosterior(
        first: EyeThrow,
        angularSigmaDegrees: Double,
        minConfidence: Double,
        maxEntropyBits: Double,
        maxResults: Int = 5,
    ): SingleEyePosterior? {
        val chunks = singleEyeRayChunks(first)
        if (chunks.isEmpty()) return null
        val sigmaRad = Math.toRadians(angularSigmaDegrees.coerceIn(0.0005, 1.0))
        val scored = ArrayList<Pair<Pair<Int, Int>, Double>>(chunks.size)
        var total = 0.0
        for ((cx, cz) in chunks) {
            val w = scoreSingleEyeChunk(first, cx, cz, sigmaRad)
            if (w > 0.0) {
                scored += (cx to cz) to w
                total += w
            }
        }
        if (total <= 0.0) return null
        val ranked = scored.sortedByDescending { it.second }
        val entropyBits = computeEntropyBits(ranked, total)
        val candidates = ranked.take(maxResults).map { (c, w) -> StrongholdCandidate(c.first, c.second, w / total) }
        val top = candidates.first()
        val topZ = angularZScore(first, top.chunkX, top.chunkZ, sigmaRad)
        val confident = top.probability >= minConfidence && entropyBits <= maxEntropyBits && topZ <= 1.0
        val radialSpread = weightedRadialSpread(ranked, total, top.staircaseX.toDouble(), top.staircaseZ.toDouble())
        val error = if (confident) {
            (radialSpread * (1.0 - top.probability)).coerceIn(4.0, 24.0)
        } else {
            radialSpread.coerceAtLeast(64.0)
        }
        val estimate = StrongholdEstimate(
            x = top.staircaseX.toDouble(),
            z = top.staircaseZ.toDouble(),
            chunkX = top.chunkX,
            chunkZ = top.chunkZ,
            errorRadius = error,
            parallaxDegrees = 0.0,
            throwsUsed = 1,
        )
        return SingleEyePosterior(estimate, top, candidates, entropyBits, confident)
    }

    private fun angularZScore(first: EyeThrow, cx: Int, cz: Int, sigmaRad: Double): Double {
        val dx = (cx shl 4) + 4.0 - first.originX
        val dz = (cz shl 4) + 4.0 - first.originZ
        val dist = hypot(dx, dz).coerceAtLeast(1.0)
        val angleErr = ((dx * first.dirZ - dz * first.dirX) / dist).coerceIn(-1.0, 1.0)
        return abs(angleErr) / sigmaRad
    }

    fun snapWithPosterior(
        throws: List<EyeThrow>,
        wls: StrongholdEstimate,
        angularSigmaDegrees: Double,
    ): StrongholdEstimate {
        val inRing = ringForRadius(hypot(wls.x, wls.z)) != null
        if (inRing && wls.errorRadius <= 8.0) return wls
        val top = bayesianCandidates(throws, wls.x, wls.z, angularSigmaDegrees.coerceAtLeast(0.02), 1).firstOrNull()
            ?: return wls
        if (inRing && top.probability < BAYESIAN_SNAP_CERTAINTY) return wls
        return wls.copy(
            x = top.staircaseX.toDouble(),
            z = top.staircaseZ.toDouble(),
            chunkX = top.chunkX,
            chunkZ = top.chunkZ,
            errorRadius = wls.errorRadius * (1.0 - top.probability * 0.65),
        )
    }

    fun bayesianCandidates(
        throws: List<EyeThrow>,
        centerX: Double,
        centerZ: Double,
        angularSigmaDegrees: Double,
        maxResults: Int,
    ): List<StrongholdCandidate> {
        val chunks = candidateChunkGrid(throws, centerX, centerZ)
        val sigmaRad = Math.toRadians(angularSigmaDegrees.coerceAtLeast(0.01))
        val scored = ArrayList<Pair<Pair<Int, Int>, Double>>(chunks.size)
        var total = 0.0
        for ((cx, cz) in chunks) {
            val w = scoreChunkPosterior(throws, cx, cz, sigmaRad)
            if (w > 0.0) {
                scored += (cx to cz) to w
                total += w
            }
        }
        if (total <= 0.0) return emptyList()
        return scored.sortedByDescending { it.second }
            .take(maxResults)
            .map { (chunk, w) -> StrongholdCandidate(chunk.first, chunk.second, w / total) }
    }

    private fun singleEyeRayChunks(first: EyeThrow): Set<Pair<Int, Int>> {
        val chunks = LinkedHashSet<Pair<Int, Int>>()
        var t = 64.0
        while (t <= SINGLE_EYE_MAX_T) {
            val px = first.originX + first.dirX * t
            val pz = first.originZ + first.dirZ * t
            if (ringForRadius(hypot(px, pz)) != null) {
                addChunkPatch(chunks, Mth.floor(px / 16.0), Mth.floor(pz / 16.0), radius = 1)
            }
            t += SINGLE_EYE_STEP
        }
        return chunks
    }

    private fun scoreSingleEyeChunk(first: EyeThrow, cx: Int, cz: Int, sigmaRad: Double): Double {
        val sx = (cx shl 4) + 4.0
        val sz = (cz shl 4) + 4.0
        val ring = ringForRadius(hypot(sx, sz)) ?: return 0.0
        val dx = sx - first.originX
        val dz = sz - first.originZ
        val dist = hypot(dx, dz)
        if (dist < 64.0 || dx * first.dirX + dz * first.dirZ <= 0.0) return 0.0
        val angleErr = ((dx * first.dirZ - dz * first.dirX) / dist).coerceIn(-1.0, 1.0)
        val z = angleErr / sigmaRad
        if (z * z > 36.0) return 0.0
        val likelihood = exp(-0.5 * z * z)
        return ring.areaDensity * exp(-dist / NEAREST_DECAY_SCALE) * likelihood
    }

    private fun computeEntropyBits(ranked: List<Pair<Pair<Int, Int>, Double>>, total: Double): Double {
        var entropy = 0.0
        for ((_, w) in ranked) {
            val p = w / total
            if (p > 1.0E-12) entropy -= p * (ln(p) / LN2)
        }
        return entropy
    }

    private fun weightedRadialSpread(
        ranked: List<Pair<Pair<Int, Int>, Double>>,
        total: Double,
        refX: Double,
        refZ: Double,
    ): Double {
        var meanSq = 0.0
        for ((chunk, w) in ranked) {
            val sx = (chunk.first shl 4) + 4.0
            val sz = (chunk.second shl 4) + 4.0
            val d2 = (sx - refX) * (sx - refX) + (sz - refZ) * (sz - refZ)
            meanSq += (w / total) * d2
        }
        return sqrt(meanSq)
    }

    private fun candidateChunkGrid(
        throws: List<EyeThrow>,
        centerX: Double,
        centerZ: Double,
    ): Set<Pair<Int, Int>> {
        val chunks = LinkedHashSet<Pair<Int, Int>>()
        addChunkPatch(chunks, Mth.floor(centerX / 16.0), Mth.floor(centerZ / 16.0), radius = 6)
        if (ringForRadius(hypot(centerX, centerZ)) == null && throws.isNotEmpty()) {
            val first = throws.first()
            var t = 160.0
            while (t <= 6000.0) {
                val px = first.originX + first.dirX * t
                val pz = first.originZ + first.dirZ * t
                if (ringForRadius(hypot(px, pz)) != null) {
                    addChunkPatch(chunks, Mth.floor(px / 16.0), Mth.floor(pz / 16.0), radius = 2)
                }
                t += 64.0
            }
        }
        return chunks
    }

    private fun addChunkPatch(out: MutableSet<Pair<Int, Int>>, cx: Int, cz: Int, radius: Int) {
        for (x in (cx - radius)..(cx + radius)) {
            for (z in (cz - radius)..(cz + radius)) {
                out += x to z
            }
        }
    }

    fun optimalSecondThrowOffset(
        first: EyeThrow,
        targetParallaxDegrees: Double,
        minOffset: Double,
        maxOffset: Double,
    ): Double {
        val prior = estimateFromSingleThrow(first) ?: return 48.0
        val dist = hypot(prior.x - first.originX, prior.z - first.originZ)
        return (dist * tan(Math.toRadians(targetParallaxDegrees))).coerceIn(minOffset, maxOffset)
    }

    private fun scoreChunkPosterior(throws: List<EyeThrow>, cx: Int, cz: Int, sigmaRad: Double): Double {
        val sx = (cx shl 4) + 4.5
        val sz = (cz shl 4) + 4.5
        var logLikelihood = 0.0
        for (eye in throws) {
            val dx = sx - eye.originX
            val dz = sz - eye.originZ
            val dist = hypot(dx, dz)
            if (dist < 1.0 || dx * eye.dirX + dz * eye.dirZ <= 0.0) return 0.0
            val angleErr = ((dx * eye.dirZ - dz * eye.dirX) / dist).coerceIn(-1.0, 1.0)
            logLikelihood -= (angleErr * angleErr) / (2.0 * sigmaRad * sigmaRad) * eye.weight
        }
        return ringPriorDensity(sx, sz) * exp(logLikelihood.coerceAtLeast(-80.0))
    }
}
