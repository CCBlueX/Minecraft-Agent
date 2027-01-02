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

package net.ccbluex.agent.skills.maps

import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.navigation.Ending
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.aimAt
import net.ccbluex.agent.tick.tickUntil
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.Input
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.entity.Player
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Goes to [lead] and interacts, uses, steps into, or walks up to it.
 *
 * @agent claude-opus-5-5
 * @agent claude-sonnet-5-5
 * @agent gemini-4-neon
 */
internal suspend fun MapPlay.actOnLead(agent: Agent, player: Player, lead: Leads.Lead): Boolean {
    val reach = when (lead.kind) {
        Leads.Lead.Kind.USE_ENTITY, Leads.Lead.Kind.USE_BLOCK -> USE_REACH
        Leads.Lead.Kind.STEP_INTO -> STEP_REACH
        Leads.Lead.Kind.WALK_UP -> WALK_UP_REACH
    }
    val ending = walk(agent, player, lead.position, reach)
    return when (lead.kind) {
        Leads.Lead.Kind.USE_ENTITY -> useLeadEntity(agent, player, lead)
        Leads.Lead.Kind.USE_BLOCK -> useLeadBlock(agent, player, lead)
        Leads.Lead.Kind.STEP_INTO -> stepIntoLead(agent, player, lead, ending)
        Leads.Lead.Kind.WALK_UP -> ending == Ending.ARRIVED ||
            player.position().distanceTo(lead.position) <= FIGURE_REACH
    }
}

private suspend fun useLeadEntity(agent: Agent, player: Player, lead: Leads.Lead): Boolean {
    val entity = lead.entity ?: return false
    val distance = sqrt(entity.boundingBox.distanceToSqr(player.eyePosition))
    if (!entity.isAlive || distance > player.entityInteractionRange()) return false
    agent.navigator.lookAt(entity.boundingBox.center)
    waitTicks(LOOK_TICKS)
    agent.body.interact(entity, InteractionHand.MAIN_HAND)
    agent.body.swing(InteractionHand.MAIN_HAND)
    return true
}

/**
 * Aims at a visible face of the block lead and clicks it through the navigator's sight check.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
private suspend fun useLeadBlock(agent: Agent, player: Player, lead: Leads.Lead): Boolean {
    val pos = lead.block ?: return false
    if (player.eyePosition.distanceTo(lead.position) > player.blockInteractionRange()) return false
    val hit = agent.aimAt(pos) ?: return false
    val used = agent.navigator.useItemOn(InteractionHand.MAIN_HAND, hit)
    if (used) agent.body.swing(InteractionHand.MAIN_HAND)
    return used
}

private suspend fun stepIntoLead(agent: Agent, player: Player, lead: Leads.Lead, ending: Ending?): Boolean {
    if (ending == Ending.ARRIVED) return true
    if (player.position().distanceTo(lead.position) > STEP_PUSH_RANGE) return false
    tickUntil { ticks ->
        val towards = ViewRotation.fromVector(lead.position.subtract(player.position()))
        agent.body.look(ViewRotation(towards.yRot, 0f), LookPurpose.MOVEMENT)
        agent.press(Input(true, false, false, false, false, false, false), true)
        ticks >= STEP_INTO_TICKS || !player.onGround() ||
            player.position().distanceTo(lead.position) < STEP_REACH
    }
    return true
}

/**
 * Walks where the player has not been yet when no leads remain.
 *
 * @agent claude-opus-5-5
 * @agent claude-sonnet-5-5
 * @agent gemini-4-neon
 */
internal suspend fun MapPlay.wanderFrom(
    agent: Agent,
    player: Player,
    changes: Changes,
    report: (String) -> Unit,
) {
    val position = player.position()
    val offset = Random.nextDouble() * PI
    val goal = (0 until WANDER_DIRECTIONS).flatMap { index ->
        val angle = offset + index * PI * 2 / WANDER_DIRECTIONS
        listOf(WANDER_MIN, WANDER_MIN * 2).map { position.add(cos(angle) * it, 0.0, sin(angle) * it) }
    }.maxBy(changes::unvisited)
    val goalAt = "${goal.x.toInt()},${goal.y.toInt()},${goal.z.toInt()}"
    show("Wandering", goalAt)
    report("map wander to $goalAt")
    walk(agent, player, goal, WANDER_RADIUS)
}

private const val USE_REACH = 2.0
private const val STEP_REACH = 0.7
private const val STEP_PUSH_RANGE = 6.0
private const val WALK_UP_REACH = 0.8
private const val FIGURE_REACH = 3.0
private const val LOOK_TICKS = 2
private const val STEP_INTO_TICKS = 60
private const val WANDER_MIN = 12.0
private const val WANDER_DIRECTIONS = 8
private const val WANDER_RADIUS = 3.0
