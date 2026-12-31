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

package net.ccbluex.agent.prediction

import net.ccbluex.agent.math.Vec3

/**
 * How a player moves now and moved lately, all a [PlayerPrediction] goes by.
 *
 * From LiquidBounce: [AutoBowMotionHistory.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowMotionHistory.kt#L111-L130)
 */
internal class Kinematics(
    val sample: Sample,
    val velocity: Velocity,

    /**
     * Degrees the view turns a tick.
     */
    val turnRate: Double,

    /**
     * Degrees the view turned in the last four ticks.
     */
    val recentTurn: Double,
    val habits: Habits,

    /**
     * Building its way: a block was placed close by, or it sneaks with one in its hand.
     */
    val isBuilding: Boolean,
    val nearestOther: OtherPlayer?,
) {
    val pos: Vec3 get() = sample.pos

    val nearestOtherDistance: Double get() = nearestOther?.distance ?: 99.0

    val isOtherClose: Boolean get() = nearestOtherDistance < 5.5

    val isHurt: Boolean get() = sample.hurtTime >= 7
}

/**
 * The player closest to another one that is neither in its team nor the one aiming at it.
 *
 * From LiquidBounce: [AutoBowMotionHistory.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowMotionHistory.kt#L67-L72)
 */
internal class OtherPlayer(val pos: Vec3, val distance: Double, val velocity: Vec3)

/**
 * How a player moved over the last seconds, and so likely goes on.
 *
 * From LiquidBounce: [AutoBowMotionHistory.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowMotionHistory.kt#L74-L109)
 */
@Suppress("LongParameterList")
internal class Habits(
    /**
     * How long it has been watched.
     */
    val ticks: Int,

    /**
     * Over the last ten ticks, [Vec3.y] its climb.
     */
    val averageVelocity: Vec3,

    /**
     * The middle of where it was in the last 24 ticks, without a height.
     */
    val center: Vec3,

    /**
     * The radius of the area it stayed in for the last 40 ticks.
     */
    val confinement: Double,

    /**
     * The share of the last 40 ticks it was in the air.
     */
    val airShare: Double,

    /**
     * How far it got in the last ten ticks for the way it went, at most 1.
     */
    val straightness: Double,
    val persistence: Persistence,
    val jumps: Int,
    val reversals: Int,
    val stillTicks: Int,

    /**
     * Blocks between its height now and four ticks ago.
     */
    val recentRise: Double,
)
