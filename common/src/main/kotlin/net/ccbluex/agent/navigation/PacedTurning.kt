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

import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.math.ViewRotation
import kotlin.math.abs

/**
 * [share] of what is left a tick, at least [least] degrees and at most [most], [xRotMost] on the pitch. A
 * [LookPurpose.STEER] flick is not paced here unless it [easesFlicks].
 *
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
internal class PacedTurning(
    val most: Float,
    val xRotMost: Float,
    val share: Float,
    val least: Float,
    private val easesFlicks: Boolean,
) : Turning {

    override fun turn(from: ViewRotation, to: ViewRotation, purpose: LookPurpose): ViewRotation {
        if (purpose == LookPurpose.STEER && !easesFlicks) return to
        return ViewRotation(
            from.yRot + step(Mth.wrapDegrees(to.yRot - from.yRot), most),
            from.xRot + step(to.xRot - from.xRot, xRotMost),
        )
    }

    private fun step(left: Float, most: Float): Float {
        val size = abs(left)
        val step = (size * share).coerceIn(minOf(least, size, most), most)
        return if (left < 0f) -step else step
    }
}

/**
 * [turning], never more a tick than a person turns.
 *
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
internal class HumanTurning(private val turning: Turning) : Turning {

    override fun turn(from: ViewRotation, to: ViewRotation, purpose: LookPurpose): ViewRotation {
        val turned = turning.turn(from, to, purpose)
        val most = if (purpose == LookPurpose.STEER) Turning.FLICK_TURN else Turning.CALM_TURN
        return ViewRotation(
            from.yRot + Mth.wrapDegrees(turned.yRot - from.yRot).coerceIn(-most, most),
            from.xRot + (turned.xRot - from.xRot).coerceIn(-most, most),
        )
    }

    fun walkingPace(): PacedTurning {
        val pace = turning.walkingPace()
        return PacedTurning(
            most = minOf(pace.most, Turning.CALM_TURN),
            xRotMost = minOf(pace.xRotMost, Turning.CALM_TURN),
            share = pace.share,
            least = pace.least,
            easesFlicks = true,
        )
    }
}

/**
 * How this turns while walking, as far as it is known: of a turning of the host's own only that a hand makes it.
 *
 * @agent claude-opus-5-6
 */
internal fun Turning.walkingPace(): PacedTurning = when (this) {
    is PacedTurning -> this
    is HumanTurning -> walkingPace()
    Turning.instant() -> INSTANT_PACE
    else -> UNKNOWN_PACE
}

private val INSTANT_PACE = PacedTurning(180f, 180f, share = 1f, least = 0f, easesFlicks = true)
private val UNKNOWN_PACE =
    PacedTurning(Turning.CALM_TURN, Turning.CALM_TURN, share = 1f, least = 0f, easesFlicks = true)
