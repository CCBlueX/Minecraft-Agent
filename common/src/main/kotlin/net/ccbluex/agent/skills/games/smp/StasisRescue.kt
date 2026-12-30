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
import net.ccbluex.agent.skills.goTo
import net.ccbluex.agent.skills.standStill
import net.ccbluex.agent.skills.useBlock
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.block.BlockKind
import net.ccbluex.agent.world.block.BlockState
import net.ccbluex.agent.world.block.BlockStateProperties
import java.util.Locale
import java.util.function.BooleanSupplier

/**
 * Registered Ender-Pearl stasis chamber owned by [teammate], triggered by toggling the trapdoor at [trapdoorPos].
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class StasisChamber @JvmOverloads constructor(
    public val teammate: String,
    public val trapdoorPos: BlockPos,
    public val dimensionId: String = Level.OVERWORLD,
)

/**
 * Configuration for autonomous Ender-Pearl stasis-chamber rescue and SOS team broadcasts.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class StasisOptions @JvmOverloads constructor(
    public val enabled: Boolean = false,
    public val chambers: List<StasisChamber> = emptyList(),
    public val triggerRange: Double = 24.0,
    public val sosCooldownTicks: Long = 120L,
) {
    public companion object {
        @JvmField
        public val DISABLED: StasisOptions = StasisOptions(enabled = false)
    }
}

/**
 * Outcome of one stasis-chamber trapdoor trigger attempt.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class StasisTriggerResult @JvmOverloads constructor(
    public val triggered: Boolean = false,
    public val teammate: String = "",
    public val trapdoorPos: BlockPos? = null,
)

/**
 * Ender-Pearl stasis chamber and co-op SOS rescue coordinator: allows threatened teammates to broadcast SOS alerts in
 * team chat and [Role.WATCHER] bots at base to sprint to and close the teammate's stasis trapdoor immediately,
 * warping the threatened ally home in ticks instead of walking back through raiders.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public object StasisRescue {

    private val SOS_KEYWORDS: List<String> = listOf("sos", "stasis", "pull pearl", "ambushed", "rescue")

    /**
     * Broadcasts an SOS rescue alert in team chat naming [teammate] and optional [attackerName] at [pos]; returns true
     * when dispatched.
     */
    @JvmStatic
    @JvmOverloads
    public fun emitSosAlert(
        senses: Senses,
        teammate: String,
        pos: BlockPos,
        attackerName: String? = null,
    ): Boolean {
        val threat = attackerName?.takeIf { it.isNotBlank() }?.let { " by $it" }.orEmpty()
        val text = "SOS RESCUE: $teammate ambushed$threat at ${pos.toShortString()} - pull stasis"
        val cmd = senses.commands.teamChat(text) ?: return false
        senses.sendCommand(cmd)
        return true
    }

    /**
     * Extracts the requesting trusted teammate's name from a team-chat SOS [message], or null when [message] is not an
     * SOS rescue callout or does not match any member of [trustedTeammates].
     */
    @JvmStatic
    public fun parseSosTeammate(message: String, trustedTeammates: Set<String>): String? {
        if (trustedTeammates.isEmpty()) return null
        val lower = message.lowercase(Locale.ROOT)
        if (SOS_KEYWORDS.none { it in lower }) return null
        return trustedTeammates.firstOrNull { mate ->
            mate.isNotBlank() &&
                Regex("""\b${Regex.escape(mate)}\b""", RegexOption.IGNORE_CASE).containsMatchIn(message)
        }
    }

    /**
     * Looks up a registered [StasisChamber] for [teammate] in [dimensionId] under [options], or null when absent.
     */
    @JvmStatic
    @JvmOverloads
    public fun chamberFor(
        teammate: String,
        dimensionId: String = Level.OVERWORLD,
        options: StasisOptions = StasisOptions(enabled = true),
    ): StasisChamber? {
        if (!options.enabled) return null
        return options.chambers.firstOrNull {
            it.teammate.equals(teammate, ignoreCase = true) && it.dimensionId == dimensionId
        }
    }

    /**
     * Whether [state] is a hand-toggleable trapdoor suitable for an Ender-Pearl stasis chamber.
     */
    @JvmStatic
    public fun isStasisTrapdoor(state: BlockState): Boolean =
        state.`is`(BlockKind.TRAPDOOR) && state.`is`(BlockKind.OPENS_BY_HAND)

    /**
     * Walks to [chamber.trapdoorPos] and toggles its trapdoor (closing an open trapdoor so the floating pearl collides
     * and warps [chamber.teammate] home instantly).
     */
    @JvmStatic
    @JvmOverloads
    public suspend fun triggerChamber(
        agent: Agent,
        chamber: StasisChamber,
        abort: BooleanSupplier = BooleanSupplier { false },
    ): StasisTriggerResult {
        if (abort.asBoolean || !agent.body.player.isAlive) return StasisTriggerResult()
        val level = agent.body.level
        if (level.dimension() != chamber.dimensionId) return StasisTriggerResult()
        val pos = chamber.trapdoorPos
        val beforeState = level.getBlockState(pos)
        if (!isStasisTrapdoor(beforeState)) return StasisTriggerResult()

        if (!pos.closerToCenterThan(agent.body.player.position(), 3.8)) {
            agent.goTo(Vec3.atBottomCenterOf(pos), 2.8)
        }
        if (abort.asBoolean || !pos.closerToCenterThan(agent.body.player.position(), 4.8)) {
            return StasisTriggerResult()
        }
        agent.standStill()
        val initialOpen = beforeState.getOptionalValue(BlockStateProperties.OPEN) ?: true
        val toggled = agent.useBlock(pos) {
            abort.asBoolean || level.getBlockState(pos).getOptionalValue(BlockStateProperties.OPEN) != initialOpen
        }
        if (!toggled) return StasisTriggerResult()
        waitTicks(2)
        val afterOpen = level.getBlockState(pos).getOptionalValue(BlockStateProperties.OPEN) ?: !initialOpen
        // If trapdoor started closed and opened, toggle once more so it snaps closed to trigger the pearl cleanly
        if (afterOpen && !abort.asBoolean) {
            agent.useBlock(pos) {
                abort.asBoolean || level.getBlockState(pos).getOptionalValue(BlockStateProperties.OPEN) == false
            }
            waitTicks(2)
        }
        val finalOpen = level.getBlockState(pos).getOptionalValue(BlockStateProperties.OPEN) ?: false
        return StasisTriggerResult(triggered = !finalOpen, teammate = chamber.teammate, trapdoorPos = pos)
    }
}
