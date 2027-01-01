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

package net.ccbluex.agent.skills.games.smp

import net.ccbluex.agent.math.AABB
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.skills.atContainer
import net.ccbluex.agent.skills.gather.mine
import net.ccbluex.agent.skills.gather.nearestBlocks
import net.ccbluex.agent.skills.goTo
import net.ccbluex.agent.skills.night.climbOut
import net.ccbluex.agent.skills.night.isUnderground
import net.ccbluex.agent.skills.stacks
import net.ccbluex.agent.skills.withdrawStacks
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.entity.Enemy
import net.ccbluex.agent.world.entity.Mob

private val GRAVE_BLOCKS = setOf("minecraft:player_head", "minecraft:player_wall_head", "minecraft:chest")

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal fun GraveOptions.isWorthIt(grave: Grave, nowMillis: Long, tries: Int): Boolean =
    !grave.causedByLava && tries < maxTries && nowMillis - grave.createdAtMillis <= maxAgeMillis

/**
 * Fetches what the bot lost in its last death.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal val recoverGrave = task(
    "RecoveringGrave",
    retryTicks = 600,
    canUse = { senses.activeGrave?.let { options.grave.isWorthIt(it, senses.clockMillis, graveTries) } == true },
) {
    graveTries++
    val grave = senses.activeGrave ?: return@task 0
    val near = if (senses.isCombatTagged || abort.asBoolean) null else approach(grave)
    if (near == null || hasHostilesNear(near)) return@task 0
    val isRecovered = loot(grave, near)
    if (isRecovered) graveTries = 0
    if (agent.isUnderground() && !teleport(senses.commands.teleport.home)) agent.climbOut()
    if (isRecovered) 1 else 0
}

private suspend fun Session.approach(grave: Grave): BlockPos? {
    val player = agent.body.player
    val target = Vec3.atBottomCenterOf(grave.pos)
    if (target.closerThan(player.position(), 24.0)) {
        if (!target.closerThan(player.position(), 4.0)) agent.goTo(target, 3.0)
        return grave.pos
    }
    val utility = senses.commands.utility
    if (teleport(utility.graves, utility.gravesMenu)) return player.blockPosition()
    if (!target.closerThan(player.position(), 160.0)) return null
    agent.goTo(target, 3.0)
    return grave.pos.takeIf { target.closerThan(player.position(), 8.0) }
}

private fun Session.hasHostilesNear(pos: BlockPos): Boolean {
    val area = AABB(pos).inflate(options.grave.hostileCheckRange)
    return agent.body.level.getEntitiesOfClass(Mob::class.java, area) { it.isAlive && it is Enemy }.isNotEmpty()
}

private suspend fun Session.loot(grave: Grave, near: BlockPos): Boolean {
    val level = agent.body.level
    val block = level.nearestBlocks(near, 4, 4, 1) { _, state -> state.block.id in GRAVE_BLOCKS }.firstOrNull()
    if (block == null) {
        if (near.closerThan(grave.pos, 8.0)) senses.onGraveCleared(grave)
        return false
    }
    fun carried() = agent.body.player.inventory.stacks.sumOf { it.count }
    fun isThere() = level.getBlockState(block).block.id in GRAVE_BLOCKS
    val before = carried()
    agent.atContainer(block, { false }) { menu ->
        agent.withdrawStacks(menu, { false }).also { waitTicks(2) }
    }
    if (carried() == before && isThere()) agent.mine(block, forDrops = false)
    val isLooted = carried() > before || !isThere()
    if (isLooted) senses.onGraveCleared(grave)
    return isLooted
}
