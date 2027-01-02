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

import net.ccbluex.agent.skills.market.PriceParser

private const val EVERYTHING = "(?:sell|global|personal|rank)"
private const val BOOSTER = "(?:booster|event|global_boost)"
private const val PRICE = """(?<value>[^,\n!?]+?)[.!?]*$"""

/**
 * @agent claude-opus-5-6
 */
internal val samplePrices: PriceParser = PriceParser(
    currencies = setOf("coin", "coins"),
    secondaryCurrencies = setOf("shard", "shards", "token", "tokens", "gem", "gems", "credit", "credits"),
)

/**
 * @agent claude-opus-5-6
 */
internal val sampleRules: StatusRules = StatusRules()
    .with(StatusKind.BALANCE, """(?:balance|money|purse|bal|cash)\s*[:\-]\s*(?<value>.+)""")
    .with(StatusKind.SECONDARY_BALANCE, """(?:shards?|tokens?|gems?|credits?)\s*[:\-]\s*(?<value>.+)""")
    .with(
        StatusKind.MULTIPLIER,
        """(?:sell\s+)?multiplier\s*[(\[]$EVERYTHING[)\]]\s*[:\-]\s*(?<value>.+)""",
        """(?:sell\s+)?multiplier\s*[(\[](?!$BOOSTER[)\]])(?<category>[a-z_]+)[)\]]\s*[:\-]\s*(?<value>.+)""",
        """(?:$EVERYTHING\s+)?(?:sell\s+)?multiplier\s*[:\-]\s*(?<value>.+)""",
        """(?!$BOOSTER\b)(?<category>[a-z_]+)\s+(?:sell\s+)?multiplier\s*[:\-]\s*(?<value>.+)""",
    )
    .with(
        StatusKind.BOOST,
        """(?:sell\s+)?multiplier\s*[(\[](?<category>$BOOSTER)[)\]]\s*[:\-]\s*(?<value>.+)""",
        """(?<category>$BOOSTER)\s+(?:sell\s+)?multiplier\s*[:\-]\s*(?<value>.+)""",
    )
    .with(
        StatusKind.COMBAT_TAG,
        """(?:in\s+)?(?:combat|tagged)(?:\s+(?:tag|timer|time|left))?\s*[:\-(]?\s*""" +
            """(?<value>[0-9]+:[0-9]{2}|[0-9]+(?:\.[0-9]+)?\s*s)""",
    )
    .with(
        StatusKind.COMBAT_TAG_CLEARED,
        """(?:you are )?(?:no longer in|out of) combat""",
        """combat (?:tag )?expired""",
    )
    .with(
        StatusKind.COMMAND_REJECTED,
        """(?:you )?(?:cannot|can't) use that""",
        """(?:this |that )?command\b.*\b(?:in combat|on cooldown)""",
        """not enough money|insufficient funds|your inventory is full""",
    )
    .with(
        StatusKind.LISTING_UNAVAILABLE,
        """(?:this |that )?(?:listing|item|order)\b.*\b(?:already (?:sold|filled)|no longer|expired|bought|full)\b""",
        """(?:you )?cannot buy this item""",
    )
    .with(
        StatusKind.SALE_COMPLETED,
        """(?!.*\bfrom\s+auction)you\s+(?:received|earned)\s+(?<value>[^,\n]+?)(?:\s+from\s+[a-z\s]+)?[.!]?$""",
        """(?!.*\bauction)(?:you\s+)?sold\b.*?\bfor\s+$PRICE""",
        """order\s+filled\b.*?(?<value>[$€£]\s*[0-9][0-9.,]*\s*[kmbt]?)""",
    )
    .with(
        StatusKind.AUCTION_SOLD,
        """you\s+(?:received|earned)\s+(?<value>[^,\n]+?)\s+from\s+auctions?[.!]?$""",
        """\w{3,16}\s+bought\s+your\s+(?:auction|listing|item).*?\bfor\s+$PRICE""",
        """(?=.*\bauction)(?:you\s+)?sold\b.*?\bfor\s+$PRICE""",
    )
    .with(StatusKind.AUCTION_EXPIRED, """(?:your )?(?:auction|listing) (?:has )?expired""")
    .with(
        StatusKind.ORDER_FILLED,
        """your buy order(?: for (?<value>[0-9]+))?\b""",
        """(?:claim your order|items ready to claim|buy order was filled)""",
    )
    .with(
        StatusKind.TELEPORT_CANCELLED,
        """(?:teleport(?:ation)?|warmup) cancell?ed""",
        """(?:you )?moved during teleport""",
    )
    .with(StatusKind.HEARTS, """hearts?\s*[:\-]\s*(?<value>[0-9]+)""", """❤\s*(?<value>[0-9]+)""")
    .with(
        StatusKind.TELEPORT_REQUEST,
        """(?<value>\w{3,16})\s+(?:has\s+)?(?:requested|wants)\s+to\s+teleport\s+to\s+you""",
        """(?<value>\w{3,16})\s+sent\s+(?:a\s+)?tpa\s+request""",
    )
    .with(
        StatusKind.TELEPORT_HERE_REQUEST,
        """(?<value>\w{3,16})\s+(?:has\s+)?(?:requested|wants)\s+that\s+you\s+teleport\s+to\s+them""",
        """(?<value>\w{3,16})\s+sent\s+(?:a\s+)?tpahere\s+request""",
    )
    .with(StatusKind.TEAM_ALERT, "raider near", "evacuate base", "base compromised", "incoming raid")
    .withPlayerChat(
        """(?:\[[^\]]+]\s*)*<(?<name>\w{3,16})>\s*(?<text>.*)""",
        """(?:\[[^\]]+]\s*)+(?<name>\w{3,16})\s*[:»]\s*(?<text>.*)""",
        """\*\s*(?<name>\w{3,16})\s+(?<text>.*)""",
    )
