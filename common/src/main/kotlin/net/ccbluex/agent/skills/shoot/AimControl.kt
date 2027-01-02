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
import net.ccbluex.agent.natives.NativeException
import net.ccbluex.agent.prediction.Mixture
import net.ccbluex.agent.simulation.Shot
import net.ccbluex.agent.skills.AgentBody
import net.ccbluex.agent.world.entity.Player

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
    private val builtIn = BuiltInAimControl(body, options)
    private val native = NativeAimControl(body, options)

    /**
     * Looks at [players], all who may be shot at or are close to them; once a tick, before anything else is asked.
     * Nobody else is aimed at without a [Mixture].
     */
    @JvmOverloads
    public fun tick(players: List<Player> = body.players()) {
        builtIn.tick(players)
        native.tick(players)
    }

    /**
     * Someone placed a block at [pos]: whoever is close by may be building its way. Unless told, as in the built-in
     * fight, this goes by who sneaks or looks down.
     */
    public fun blockPlaced(pos: BlockPos) {
        builtIn.blockPlaced(pos)
        native.blockPlaced(pos)
    }

    /**
     * Forgets everything, for another level or a break.
     */
    public fun clear() {
        builtIn.clear()
        native.clear()
    }

    /**
     * Whether this can tell where [target] goes once it was seen twice: not while it rides, glides or hovers.
     */
    public fun canPredict(target: Player): Boolean = builtIn.canPredict(target)

    /**
     * Where to expect the feet of [target] when something that leaves now gets there after [ticks]. Null when this
     * cannot predict it ([canPredict]) or saw it less than twice.
     */
    public fun positionInTicks(target: Player, ticks: Double): Vec3? =
        ask(target, null, { positionInTicks(target, ticks) }) { positionInTicks(target, ticks) }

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
    ): Aim? = ask(target, mixture, { aimAt(target, shot, clearance, delay, mixture) }) {
        aimAt(target, shot, clearance, delay, mixture)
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
    public fun shouldShoot(target: Player, shot: Shot, overdrawnTicks: Int, mixture: Mixture? = null): Boolean =
        overdrawnTicks >= 0 && ask(target, mixture, { shouldShoot(target, shot, overdrawnTicks, mixture) }) {
            shouldShoot(target, shot, overdrawnTicks, mixture)
        }

    /**
     * @agent gemini-4-neon
     */
    internal fun isSteady(target: Player, drawTicks: Int, overdrawnTicks: Int, view: ViewRotation): Boolean {
        val shot = Shot.bow(drawTicks) ?: return false
        return ask(target, null, { isSteady(target, shot, overdrawnTicks, view) }) {
            isSteady(target, shot, overdrawnTicks, view)
        }
    }

    /**
     * Has the library answer about [target] when it has seen as much of it as Kotlin.
     */
    private fun <T> ask(
        target: Player,
        mixture: Mixture?,
        native: NativeAimControl.() -> T,
        builtIn: BuiltInAimControl.() -> T,
    ): T {
        if (this.native.sees(target, mixture) && canPredict(target)) {
            try {
                return this.native.native()
            } catch (e: NativeException) {
                this.native.stop(e)
            }
        }
        return this.builtIn.builtIn()
    }
}
