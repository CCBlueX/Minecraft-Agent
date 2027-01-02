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
import net.ccbluex.agent.simulation.PlayerMotion.Companion.HALF_WIDTH
import net.ccbluex.agent.simulation.Shot
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.world.entity.Player

/**
 * An arrow that leaves [eye] in [world], by a bow drawn to the end unless its [speed] says otherwise.
 */
internal fun launch(
    world: TestWorld = TestWorld.flat(),
    eye: Vec3 = Vec3(0.5, 2.62, 0.5),
    speed: Double = 3.0,
    movement: Vec3 = Vec3.ZERO,
    shot: Shot = Shot(speed),
): Launch {
    val shooter = TestLevel(world).player(TestWorld.feet(0, 1, 0)).toAgent()
    val level = shooter.level()
    return Launch(level, shooter, eye, source = eye.subtract(0.0, 0.1, 0.0), shot, level.mechanics, movement)
}

/**
 * Who moves like this in [world], for an arrow that leaves [lead] ticks later.
 *
 * @agent claude-opus-5-6
 */
internal fun Movement.target(world: TestWorld, height: Double = 1.8, lead: Double = 0.0) =
    AimTarget(pos, height, HALF_WIDTH, lead, prediction(world))

/**
 * This for a player in [world] at [pos] now, weighed against its own prediction by [ownTrust].
 */
internal fun Mixture.anchored(
    pos: Vec3 = origin,
    world: TestWorld = TestWorld.flat(),
    ownTrust: Double = 0.5,
    isAtRest: Boolean = false,
    player: Player = TestLevel(world).player(pos).toAgent(),
) = AnchoredMixture(this, player.level(), player, pos, ownTrust, isAtRest)
