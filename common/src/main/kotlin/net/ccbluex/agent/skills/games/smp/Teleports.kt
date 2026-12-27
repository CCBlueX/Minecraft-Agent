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

package net.ccbluex.agent.skills.games.smp

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.market.MenuButton
import net.ccbluex.agent.skills.market.MenuOutcome
import net.ccbluex.agent.skills.market.MenuSpec
import net.ccbluex.agent.skills.market.clickMenuSteps
import net.ccbluex.agent.skills.standStill
import net.ccbluex.agent.tick.tickConditional
import java.util.function.BooleanSupplier

/**
 * Why a teleport command was refused before dispatch.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public enum class BlockReason {
    COMBAT_TAGGED,
    COOLDOWN,
    NO_COMMAND,
}

/**
 * Why an in-flight teleport warmup was aborted.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public enum class AbortReason {
    DAMAGED,
    COMBAT_TAGGED,
    MOVED,
    DEAD,
    CANCELLED,
}

/**
 * Result of running a server teleport command with warmup stillness discipline.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public sealed interface TeleportOutcome {

    /**
     * Arrived at [to] from [from] after waiting [waitedTicks] ticks and letting the destination settle.
     *
     * @agent gemini-4-neon
     */
    public data class Arrived(
        public val from: Vec3,
        public val to: Vec3,
        public val waitedTicks: Int,
    ) : TeleportOutcome

    /**
     * Refused before sending the command because of [reason].
     *
     * @agent gemini-4-neon
     */
    public data class Blocked(public val reason: BlockReason) : TeleportOutcome

    /**
     * Warmup was aborted after [waitedTicks] ticks because of [reason].
     *
     * @agent gemini-4-neon
     */
    public data class Aborted(
        public val reason: AbortReason,
        public val waitedTicks: Int,
    ) : TeleportOutcome

    /**
     * Warmup window elapsed without moving to a new destination.
     *
     * @agent gemini-4-neon
     */
    public data object TimedOut : TeleportOutcome
}

/**
 * Warmup-disciplined server teleports, home registration and incoming teleport-request filtering. Never issues
 * teleport commands while combat-tagged or on cooldown.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public object Teleports {

    /**
     * Checks whether a teleport command is currently blocked; null when clear to dispatch.
     */
    @JvmStatic
    public fun blockReason(senses: Senses, command: String?): BlockReason? = when {
        command.isNullOrBlank() -> BlockReason.NO_COMMAND
        senses.isCombatTagged -> BlockReason.COMBAT_TAGGED
        senses.teleportCooldownTicks > 0 -> BlockReason.COOLDOWN
        else -> null
    }

    /**
     * Saves the server home at [pos], sending the command twice when the server asks for overwrite confirmation.
     * Returns false when combat-tagged or when no home-set command is configured.
     */
    @JvmStatic
    public fun setServerHome(senses: Senses, pos: BlockPos): Boolean {
        val command = senses.commands.teleport.setHome ?: return false
        if (senses.isCombatTagged) return false
        senses.sendCommand(command)
        if (senses.commands.teleport.confirmSetHomeTwice) senses.sendCommand(command)
        senses.onHomeSet(pos)
        return true
    }

    /**
     * Handles any pending incoming teleport request: denies non-teammate requests to avoid teleport traps, and accepts
     * trusted teammate requests when not combat-tagged. Returns true if accepted, false if denied, null if none pending.
     */
    @JvmStatic
    public fun handleTeleportRequest(senses: Senses, mode: Mode): Boolean? {
        val request = senses.pendingTeleportRequest ?: return null
        val trusted = request.isTeammate && !senses.isCombatTagged && (!request.isHere || mode == Mode.COOP)
        val utility = senses.commands.utility
        if (trusted && utility.acceptTeleport != null) {
            senses.sendCommand(utility.acceptTeleport)
            senses.onTeleportRequestHandled(request, accepted = true)
            return true
        }
        utility.denyTeleport?.let(senses::sendCommand)
        senses.onTeleportRequestHandled(request, accepted = false)
        return false
    }

    /**
     * Sends [command], clicks any [menuSteps] the server opens, holds completely still during the warmup countdown,
     * aborts immediately on damage or combat tag, and waits briefly for the destination chunks and ground to settle.
     */
    @JvmStatic
    @JvmOverloads
    public suspend fun teleport(
        agent: Agent,
        senses: Senses,
        command: String?,
        menuSteps: List<MenuButton> = emptyList(),
        options: TeleportOptions = TeleportOptions(),
        hitOccurred: BooleanSupplier = BooleanSupplier { false },
        cancelled: BooleanSupplier = BooleanSupplier { false },
    ): TeleportOutcome {
        blockReason(senses, command)?.let { return TeleportOutcome.Blocked(it) }
        val targetCommand = command ?: return TeleportOutcome.Blocked(BlockReason.NO_COMMAND)
        agent.standStill()
        val player = agent.body.player
        val origin = player.position()
        val startHealth = player.health
        val menuAbort = BooleanSupplier {
            hitOccurred.asBoolean || cancelled.asBoolean || senses.isCombatTagged ||
                !player.isAlive || player.health < startHealth
        }
        if (menuSteps.isNotEmpty()) {
            val outcome = agent.clickMenuSteps(
                openCommand = { senses.sendCommand(targetCommand) },
                steps = menuSteps,
                spec = MenuSpec(confirm = null),
                abort = menuAbort,
            )
            if (outcome !is MenuOutcome.Succeeded) {
                return abortFromMenu(
                    senses,
                    player.health < startHealth || hitOccurred.asBoolean,
                    cancelled.asBoolean,
                    player.isAlive,
                )
            }
        } else {
            senses.sendCommand(targetCommand)
        }
        return awaitWarmup(agent, senses, origin, startHealth, options, hitOccurred, cancelled)
    }

    private fun abortFromMenu(
        senses: Senses,
        damaged: Boolean,
        cancelled: Boolean,
        alive: Boolean,
    ): TeleportOutcome = when {
        !alive -> TeleportOutcome.Aborted(AbortReason.DEAD, 0)
        senses.isCombatTagged -> TeleportOutcome.Aborted(AbortReason.COMBAT_TAGGED, 0)
        damaged -> TeleportOutcome.Aborted(AbortReason.DAMAGED, 0)
        cancelled -> TeleportOutcome.Aborted(AbortReason.CANCELLED, 0)
        else -> TeleportOutcome.TimedOut
    }

    private suspend fun awaitWarmup(
        agent: Agent,
        senses: Senses,
        origin: Vec3,
        startHealth: Float,
        options: TeleportOptions,
        hitOccurred: BooleanSupplier,
        cancelled: BooleanSupplier,
    ): TeleportOutcome {
        val player = agent.body.player
        var waited = 0
        var aborted: AbortReason? = null
        var arrived = false
        val budget = options.warmupTicks + 60
        tickConditional(budget) {
            agent.takeMovement()
            waited++
            val dist = player.position().distanceTo(origin)
            when {
                !player.isAlive -> aborted = AbortReason.DEAD
                senses.isCombatTagged -> aborted = AbortReason.COMBAT_TAGGED
                hitOccurred.asBoolean || player.health < startHealth -> aborted = AbortReason.DAMAGED
                cancelled.asBoolean -> aborted = AbortReason.CANCELLED
                dist >= options.arrivalDistance -> arrived = true
                dist > options.moveTolerance -> aborted = AbortReason.MOVED
            }
            arrived || aborted != null
        }
        aborted?.let { return TeleportOutcome.Aborted(it, waited) }
        if (!arrived) return TeleportOutcome.TimedOut
        settleArrival(agent, options.settleTicks)
        return TeleportOutcome.Arrived(origin, player.position(), waited)
    }

    private suspend fun settleArrival(agent: Agent, settleTicks: Int) {
        if (settleTicks <= 0) return
        val player = agent.body.player
        var grounded = 0
        tickConditional(settleTicks * 2) {
            agent.takeMovement()
            if (player.onGround() && agent.body.level.isLoaded(player.blockPosition())) {
                grounded++
            } else {
                grounded = 0
            }
            !player.isAlive || grounded >= settleTicks
        }
    }
}
