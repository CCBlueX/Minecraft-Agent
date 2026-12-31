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

import net.ccbluex.agent.navigation.Body
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.navigation.TestBody
import net.ccbluex.agent.navigation.Turning
import net.ccbluex.agent.world.ContainerInput
import net.ccbluex.agent.world.ContainerMenu
import net.ccbluex.agent.world.InteractionHand
import net.minecraft.world.entity.player.Player as McPlayer

/**
 * An [AgentBody] over a [handle] the test moves itself: it holds an item in use until told otherwise and [turn]s
 * towards the rotation looked for last when the test says so. Containers it has none.
 */
internal class TestAgentBody private constructor(
    val handle: McPlayer,
    private val body: TestBody,
    private val turning: Turning,
) : AgentBody, Body by body {

    @JvmOverloads
    constructor(handle: McPlayer, turning: Turning = Turning.instant()) : this(handle, TestBody(handle), turning)

    override var latencyMillis = 0

    override var isUsingItem = false
        private set

    override val attackStrength = 1f
    override val minAttackReach = 0.0
    override val maxAttackReach = 3.0
    override val isCombat1_8 = false
    override val containerMenu: ContainerMenu? = null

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

    override fun swing(hand: InteractionHand) = Unit
    override fun stab() = Unit
    override fun swapWithOffhand(inventorySlot: Int) = Unit
    override fun drop(inventorySlot: Int, wholeStack: Boolean) = Unit
    override fun takeFromContainer(containerSlot: Int) = Unit
    override fun clickContainer(containerSlot: Int, button: Int, type: ContainerInput) = Unit
    override fun clickInventory(menuSlot: Int, button: Int, type: ContainerInput) = Unit
    override fun closeContainer() = Unit
}
