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
package net.ccbluex.agent.skills.fight

import net.ccbluex.agent.world.entity.LivingEntity
import kotlin.math.max

/**
 * A strike at [entity] in tick [at]: a hurt animation starting on it soon after is a landed hit.
 *
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
internal class Landing(private val entity: LivingEntity, private val at: Long) {
    private val life = Striking.life(entity)
    private var hurtTime = entity.hurtTime
    private var hasLanded = false

    /**
     * What the hit took off the entity, on the tick it is seen to land.
     */
    fun damage(): Double? {
        val isHurt = entity.hurtTime > hurtTime
        hurtTime = entity.hurtTime
        if (!isHurt || hasLanded) return null
        hasLanded = true
        return max(0.0, life - Striking.life(entity))
    }

    fun isOver(tick: Long): Boolean =
        hasLanded || tick - at > LANDING_TICKS || !entity.isAlive && entity.hurtTime == 0

    private companion object {
        const val LANDING_TICKS = 10
    }
}
