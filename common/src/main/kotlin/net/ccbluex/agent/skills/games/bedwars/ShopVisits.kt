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

package net.ccbluex.agent.skills.games.bedwars

import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.skills.ItemMatch
import net.ccbluex.agent.skills.games.TravelStep
import net.ccbluex.agent.skills.shop.Offer
import net.ccbluex.agent.skills.shop.Wish
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.entity.Player
import kotlin.math.abs

private const val SHOP_REACH = 3.0
private const val FACE_TICKS = 20
private const val FACE_TOLERANCE = 12f

/**
 * When the agent goes to the shop: not again for [AWAY_TICKS] after a purchase failed, which the shop refuses to
 * retry that long anyway. Going back each tick turned the look between keeper and generator every few ticks. After
 * [FAILS] failures in a row it stays away for [GIVE_UP_TICKS], so a shop it cannot read is not polled all round.
 *
 * @agent claude-opus-5-5
 */
internal class ShopVisits {

    private var againAt = Long.MIN_VALUE
    private var fails = 0

    fun mayVisit(tick: Long): Boolean = tick >= againAt

    fun failed(tick: Long) {
        fails++
        againAt = tick + if (fails % FAILS == 0) GIVE_UP_TICKS else AWAY_TICKS
    }

    fun bought() {
        fails = 0
    }

    companion object {
        const val AWAY_TICKS = 100L
        const val GIVE_UP_TICKS = 1200L
        const val FAILS = 3
    }
}

/**
 * Buys [wish], or takes a tick of gathering for it; false when it cannot be bought at all.
 *
 * @agent claude-opus-5-5
 */
internal suspend fun Activities.obtain(wish: Wish): Boolean {
    val offer = offer(wish) ?: return false
    if (affords(offer)) {
        shop(wish, offer)
        return true
    }
    if (isWool(wish)) say(Callout.NeedWool)
    gather(offer.currency)
    return true
}

/**
 * @agent claude-opus-5-5
 */
internal suspend fun Activities.obtainBlocks(fill: Fill): Boolean {
    val offer = defenceOffer(fill) ?: return false
    return obtain(Wish("blocks", blocks(fill), ItemMatch.of(offer.stack.item)))
}

/**
 * GEAR: buys the next wish of the ladder it can pay for, or saves up for it at the own generator.
 *
 * @agent claude-opus-5-5
 */
internal suspend fun Activities.gear() {
    while (true) {
        val wish = nextWish() ?: return
        val offer = offer(wish) ?: return
        if (affords(offer)) {
            shop(wish, offer)
        } else {
            gather(offer.currency)
            goal = "Saving up for ${wish.name}"
        }
        waitTicks(1)
    }
}

/**
 * UPGRADE: buys the team upgrade it wants, or the one it likes best of those it can pay for.
 *
 * @agent claude-opus-5-5
 */
internal suspend fun Activities.upgrade() {
    while (true) {
        val name = upgradeToBuy()?.upgrade ?: return
        val wish = Wish.upgrade(name)
        shop(wish, offer(wish) ?: return)
        waitTicks(1)
    }
}

/**
 * Walks to the shopkeeper or the upgrades keeper, turns to them and starts the purchase. After a failed purchase it
 * keeps to its generator for [ShopVisits.AWAY_TICKS] rather than going back to the shop every tick. Far from home,
 * where the keeper is out of sight, it heads home first.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal suspend fun Activities.shop(wish: Wish, offer: Offer) {
    val shop = agent.skills.shop ?: return
    val at = if (offer.upgrade != null) team.upgrader else team.shopkeeper
    if (at == null) {
        if (isOnIsland()) {
            agent.takeMovement()
            return
        }
        goal = "Heading home for ${wish.name}"
        plan.bridge(game, null)
        wayHome.heading(tick, self.position().distanceTo(team.spawn))
        travel.bridgeTo(agent, team.spawn, 2.0, tick)
        return
    }
    if (!shopVisits.mayVisit(tick)) {
        gather(offer.currency)
        return
    }
    goal = "Buying ${wish.name}"
    plan.bridge(game, null)
    while (!Travel.isWithin(self.position(), at, SHOP_REACH)) {
        val status = if (isOnIsland()) {
            travel.walk(agent, at, SHOP_REACH - 1.5)
        } else {
            wayHome.heading(tick, self.position().distanceTo(team.spawn))
            travel.bridgeTo(agent, at, SHOP_REACH - 1.5, tick)
        }
        if (status == TravelStep.BLOCKED) return
        waitTicks(1)
    }
    val face = at.add(0.0, Player.DEFAULT_EYE_HEIGHT.toDouble(), 0.0)
    var turned = 0
    while (!faces(face) && turned++ < FACE_TICKS) {
        agent.takeMovement()
        look(face)
        waitTicks(1)
    }
    agent.takeMovement()
    look(face)
    if (shop.buy(wish)) {
        purchasing = offer.upgrade ?: ""
    } else {
        shopVisits.failed(tick)
        gather(offer.currency)
    }
}

private fun Activities.faces(point: Vec3): Boolean {
    val want = ViewRotation.fromVector(point.subtract(eyes()))
    val sent = agent.body.sentRotation
    return abs(Mth.wrapDegrees(want.yRot - sent.yRot)) <= FACE_TOLERANCE && abs(want.xRot - sent.xRot) <= FACE_TOLERANCE
}

/**
 * Finishes the last started purchase, resetting or recording failures in [ShopVisits].
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal fun Activities.bought() {
    val upgrade = purchasing
    purchasing = null
    rethink()
    when (agent.skills.shop?.lastPurchase) {
        true -> {
            shopVisits.bought()
            if (!upgrade.isNullOrEmpty()) say(Callout.BoughtUpgrade(upgrade))
        }
        false -> shopVisits.failed(tick)
        null -> Unit
    }
}
