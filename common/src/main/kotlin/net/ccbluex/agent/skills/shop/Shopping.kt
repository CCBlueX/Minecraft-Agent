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

package net.ccbluex.agent.skills.shop

import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.AgentBody
import net.ccbluex.agent.skills.closeOpenContainer

/**
 * The built-in [Shop]: a tick after [buy] it runs the [Counter] until that is done, then counts the purchase
 * as bought once the price left the inventory and any bought item arrived, closing the shop menu, which would hold
 * the agent's hands and feet. A failed one keeps [buy] refusing for [RETRY_TICKS].
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal class Shopping(
    private val body: AgentBody,
    override val catalogue: Catalogue,
    private val counter: Counter,
) : Shop {

    private var ticks = 0L
    private var retryAt = 0L

    private var offer: Offer? = null
    private var before = 0
    private var beforeItem = 0
    private var step = 0
    private var countedFrom = -1

    override var lastPurchase: Boolean? = null
        private set

    override val isBuying: Boolean
        get() = offer != null

    /** @agent gemini-4-neon */
    override fun buy(wish: Wish): Boolean {
        if (offer != null || ticks < retryAt) return false
        val next = catalogue.offer(wish) ?: return false
        val inventory = body.player.inventory
        if (!inventory.affords(next)) return false
        offer = next
        before = inventory.money(next.currency)
        beforeItem = if (next.upgrade == null) inventory.countItem(next.stack.item) else 0
        step = -1
        countedFrom = -1
        return true
    }

    /** @agent gemini-4-neon */
    override fun tick(agent: Agent) {
        ticks++
        val offer = offer ?: return
        if (!body.player.isAlive) {
            finish(agent, offer, bought = false)
            return
        }
        if (agent.skills.fight?.target != null || agent.skills.voidRescue?.isRescuing == true) {
            abort()
            return
        }
        agent.takeMovement()
        step++
        if (step == 0) return
        confirmPurchase(agent, offer)
    }

    private fun abort() {
        offer = null
        lastPurchase = null
        body.closeOpenContainer()
    }

    private fun confirmPurchase(agent: Agent, offer: Offer) {
        val inventory = body.player.inventory
        val paid = inventory.money(offer.currency) <= before - offer.price
        val gained = offer.upgrade != null || inventory.countItem(offer.stack.item) > beforeItem
        val confirmed = paid && gained
        if (countedFrom < 0) {
            if (confirmed) {
                finish(agent, offer, bought = true)
            } else if (!counter.step(offer, step - 1) || step >= MAX_TICKS) {
                countedFrom = step
            }
            return
        }
        if (confirmed || step - countedFrom >= CONFIRM_TICKS) finish(agent, offer, confirmed)
    }

    private fun finish(agent: Agent, offer: Offer, bought: Boolean) {
        this.offer = null
        lastPurchase = bought
        if (body.containerMenu != null) body.closeContainer()
        if (bought) {
            agent.decide("Bought ${offer.upgrade ?: offer.stack.item}", offer.price.toDouble(), offer.currency.name)
        } else {
            retryAt = ticks + RETRY_TICKS
            agent.logger.debug("Could not buy {}", offer)
        }
    }

    private companion object {
        const val RETRY_TICKS = 100
        const val MAX_TICKS = 600
        const val CONFIRM_TICKS = 10
    }
}
