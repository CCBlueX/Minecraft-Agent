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

package net.ccbluex.agent.navigation

import net.ccbluex.agent.ExperimentalAgentApi

/**
 * One 20-TPS tick of movement and camera deltas mapped from a first-person Minecraft video.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class MovementStep(
    public val tick: Int,
    public val yawDelta: Float,
    public val pitchDelta: Float,
    public val forward: Int,
    public val strafe: Int,
    public val sprint: Boolean,
    public val jump: Boolean,
    public val sneak: Boolean = false,
    public val event: String = "",
)

/**
 * A sequence of tick-by-tick movement steps extracted from a Minecraft video (such as `movement.csv`
 * produced by `devtools movement extract`), ready to be replicated by [MovementReplicator].
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class MovementTrace(
    public val steps: List<MovementStep>,
    public val tps: Double = DEFAULT_TPS,
) {

    /**
     * Returns the sub-trace between [startTick] and [endTick] inclusive.
     */
    public fun slice(startTick: Int, endTick: Int): MovementTrace =
        MovementTrace(steps.filter { it.tick in startTick..endTick }, tps)

    public companion object {
        private const val DEFAULT_TPS = 20.0

        /**
         * Parses a `movement.csv` produced by `video2movement.py` into a [MovementTrace].
         */
        @JvmStatic
        public fun parseCsv(lines: Iterable<String>): MovementTrace {
            val nonBlank = lines.filter { it.isNotBlank() }
            if (nonBlank.size < 2) {
                return MovementTrace(emptyList())
            }
            val header = nonBlank.first().split(',').map { it.trim() }
            val idx = header.withIndex().associate { (i, name) -> name to i }
            val iTick = idx["tick"] ?: error("movement.csv missing 'tick' column")
            val iYawDelta = idx["yaw_delta_deg"] ?: error("movement.csv missing 'yaw_delta_deg' column")
            val iPitchDelta = idx["pitch_delta_deg"] ?: error("movement.csv missing 'pitch_delta_deg' column")
            val iForward = idx["forward"] ?: error("movement.csv missing 'forward' column")
            val iStrafe = idx["strafe"] ?: error("movement.csv missing 'strafe' column")
            val iSprint = idx["sprint"] ?: error("movement.csv missing 'sprint' column")
            val iJump = idx["jump"] ?: error("movement.csv missing 'jump' column")
            val iSneak = idx["sneak"]
            val iEvent = idx["event"]

            val steps = nonBlank.drop(1).mapNotNull { line ->
                val cols = line.split(',')
                val tick = cols.getOrNull(iTick)?.trim()?.toIntOrNull() ?: return@mapNotNull null
                val yawDelta = cols.getOrNull(iYawDelta)?.trim()?.toFloatOrNull() ?: 0f
                val pitchDelta = cols.getOrNull(iPitchDelta)?.trim()?.toFloatOrNull() ?: 0f
                val forward = cols.getOrNull(iForward)?.trim()?.toIntOrNull()?.coerceIn(-1, 1) ?: 0
                val strafe = cols.getOrNull(iStrafe)?.trim()?.toIntOrNull()?.coerceIn(-1, 1) ?: 0
                val sprint = parseBool(cols.getOrNull(iSprint))
                val jump = parseBool(cols.getOrNull(iJump))
                val sneak = iSneak?.let { parseBool(cols.getOrNull(it)) } ?: false
                val event = iEvent?.let { cols.getOrNull(it)?.trim() }.orEmpty()
                MovementStep(tick, yawDelta, pitchDelta, forward, strafe, sprint, jump, sneak, event)
            }
            return MovementTrace(steps)
        }

        private fun parseBool(raw: String?): Boolean =
            raw?.trim()?.equals("true", ignoreCase = true) == true || raw?.trim() == "1"
    }
}
