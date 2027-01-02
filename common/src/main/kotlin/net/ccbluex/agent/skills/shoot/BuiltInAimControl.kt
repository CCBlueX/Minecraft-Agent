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
import net.ccbluex.agent.prediction.Kinematics
import net.ccbluex.agent.prediction.Mixture
import net.ccbluex.agent.prediction.Place
import net.ccbluex.agent.prediction.PlayerPrediction
import net.ccbluex.agent.prediction.Trail
import net.ccbluex.agent.prediction.Trails
import net.ccbluex.agent.prediction.hasModes
import net.ccbluex.agent.simulation.Shot
import net.ccbluex.agent.skills.AgentBody
import net.ccbluex.agent.world.entity.Player
import net.ccbluex.agent.world.entity.launchMovement
import java.util.UUID

/**
 * The [AimControl] in Kotlin, for what the native library cannot see.
 *
 * From LiquidBounce: [AutoBowPrediction.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowPrediction.kt#L57-L231)
 *
 * @agent claude-opus-5-6
 */
internal class BuiltInAimControl(private val body: AgentBody, private val options: AimOptions) {
    private val trails = Trails()
    private val sources = AnchoredMixture.trust()
    private val release = Release(options.requiredHitChance)
    private val predictions = HashMap<UUID, PlayerPrediction>()
    private var tick = 0

    fun tick(players: List<Player>) {
        tick++
        predictions.clear()
        trails.record(players, tick)
        sources.update(trails, tick)
    }

    fun blockPlaced(pos: BlockPos) {
        trails.blockPlaced(pos, tick)
    }

    fun clear() {
        predictions.clear()
        trails.clear()
        sources.clear()
        release.clear()
    }

    fun canPredict(target: Player): Boolean =
        !target.isPassenger && !target.isFallFlying && trails[target.uuid]?.isHovering != true

    fun positionInTicks(target: Player, ticks: Double): Vec3? =
        prediction(target)?.let { expected(target, it.placesAfter(lead(it) + ticks)) }

    fun aimAt(
        target: Player,
        shot: Shot,
        clearance: Clearance,
        delay: Int,
        mixture: Mixture?,
    ): Aim? {
        val aim = find(target, shot, clearance, delay, mixture) ?: return null
        if (delay == 1) {
            mixture?.takeIf { aim.target.hasMixture }?.let { remember(target, it) }
            release.expect(target.uuid, tick, ahead = 1, aim.rotation)
            find(target, shot, clearance, delay = 2, mixture)?.let {
                release.expect(target.uuid, tick, ahead = 2, it.rotation)
            }
        }
        return aim.aim
    }

    fun shouldShoot(target: Player, shot: Shot, overdrawnTicks: Int, mixture: Mixture?): Boolean {
        if (overdrawnTicks < 0) {
            return false
        }
        val aim = find(target, shot, Clearance.WIDE, delay = 0, mixture) ?: return false
        return release.isDue(target.uuid, tick, aim, view = body.sentRotation, overdrawnTicks = overdrawnTicks)
    }

    fun isSteady(target: Player, shot: Shot, overdrawnTicks: Int, view: ViewRotation): Boolean {
        val aim = find(target, shot, Clearance.WIDE, delay = 0, mixture = null) ?: return false
        return release.isSteady(target.uuid, tick, aim, view = view, overdrawnTicks = overdrawnTicks)
    }

    /**
     * @agent claude-opus-5-6
     * @agent gemini-4-neon
     */
    private fun find(target: Player, shot: Shot, clearance: Clearance, delay: Int, mixture: Mixture?): Found? {
        val prediction = prediction(target)
        val usable = mixture?.takeIf(Mixture::hasModes)
        if (prediction == null && usable == null) {
            return null
        }
        val staleTicks = prediction?.kinematics?.staleTicks ?: usable?.staleTicks ?: 0
        val lead = prediction?.let(::lead) ?: (latencyTicks + Kinematics.ageOf(staleTicks))
        return AimSearch(
            target = AimTarget(
                pos = target.serverPosition,
                height = target.bbHeight.toDouble(),
                halfWidth = target.bbWidth / 2.0,
                lead = lead + delay + HALF_A_TICK,
                prediction = prediction,
                mixture = usable?.let { anchored(target, it, staleTicks) },
            ),
            launch = launch(target, shot, delay),
            aimHeight = options.aimHeight,
        ).find(clearance)
    }

    /**
     * @agent claude-opus-5-6
     * @agent gemini-4-neon
     */
    private fun anchored(target: Player, mixture: Mixture, staleTicks: Int) = AnchoredMixture(
        mixture = mixture,
        level = body.level,
        player = target,
        pos = target.serverPosition,
        ownTrust = sources[target.uuid]?.first() ?: 0.5,
        isAtRest = staleTicks >= Trail.REST_TICKS,
    )

    private fun launch(target: Player, shot: Shot, delay: Int): Launch {
        val eye = body.eyePositionInTicks(delay)
        return Launch(
            level = body.level,
            shooter = body.player,
            eye = eye,
            source = Launch.sourceOf(eye, target.position().subtract(eye), body.level.mechanics),
            shot = shot,
            movement = body.player.launchMovement,
        )
    }

    /**
     * Keeps what is expected of [target], to see later how much of it came true.
     */
    private fun remember(target: Player, mixture: Mixture) {
        val prediction = prediction(target) ?: return
        val origin = target.serverPosition.subtract(mixture.offsetAt(mixture.age.toDouble()))
        sources.record(target.uuid, tick) { ticks ->
            val ahead = ticks.toDouble()
            arrayOf(
                expected(target, prediction.placesAfter(ahead)) ?: target.serverPosition,
                origin.add(mixture.offsetAt(mixture.age + ahead)),
            )
        }
    }

    private fun expected(target: Player, places: List<Place>): Vec3? =
        HitMap.likeliestFeet(places, target.bbHeight.toDouble(), target.bbWidth / 2.0)

    private fun prediction(target: Player): PlayerPrediction? {
        if (!canPredict(target)) {
            return null
        }
        predictions[target.uuid]?.let { return it }
        val kinematics = trails.kinematics(target, shooter = body.player, options.teams) ?: return null
        return PlayerPrediction.of(body.level, target, kinematics).also { predictions[target.uuid] = it }
    }

    /**
     * Ticks between the last known position of the player and what the server does with an arrow that leaves now.
     */
    private fun lead(prediction: PlayerPrediction): Double = prediction.kinematics.age + latencyTicks

    private val latencyTicks: Double get() = body.latencyMillis / 50.0

    private companion object {
        /**
         * An arrow that gets there within a tick meets who moved on for all of it.
         */
        const val HALF_A_TICK = 0.5
    }
}
