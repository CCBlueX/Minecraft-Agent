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
import net.ccbluex.agent.natives.AimHandle
import net.ccbluex.agent.natives.BlockRegistry
import net.ccbluex.agent.natives.LiveBlocks
import net.ccbluex.agent.natives.NativeException
import net.ccbluex.agent.natives.NativeLibrary
import net.ccbluex.agent.natives.PlayerActions
import net.ccbluex.agent.natives.PlayerSenses
import net.ccbluex.agent.natives.SharedLevel
import net.ccbluex.agent.natives.SharedPlayer
import net.ccbluex.agent.natives.Stance
import net.ccbluex.agent.prediction.Mixture
import net.ccbluex.agent.simulation.Shot
import net.ccbluex.agent.skills.AgentBody
import net.ccbluex.agent.world.entity.Player
import net.ccbluex.agent.world.entity.launchMovement
import org.slf4j.LoggerFactory

/**
 * The [AimControl] of the native library, once the blocks around [body] are copied and it has watched for as long as
 * matters.
 *
 * @agent claude-opus-5-6
 */
internal class NativeAimControl(private val body: AgentBody, private val options: AimOptions) : PlayerActions {
    private var registry: BlockRegistry? = null
    private var handle: AimHandle? = null
    private var blocks: LiveBlocks? = null
    private var hasFailed = false
    private var players = emptyMap<Int, Player>()
    private var mixture: Mixture? = null
    private var ticks = 0
    private var watched = 0
    private var latencyMillis = 0

    fun tick(players: List<Player>) {
        ticks++
        blocks = null
        val blocks = (body.level as? SharedLevel)?.takeIf { canAim() }?.liveBlocks
        val terrain = blocks?.terrainAt(body.player.blockPosition())
        if (terrain == null) {
            watched = 0
            return
        }
        try {
            val handle = handle(blocks.registry)
            if (watched == 0) handle.clear()
            this.players = players.associateBy { it.id }
            val player = body.player
            latencyMillis = body.latencyMillis
            val others = players.filter { it !== player }
            handle.senses.show(player, others, isAsSent = true, latencyMillis = latencyMillis)
            (player as SharedPlayer).let {
                it.copyTo(handle.body.player)
                it.playerTraits().write(handle.body.traits)
            }
            handle.body.setView(body.sentRotation, body.inputYRot, 0.0)
            handle.tick(terrain)
            watched++
            this.blocks = blocks
        } catch (e: NativeException) {
            stop(e)
        }
    }

    private fun canAim() = !hasFailed && NativeLibrary.isAvailable && body.player is SharedPlayer

    private fun handle(registry: BlockRegistry): AimHandle {
        handle?.takeIf { this.registry === registry }?.let { return it }
        this.registry = registry
        watched = 0
        return AimHandle(PlayerSenses(registry), this, options.aimHeight).also { handle = it }
    }

    fun stop(e: NativeException) {
        LOGGER.warn("The native library stopped aiming", e)
        hasFailed = true
        blocks = null
    }

    fun sees(target: Player, mixture: Mixture?): Boolean = watched >= minOf(ticks, MEMORY) &&
        target.id in players && (mixture?.modeCount ?: 0) <= MODES &&
        blocks?.hasCopied(body.player.blockPosition(), target.blockPosition()) == true

    fun blockPlaced(pos: BlockPos) {
        if (blocks != null) handle?.blockPlaced(pos)
    }

    fun clear() {
        blocks = null
        ticks = 0
        watched = 0
    }

    fun positionInTicks(target: Player, ticks: Double): Vec3? =
        handle?.positionInTicks(target.id, ticks + (body.latencyMillis - latencyMillis) / 50.0)

    fun aimAt(target: Player, shot: Shot, clearance: Clearance, delay: Int, mixture: Mixture?): Aim? =
        weighing(mixture) { aimAt(target.id, shot, stance(), clearance, delay, mixture) }

    fun shouldShoot(target: Player, shot: Shot, overdrawnTicks: Int, mixture: Mixture?): Boolean =
        body.sentRotation.let { view ->
            weighing(mixture) { shouldShoot(target.id, shot, stance(), mixture, view, overdrawnTicks) } == true
        }

    fun isSteady(target: Player, shot: Shot, overdrawnTicks: Int, view: ViewRotation): Boolean =
        handle?.isSteady(target.id, shot, stance(), view, overdrawnTicks) == true

    private fun <T> weighing(mixture: Mixture?, aim: AimHandle.() -> T): T? {
        this.mixture = mixture
        return try {
            handle?.aim()
        } finally {
            this.mixture = null
        }
    }

    private fun stance(): Stance {
        val eye = body.eyePositionInTicks(0)
        return Stance(eye, body.eyePositionInTicks(1).subtract(eye), body.player.launchMovement)
    }

    override fun areAllies(first: Int, second: Int): Boolean {
        return options.teams.areAllies(players[first] ?: return false, players[second] ?: return false)
    }

    override fun requiredHitChance(distance: Double, overdrawnTicks: Int): Double =
        options.requiredHitChance.at(distance, overdrawnTicks)

    override fun mixture(): Mixture? = mixture

    private companion object {
        /**
         * As many ticks as the library remembers of anyone.
         */
        const val MEMORY = 45

        /**
         * As many modes of a mixture as the library takes.
         */
        const val MODES = 32
        val LOGGER = LoggerFactory.getLogger(NativeAimControl::class.java)
    }
}
