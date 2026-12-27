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

private val FORMAT_CODES = Regex("§.")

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

internal fun stripFormatting(text: String): String = text.replace(FORMAT_CODES, "")
