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
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.prediction.Mixture
import net.ccbluex.agent.prediction.Movement
import net.ccbluex.agent.prediction.PlayerPrediction
import net.ccbluex.agent.v26_3.toAgent
import net.ccbluex.agent.world.Mechanics

/**
 * Open ground whose top is at y 0, which is where a [Movement] starts.
 */
internal fun ground(maxZ: Int = 20) = TestWorld().fill(-20, -1, -20, 20, -1, maxZ)

/**
 * An arrow that leaves [eye] in [world], by a bow drawn to the end unless its [speed] says otherwise.
 */
internal fun launch(
    world: TestWorld = TestWorld.flat(),
    eye: Vec3 = Vec3(0.5, 2.62, 0.5),
    speed: Double = 3.0,
    movement: Vec3 = Vec3.ZERO,
): Launch {
    val shooter = TestLevel(world).player(TestWorld.feet(0, 1, 0)).toAgent()
    return Launch(shooter.level(), shooter, eye, source = eye.subtract(0.0, 0.1, 0.0), speed, movement)
}

/**
 * Where to aim at who moves like this in [world], for a shooter whose eyes are at [eye].
 */
internal fun Movement.aimPoints(world: TestWorld, eye: Vec3, mechanics: Mechanics = Mechanics.MODERN): AimPoints {
    val prediction = PlayerPrediction.of(TestLevel(world).toAgent(), null, kinematics(), eye)
    return AimPoints.of(prediction, height = 1.8, eye, mechanics)
}

/**
 * This for a player at [pos] now and an arrow that leaves at once, weighed against [own] by [ownTrust].
 */
internal fun Mixture.anchored(pos: Vec3 = origin, own: AimPoints? = null, ownTrust: Double = 0.5) = AnchoredMixture(
    mixture = this,
    pos = pos,
    height = 1.8,
    lead = 0.0,
    own = own?.let { OwnOdds(it, lead = 0.0) },
    ownTrust = ownTrust,
)
