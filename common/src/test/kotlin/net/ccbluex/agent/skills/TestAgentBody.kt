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

package net.ccbluex.agent.skills

import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.navigation.TestBody
import net.ccbluex.agent.navigation.Turning
import net.ccbluex.agent.skills.games.FakeAgentBody
import net.ccbluex.agent.world.BlockHitResult
import net.ccbluex.agent.world.ClipContext
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.Mechanics
import net.ccbluex.agent.world.entity.Player
import net.minecraft.world.entity.player.Player as McPlayer

/**
 * A [FakeAgentBody] over a [handle] the test moves itself: it holds an item in use until told otherwise and [turn]s
 * towards the rotation looked for last when the test says so.
 */
internal class TestAgentBody private constructor(
    val handle: McPlayer,
    private val body: TestBody,
    override val turning: Turning,
) : AgentBody by FakeAgentBody(body) {

    @JvmOverloads
    constructor(handle: McPlayer, turning: Turning = Turning.instant()) : this(handle, TestBody(handle), turning)

    override var latencyMillis = 0

    override var isUsingItem = false
        private set

    fun turn() {
        val turned = turning.turn(sentRotation, body.looked ?: return, LookPurpose.AIM)
        handle.yRot = turned.yRot
        handle.xRot = turned.xRot
    }

    override fun startUsingItem(hand: InteractionHand): Boolean {
        isUsingItem = true
        return true
    }

    override fun releaseUsingItem() {
        isUsingItem = false
    }
}

/**
 * @agent claude-opus-5-6
 */
internal fun Player.withOldMechanics(): Player {
    val level = object : Level by level() {
        override val mechanics = Mechanics.V1_8
        override fun clip(context: ClipContext): BlockHitResult {
            val entity = context.entity?.let { this@withOldMechanics }
            return this@withOldMechanics.level()
                .clip(ClipContext(context.from, context.to, context.block, entity, context.fluid))
        }
    }
    return object : Player by this {
        override fun level() = level
    }
}
