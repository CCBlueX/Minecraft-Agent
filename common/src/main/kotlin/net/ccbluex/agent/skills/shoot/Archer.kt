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

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.prediction.Mixture
import net.ccbluex.agent.prediction.Mode
import net.ccbluex.agent.prediction.PlayerPrediction
import net.ccbluex.agent.prediction.Tracks
import net.ccbluex.agent.simulation.SimulatedArrow
import net.ccbluex.agent.skills.AgentBody
import net.ccbluex.agent.skills.shoot.mixture.Modes
import net.ccbluex.agent.skills.shoot.mixture.Solver
import net.ccbluex.agent.world.entity.Player
import java.util.UUID

/**
 * Aims the bow of [body] at players and tells when to let go. Where a player is once the arrow gets there follows from
 * how it moved so far and from the blocks around it, so this has to see it on every [tick].
 */
public class Archer(private val body: AgentBody) {

    private val tracks = Tracks()
    private val modes = Mode.trust()
    private val sources = Modes.trust()
    private val gate = ShotGate()

    private val points = HashMap<UUID, AimPoints>()
    private var tick = 0

    /**
     * Looks at [players], the shooter and all who may be shot at or are close to them; once a tick, before anything
     * else is asked. Nobody else is aimed at without a [Mixture].
     */
    @JvmOverloads
    public fun tick(players: List<Player> = body.players()) {
        tick++
        points.clear()
        tracks.record(players, tick)
        modes.update(tracks, tick)
        sources.update(tracks, tick)
    }

    /**
     * Someone placed a block at [pos]: whoever is close by may be building its way.
     */
    public fun blockPlaced(pos: BlockPos) {
        tracks.blockPlaced(pos, tick)
    }

    /**
     * Forgets everything, for another level or a break.
     */
    public fun clear() {
        points.clear()
        tracks.clear()
        modes.clear()
        sources.clear()
        gate.clear()
    }

    /**
     * Where to expect the feet of [target] when something that leaves now gets there after [ticks]. Null while it
     * rides, glides or hovers, and before it was seen twice.
     */
    public fun positionIn(target: Player, ticks: Double): Vec3? {
        val points = points(target) ?: return null
        return points.positionAt(lead(points) + ticks)
    }

    /**
     * The view that brings an arrow to [target] when it leaves in [delay] ticks from a bow drawn for [drawTicks] by
     * then; 1 is for a view that is on its way to the server first. [mixture] is weighed against what this expects of
     * [target]. Null when the arrow does not get there, not with this [clearance], or when nothing is known about where
     * [target] goes.
     */
    @JvmOverloads
    public fun aim(
        target: Player,
        drawTicks: Int,
        delay: Int = 1,
        clearance: Clearance = Clearance.CLEAR,
        mixture: Mixture? = null,
    ): Aim? {
        remember(target, mixture)
        val solution = solve(target, drawTicks, delay, clearance, mixture) ?: return null
        if (delay == 1) {
            gate.expect(target.uuid, tick, ahead = 1, solution.rotation)
            solve(target, drawTicks, delay = 2, Clearance.ANY, mixture)?.let {
                gate.expect(target.uuid, tick, ahead = 2, it.rotation)
            }
        }
        return Aim(solution.rotation, solution.hitChance)
    }

    /**
     * Whether an arrow let go now, along the view the server knows, is worth it. That compares the last two [aim]s with
     * this moment, so aim on every tick. The bow is drawn for [drawTicks], [overdrawnTicks] of them more than wanted,
     * and each of those makes this less strict.
     */
    @JvmOverloads
    public fun shouldShoot(
        target: Player,
        drawTicks: Int,
        overdrawnTicks: Int,
        mixture: Mixture? = null,
    ): Boolean = shouldShoot(target, drawTicks, overdrawnTicks, mixture, body.sentRotation)

    /**
     * As above for an arrow along [view].
     */
    internal fun shouldShoot(
        target: Player,
        drawTicks: Int,
        overdrawnTicks: Int,
        mixture: Mixture?,
        view: ViewRotation,
    ): Boolean {
        val solution = solve(target, drawTicks, delay = 0, Clearance.ANY, mixture) ?: return false
        return gate.isOpen(
            target = target.uuid,
            tick = tick,
            solution = solution,
            view = view,
            overdrawnTicks = overdrawnTicks,
        )
    }

    private fun solve(
        target: Player,
        drawTicks: Int,
        delay: Int,
        clearance: Clearance,
        mixture: Mixture?,
    ): Solution? {
        val launch = launch(target, drawTicks, delay) ?: return null
        val own = points(target)?.let { OwnOdds(it, lead(it) + delay) }
        if (mixture == null) {
            return own?.solve(launch, clearance)
        }
        val modes = Modes(
            mixture = mixture,
            pos = target.serverPosition,
            height = target.bbHeight.toDouble(),
            lead = (own?.lead ?: (mixture.packetAge + latency + delay)) + 0.5,
            own = own,
            ownTrust = sources[target.uuid]?.first() ?: 0.5,
        )
        return Solver(modes, launch).solve(clearance)
    }

    private fun launch(target: Player, drawTicks: Int, delay: Int): Launch? {
        val speed = SimulatedArrow.speedAfterDraw(drawTicks) ?: return null
        val eye = body.eyePositionIn(delay)
        return Launch(
            level = body.level,
            shooter = body.player,
            eye = eye,
            source = SimulatedArrow.startOf(eye, target.position().subtract(eye), body.level.mechanics),
            speed = speed,
            movement = body.launchMovement,
        )
    }

    /**
     * Keeps what is expected of [target], to see later how much of it came true.
     */
    private fun remember(target: Player, mixture: Mixture?) {
        val points = points(target) ?: return
        val prediction = points.prediction
        if (prediction is PlayerPrediction.Moving) {
            modes.record(target.uuid, tick) { ticks ->
                Array(Mode.GROUND_MODES) { prediction.trajectories[it].positionAt(ticks) }
            }
        }
        if (mixture != null) {
            val origin = target.serverPosition.subtract(mixture.offsetAt(mixture.age.toDouble()))
            sources.record(target.uuid, tick) { ticks ->
                val ahead = ticks.toDouble()
                arrayOf(points.positionAt(ahead), origin.add(mixture.offsetAt(mixture.age + ahead)))
            }
        }
    }

    private fun points(target: Player): AimPoints? {
        if (target.isPassenger || target.isFallFlying || tracks[target.uuid]?.isHovering == true) {
            return null
        }
        points[target.uuid]?.let { return it }
        val kinematics = tracks.kinematics(target.uuid, body.player.uuid, tick) ?: return null
        val eye = body.player.eyePosition
        val prediction = PlayerPrediction.of(
            level = body.level,
            player = target,
            kinematics = kinematics,
            watcher = eye,
            trust = modes[target.uuid],
        )
        return AimPoints.of(prediction, eye, body.level.mechanics).also { points[target.uuid] = it }
    }

    /**
     * Ticks between the last known position of the player and what the server does with an arrow that leaves now.
     */
    private fun lead(points: AimPoints): Double = points.prediction.kinematics.velocity.age + latency

    private val latency: Double get() = body.latencyMillis / 50.0
}
