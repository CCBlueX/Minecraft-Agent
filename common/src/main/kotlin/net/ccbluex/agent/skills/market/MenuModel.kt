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
import net.ccbluex.agent.skills.isOffered
import net.ccbluex.agent.skills.maps.stripFormatting
import net.ccbluex.agent.world.Slot

/**
 * What to click in a server's menu.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
@ExperimentalAgentApi
public sealed interface MenuButton {
    public fun matches(slot: Slot): Boolean

    /**
     * Whether [slot] matches this button when prices are read with [prices].
     *
     * @agent gemini-4-neon
     */
    public fun matches(slot: Slot, prices: PriceParser): Boolean = matches(slot)

    public data class ByItem(public val match: ItemMatch) : MenuButton {
        override fun matches(slot: Slot): Boolean = !slot.isPlayerInventory && match.matches(slot.item)
    }

    /**
     * A button whose name contains [text], in any case and formatting.
     */
    public data class ByName(public val text: String) : MenuButton {
        override fun matches(slot: Slot): Boolean =
            slot.isOffered && PriceParser.stripFormatting(slot.item.hoverName.orEmpty()).contains(text, true)
    }

    public data class ByLore(public val text: String) : MenuButton {
        override fun matches(slot: Slot): Boolean =
            slot.isOffered && slot.item.lore.any { PriceParser.stripFormatting(it).contains(text, true) }
    }

    public data class BySlot(public val slotIndex: Int) : MenuButton {
        override fun matches(slot: Slot): Boolean = !slot.isPlayerInventory && slot.index == slotIndex
    }

    public data class AllOf(public val buttons: List<MenuButton>) : MenuButton {
        public constructor(vararg buttons: MenuButton) : this(buttons.toList())

        override fun matches(slot: Slot): Boolean = buttons.all { it.matches(slot) }

        override fun matches(slot: Slot, prices: PriceParser): Boolean = buttons.all { it.matches(slot, prices) }
    }

    /**
     * The same stack of the same seller for no more than it was seen for.
     */
    public data class ByListing @JvmOverloads constructor(
        public val item: ItemMatch,
        public val maxPrice: Double,
        public val seller: String = "",
        public val minCount: Int = 1,
        public val secondaryCurrency: Boolean = false,
    ) : MenuButton {
        override fun matches(slot: Slot): Boolean = matches(slot, PriceParser.DEFAULT)

        override fun matches(slot: Slot, prices: PriceParser): Boolean {
            if (!slot.isOffered || !item.matches(slot.item) || slot.item.count < minCount) return false
            val offer = prices.parseTooltip(slot.item)
            val price = offer.price?.takeIf { it > 0.0 } ?: offer.unitPrice?.times(slot.item.count)
            if (price == null || price <= 0.0 || offer.secondaryCurrency != secondaryCurrency) return false
            val isSameSeller = seller.isEmpty() || offer.seller?.equals(seller, ignoreCase = true) ?: true
            return isSameSeller && price <= maxPrice * 1.001
        }
    }
}

/**
 * How a server's menus work: their buttons, how long they take and how their tooltips name prices.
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
    public val prices: PriceParser = PriceParser.DEFAULT,
)

/**
 * How working through a menu ended.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public sealed interface MenuOutcome {
    public data class Succeeded @JvmOverloads constructor(
        public val clicks: Int,
        public val itemsMoved: Int = 0,
    ) : MenuOutcome

    public data class NotFound(public val pagesScanned: Int) : MenuOutcome

    public data class TimedOut(public val stage: String) : MenuOutcome

    public data class Interrupted(public val reason: String) : MenuOutcome
}
