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
import net.ccbluex.agent.skills.ItemMatch
import net.ccbluex.agent.world.Slot

/**
 * Identifies a clickable slot in the container portion of an open chest menu.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public sealed interface MenuButton {

    public fun matches(slot: Slot): Boolean

    /**
     * Matches any top-container slot whose item matches [match].
     *
     * @agent gemini-4-neon
     */
    public data class ByItem(public val match: ItemMatch) : MenuButton {
        override fun matches(slot: Slot): Boolean = !slot.isPlayerInventory && match.matches(slot.item)
    }

    /**
     * Matches any top-container slot whose display name contains [text], ignoring formatting codes.
     *
     * @agent gemini-4-neon
     */
    public data class ByName @JvmOverloads constructor(
        public val text: String,
        public val ignoreCase: Boolean = true,
    ) : MenuButton {
        override fun matches(slot: Slot): Boolean {
            if (slot.isPlayerInventory || slot.item.isEmpty) return false
            val name = slot.item.hoverName?.let(::stripFormatting) ?: return false
            return name.contains(text, ignoreCase = ignoreCase)
        }
    }

    /**
     * Matches any top-container slot with a lore line containing [text], ignoring formatting codes.
     *
     * @agent gemini-4-neon
     */
    public data class ByLore @JvmOverloads constructor(
        public val text: String,
        public val ignoreCase: Boolean = true,
    ) : MenuButton {
        override fun matches(slot: Slot): Boolean {
            if (slot.isPlayerInventory || slot.item.isEmpty) return false
            return slot.item.lore.any { stripFormatting(it).contains(text, ignoreCase = ignoreCase) }
        }
    }

    /**
     * Matches the exact top-container [slotIndex].
     *
     * @agent gemini-4-neon
     */
    public data class BySlot(public val slotIndex: Int) : MenuButton {
        override fun matches(slot: Slot): Boolean = !slot.isPlayerInventory && slot.index == slotIndex
    }

    /**
     * Matches a top-container slot satisfying every non-null criterion among [item], [name] and [lore].
     *
     * @agent gemini-4-neon
     */
    public data class Matching @JvmOverloads constructor(
        public val item: ItemMatch? = null,
        public val name: String? = null,
        public val lore: String? = null,
        public val ignoreCase: Boolean = true,
    ) : MenuButton {
        override fun matches(slot: Slot): Boolean {
            if (slot.isPlayerInventory || slot.item.isEmpty) return false
            if (item != null && !item.matches(slot.item)) return false
            if (name != null) {
                val plain = slot.item.hoverName?.let(::stripFormatting) ?: return false
                if (!plain.contains(name, ignoreCase = ignoreCase)) return false
            }
            if (lore != null) {
                val hasLore = slot.item.lore.any { stripFormatting(it).contains(lore, ignoreCase = ignoreCase) }
                if (!hasLore) return false
            }
            return true
        }
    }

    /**
     * Matches a top-container listing slot for [item] whose parsed tooltip price is at most [maxPrice] (and matches
     * [seller] when both are present), preventing clicks on overpriced spoof listings of the same item.
     *
     * @agent gemini-4-neon
     */
    public data class ByListing @JvmOverloads constructor(
        public val item: ItemMatch,
        public val maxPrice: Double,
        public val seller: String = "",
        public val minCount: Int = 1,
    ) : MenuButton {
        override fun matches(slot: Slot): Boolean {
            if (slot.isPlayerInventory || slot.item.isEmpty || !item.matches(slot.item)) return false
            if (slot.item.count < minCount) return false
            val parsed = PriceParser.parseTooltip(slot.item)
            val price = parsed.price
            if (price != null && price > maxPrice * 1.001) return false
            val slotSeller = parsed.seller
            if (seller.isNotEmpty() && !slotSeller.isNullOrEmpty() && !slotSeller.equals(seller, ignoreCase = true)) {
                return false
            }
            return true
        }
    }
}

/**
 * Navigation controls and timing budgets for a paged server chest menu.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class MenuSpec @JvmOverloads constructor(
    public val nextPage: MenuButton = MenuButton.ByName("Next"),
    public val previousPage: MenuButton = MenuButton.ByName("Previous"),
    public val confirm: MenuButton? = MenuButton.ByName("Confirm"),
    public val maxPages: Int = 8,
    public val openTimeoutTicks: Int = 60,
    public val pageDelayTicks: Int = 6,
    public val fillGraceTicks: Int = 12,
)

/**
 * Result of driving a server chest GUI.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public sealed interface MenuOutcome {

    /**
     * Completed the menu flow with [clicks] container clicks and [itemsMoved] items deposited.
     *
     * @agent gemini-4-neon
     */
    public data class Succeeded @JvmOverloads constructor(
        public val clicks: Int,
        public val itemsMoved: Int = 0,
    ) : MenuOutcome

    /**
     * Scanned [pagesScanned] pages without finding the wanted button.
     *
     * @agent gemini-4-neon
     */
    public data class NotFound(public val pagesScanned: Int) : MenuOutcome

    /**
     * Exceeded the tick budget while waiting on [stage].
     *
     * @agent gemini-4-neon
     */
    public data class TimedOut(public val stage: String) : MenuOutcome

    /**
     * Stopped early because of [reason], such as combat damage or an unexpected menu close.
     *
     * @agent gemini-4-neon
     */
    public data class Interrupted(public val reason: String) : MenuOutcome
}

internal fun stripFormatting(text: String): String = PriceParser.stripFormatting(text)

/**
 * Delivered-versus-total item count read from an order tooltip such as `Delivered: 64/128`.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class QuantityProgress(
    public val delivered: Int,
    public val total: Int,
) {
    /**
     * Items still left to deliver; never negative.
     */
    public val remaining: Int
        get() = (total - delivered).coerceAtLeast(0)
}

/**
 * Structured price, order-depth, seller and multiplier data extracted from a container slot's name and lore.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class ParsedTooltip @JvmOverloads constructor(
    public val price: Double? = null,
    public val sellPrice: Double? = null,
    public val unitPrice: Double? = null,
    public val quantity: Int? = null,
    public val progress: QuantityProgress? = null,
    public val seller: String? = null,
    public val multiplier: Double? = null,
) {
    /**
     * Whether any parsed currency string used a secondary currency word such as shards, tokens or gems.
     */
    public var secondaryCurrency: Boolean = false
        internal set

    internal var isTotalPrice: Boolean = false
    internal var isSellUnit: Boolean = false

    /**
     * Remaining quantity from [progress] when present, else [quantity].
     */
    public val remaining: Int?
        get() = progress?.remaining ?: quantity
}
