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

package net.ccbluex.agent.skills.market

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.world.item.ItemStack
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Parses real server chest-GUI item names and lore tooltips into prices, order quantities, sellers and multipliers,
 * safely stripping legacy `§x` and hex color formatting codes.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public object PriceParser {

    private val LEADING_GLYPHS = Regex("""^[\s•▪▸▹»>\-*|⚔￦★⚡♦]+""")
    private val PREFIXED_CURRENCY = Regex("""[$€£]\s*([0-9][0-9,]*(?:\.[0-9]+)?)\s*([kKmMbBtT])?(?![A-Za-z0-9])""")
    private val SUFFIXED_CURRENCY = Regex(
        """(?<![A-Za-z0-9])([0-9][0-9,]*(?:\.[0-9]+)?)\s*([kKmMbBtT])?\s*""" +
            """(?:[$€£]|coins?|dollars?|shards?|tokens?|gems?|credits?|gold|each|/ea|per\s+item)(?![A-Za-z0-9])""",
        RegexOption.IGNORE_CASE,
    )
    private val STANDALONE_NUMBER = Regex("""^([0-9][0-9,]*(?:\.[0-9]+)?)\s*([kKmMbBtT])?$""")
    private val LEADING_AMOUNT = Regex("""^([0-9][0-9,]*(?:\.[0-9]+)?)\s*([kKmMbBtT])?(?=\s|$|[(\[,])""")
    private val MULTIPLIER = Regex(
        """(?<![A-Za-z0-9])(?:([0-9]+(?:\.[0-9]+)?)\s*[xX]|[xX]\s*([0-9]+(?:\.[0-9]+)?))(?![A-Za-z0-9])""",
    )
    private val ADDITIVE_MULTIPLIER = Regex("""\(\s*\+\s*([0-9]+(?:\.[0-9]+)?)\s*[xX]\b""")
    private val PROGRESS = Regex(
        """([0-9][0-9,]*(?:\.[0-9]+)?\s*[kKmMbB]?)\s*(?:/|\bof\b)\s*([0-9][0-9,]*(?:\.[0-9]+)?\s*[kKmMbB]?)""",
        RegexOption.IGNORE_CASE,
    )
    private val SECONDARY_WORDS = Regex("""\b(shards?|tokens?|gems?|credits?)\b""", RegexOption.IGNORE_CASE)
    private val LABEL_SPLIT = Regex("""^([A-Za-z][A-Za-z\s]{0,22})\s*:\s*(.+)$""")

    private val PRICE_KEYS = setOf("price", "buy", "buy price", "cost", "total", "total price", "bin", "bid", "value")
    private val SELL_KEYS = setOf("sell", "sell price", "sell value")
    private val UNIT_KEYS = setOf("each", "unit", "unit price", "price each", "per item", "paying", "pay", "rate")
    private val DELIVERED_KEYS = setOf("delivered", "filled", "progress", "collected")
    private val QUANTITY_KEYS = setOf("quantity", "qty", "amount", "count", "remaining", "needed", "left", "stock")
    private val SELLER_KEYS = setOf("seller", "owner", "player", "by", "buyer", "ordered by", "creator")
    private val MULTIPLIER_KEYS = setOf("multiplier", "sell multiplier", "bonus")
    private val IGNORED_KEYS = setOf("expires", "time", "time left", "ends in", "page", "status", "rarity")

    /**
     * Removes legacy `§` codes, Bungee `§x§R§R§G§G§B§B` hex sequences, `&#RRGGBB` / `<#RRGGBB>` / MiniMessage tags
     * and normalizes Unicode small-caps and fullwidth characters into ASCII.
     */
    @JvmStatic
    public fun stripFormatting(text: String): String = TextNormalization.stripAndNormalize(text)

    /**
     * Parses a currency amount from [text], supporting commas, decimals, currency symbols/words and `K`/`M`/`B`/`T`
     * suffixes (`$1,250`, `$4.5K`, `$1.25M`, `$1.25B`, `999.9k`, `500 coins`); null when none matches cleanly.
     */
    @JvmStatic
    public fun parseAmount(text: String): Double? {
        val clean = stripFormatting(text).trim()
        if (clean.isEmpty()) return null
        val match = PREFIXED_CURRENCY.find(clean)
            ?: SUFFIXED_CURRENCY.find(clean)
            ?: STANDALONE_NUMBER.matchEntire(clean)
            ?: return null
        return scaleNumber(match.groupValues[1], match.groupValues[2])
    }

    internal fun parseLabelledAmount(text: String): Double? {
        parseAmount(text)?.let { return it }
        val clean = stripFormatting(text).trim()
        val match = LEADING_AMOUNT.find(clean) ?: return null
        return scaleNumber(match.groupValues[1], match.groupValues[2])
    }

    /**
     * Parses a multiplier such as `Multiplier: 2.4x`, `x1.8`, additive `2.0x (+0.5x)` or multiplicative
     * `1.5x * 2.0x`; null when none is present.
     */
    @JvmStatic
    public fun parseMultiplier(text: String): Double? {
        val clean = stripFormatting(text).trim()
        ADDITIVE_MULTIPLIER.find(clean)?.let { return parseAdditiveMultiplier(clean, it) }
        val matches = MULTIPLIER.findAll(clean).mapNotNull { m ->
            m.groupValues[1].ifEmpty { m.groupValues[2] }.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 }
        }.toList()
        if (matches.isEmpty()) return null
        return matches.fold(1.0) { acc, value -> acc * value }.takeIf { it.isFinite() && it > 0.0 }
    }

    private fun parseAdditiveMultiplier(clean: String, additive: MatchResult): Double? {
        val base = parseSingleMultiplier(clean.substring(0, additive.range.first))
        val bonus = additive.groupValues[1].toDoubleOrNull()
        return if (base != null && bonus != null) (base + bonus).takeIf { it.isFinite() && it > 0.0 } else null
    }

    private fun parseSingleMultiplier(clean: String): Double? {
        val match = MULTIPLIER.find(clean) ?: return null
        val raw = match.groupValues[1].ifEmpty { match.groupValues[2] }
        val value = raw.toDoubleOrNull() ?: return null
        return value.takeIf { it.isFinite() && it > 0.0 }
    }

    /**
     * Parses a `delivered/total` progress pair such as `Delivered: 64/128` or `1.2K/2K`; null when none is present.
     */
    @JvmStatic
    public fun parseProgress(text: String): QuantityProgress? {
        val clean = stripFormatting(text).trim()
        val match = PROGRESS.find(clean) ?: return null
        val delivered = parseCount(match.groupValues[1]) ?: return null
        val total = parseCount(match.groupValues[2]) ?: return null
        if (total <= 0 || delivered < 0) return null
        return QuantityProgress(delivered, total)
    }

    /**
     * Parses [stack]'s display name and lore lines into a [ParsedTooltip].
     */
    @JvmStatic
    public fun parseTooltip(stack: ItemStack): ParsedTooltip =
        parseTooltip(stack.hoverName, stack.lore)

    /**
     * Parses [hoverName] and [lore] into a [ParsedTooltip].
     */
    @JvmStatic
    public fun parseTooltip(hoverName: String?, lore: List<String>): ParsedTooltip {
        val acc = TooltipAccumulator()
        for (line in lore) acc.consumeLine(line)
        if (hoverName != null) acc.consumeHoverFallback(hoverName)
        return acc.build()
    }

    /**
     * Converts a container slot [stack] into a purchasable [Listing] when its tooltip carries a positive buy/list
     * price; returns null for non-listing or sell-only items.
     */
    @JvmStatic
    @JvmOverloads
    public fun toListing(
        stack: ItemStack,
        id: String,
        source: ListingSource = ListingSource.AUCTION,
        category: String? = null,
    ): Listing? {
        if (stack.isEmpty) return null
        val parsed = parseTooltip(stack)
        val totalPrice = when {
            parsed.price != null && parsed.price > 0.0 -> parsed.price
            parsed.unitPrice != null && parsed.unitPrice > 0.0 -> parsed.unitPrice * stack.count
            else -> return null
        }
        return Listing(
            id = id,
            stack = stack.copy(),
            price = totalPrice,
            source = source,
            category = category,
            secondaryCurrency = parsed.secondaryCurrency,
            seller = parsed.seller.orEmpty(),
        )
    }

    /**
     * Converts an order-book slot [stack] into an active [BuyOrder]; returns null when no price exists or the order
     * is already completely filled.
     */
    @JvmStatic
    public fun toBuyOrder(stack: ItemStack, id: String): BuyOrder? {
        if (stack.isEmpty) return null
        val parsed = parseTooltip(stack)
        val remaining = parsed.remaining ?: stack.count
        if (remaining <= 0) return null
        val denominator = (parsed.progress?.total ?: parsed.quantity ?: stack.count).coerceAtLeast(1)
        val unitPrice = when {
            parsed.unitPrice != null && parsed.unitPrice > 0.0 -> parsed.unitPrice
            parsed.isTotalPrice && parsed.price != null && parsed.price > 0.0 -> parsed.price / denominator
            parsed.price != null && parsed.price > 0.0 -> parsed.price
            else -> return null
        }
        return BuyOrder(
            id = id,
            item = stack.item,
            unitPrice = unitPrice,
            remaining = remaining,
            buyer = parsed.seller.orEmpty(),
        )
    }

    /**
     * Converts a shop or sell-guide slot [stack] into a [SellQuote] in [category]; returns null when no positive
     * price is found.
     */
    @JvmStatic
    @JvmOverloads
    public fun toSellQuote(stack: ItemStack, category: String = "default"): SellQuote? {
        if (stack.isEmpty) return null
        val parsed = parseTooltip(stack)
        val count = stack.count.coerceAtLeast(1)
        val unitPrice = when {
            parsed.sellPrice != null && parsed.sellPrice > 0.0 ->
                if (parsed.isSellUnit) parsed.sellPrice else parsed.sellPrice / count
            parsed.unitPrice != null && parsed.unitPrice > 0.0 -> parsed.unitPrice
            parsed.price != null && parsed.price > 0.0 -> parsed.price / count
            else -> return null
        }
        return SellQuote(stack.item, unitPrice, category)
    }

    internal fun parseCount(text: String): Int? {
        val clean = stripFormatting(text).trim()
        val match = STANDALONE_NUMBER.matchEntire(clean) ?: return null
        val scaled = scaleNumber(match.groupValues[1], match.groupValues[2]) ?: return null
        if (scaled > Int.MAX_VALUE) return Int.MAX_VALUE
        return scaled.roundToInt()
    }

    internal fun hasCurrencyMarker(text: String): Boolean =
        PREFIXED_CURRENCY.containsMatchIn(text) || SUFFIXED_CURRENCY.containsMatchIn(text)

    private fun scaleNumber(numberText: String, suffix: String): Double? {
        val base = numberText.replace(",", "").toDoubleOrNull() ?: return null
        if (!base.isFinite() || base < 0.0) return null
        val factor = when (suffix.lowercase(Locale.ROOT)) {
            "k" -> 1_000.0
            "m" -> 1_000_000.0
            "b" -> 1_000_000_000.0
            "t" -> 1_000_000_000_000.0
            else -> 1.0
        }
        return (base * factor).takeIf { it.isFinite() }
    }

    private class TooltipAccumulator {
        private var price: Double? = null
        private var sellPrice: Double? = null
        private var unitPrice: Double? = null
        private var quantity: Int? = null
        private var progress: QuantityProgress? = null
        private var seller: String? = null
        private var multiplier: Double? = null
        private var secondaryCurrency = false
        private var isTotalPrice = false
        private var isSellUnit = false

        fun consumeLine(rawLine: String) {
            val clean = stripFormatting(rawLine).trim().replace(LEADING_GLYPHS, "").trim()
            if (clean.isEmpty()) return
            val labelMatch = LABEL_SPLIT.matchEntire(clean)
            if (labelMatch != null) {
                val label = labelMatch.groupValues[1].trim().lowercase(Locale.ROOT)
                consumeLabelled(label, labelMatch.groupValues[2].trim())
            } else {
                consumeUnlabelled(clean)
            }
        }

        fun consumeHoverFallback(rawHover: String) {
            val clean = stripFormatting(rawHover).trim()
            if (clean.isEmpty()) return
            if (price == null && unitPrice == null && sellPrice == null && hasCurrencyMarker(clean)) {
                parseAmount(clean)?.let { amount ->
                    price = amount
                    if (SECONDARY_WORDS.containsMatchIn(clean)) secondaryCurrency = true
                }
            }
            if (multiplier == null && clean.contains("multiplier", ignoreCase = true)) {
                multiplier = parseMultiplier(clean)
            }
        }

        fun build(): ParsedTooltip = ParsedTooltip(
            price = price,
            sellPrice = sellPrice,
            unitPrice = unitPrice,
            quantity = quantity,
            progress = progress,
            seller = seller,
            multiplier = multiplier,
        ).also {
            it.secondaryCurrency = secondaryCurrency
            it.isTotalPrice = isTotalPrice
            it.isSellUnit = isSellUnit
        }

        private fun consumeLabelled(key: String, value: String) {
            if (key in IGNORED_KEYS) return
            when {
                key in SELL_KEYS -> parseAmount(value)?.let {
                    sellPrice = it
                    isSellUnit = hasUnitCue(value)
                }
                key in UNIT_KEYS -> assignUnitPrice(value)
                key in PRICE_KEYS -> assignPrice(key, value)
                key in DELIVERED_KEYS -> parseProgress(value)?.let { progress = it }
                key in QUANTITY_KEYS -> assignQuantity(value)
                key in SELLER_KEYS -> value.takeIf { it.isNotEmpty() }?.let { seller = it }
                key in MULTIPLIER_KEYS -> parseMultiplier(value)?.let { multiplier = it }
                else -> consumeClickHint(key, value)
            }
        }

        private fun consumeClickHint(key: String, value: String) {
            if (!hasCurrencyMarker(value)) return
            when {
                "sell" in key -> parseAmount(value)?.let { if (sellPrice == null) sellPrice = it }
                "buy" in key -> parseAmount(value)?.let {
                    if (price == null) price = it
                    if (SECONDARY_WORDS.containsMatchIn(value)) secondaryCurrency = true
                }
            }
        }

        private fun assignPrice(key: String, value: String) {
            val amount = parseAmount(value) ?: return
            if (price == null) {
                price = amount
                isTotalPrice = key.startsWith("total")
            }
            if (SECONDARY_WORDS.containsMatchIn(value)) secondaryCurrency = true
        }

        private fun assignUnitPrice(value: String) {
            val amount = parseAmount(value) ?: return
            if (unitPrice == null) unitPrice = amount
            if (SECONDARY_WORDS.containsMatchIn(value)) secondaryCurrency = true
        }

        private fun assignQuantity(value: String) {
            val ratio = parseProgress(value)
            if (ratio != null) {
                if (progress == null) progress = ratio
                return
            }
            val parsed = parseCount(value) ?: parseAmount(value)?.roundToInt()
            if (parsed != null && parsed >= 0 && quantity == null) quantity = parsed
        }

        private fun consumeUnlabelled(line: String) {
            val lower = line.lowercase(Locale.ROOT)
            if (lower.startsWith("page ") || "expires" in lower) return
            if ("multiplier" in lower && multiplier == null) {
                parseMultiplier(line)?.let { multiplier = it }
            }
            if (("delivered" in lower || "filled" in lower) && progress == null) {
                parseProgress(line)?.let { progress = it }
            }
            if (!hasCurrencyMarker(line)) return
            val amount = parseAmount(line) ?: return
            if (SECONDARY_WORDS.containsMatchIn(line)) secondaryCurrency = true
            when {
                "sell" in lower && sellPrice == null -> {
                    sellPrice = amount
                    isSellUnit = hasUnitCue(lower)
                }
                hasUnitCue(lower) && unitPrice == null -> unitPrice = amount
                price == null -> price = amount
            }
        }

        private fun hasUnitCue(text: String): Boolean {
            val lower = text.lowercase(Locale.ROOT)
            return "each" in lower || "/ea" in lower || "per " in lower
        }
    }
}
