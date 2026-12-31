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
import net.ccbluex.agent.prediction.Trails
import net.ccbluex.agent.simulation.SimulatedArrow
import net.ccbluex.agent.skills.AgentBody
import net.ccbluex.agent.world.entity.Player
import java.util.UUID

/**
 * Aims the bow of [body] at players and tells when to let go. Where a player is once the arrow gets there follows from
 * how it moved so far and from the blocks around it, so this has to see it on every [tick].
 *
 * From LiquidBounce: [AutoBowPrediction.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowPrediction.kt#L57-L231)
 */
public class Archer(private val body: AgentBody) {

    private val trails = Trails()
    private val modes = Mode.trust()
    private val sources = AnchoredMixture.trust()
    private val release = Release()

    private val points = HashMap<UUID, AimPoints>()
    private var tick = 0

    /**
     * Looks at [players], all who may be shot at or are close to them; once a tick, before anything else is asked.
     * Nobody else is aimed at without a [Mixture].
     */
    @JvmOverloads
    public fun tick(players: List<Player> = body.players()) {
        tick++
        points.clear()
        trails.record(players, tick)
        modes.update(trails, tick)
        sources.update(trails, tick)
    }

    /**
     * Someone placed a block at [pos]: whoever is close by may be building its way. Unless told, as in the built-in
     * fight, this goes by who sneaks or looks down.
     */
    public fun blockPlaced(pos: BlockPos) {
        trails.blockPlaced(pos, tick)
    }

    /**
     * Forgets everything, for another level or a break.
     */
    public fun clear() {
        points.clear()
        trails.clear()
        modes.clear()
        sources.clear()
        release.clear()
    }

    /**
     * Whether this can tell where [target] goes once it was seen twice: not while it rides, glides or hovers.
     */
    public fun canPredict(target: Player): Boolean =
        !target.isPassenger && !target.isFallFlying && trails[target.uuid]?.isHovering != true

    /**
     * Where to expect the feet of [target] when something that leaves now gets there after [ticks]. Null when this
     * cannot predict it ([canPredict]) or saw it less than twice.
     */
    public fun positionInTicks(target: Player, ticks: Double): Vec3? {
        val points = points(target) ?: return null
        return points.positionAt(lead(points) + ticks)
    }

    /**
     * The view that brings an arrow to [target] from a bow drawn for [drawTicks] when it leaves, which is in [delay]
     * ticks: 1 is for a view that is on its way to the server first. [mixture] is weighed against what this expects of
     * [target]. Null when no arrow gets there with this [clearance], or when nobody knows where [target] goes.
     */
    @JvmOverloads
    public fun aimAt(
        target: Player,
        drawTicks: Int,
        clearance: Clearance = Clearance.CLEAR,
        delay: Int = 1,
        mixture: Mixture? = null,
    ): Aim? {
        val aim = find(target, drawTicks, clearance, delay, mixture) ?: return null
        if (delay == 1) {
            remember(target, mixture)
            release.expect(target.uuid, tick, ahead = 1, aim.rotation)
            find(target, drawTicks, Clearance.ANY, delay = 2, mixture)?.let {
                release.expect(target.uuid, tick, ahead = 2, it.rotation)
            }
        }
        return aim
    }

    /**
     * Whether an arrow let go now, along the view the server knows, is worth it. That compares this moment with what
     * the last two calls of [aimAt] with a delay of 1 expected of it, so ask for such an aim on every tick. The bow is
     * drawn for [drawTicks], [overdrawnTicks] more than wanted: each makes this less strict, below 0 it is never true.
     */
    @JvmOverloads
    public fun shouldShoot(
        target: Player,
        drawTicks: Int,
        overdrawnTicks: Int,
        mixture: Mixture? = null,
    ): Boolean {
        if (overdrawnTicks < 0) {
            return false
        }
        val aim = find(target, drawTicks, Clearance.ANY, delay = 0, mixture) ?: return false
        return release.isDue(target.uuid, tick, aim, view = body.sentRotation, overdrawnTicks = overdrawnTicks)
    }

    /**
     * As [shouldShoot] for an arrow along [view], however unlikely it hits.
     */
    internal fun isSteady(target: Player, drawTicks: Int, overdrawnTicks: Int, view: ViewRotation): Boolean {
        val aim = find(target, drawTicks, Clearance.ANY, delay = 0, mixture = null) ?: return false
        return release.isSteady(target.uuid, tick, aim, view = view, overdrawnTicks = overdrawnTicks)
    }

    private fun find(
        target: Player,
        drawTicks: Int,
        clearance: Clearance,
        delay: Int,
        mixture: Mixture?,
    ): Aim? {
        val launch = launch(target, drawTicks, delay) ?: return null
        val own = points(target)?.let { OwnOdds(it, lead(it) + delay) }
        if (mixture == null) {
            return own?.aim(launch, clearance)
        }
        val anchored = AnchoredMixture(
            mixture = mixture,
            pos = target.serverPosition,
            height = target.bbHeight.toDouble(),
            halfWidth = target.bbWidth / 2.0,
            lead = (own?.lead ?: (mixture.staleTicks + latencyTicks + delay)) + 0.5,
            own = own,
            ownTrust = sources[target.uuid]?.first() ?: 0.5,
        )
        return AimSearch(anchored, launch).find(clearance)
    }

    private fun launch(target: Player, drawTicks: Int, delay: Int): Launch? {
        val speed = SimulatedArrow.speedAfterDraw(drawTicks) ?: return null
        val eye = body.eyePositionInTicks(delay)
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
        if (!canPredict(target)) {
            return null
        }
        points[target.uuid]?.let { return it }
        val kinematics = trails.kinematics(target.uuid, body.player.uuid) ?: return null
        val eye = body.player.eyePosition
        val prediction = PlayerPrediction.of(
            level = body.level,
            player = target,
            kinematics = kinematics,
            eye = eye,
            trust = modes[target.uuid],
        )
        return AimPoints.of(
            prediction = prediction,
            height = target.bbHeight.toDouble(),
            halfWidth = target.bbWidth / 2.0,
            eye = eye,
            mechanics = body.level.mechanics,
        ).also { points[target.uuid] = it }
    }

    /**
     * Ticks between the last known position of the player and what the server does with an arrow that leaves now.
     */
    private fun lead(points: AimPoints): Double = points.prediction.kinematics.velocity.age + latencyTicks

    private val latencyTicks: Double get() = body.latencyMillis / 50.0
}
