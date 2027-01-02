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
import net.ccbluex.agent.skills.mechanics
import net.ccbluex.agent.world.entity.Player
import net.ccbluex.agent.world.entity.launchMovement
import java.util.UUID

/**
 * Aims the bow of [body] at players and tells when to let go. Where a player is once the arrow gets there follows from
 * how it moved so far and from the blocks around it, so this has to see it on every [tick].
 *
 * From LiquidBounce: [AutoBowPrediction.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowPrediction.kt#L57-L231)
 *
 * @agent claude-opus-5-6
 */
public class AimControl @JvmOverloads constructor(
    private val body: AgentBody,
    private val options: AimOptions = AimOptions.DEFAULT,
) {
    private val trails = Trails()
    private val sources = AnchoredMixture.trust()
    private val release = Release(options.requiredHitChance)
    private val predictions = HashMap<UUID, PlayerPrediction>()
    private var tick = 0

    /**
     * Looks at [players], all who may be shot at or are close to them; once a tick, before anything else is asked.
     * Nobody else is aimed at without a [Mixture].
     */
    @JvmOverloads
    public fun tick(players: List<Player> = body.players()) {
        tick++
        predictions.clear()
        trails.record(players, tick)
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
        predictions.clear()
        trails.clear()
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
    public fun positionInTicks(target: Player, ticks: Double): Vec3? =
        prediction(target)?.let { expected(target, it.placesAfter(lead(it) + ticks)) }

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
    ): Aim? = Shot.bow(drawTicks)?.let { aimAt(target, it, clearance, delay, mixture) }

    /**
     * As for a bow, for anything else that flies as [shot] says: a crossbow, a trident, a pearl.
     *
     * @agent gemini-4-neon
     */
    @JvmOverloads
    public fun aimAt(
        target: Player,
        shot: Shot,
        clearance: Clearance = Clearance.CLEAR,
        delay: Int = 1,
        mixture: Mixture? = null,
    ): Aim? {
        val aim = find(target, shot, clearance, delay, mixture) ?: return null
        if (delay == 1) {
            mixture?.takeIf { aim.target.hasMixture }?.let { remember(target, it) }
            release.expect(target.uuid, tick, ahead = 1, aim.rotation)
            find(target, shot, clearance, delay = 2, mixture)?.let {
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
    ): Boolean = Shot.bow(drawTicks)?.let { shouldShoot(target, it, overdrawnTicks, mixture) } == true

    /**
     * As for a bow, for anything else that flies as [shot] says and could have left [overdrawnTicks] ago.
     *
     * @agent gemini-4-neon
     */
    @JvmOverloads
    public fun shouldShoot(target: Player, shot: Shot, overdrawnTicks: Int, mixture: Mixture? = null): Boolean {
        if (overdrawnTicks < 0) {
            return false
        }
        val aim = find(target, shot, Clearance.WIDE, delay = 0, mixture) ?: return false
        return release.isDue(target.uuid, tick, aim, view = body.sentRotation, overdrawnTicks = overdrawnTicks)
    }

    /**
     * @agent gemini-4-neon
     */
    internal fun isSteady(target: Player, drawTicks: Int, overdrawnTicks: Int, view: ViewRotation): Boolean {
        val shot = Shot.bow(drawTicks) ?: return false
        val aim = find(target, shot, Clearance.WIDE, delay = 0, mixture = null) ?: return false
        return release.isSteady(target.uuid, tick, aim, view = view, overdrawnTicks = overdrawnTicks)
    }

    /**
     * @agent gemini-4-neon
     */
    private fun find(target: Player, shot: Shot, clearance: Clearance, delay: Int, mixture: Mixture?): Aim? {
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

    /**
     * @agent claude-opus-5-6
     */
    private fun launch(target: Player, shot: Shot, delay: Int): Launch {
        val eye = body.eyePositionInTicks(delay)
        return Launch(
            level = body.level,
            shooter = body.player,
            eye = eye,
            source = Launch.sourceOf(eye, target.position().subtract(eye), body.mechanics),
            shot = shot,
            mechanics = body.mechanics,
            movement = body.player.launchMovement(body.mechanics),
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
