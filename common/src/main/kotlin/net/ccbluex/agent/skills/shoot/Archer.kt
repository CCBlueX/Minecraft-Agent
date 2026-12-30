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
import net.ccbluex.agent.navigation.Body
import net.ccbluex.agent.prediction.Mode
import net.ccbluex.agent.prediction.Prediction
import net.ccbluex.agent.prediction.Tracks
import net.ccbluex.agent.prediction.Trust
import net.ccbluex.agent.skills.shoot.learned.LearnedSolver
import net.ccbluex.agent.skills.shoot.learned.Ways
import net.ccbluex.agent.world.entity.Entity
import net.ccbluex.agent.world.entity.Player
import java.util.UUID

/**
 * Aims the bow of [body] at players and tells when to let go. Where a player is once the arrow gets there follows from
 * how it moved so far and from the blocks around it, so this has to see every player on every [tick].
 */
public class Archer(private val body: Body) {

    private class Zeroed(val target: UUID, val speed: Double, val solution: Solution)

    private val tracks = Tracks()
    private val modes = Mode.trust()
    private val sources = Ways.trust()
    private val gate = ShotGate()

    private val paths = HashMap<UUID, AimPath>()
    private var zeroed: Zeroed? = null
    private var tick = 0

    /**
     * Looks at [players], all the shooter can see, itself included; once a tick, before anything else is asked.
     */
    public fun tick(players: List<Player>) {
        tick++
        paths.clear()
        zeroed = null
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
        paths.clear()
        zeroed = null
        tracks.clear()
        modes.clear()
        sources.clear()
        gate.clear()
    }

    /**
     * Whether [target] is a player that moves on its own feet.
     */
    public fun canPredict(target: Entity): Boolean =
        target is Player && !target.isPassenger && !target.isFallFlying && tracks[target.uuid]?.isHovering != true

    /**
     * Where to expect the feet of [target] when something that leaves now gets there after [ticks]; null when that is
     * unknown.
     */
    public fun positionIn(target: Entity, ticks: Double): Vec3? {
        val path = path(target) ?: return null
        return path.positionAt(lead(path) + ticks)
    }

    /**
     * The view that brings [shot] to [target] when it leaves in [delay] ticks, 1 for a view that is on its way to the
     * server first. Null when [target] is out of reach, unknown, or not to be hit with this [clearance]. [learned] is
     * weighed against what this expects of [target].
     */
    @JvmOverloads
    public fun aim(
        target: Entity,
        shot: Shot,
        delay: Int,
        clearance: Clearance,
        learned: LearnedMotion? = null,
    ): Aim? {
        val solution = solve(target, launch(shot, delay), clearance, learned) ?: return null
        if (delay == 0) {
            zeroed = Zeroed(target.uuid, shot.speed, solution)
        } else if (delay == 1) {
            remember(target, learned)
            gate.expect(target.uuid, tick, ahead = 1, solution.rotation)
            solve(target, launch(shot, 2), Clearance.ANY, learned)?.let {
                gate.expect(target.uuid, tick, ahead = 2, it.rotation)
            }
        }
        return Aim(solution.rotation, solution.hitChance)
    }

    /**
     * Whether to let go of the bow now, with the view the server knows ([Body.sentRotation]) and the bow drawn
     * [overheld] ticks longer than wanted, which makes this less strict. True as well when nothing is known about
     * [target] that speaks against it.
     */
    @JvmOverloads
    public fun shouldShoot(target: Entity, shot: Shot, overheld: Int, learned: LearnedMotion? = null): Boolean {
        if (learned == null && path(target) == null) {
            return true
        }
        val solution = zeroed?.takeIf { it.target == target.uuid && it.speed == shot.speed }?.solution
            ?: solve(target, launch(shot, 0), Clearance.ANY, learned)
            ?: return false
        return gate.isOpen(
            target = target.uuid,
            tick = tick,
            solution = solution,
            view = body.sentRotation,
            overheld = overheld,
        )
    }

    private fun launch(shot: Shot, delay: Int): Launch = Launch(
        level = body.level,
        shooter = body.player,
        eye = body.eyePositionIn(delay),
        shot = shot,
        delay = delay,
    )

    private fun solve(target: Entity, launch: Launch, clearance: Clearance, learned: LearnedMotion?): Solution? {
        val own = path(target)?.let { PathOutlook(it, lead(it) + launch.delay) }
        if (learned == null) {
            return own?.solve(launch, clearance)
        }
        val ways = Ways(
            motion = learned,
            pos = target.serverPosition,
            height = target.bbHeight.toDouble(),
            lead = (own?.lead ?: (learned.packetAge + latency + launch.delay)) + 0.5,
            own = own,
            ownTrust = sources[target.uuid]?.first() ?: 0.5,
        )
        return LearnedSolver(ways, launch).solve(clearance)
    }

    /**
     * Keeps what is expected of [target], to see later how much of it came true.
     */
    private fun remember(target: Entity, learned: LearnedMotion?) {
        val path = path(target) ?: return
        val prediction = path.prediction
        if (prediction is Prediction.Moving) {
            modes.record(target.uuid, tick) { ticks ->
                Array(Mode.GROUND_MODES) { prediction.courses[it].positionAt(ticks) }
            }
        }
        if (learned != null) {
            val origin = target.serverPosition.subtract(learned.offsetAt(learned.age.toDouble()))
            sources.record(target.uuid, tick) { ticks ->
                val ahead = ticks.toDouble()
                arrayOf(path.positionAt(ahead), origin.add(learned.offsetAt(learned.age + ahead)))
            }
        }
    }

    private fun path(target: Entity): AimPath? {
        if (!canPredict(target)) {
            return null
        }
        paths[target.uuid]?.let { return it }
        val kinematics = tracks.kinematics(target.uuid, body.player.uuid, tick) ?: return null
        val eye = body.player.eyePosition
        val prediction = Prediction.of(
            level = body.level,
            player = target,
            kinematics = kinematics,
            watcher = eye,
            trust = modes[target.uuid],
        )
        return AimPath.of(prediction, eye).also { paths[target.uuid] = it }
    }

    /**
     * Ticks between the last known position of the player and what the server does with an arrow that leaves now.
     */
    private fun lead(path: AimPath): Double = path.prediction.kinematics.velocity.age + latency

    private val latency: Double get() = body.latencyMillis / 50.0
}
