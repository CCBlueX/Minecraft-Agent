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

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.skills.build.isBuilt
import net.ccbluex.agent.skills.stations.Stasis
import net.ccbluex.agent.world.entity.Player
import java.util.Locale
import kotlin.math.roundToInt

internal const val RAID_ALERT = "RAID ALERT:"
internal const val CALL_FOR_HELP = "SOS RESCUE:"

/**
 * What a bot does for its teammates and lets them do: teleports, alarms and calls for help.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal class Team(private val session: Session) {
    private class Offer(val offer: ServerEvent.TpaOffer, val receivedAt: Long)

    private val agent = session.agent
    private val senses = session.senses
    private val options = session.config.party
    private val offers = ArrayDeque<Offer>()
    private val callers = HashMap<String, Long>()
    private val hasStasis = session.config.tasks.any { it is StationTask && it.station is Stasis }
    private var warnedAt = -options.raidCalloutCooldownTicks
    private var calledAt = -CALL_INTERVAL_TICKS
    private var waypoint = 0
    var isChestStocked = false

    fun onEvent(event: ServerEvent) {
        when (event) {
            is ServerEvent.TpaOffer ->
                if (senses.pendingTeleportRequest == null) offers += Offer(event, session.ticks)
            is ServerEvent.TeamAlert -> evacuate("TEAM_ALERT")
            is ServerEvent.CallForHelp -> answerCall(event.sender)
            else -> Unit
        }
    }

    private fun answerCall(caller: String) {
        callers[caller.lowercase(Locale.ROOT)] = session.ticks + CALL_TICKS
        val rescue = session.config.tasks
            .firstOrNull { it is StationTask && it.station is Stasis && options.role in it.roles && it.canUse(session) }
        if (rescue == null) return evacuate("TEAM_ALERT")
        session.goal = "STASIS_RESCUE"
        session.dropJob()
    }

    private fun evacuate(reason: String) {
        if (session.bases.home != null || session.bases.teamChest != null) session.bases.evacuate(reason)
    }

    fun tick() {
        while (offers.isNotEmpty()) answer(offers.removeFirst())
        senses.pendingTeleportRequest?.let(::answer)
        if (options.role == Role.WATCHER) watch()
    }

    private fun answer(request: TeleportRequest) {
        val isWelcome = request.isTeammate && !senses.isCombatTagged &&
            (!request.isHere || session.options.mode == Mode.COOP)
        senses.onTeleportRequestHandled(request, answer(isWelcome))
    }

    private fun answer(offer: Offer) {
        if (session.ticks - offer.receivedAt >= options.tpaExpiryTicks) {
            session.record(Stat.TELEPORT_REQUESTS_EXPIRED)
        } else {
            answer(isWelcome(offer.offer))
        }
    }

    private fun answer(isWelcome: Boolean): Boolean {
        val utility = senses.commands.utility
        val isAccepted = isWelcome && utility.acceptTeleport != null
        (if (isAccepted) utility.acceptTeleport else utility.denyTeleport)?.let(senses::sendCommand)
        session.record(if (isAccepted) Stat.TELEPORT_REQUESTS_ACCEPTED else Stat.TELEPORT_REQUESTS_DENIED)
        return isAccepted
    }

    fun isWelcome(offer: ServerEvent.TpaOffer): Boolean {
        val callUntil = callers[offer.sender.lowercase(Locale.ROOT)] ?: -1L
        val isRescue = hasStasis && !offer.isHere && session.ticks <= callUntil
        return isTeammate(offer.sender) && !senses.isCombatTagged &&
            (isRescue || session.stashableSlots().isEmpty()) &&
            (!offer.isHere || session.options.mode == Mode.COOP || options.role != Role.GENERAL)
    }

    private fun isTeammate(name: String): Boolean = options.isTrusted(name) ||
        agent.body.players().any { it.scoreboardName.equals(name, ignoreCase = true) && senses.isTeammate(it) }

    private val post: BlockPos? get() = session.bases.home ?: options.sharedChest

    private fun watch() {
        val post = post ?: return
        val raider = raiderNear(post) ?: return
        if (session.ticks - warnedAt >= options.raidCalloutCooldownTicks &&
            tell("$RAID_ALERT ${raider.scoreboardName} near ${post.toShortString()} - evacuate base")
        ) {
            warnedAt = session.ticks
        }
        if (session.bases.isBuilt || session.bases.teamChest != null) session.bases.evacuate("RAID_ALERT")
    }

    private fun raiderNear(post: BlockPos): Player? {
        val self = agent.body.player
        val range = maxOf(session.options.stash.raidDetectRadius, options.patrolRadius + WATCH_MARGIN)
        return (session.strangersNear(post, range) + session.strangersNear(self.blockPosition(), range))
            .minByOrNull { it.distanceTo(self) }
    }

    /**
     * Asks a teammate with a stasis chamber to pull the bot out.
     */
    fun callForHelp(attacker: String) {
        if (!hasStasis || options.trustedTeammates.isEmpty()) return
        if (session.ticks - calledAt < CALL_INTERVAL_TICKS) return
        val pos = agent.body.player.blockPosition().toShortString()
        if (tell("$CALL_FOR_HELP ${session.name} ambushed by $attacker at $pos - pull stasis")) calledAt = session.ticks
    }

    private fun tell(message: String): Boolean {
        senses.sendCommand(senses.commands.teamChat(message) ?: return false)
        session.record(Stat.TEAM_ALERTS)
        return true
    }

    fun nextWaypoint(): BlockPos? {
        val post = post ?: return null
        val radius = options.patrolRadius.roundToInt().coerceAtLeast(3)
        return post.relative(Direction.from2DDataValue(waypoint++ % 4), radius)
    }

    private companion object {
        const val WATCH_MARGIN = 16.0
        const val CALL_TICKS = 600L
        const val CALL_INTERVAL_TICKS = 200L
    }
}
