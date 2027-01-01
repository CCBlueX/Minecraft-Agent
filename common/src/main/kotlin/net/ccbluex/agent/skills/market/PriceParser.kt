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
import net.ccbluex.agent.math.copy
import net.ccbluex.agent.world.item.ItemStack

/**
 * How many of [total] an order already got.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class QuantityProgress(
    public val delivered: Int,
    public val total: Int,
) {
    public val remaining: Int get() = (total - delivered).coerceAtLeast(0)
}

/**
 * What a menu item's tooltip says about a trade.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class ParsedTooltip @JvmOverloads constructor(
    public val price: Double? = null,
    public val isTotalPrice: Boolean = false,
    public val sellPrice: Double? = null,
    public val isSellPricePerItem: Boolean = false,
    public val unitPrice: Double? = null,
    public val quantity: Int? = null,
    public val progress: QuantityProgress? = null,
    public val seller: String? = null,
    public val multiplier: Double? = null,
    public val secondaryCurrency: Boolean = false,
) {
    public val remaining: Int? get() = progress?.remaining ?: quantity
}

/**
 * Reads money and trades out of a server's texts. [currencies] are the words its money goes by besides `$`, `€` and
 * `£`, and [secondaryCurrencies] the words of anything else it sells for.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public class PriceParser @JvmOverloads constructor(
    currencies: Set<String> = emptySet(),
    secondaryCurrencies: Set<String> = emptySet(),
) {
    private val suffixed = Regex(
        """(?<![A-Za-z0-9])$NUMBER\s*(?:[$€£]|${oneOf(currencies + secondaryCurrencies + UNIT_CUES)})(?![A-Za-z0-9])""",
        RegexOption.IGNORE_CASE,
    )
    private val secondary = secondaryCurrencies.takeIf { it.isNotEmpty() }
        ?.let { Regex("""\b(?:${oneOf(it)})\b""", RegexOption.IGNORE_CASE) }

    public fun parseAmount(text: String): Double? {
        val clean = stripFormatting(text).trim()
        val match = PREFIXED.find(clean) ?: suffixed.find(clean) ?: BARE_NUMBER.matchEntire(clean)
        return match?.let(::amount)
    }

    /**
     * [parseAmount], or the number [text] starts with.
     */
    public fun parseLeadingAmount(text: String): Double? =
        parseAmount(text) ?: LEADING_NUMBER.find(stripFormatting(text).trim())?.let(::amount)

    public fun parseTooltip(stack: ItemStack): ParsedTooltip = parseTooltip(stack.hoverName, stack.lore)

    public fun parseTooltip(hoverName: String?, lore: List<String>): ParsedTooltip {
        val named = lore.fold(ParsedTooltip()) { known, line -> withLine(known, trimmed(line)) }
        val name = trimmed(hoverName.orEmpty())
        val isUnpriced = named.price == null && named.unitPrice == null && named.sellPrice == null
        val amount = if (isUnpriced && isMoney(name)) parseAmount(name) else null
        return named.copy(
            price = named.price ?: amount,
            secondaryCurrency = named.secondaryCurrency || amount != null && isSecondary(name),
            multiplier = named.multiplier ?: if ("multiplier" in name.lowercase()) parseMultiplier(name) else null,
        )
    }

    @JvmOverloads
    public fun toListing(
        stack: ItemStack,
        id: String,
        source: ListingSource = ListingSource.AUCTION,
        category: String? = null,
    ): Listing? {
        val offer = parseTooltip(stack)
        val price = offer.price?.takeIf { it > 0.0 } ?: offer.unitPrice?.times(stack.count)
        if (stack.isEmpty || price == null || price <= 0.0) return null
        return Listing(id, stack.copy(), price, source, category, offer.secondaryCurrency, offer.seller.orEmpty())
    }

    public fun toBuyOrder(stack: ItemStack, id: String): BuyOrder? {
        val offer = parseTooltip(stack)
        val remaining = offer.remaining ?: stack.count
        val total = (offer.progress?.total ?: offer.quantity ?: stack.count).coerceAtLeast(1)
        val unitPrice = offer.unitPrice?.takeIf { it > 0.0 }
            ?: offer.price?.let { if (offer.isTotalPrice) it / total else it }
        if (stack.isEmpty || remaining <= 0 || unitPrice == null || unitPrice <= 0.0) return null
        return BuyOrder(id, stack.item, unitPrice, remaining, offer.seller.orEmpty())
    }

    @JvmOverloads
    public fun toSellQuote(stack: ItemStack, category: String = "default"): SellQuote? {
        val offer = parseTooltip(stack)
        val count = stack.count.coerceAtLeast(1)
        val unitPrice = offer.sellPrice?.takeIf { it > 0.0 }?.let { if (offer.isSellPricePerItem) it else it / count }
            ?: offer.unitPrice?.takeIf { it > 0.0 }
            ?: offer.price?.div(count)
        if (stack.isEmpty || unitPrice == null || unitPrice <= 0.0) return null
        return SellQuote(stack.item, unitPrice, category)
    }

    private fun isMoney(text: String) = PREFIXED.containsMatchIn(text) || suffixed.containsMatchIn(text)

    private fun isSecondary(text: String) = secondary?.containsMatchIn(text) == true

    private fun withLine(known: ParsedTooltip, line: String): ParsedTooltip {
        val labelled = LABEL.matchEntire(line) ?: return withPlainLine(known, line)
        val label = labelled.groupValues[1].trim().lowercase()
        val value = labelled.groupValues[2].trim()
        val amount = parseAmount(value)
        return when (label) {
            in IGNORED_KEYS -> known
            in SELL_KEYS -> if (amount == null) known else withSellPrice(known, amount, value)
            in UNIT_KEYS -> withUnitPrice(known, amount, value)
            in PRICE_KEYS -> withPrice(known, amount, value, label.startsWith("total"))
            in DELIVERED_KEYS -> known.copy(progress = parseProgress(value) ?: known.progress)
            in QUANTITY_KEYS -> withQuantity(known, value)
            in SELLER_KEYS -> known.copy(seller = value)
            in MULTIPLIER_KEYS -> known.copy(multiplier = parseMultiplier(value) ?: known.multiplier)
            else -> when {
                !isMoney(value) || amount == null -> known
                "sell" in label -> known.copy(sellPrice = known.sellPrice ?: amount)
                "buy" in label -> withPrice(known, amount, value, isTotal = false)
                else -> known
            }
        }
    }

    private fun withPlainLine(known: ParsedTooltip, line: String): ParsedTooltip {
        val lower = line.lowercase()
        if (lower.startsWith("page ") || "expires" in lower) return known
        val read = known.copy(
            multiplier = known.multiplier ?: if ("multiplier" in lower) parseMultiplier(line) else null,
            progress = known.progress ?: if (PROGRESS_CUES.any { it in lower }) parseProgress(line) else null,
        )
        val amount = if (isMoney(line)) parseAmount(line) else null
        return when {
            amount == null -> read
            "sell" in lower && read.sellPrice == null -> withSellPrice(read, amount, line)
            isPerItem(line) && read.unitPrice == null -> withUnitPrice(read, amount, line)
            else -> withPrice(read, amount, line, isTotal = false)
        }
    }

    private fun withSellPrice(known: ParsedTooltip, amount: Double, text: String) =
        known.copy(sellPrice = amount, isSellPricePerItem = isPerItem(text))

    private fun withUnitPrice(known: ParsedTooltip, amount: Double?, text: String) = known.copy(
        unitPrice = known.unitPrice ?: amount,
        secondaryCurrency = known.secondaryCurrency || amount != null && isSecondary(text),
    )

    private fun withPrice(known: ParsedTooltip, amount: Double?, text: String, isTotal: Boolean) = known.copy(
        price = known.price ?: amount,
        isTotalPrice = if (known.price == null && amount != null) isTotal else known.isTotalPrice,
        secondaryCurrency = known.secondaryCurrency || amount != null && isSecondary(text),
    )

    private fun withQuantity(known: ParsedTooltip, text: String): ParsedTooltip {
        val progress = parseProgress(text)
        if (progress != null) return known.copy(progress = known.progress ?: progress)
        return known.copy(quantity = known.quantity ?: parseLeadingAmount(text)?.toInt())
    }

    public companion object {
        private const val NUMBER = """([0-9][0-9,]*(?:\.[0-9]+)?)\s*([kKmMbBtT])?"""
        private const val FACTOR = """([0-9]+(?:\.[0-9]+)?)"""
        private val PREFIXED = Regex("""[$€£]\s*$NUMBER(?![A-Za-z0-9])""")
        private val BARE_NUMBER = Regex(NUMBER)
        private val LEADING_NUMBER = Regex("""^$NUMBER(?=\s|$|[(\[,])""")
        private val PROGRESS = Regex("""$NUMBER\s*(?:/|\bof\b)\s*$NUMBER""", RegexOption.IGNORE_CASE)
        private val MULTIPLIER = Regex("""(?<![A-Za-z0-9])(?:$FACTOR\s*[xX]|[xX]\s*$FACTOR)(?![A-Za-z0-9])""")
        private val ADDED_MULTIPLIER = Regex("""\(\s*\+\s*$FACTOR\s*[xX]\b""")
        private val LABEL = Regex("""([A-Za-z][A-Za-z\s]{0,22})\s*:\s*(.+)""")
        private val LEADING_GLYPHS = Regex("""^[\s•▪▸▹»>\-*|⚔￦★⚡♦]+""")

        private val UNIT_CUES = setOf("each", "/ea", "per item")
        private val PROGRESS_CUES = setOf("delivered", "filled")
        private val PRICE_KEYS =
            setOf("price", "buy", "buy price", "cost", "total", "total price", "bin", "bid", "value")
        private val SELL_KEYS = setOf("sell", "sell price", "sell value")
        private val UNIT_KEYS = setOf("each", "unit", "unit price", "price each", "per item", "paying", "pay", "rate")
        private val DELIVERED_KEYS = setOf("delivered", "filled", "progress", "collected")
        private val QUANTITY_KEYS =
            setOf("quantity", "qty", "amount", "count", "remaining", "needed", "left", "stock")
        private val SELLER_KEYS = setOf("seller", "owner", "player", "by", "buyer", "ordered by", "creator")
        private val MULTIPLIER_KEYS = setOf("multiplier", "sell multiplier", "bonus")
        private val IGNORED_KEYS = setOf("expires", "time", "time left", "ends in", "page", "status", "rarity")

        @JvmField
        public val DEFAULT: PriceParser = PriceParser()

        @JvmStatic
        public fun stripFormatting(text: String): String = PlainText.of(text)

        /**
         * All the factors in [text] multiplied, as in `2x (+0.5x)` or `1.5x x2`.
         */
        @JvmStatic
        public fun parseMultiplier(text: String): Double? {
            val clean = stripFormatting(text)
            val added = ADDED_MULTIPLIER.find(clean)
            val factors = MULTIPLIER.findAll(added?.let { clean.substring(0, it.range.first) } ?: clean)
                .map { it.groupValues[1].ifEmpty { it.groupValues[2] }.toDouble() }
                .toList()
            if (factors.isEmpty()) return null
            val product = factors.fold(1.0, Double::times) + (added?.groupValues?.get(1)?.toDouble() ?: 0.0)
            return product.takeIf { it.isFinite() && it > 0.0 }
        }

        @JvmStatic
        public fun parseProgress(text: String): QuantityProgress? {
            val (delivered, deliveredScale, total, totalScale) =
                PROGRESS.find(stripFormatting(text))?.destructured ?: return null
            return QuantityProgress(scaled(delivered, deliveredScale).toInt(), scaled(total, totalScale).toInt())
                .takeIf { it.total > 0 }
        }

        private fun trimmed(line: String) = stripFormatting(line).replace(LEADING_GLYPHS, "").trim()

        private fun isPerItem(text: String): Boolean =
            listOf("each", "/ea", "per ").any { text.contains(it, ignoreCase = true) }

        private fun amount(match: MatchResult) = scaled(match.groupValues[1], match.groupValues[2])

        private fun scaled(number: String, scale: String): Double = number.replace(",", "").toDouble() *
            when (scale.lowercase()) {
                "k" -> 1.0E3
                "m" -> 1.0E6
                "b" -> 1.0E9
                "t" -> 1.0E12
                else -> 1.0
            }

        private fun oneOf(words: Set<String>) = words.joinToString("|", transform = Regex::escape)
    }
}
