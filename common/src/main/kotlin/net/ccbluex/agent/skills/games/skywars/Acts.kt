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

package net.ccbluex.agent.skills.games.skywars

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.horizontalDistanceTo
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.skills.ItemMatch
import net.ccbluex.agent.skills.Throws
import net.ccbluex.agent.skills.games.TravelStep
import net.ccbluex.agent.skills.hold
import net.ccbluex.agent.skills.slotOf
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.entity.ItemEntity
import net.ccbluex.agent.world.entity.LivingEntity
import net.ccbluex.agent.world.item.Items
import kotlin.math.abs

private const val ARRIVAL_HEIGHT = 2.0
private const val PEARL_TICKS = 100
private const val PEARL_WAIT_TICKS = 40

/**
 * Works on [plan] until it is done or out of reach; what to leave alone for a while, or null.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal suspend fun Round.act(plan: Plan): Any? = when (plan.activity) {
    Activity.LOOT -> {
        loot({ chestsNear(island, OWN_CHEST_RANGE) }, "a chest", leftovers = true)
        null
    }
    Activity.MIDDLE -> {
        val point = plan.point
        if (plan.chests.isEmpty() && point != null) {
            stay(point, MIDDLE_WITHIN, "the middle", "Waiting for the refill")
        } else {
            loot({ middleChests() }, "the middle", leftovers = true)
            null
        }
    }
    Activity.RAID -> raid(plan)
    Activity.HUNT -> hunt(plan)
    Activity.GATHER -> plan.point?.let { gather(it) }
    Activity.PICKUP -> pickup(plan)
    Activity.HOLD -> holdSpot("Holding its ground", counts = true)
    Activity.RETREAT -> holdSpot("Backing off to heal", counts = false)
    Activity.REGROUP -> regroup(plan)
    Activity.DOOM -> plan.point?.let { stay(it, DOOM_WITHIN, "the middle", "Holding the middle") }
}

private suspend fun Round.raid(plan: Plan): Any? {
    val point = plan.point ?: return null
    val startTick = ticks
    loot(
        chests = { chestsNear(point, OWN_CHEST_RANGE) },
        where = "an empty island",
        leftovers = senses.matchSeconds >= Plans.RAID_LEFTOVERS,
    )
    return if (ticks == startTick) BlockPos.containing(point) else null
}

/**
 * One tick on foot, over a bridge or in flight towards [to]: arrived within [within], on the way, or out of reach
 * for now. [key] tells one goal from another for the progress check.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal fun Round.step(
    to: Vec3,
    within: Double,
    key: Any,
    name: String,
    toOpponent: Boolean = false,
): TravelStep {
    val position = player.position()
    if (position.horizontalDistanceTo(to) <= within && abs(position.y - to.y) < ARRIVAL_HEIGHT) {
        crossing?.stop(agent, "arrived", ticks)
        return TravelStep.ARRIVED
    }
    val flying = crossing?.tick(agent, terrain, to, toOpponent, ticks) == true
    if (!flying) agent.walkTo(to, within)
    goal = when {
        flying -> "Flying to $name"
        agent.navigator.isBuilding -> "Bridging to $name"
        else -> "Going to $name"
    }
    val stranded = if (flying) 0 else agent.navigator.strandedTicks
    return if (progress.check(key, position.distanceTo(to), stranded, ticks)) {
        TravelStep.MOVING
    } else {
        TravelStep.BLOCKED
    }
}

/**
 * Goes to [to] and stays there; returns what to avoid once it cannot get there.
 *
 * @agent claude-opus-5-5
 */
private suspend fun Round.stay(to: Vec3, within: Double, name: String, there: String): Any? {
    val key = BlockPos.containing(to)
    while (true) {
        when (step(to, within, key, name)) {
            TravelStep.ARRIVED -> {
                progress.reset()
                goal = there
                agent.walkTo(to, within)
            }
            TravelStep.MOVING -> Unit
            TravelStep.BLOCKED -> return key
        }
        waitTicks(1)
    }
}

/**
 * @agent claude-opus-5-5
 * @agent claude-sonnet-5-5
 * @agent gemini-4-neon
 */
private suspend fun Round.hunt(plan: Plan): Any? {
    val id = plan.targetId ?: return null
    if (plan.pearl) return pearlTo(id)
    var held: Vec3? = null
    while (true) {
        val enemy = agent.body.level.getEntity(id) as? LivingEntity
        if (enemy == null || !enemy.isAlive || !senses.isOpponent(enemy)) return null
        val goalPoint = followGoal(held, enemy.position(), player.position())
        held = goalPoint
        when (step(goalPoint, HUNT_WITHIN, id, enemy.name, toOpponent = true)) {
            TravelStep.BLOCKED -> return id
            else -> if (plan.thirdParty) goal = "Third-partying ${enemy.name}"
        }
        waitTicks(1)
    }
}

private suspend fun Round.pearlTo(id: Int): Any? {
    val waitUntil = ticks + PEARL_WAIT_TICKS
    while (ticks < waitUntil) {
        val enemy = agent.body.level.getEntity(id) as? LivingEntity
        if (enemy == null || !enemy.isAlive || !senses.isOpponent(enemy)) return null
        if (ticks >= pearlAt && !player.cooldowns.isOnCooldown(Items.ENDER_PEARL) && enemy.onGround()) {
            return if (throwPearl(enemy.position())) {
                goal = "Pearling to ${enemy.name}"
                null
            } else {
                id
            }
        }
        goal = "Waiting to pearl to ${enemy.name}"
        waitTicks(1)
    }
    return null
}

/**
 * The goal to walk to for an enemy at [enemy]: while it is far off, the goal [held] from before until the enemy got
 * more than [GOAL_SLACK] away from it, as a route is searched again whenever the goal moves and a bridge in the
 * making stands still meanwhile.
 *
 * @agent claude-sonnet-5-5
 */
internal fun followGoal(held: Vec3?, enemy: Vec3, from: Vec3): Vec3 {
    val far = from.horizontalDistanceTo(enemy) > STICKY_DISTANCE
    return if (held != null && far && held.distanceToSqr(enemy) <= GOAL_SLACK * GOAL_SLACK) held else enemy
}

/**
 * Throws an ender pearl that comes down on [to], once the sent rotation lands it there; false without a pearl,
 * while on cooldown, or without a throw that gets there.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal suspend fun Round.throwPearl(to: Vec3): Boolean {
    if (player.cooldowns.isOnCooldown(Items.ENDER_PEARL)) return false
    val body = agent.body
    val slot = player.inventory.slotOf(ItemMatch.of(Items.ENDER_PEARL))
    if (slot < 0) return false
    val aim = Throws.pearlRotation(body.level, player, to, body.players()) ?: return false
    val hotbar = agent.hold(slot)
    var thrown = false
    try {
        for (tick in 0..AIM_TICKS) {
            agent.takeMovement()
            body.selectHotbarSlot(hotbar)
            body.look(aim, LookPurpose.AIM)
            if (Throws.pearlLandsAt(body.level, player, body.sentRotation, to, body.players())) {
                thrown = body.useItem(InteractionHand.MAIN_HAND)
                break
            }
            waitTicks(1)
        }
    } finally {
        body.releaseHotbarSlot()
    }
    if (thrown) pearlAt = ticks + PEARL_TICKS
    return thrown
}

/**
 * Walks onto an item; one that lies there [PICKUP_TICKS] after it arrived, as with a full inventory, is left alone.
 *
 * @agent claude-opus-5-5
 */
private suspend fun Round.pickup(plan: Plan): Any? {
    val id = plan.targetId ?: return null
    var arrivedAt = -1L
    while (true) {
        val item = agent.body.level.getEntity(id) as? ItemEntity
        if (item == null || !item.isAlive) return null
        when (step(item.position(), PICKUP_WITHIN, id, "loot")) {
            TravelStep.BLOCKED -> return id
            TravelStep.ARRIVED -> {
                if (arrivedAt < 0) arrivedAt = ticks else if (ticks - arrivedAt > PICKUP_TICKS) return id
            }
            TravelStep.MOVING -> arrivedAt = -1
        }
        goal = "Picking up loot"
        waitTicks(1)
    }
}

/**
 * @agent claude-opus-5-5
 */
private suspend fun Round.regroup(plan: Plan): Any? {
    val id = plan.targetId ?: return null
    while (true) {
        val teammate = agent.body.level.getEntity(id) as? LivingEntity
        if (teammate == null || !teammate.isAlive || !senses.isTeammate(teammate)) return null
        val name = teammate.name
        when (step(teammate.position(), REGROUP_WITHIN, id, name)) {
            TravelStep.ARRIVED -> goal = "With $name"
            TravelStep.MOVING -> Unit
            TravelStep.BLOCKED -> return id
        }
        waitTicks(1)
    }
}

/**
 * The most ticks a pearl throw waits for the rotation that lands it.
 */
private const val AIM_TICKS = 6
private const val MIDDLE_WITHIN = 4.0
private const val DOOM_WITHIN = 6.0
private const val HUNT_WITHIN = 1.0
private const val STICKY_DISTANCE = 10.0
private const val GOAL_SLACK = 4.0
private const val PICKUP_WITHIN = 0.5
private const val PICKUP_TICKS = 40
private const val REGROUP_WITHIN = 3.0
