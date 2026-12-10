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

package net.ccbluex.agent.skills.gather

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.math.AABB
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.navigation.Ending
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.dig
import net.ccbluex.agent.skills.fits
import net.ccbluex.agent.tick.tickConditional
import net.ccbluex.agent.tick.tickUntil
import net.ccbluex.agent.world.entity.ItemEntity

/**
 * Walks over the items lying within [radius] of [around], nearest first, until none is left that fits into the
 * inventory or [limitTicks] passed; how many stacks it picked up.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
@JvmOverloads
public suspend fun Agent.pickUpItems(around: Vec3, radius: Double = 8.0, limitTicks: Int = 300): Int {
    val tried = HashSet<Int>()
    var picked = 0
    val start = ticks
    while (body.player.isAlive && ticks - start < limitTicks) {
        val player = body.player
        val box = AABB.ofSize(around, radius * 2, 8.0, radius * 2)
        val item = body.level.getEntitiesOfClass(ItemEntity::class.java, box)
            .filter { it.isAlive && it.id !in tried && player.inventory.fits(it.item) }
            .minByOrNull { it.distanceToSqr(player) } ?: break
        tried += item.id
        if (pickUp(item, minOf(100L, limitTicks - (ticks - start)).toInt())) picked++
    }
    return picked
}

/**
 * Walks onto [item] until it is picked up, for at most [limitTicks]; whether it is gone.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal suspend fun Agent.pickUp(item: ItemEntity, limitTicks: Int = 100): Boolean {
    var ending: Ending? = null
    navigator.moveTo(item.position(), 0.5) { ending = it }
    try {
        tickUntil { t -> ending != null || !item.isAlive || !body.player.isAlive || t >= limitTicks }
    } finally {
        if (ending == null) navigator.stop()
    }
    return !item.isAlive
}

/**
 * Digs [pos] and picks up what it dropped, as a player mines a block or takes back one it placed; false when the
 * dig failed, see [dig].
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
@JvmOverloads
public suspend fun Agent.mine(pos: BlockPos, forDrops: Boolean = true): Boolean {
    if (!dig(pos, forDrops)) return false
    val around = AABB(pos).inflate(1.0)
    tickConditional(10) {
        !body.player.isAlive || body.level.getEntitiesOfClass(ItemEntity::class.java, around).isNotEmpty()
    }
    pickUpItems(Vec3.atCenterOf(pos), 6.0, 100)
    return true
}
