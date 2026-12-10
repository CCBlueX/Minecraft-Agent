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

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.horizontalDistanceTo
import net.ccbluex.agent.skills.aimAt
import net.ccbluex.agent.skills.games.TravelStep
import net.ccbluex.agent.skills.shop.Currency
import net.ccbluex.agent.skills.shop.Wishes
import net.ccbluex.agent.tick.tickConditional
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.ContainerInput
import net.ccbluex.agent.world.ContainerMenu
import net.ccbluex.agent.world.InteractionHand
import java.util.Locale
import kotlin.math.abs

/**
 * A leader this close to a generator or a dropped resource has it.
 */
internal const val OCCUPIED = 3.0

private const val HAND_REACH = 2.5
private const val SPARE_IRON = 12
private const val SPARE_GOLD = 4
private const val ORE_WAIT_TICKS = 300
private const val ORE_REST_TICKS = 900
private const val RETRY_TICKS = 1200
private const val ENOUGH_EMERALDS = 6
private const val OPEN_TICKS = 20
private const val SPARE_CLICK_TICKS = 2

/**
 * GATHER: fills the team chest with what the agent has to spare, else stands on the own generator of what it saves
 * for next.
 *
 * @agent claude-opus-5-5
 */
internal suspend fun Activities.gatherUp() {
    while (true) {
        if (!spare()) gather(nextWish()?.let(::offer)?.currency ?: Currency.IRON)
        waitTicks(1)
    }
}

/**
 * One tick on the own generator of [resource], or the iron one; between iron and gold when they lie side by side.
 * A leader standing there has it.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal fun Activities.gather(resource: Currency) {
    val generator = ownGenerator(resource) ?: ownGenerator(Currency.IRON)
    if (generator == null) {
        guard(team.spawn, "Waiting")
        return
    }
    var at = generator.position
    val other = ownGenerator(if (generator.resource == Currency.GOLD) Currency.IRON else Currency.GOLD)
    if (other != null && other.position.horizontalDistanceTo(at) < 3.5) at = at.add(other.position).scale(0.5)
    val mate = leaders().firstOrNull { it.position().distanceTo(at) < OCCUPIED }
    if (mate != null) {
        val aside = team.spawn.subtract(at).horizontal()
        val spot = if (aside.lengthSqr() < 1.0E-3) team.spawn else at.add(aside.normalize().scale(OCCUPIED + 1))
        guard(spot, "Leaving the generator to ${mate.scoreboardName}")
        return
    }
    goal = "Collecting ${resource.name.lowercase(Locale.ROOT)}"
    plan.bridge(game, null)
    val distance = self.position().horizontalDistanceTo(at)
    when {
        !isOnIsland() && distance > Activities.ISLAND -> travel.bridgeTo(agent, at, 0.3, tick)
        distance > 0.5 -> travel.walk(agent, at, 0.4)
        else -> agent.takeMovement()
    }
}

private fun Activities.guard(spot: Vec3, text: String) {
    goal = text
    plan.bridge(game, null)
    if (self.position().horizontalDistanceTo(spot) > 1.5) {
        travel.walk(agent, spot, 1.0)
    } else {
        agent.takeMovement()
    }
}

/**
 * @agent claude-opus-5-5
 */
internal fun Activities.ownGenerator(resource: Currency): Generator? =
    senses.generators.firstOrNull { it.team == team.name && it.resource == resource }

/**
 * @agent claude-opus-5-5
 */
internal fun Activities.neutralGenerator(resource: Currency): Generator? {
    val here = self.position()
    return senses.generators.filter { it.team == null && it.resource == resource }
        .minByOrNull { it.position.distanceToSqr(here) }
}

/**
 * DIAMONDS and EMERALDS: wool for the way first, then over to the nearest generator of [resource], where it takes
 * what lies there and waits a little for more; then it goes to spend it and comes back later.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal suspend fun Activities.ore(resource: Currency) {
    val name = if (resource == Currency.EMERALD) "emeralds" else "diamonds"
    while (!hasEnough(resource)) {
        if (!stepOre(resource, name)) return
        waitTicks(1)
    }
}

private suspend fun Activities.stepOre(resource: Currency, name: String): Boolean {
    if (count(Wishes.WOOL) < TRAVEL_WOOL && isOnIsland()) {
        return obtain(Wishes.wool(16, 0.0))
    }
    val at = neutralGenerator(resource)?.position ?: return false
    goal = "Getting $name"
    if (!isAtGenerator(at)) {
        if (travel.bridgeTo(agent, at, 0.5, tick) == TravelStep.BLOCKED) {
            oreAgainAt[resource] = tick + RETRY_TICKS
            return false
        }
        plan.bridge(game, agent.navigator.placesAhead)
        return true
    }
    if (!waitForDrops(resource, at)) {
        oreAgainAt[resource] = tick + ORE_REST_TICKS
        return false
    }
    return true
}

/**
 * Stands on the generator at [at] while drops keep coming; false once none came for a while, true when it got
 * pushed off or has enough.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
private suspend fun Activities.waitForDrops(resource: Currency, at: Vec3): Boolean {
    plan.bridge(game, null)
    var held = count(resource)
    var since = tick
    while (isAtGenerator(at) && !hasEnough(resource)) {
        if (self.position().horizontalDistanceTo(at) > 0.6) {
            travel.walk(agent, at, 0.5)
            since = tick
        } else {
            agent.takeMovement()
        }
        val now = count(resource)
        if (now != held) {
            held = now
            since = tick
        }
        if (tick - since > ORE_WAIT_TICKS * (0.5 + traits.patience)) return false
        waitTicks(1)
    }
    return true
}

private fun Activities.isAtGenerator(at: Vec3): Boolean {
    val here = self.position()
    return here.horizontalDistanceTo(at) <= 2.5 && abs(here.y - at.y) <= 2
}

private fun Activities.hasEnough(resource: Currency): Boolean {
    if (resource == Currency.EMERALD) return count(Currency.EMERALD) >= ENOUGH_EMERALDS
    val wanted = wantedUpgrade() ?: return true
    return count(Currency.DIAMOND) >= wanted.price
}

/**
 * Takes what the agent will not need to the team chest, for its leaders; false with nothing to spare or no leader.
 * Whole stacks move with a shift click spaced across ticks, so a stack bigger than what is spare stays.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal suspend fun Activities.spare(): Boolean {
    if (tick < chestAgainAt || leaders().isEmpty()) return false
    val spare = Currency.entries.associateWith { maxOf(0, count(it) - need(it)) }
    val worth = (spare[Currency.IRON] ?: 0) >= SPARE_IRON || (spare[Currency.GOLD] ?: 0) >= SPARE_GOLD ||
        (spare[Currency.EMERALD] ?: 0) > 0 || (spare[Currency.DIAMOND] ?: 0) > 0
    if (!worth) return false
    val chest = team.chest ?: return false
    if (!openTeamChest(chest)) {
        chestAgainAt = tick + RETRY_TICKS
        return true
    }
    val body = agent.body
    val moved = body.containerMenu?.let { depositSpare(spare) } ?: 0
    body.closeContainer()
    body.swing(InteractionHand.MAIN_HAND)
    if (moved > 0) say(Callout.LeftResources(moved)) else chestAgainAt = tick + RETRY_TICKS
    return true
}

private suspend fun Activities.openTeamChest(chest: BlockPos): Boolean {
    val at = Vec3.atBottomCenterOf(chest)
    goal = "Filling the team chest"
    plan.bridge(game, null)
    while (!Travel.isWithin(self.position(), at, HAND_REACH + 0.5)) {
        if (travel.walk(agent, at, HAND_REACH - 1) == TravelStep.BLOCKED) return false
        waitTicks(1)
    }
    val body = agent.body
    if (body.containerMenu != null) return true
    agent.aimAt(chest)?.let { agent.navigator.useItemOn(InteractionHand.MAIN_HAND, it) }
    return !tickConditional(OPEN_TICKS) {
        agent.takeMovement()
        body.containerMenu != null
    }
}

private suspend fun Activities.depositSpare(spare: Map<Currency, Int>): Int {
    val body = agent.body
    val clicked = HashSet<Int>()
    var moved = 0
    for ((currency, amount) in spare) {
        var left = amount
        while (left > 0) {
            val menu: ContainerMenu = body.containerMenu ?: return moved
            val slot = menu.slots.firstOrNull {
                it.index !in clicked && it.isPlayerInventory && it.item.`is`(currency.item) && it.item.count <= left
            } ?: break
            clicked += slot.index
            left -= slot.item.count
            moved += slot.item.count
            agent.takeMovement()
            body.clickContainer(slot.index, 0, ContainerInput.QUICK_MOVE)
            waitTicks(SPARE_CLICK_TICKS)
        }
    }
    return moved
}
