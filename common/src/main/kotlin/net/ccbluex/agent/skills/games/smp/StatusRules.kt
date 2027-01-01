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
import net.ccbluex.agent.skills.market.PriceParser
import java.util.EnumMap
import java.util.Locale
import kotlin.math.roundToInt

/**
 * What a line of server text reports.
 *
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public enum class StatusKind {
    BALANCE,
    SECONDARY_BALANCE,
    MULTIPLIER,
    COMBAT_TAG,
    COMBAT_TAG_CLEARED,
    COMMAND_REJECTED,
    LISTING_UNAVAILABLE,
    SALE_COMPLETED,
    AUCTION_EXPIRED,
    ORDER_FILLED,
    TELEPORT_CANCELLED,
    HEARTS,
    TELEPORT_REQUEST,
    TELEPORT_HERE_REQUEST,

    /**
     * Words a trusted teammate warns with; only ever read in player chat.
     */
    TEAM_ALERT,
}

/**
 * How one server words its messages. A pattern matches from the start of a line, ignoring case, and names what it
 * reads: `(?<value>...)` for an amount, a duration or a player, `(?<category>...)` for a multiplier or sale channel.
 * [withPlayerChat] names the lines in which the server shows player chat, so nobody can write a server message.
 *
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public class StatusRules private constructor(
    private val patterns: Map<StatusKind, List<Regex>>,
    private val playerChat: List<Regex>,
) {
    public constructor() : this(emptyMap(), emptyList())

    /**
     * Adds [patterns] for [kind].
     */
    public fun with(kind: StatusKind, vararg patterns: String): StatusRules {
        val merged = EnumMap<StatusKind, List<Regex>>(StatusKind::class.java)
        merged.putAll(this.patterns)
        merged[kind] = of(kind) + patterns.map(::compile)
        return StatusRules(merged, playerChat)
    }

    /**
     * Adds [patterns] of whole lines that show player chat, with the groups `name` and `text`.
     */
    public fun withPlayerChat(vararg patterns: String): StatusRules =
        StatusRules(this.patterns, playerChat + patterns.map(::compile))

    internal fun chatIn(line: String): PlayerChat? {
        val clean = PriceParser.stripFormatting(line).trim()
        return playerChat.firstNotNullOfOrNull { pattern ->
            val match = pattern.matchEntire(clean) ?: return@firstNotNullOfOrNull null
            PlayerChat(match.named("name") ?: return@firstNotNullOfOrNull null, match.named("text").orEmpty())
        }
    }

    internal fun parseChat(chat: PlayerChat): List<ServerEvent> {
        val clean = PriceParser.stripFormatting(chat.text).trim()
        if ((of(StatusKind.TEAM_ALERT) + CALLOUTS).none { it.containsMatchIn(clean) }) return emptyList()
        return listOf(ServerEvent.TeamAlert(clean, chat.sender))
    }

    internal fun parse(line: String): List<ServerEvent> {
        val clean = PriceParser.stripFormatting(line).trim()
        if (clean.isEmpty()) return emptyList()
        return patterns.keys.mapNotNull { kind ->
            of(kind).firstNotNullOfOrNull { pattern ->
                pattern.matchAt(clean, 0)?.let { event(kind, it, clean) }
            }
        }
    }

    internal fun parseBoard(lines: Collection<String>): List<ServerEvent> {
        val events = ArrayList<ServerEvent>()
        var header: String? = null
        for (raw in lines) {
            val clean = PriceParser.stripFormatting(raw).trim().replace(DECORATION, "").trim()
            if (clean.isEmpty()) continue
            val joined = header?.let { parse("$it $clean") }.orEmpty()
            val found = joined.ifEmpty { parse(clean) }
            events += found
            header = clean.takeIf { found.isEmpty() && BARE_HEADER.matches(it) }
        }
        return events
    }

    private fun of(kind: StatusKind): List<Regex> = patterns[kind].orEmpty()

    private fun event(kind: StatusKind, match: MatchResult, line: String): ServerEvent? {
        val value = match.named("value").orEmpty()
        return when (kind) {
            StatusKind.BALANCE -> PriceParser.parseLabelledAmount(value)?.let(ServerEvent::BalanceUpdated)
            StatusKind.SECONDARY_BALANCE ->
                PriceParser.parseLabelledAmount(value)?.let(ServerEvent::SecondaryCurrencyUpdated)
            StatusKind.MULTIPLIER -> PriceParser.parseMultiplier(value)?.let {
                ServerEvent.MultiplierUpdated(multiplierCategory(match.named("category")), it)
            }
            StatusKind.COMBAT_TAG -> ticks(value)?.let(ServerEvent::CombatTagUpdated)
            StatusKind.COMBAT_TAG_CLEARED -> ServerEvent.CombatTagUpdated(0)
            StatusKind.COMMAND_REJECTED -> ServerEvent.CommandRejected(line)
            StatusKind.LISTING_UNAVAILABLE -> ServerEvent.ListingUnavailable(line)
            StatusKind.SALE_COMPLETED -> PriceParser.parseAmount(value)?.let {
                ServerEvent.SaleCompleted(it, saleChannel(match.named("category"), line))
            }
            StatusKind.AUCTION_EXPIRED -> ServerEvent.AuctionExpired(line)
            StatusKind.ORDER_FILLED -> ServerEvent.PostedOrderFilled(line, value.toIntOrNull() ?: 0)
            StatusKind.TELEPORT_CANCELLED -> ServerEvent.TeleportCancelled(line)
            StatusKind.HEARTS -> value.toIntOrNull()?.let(ServerEvent::HeartsUpdated)
            StatusKind.TELEPORT_REQUEST -> ServerEvent.TpaOffer(value, isHere = false).takeIf { value.isNotEmpty() }
            StatusKind.TELEPORT_HERE_REQUEST -> ServerEvent.TpaOffer(value, isHere = true).takeIf { value.isNotEmpty() }
            StatusKind.TEAM_ALERT -> null
        }
    }

    internal data class PlayerChat(val sender: String, val text: String)

    private companion object {
        val DECORATION = Regex("""^[\s•▪▸▹»>\-*|\[\]⚔￦★⚡♦]+""")
        val BARE_HEADER = Regex("""^[A-Za-z][A-Za-z\s()\[\]_]{1,28}[:\-]$""")
        val CLOCK = Regex("""^(?:([0-9]+):)?([0-9]+(?:\.[0-9]+)?)""")
        val CALLOUTS = listOf(compile("^(?:raid alert|sos rescue):"))
        val OVERALL = setOf("sell", "global", "personal", "rank")

        fun compile(pattern: String) = Regex(pattern, RegexOption.IGNORE_CASE)

        fun MatchResult.named(name: String): String? =
            runCatching { groups[name]?.value?.trim() }.getOrNull()?.takeIf { it.isNotEmpty() }

        fun ticks(duration: String): Int? {
            val (minutes, seconds) = CLOCK.find(duration)?.destructured ?: return null
            return (((minutes.toIntOrNull() ?: 0) * 60 + seconds.toDouble()) * 20.0).roundToInt()
        }

        fun multiplierCategory(raw: String?): String =
            raw?.lowercase(Locale.ROOT)?.takeIf { it !in OVERALL } ?: "all"

        fun saleChannel(raw: String?, line: String): String = when {
            raw != null -> raw.lowercase(Locale.ROOT)
            line.contains("auction", ignoreCase = true) -> "auction"
            line.contains("order", ignoreCase = true) -> "order"
            else -> "sell"
        }
    }
}
