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
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Host-configurable regex and keyword rules for parsing economy lines from chat, actionbar and scoreboard sidebars.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class EconomyStatusRules @JvmOverloads constructor(
    public val balancePatterns: List<Regex> = DEFAULT_BALANCE_PATTERNS,
    public val secondaryCurrencyPatterns: List<Regex> = DEFAULT_SECONDARY_PATTERNS,
    public val multiplierPatterns: List<Regex> = DEFAULT_MULTIPLIER_PATTERNS,
    public val saleCompletedPatterns: List<Regex> = DEFAULT_SALE_PATTERNS,
    public val listingUnavailableKeywords: List<String> = DEFAULT_LISTING_UNAVAILABLE,
    public val commandRejectedKeywords: List<String> = DEFAULT_COMMAND_REJECTED,
    public val auctionExpiredKeywords: List<String> = DEFAULT_AUCTION_EXPIRED,
    public val postedOrderFilledKeywords: List<String> = DEFAULT_POSTED_ORDER_FILLED,
) {
    public companion object {
        internal val DEFAULT_BALANCE_PATTERNS: List<Regex> = listOf(
            Regex("""(?i)\b(?:balance|money|purse|bal|cash)\s*[:\-]\s*(.+)"""),
        )
        internal val DEFAULT_SECONDARY_PATTERNS: List<Regex> = listOf(
            Regex("""(?i)\b(?:shards?|tokens?|gems?|credits?)\s*[:\-]\s*(.+)"""),
        )
        internal val DEFAULT_MULTIPLIER_PATTERNS: List<Regex> = listOf(
            Regex(
                """(?i)\b(?:sell\s+)?multiplier\s*(?:\(([A-Za-z_]+)\)|\[([A-Za-z_]+)])\s*[:\-]\s*(.+)""",
            ),
            Regex("""(?i)\b([A-Za-z_]+)\s+(?:sell\s+)?multiplier\s*[:\-]\s*(.+)"""),
            Regex("""(?i)\bmultiplier\s*[:\-]\s*(.+)"""),
        )
        internal val DEFAULT_SALE_PATTERNS: List<Regex> = listOf(
            Regex(
                """(?i)\b(?:you\s+)?(?:received|earned)\s+([^,\n]+?)(?:\s+from\s+([A-Za-z\s]+))?[.!]?$""",
            ),
            Regex("""(?i)\bbought\s+your\s+(?:auction|listing|item).*?\bfor\s+([^,\n!?]+?)[.!?]*$"""),
            Regex("""(?i)\bsold\b.*?\bfor\s+([^,\n!?]+?)[.!?]*$"""),
            Regex("""(?i)\border\s+filled\b.*?([$€£]\s*[0-9][0-9.,]*\s*[kKmMbBtT]?)"""),
        )
        internal val DEFAULT_LISTING_UNAVAILABLE: List<String> = listOf(
            "already sold",
            "no longer available",
            "listing expired",
            "item was bought",
            "item is no longer",
            "order already filled",
            "order is full",
            "order expired",
            "cannot buy this item",
        )
        internal val DEFAULT_COMMAND_REJECTED: List<String> = listOf(
            "cannot use that",
            "can't use that",
            "blocked in combat",
            "disabled in combat",
            "not allowed in combat",
            "not enough money",
            "insufficient funds",
            "on cooldown",
            "inventory is full",
        )
        internal val DEFAULT_AUCTION_EXPIRED: List<String> = listOf(
            "your auction has expired",
            "your listing has expired",
            "auction expired",
            "claim expired",
            "returned to expired",
        )
        internal val DEFAULT_POSTED_ORDER_FILLED: List<String> = listOf(
            "your buy order",
            "claim your order",
            "items ready to claim",
            "buy order was filled",
        )
    }
}

/**
 * Host-configurable regex and keyword rules for parsing combat-tag, teleport, heart, TPA and team-alert lines.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class SurvivalStatusRules @JvmOverloads constructor(
    public val combatTagPatterns: List<Regex> = DEFAULT_COMBAT_PATTERNS,
    public val combatTagClearedKeywords: List<String> = DEFAULT_COMBAT_CLEARED,
    public val teleportCancelledKeywords: List<String> = DEFAULT_TELEPORT_CANCELLED,
    public val heartsPatterns: List<Regex> = DEFAULT_HEARTS_PATTERNS,
    public val tpaPatterns: List<Regex> = DEFAULT_TPA_PATTERNS,
    public val tpaHereKeywords: List<String> = DEFAULT_TPA_HERE,
    public val teamAlertKeywords: List<String> = DEFAULT_TEAM_ALERTS,
) {
    public companion object {
        internal val DEFAULT_COMBAT_PATTERNS: List<Regex> = listOf(
            Regex(
                """(?i)\b(?:combat(?:\s+(?:tag|timer|time|left))?|in\s+combat|tagged)\s*[:\-(]?\s*""" +
                    """([0-9]+:[0-9]{2}|[0-9]+(?:\.[0-9]+)?\s*(?:s|sec|seconds?)\b)""",
            ),
        )
        internal val DEFAULT_COMBAT_CLEARED: List<String> = listOf(
            "no longer in combat",
            "combat tag expired",
            "out of combat",
            "combat expired",
        )
        internal val DEFAULT_TELEPORT_CANCELLED: List<String> = listOf(
            "teleport cancelled",
            "teleport canceled",
            "teleportation cancelled",
            "teleportation canceled",
            "warmup cancelled",
            "warmup canceled",
            "moved during teleport",
        )
        internal val DEFAULT_HEARTS_PATTERNS: List<Regex> = listOf(
            Regex("""(?i)\bhearts?\s*[:\-]\s*([0-9]+)(?:\s*/\s*[0-9]+)?"""),
            Regex("""❤\s*([0-9]+)"""),
        )
        internal val DEFAULT_TPA_PATTERNS: List<Regex> = listOf(
            Regex(
                """(?i)\b([A-Za-z0-9_]{3,16})\s+(?:has\s+)?(?:requested|wants)\s+""" +
                    """(?:to\s+teleport\s+to\s+you|that\s+you\s+teleport\s+to\s+them)""",
            ),
            Regex("""(?i)\b([A-Za-z0-9_]{3,16})\s+sent\s+(?:a\s+)?tpa(?:here)?\s+request"""),
        )
        internal val DEFAULT_TPA_HERE: List<String> = listOf(
            "teleport to them",
            "tpahere",
            "bring you",
            "pull you",
        )
        internal val DEFAULT_TEAM_ALERTS: List<String> = listOf(
            "raid alert",
            "raider near",
            "evacuate base",
            "sos rescue",
            "pull stasis",
            "ambushed",
            "base compromised",
            "incoming raid",
        )
    }
}

/**
 * Combined host-supplied pattern rules for [StatusParser].
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class StatusRules @JvmOverloads constructor(
    public val economy: EconomyStatusRules = EconomyStatusRules(),
    public val survival: SurvivalStatusRules = SurvivalStatusRules(),
)

/**
 * Declarative, server-agnostic parser turning raw scoreboard lines, actionbar text and chat messages into typed
 * [ServerEvent] records after stripping Minecraft legacy and hex formatting codes.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public object StatusParser {

    private val LEADING_BULLETS = Regex("""^[\s•▪▸▹»>\-*|\[\]⚔￦★⚡♦]+""")
    private val BARE_HEADER = Regex("""^[A-Za-z][A-Za-z\s()\[\]_]{1,28}[:\-]\s*$""")
    private val MINUTES_SECONDS = Regex("""^([0-9]+):([0-9]{2})$""")
    private val LEADING_SECONDS = Regex("""^([0-9]+(?:\.[0-9]+)?)""")
    private const val TICKS_PER_SECOND = 20.0

    /**
     * Parses a single formatted or plain [rawLine] using [rules] and returns every matching [ServerEvent].
     */
    @JvmStatic
    @JvmOverloads
    public fun parseLine(rawLine: String, rules: StatusRules = StatusRules()): List<ServerEvent> {
        val clean = sanitize(rawLine)
        if (clean.isEmpty()) return emptyList()
        val lower = clean.lowercase(Locale.ROOT)
        val events = ArrayList<ServerEvent>()
        parseSurvival(clean, lower, rules.survival, events)
        parseEconomy(clean, lower, rules.economy, events)
        return events
    }

    /**
     * Parses every line in [lines] in order (joining split multi-line headers such as `Combat Timer:` followed by
     * `14.5s` on the next line) and flattens all extracted [ServerEvent] records.
     */
    @JvmStatic
    @JvmOverloads
    public fun parseAll(lines: Collection<String>, rules: StatusRules = StatusRules()): List<ServerEvent> {
        val out = ArrayList<ServerEvent>()
        var pendingHeader: String? = null
        for (raw in lines) {
            val clean = sanitize(raw)
            if (clean.isEmpty()) continue
            val header = pendingHeader
            if (header != null) {
                pendingHeader = null
                val combined = parseLine("$header $clean", rules)
                if (combined.isNotEmpty()) {
                    out += combined
                    continue
                }
            }
            val parsed = parseLine(clean, rules)
            if (parsed.isNotEmpty()) {
                out += parsed
            } else if (BARE_HEADER.matches(clean)) {
                pendingHeader = clean
            }
        }
        return out
    }

    private fun sanitize(rawLine: String): String =
        PriceParser.stripFormatting(rawLine).trim().replace(LEADING_BULLETS, "").trim()

    private fun parseSurvival(
        clean: String,
        lower: String,
        rules: SurvivalStatusRules,
        out: MutableList<ServerEvent>,
    ) {
        if (rules.combatTagClearedKeywords.any { it in lower }) {
            out += ServerEvent.CombatTagUpdated(0)
        } else {
            parseCombatTag(clean, rules.combatTagPatterns)?.let(out::add)
        }
        if (rules.teleportCancelledKeywords.any { it in lower }) {
            out += ServerEvent.TeleportCancelled(clean)
        }
        parseHearts(clean, rules.heartsPatterns)?.let(out::add)
        parseTpa(clean, lower, rules)?.let(out::add)
        if (rules.teamAlertKeywords.any { it in lower }) {
            out += ServerEvent.TeamAlert(message = clean)
        }
    }

    private fun parseEconomy(
        clean: String,
        lower: String,
        rules: EconomyStatusRules,
        out: MutableList<ServerEvent>,
    ) {
        if (rules.auctionExpiredKeywords.any { it in lower }) {
            out += ServerEvent.AuctionExpired(clean)
        }
        if (rules.postedOrderFilledKeywords.any { it in lower }) {
            val qty = Regex("""\b([0-9]+)\b""").find(clean)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
            out += ServerEvent.PostedOrderFilled(clean, qty)
        }
        if (rules.listingUnavailableKeywords.any { it in lower }) {
            out += ServerEvent.ListingUnavailable(clean)
        }
        if (rules.commandRejectedKeywords.any { it in lower }) {
            out += ServerEvent.CommandRejected(clean)
        }
        parseMultiplier(clean, rules.multiplierPatterns)?.let(out::add)
        parseSaleCompleted(clean, lower, rules.saleCompletedPatterns)?.let(out::add)
        parseSecondaryCurrency(clean, rules.secondaryCurrencyPatterns)?.let(out::add)
        parseBalance(clean, rules.balancePatterns)?.let(out::add)
    }

    private fun parseCombatTag(clean: String, patterns: List<Regex>): ServerEvent.CombatTagUpdated? {
        for (pattern in patterns) {
            val match = pattern.find(clean) ?: continue
            val seconds = parseDurationSeconds(match.groupValues.getOrNull(1).orEmpty()) ?: continue
            if (seconds.isFinite() && seconds >= 0.0) {
                return ServerEvent.CombatTagUpdated((seconds * TICKS_PER_SECOND).roundToInt())
            }
        }
        return null
    }

    private fun parseDurationSeconds(raw: String): Double? {
        val trimmed = raw.trim()
        val mmss = MINUTES_SECONDS.matchEntire(trimmed)
        if (mmss != null) {
            val minutes = mmss.groupValues[1].toDoubleOrNull()
            val secs = mmss.groupValues[2].toDoubleOrNull()
            return if (minutes != null && secs != null) minutes * 60.0 + secs else null
        }
        return LEADING_SECONDS.find(trimmed)?.groupValues?.getOrNull(1)?.toDoubleOrNull()
    }

    private fun parseHearts(clean: String, patterns: List<Regex>): ServerEvent.HeartsUpdated? {
        for (pattern in patterns) {
            val match = pattern.find(clean) ?: continue
            val count = match.groupValues.getOrNull(1)?.toIntOrNull() ?: continue
            if (count >= 0) return ServerEvent.HeartsUpdated(count)
        }
        return null
    }

    private fun parseTpa(clean: String, lower: String, rules: SurvivalStatusRules): ServerEvent.TpaOffer? {
        for (pattern in rules.tpaPatterns) {
            val match = pattern.find(clean) ?: continue
            val sender = match.groupValues.getOrNull(1)?.trim().orEmpty()
            if (sender.isEmpty()) continue
            val isHere = rules.tpaHereKeywords.any { it in lower }
            return ServerEvent.TpaOffer(sender = sender, isHere = isHere)
        }
        return null
    }

    private fun parseMultiplier(clean: String, patterns: List<Regex>): ServerEvent.MultiplierUpdated? {
        for (pattern in patterns) {
            val match = pattern.find(clean) ?: continue
            val groups = match.groupValues
            val tail = groups.lastOrNull { it.isNotEmpty() } ?: continue
            val value = PriceParser.parseMultiplier(tail) ?: PriceParser.parseMultiplier(clean) ?: continue
            val rawCategory = groups.drop(1).dropLast(1).firstOrNull { it.isNotBlank() }
            val normalized = normalizeCategory(rawCategory)
            return ServerEvent.MultiplierUpdated(category = normalized, multiplier = value)
        }
        return null
    }

    private fun normalizeCategory(raw: String?): String {
        val candidate = raw?.trim()?.lowercase(Locale.ROOT).orEmpty()
        return when {
            candidate.isEmpty() || candidate == "sell" || candidate == "global" ||
                candidate == "personal" || candidate == "rank" -> "all"
            else -> candidate
        }
    }

    private fun parseSaleCompleted(
        clean: String,
        lower: String,
        patterns: List<Regex>,
    ): ServerEvent.SaleCompleted? {
        for (pattern in patterns) {
            val match = pattern.find(clean) ?: continue
            val amount = PriceParser.parseAmount(match.groupValues.getOrNull(1).orEmpty())
                ?: PriceParser.parseAmount(clean)
                ?: continue
            val rawChannel = match.groupValues.getOrNull(2)?.trim()?.lowercase(Locale.ROOT).orEmpty()
            val channel = when {
                rawChannel.isNotEmpty() -> rawChannel
                "auction" in lower || "/ah" in lower -> "auction"
                "order" in lower -> "order"
                else -> "sell"
            }
            return ServerEvent.SaleCompleted(amount = amount, channel = channel)
        }
        return null
    }

    private fun parseSecondaryCurrency(
        clean: String,
        patterns: List<Regex>,
    ): ServerEvent.SecondaryCurrencyUpdated? {
        for (pattern in patterns) {
            val match = pattern.find(clean) ?: continue
            val tail = match.groupValues.getOrNull(1).orEmpty()
            val amount = PriceParser.parseLabelledAmount(tail) ?: continue
            return ServerEvent.SecondaryCurrencyUpdated(amount)
        }
        return null
    }

    private fun parseBalance(clean: String, patterns: List<Regex>): ServerEvent.BalanceUpdated? {
        for (pattern in patterns) {
            val match = pattern.find(clean) ?: continue
            val tail = match.groupValues.getOrNull(1).orEmpty()
            val amount = PriceParser.parseLabelledAmount(tail) ?: continue
            return ServerEvent.BalanceUpdated(amount)
        }
        return null
    }
}
