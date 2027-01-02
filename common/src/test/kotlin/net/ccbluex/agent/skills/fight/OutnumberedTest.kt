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

import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.skills.TestInventories
import net.ccbluex.agent.skills.games.FakeAgentBody
import net.ccbluex.agent.skills.games.RoundSenses
import net.ccbluex.agent.skills.games.RoundState
import net.ccbluex.agent.skills.games.playerNamed
import net.ccbluex.agent.skills.games.testAgent
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.world.entity.Entity
import net.minecraft.world.entity.ai.attributes.Attributes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

/**
 * When a player runs from a group, and when it comes back.
 *
 * @agent claude-opus-5-6
 */
class OutnumberedTest {

    init {
        TestInventories.bootstrap()
    }

    private val senses = object : RoundSenses {
        override val state = RoundState.PLAYING
        override val countdownSeconds: Int? = null
        override val matchSeconds = 10
        override fun isOpponent(entity: Entity) = entity.scoreboardName.startsWith("Foe")
        override fun isTeammate(entity: Entity) = false
        override val isSpectator = false
        override val ownSpawn: Vec3? = null
    }

    private fun check(maxHealth: Double, steady: Float, low: Float, tired: Float, healed: Float) {
        val level = TestLevel(TestWorld.flat())
        val player = level.playerNamed("Me", Vec3(0.5, 1.0, 0.5))
        checkNotNull(player.getAttribute(Attributes.MAX_HEALTH)).baseValue = maxHealth
        level.playerNamed("Foe1", Vec3(4.5, 1.0, 0.0))
        level.playerNamed("Foe2", Vec3(4.5, 1.0, 1.0))
        val agent = testAgent(FakeAgentBody(player))
        val outnumbered = Outnumbered(Targets(senses))
        fun planAt(health: Float): OutnumberedPlan? {
            player.health = health
            repeat(20) { outnumbered.tick(agent) }
            return outnumbered.plan
        }
        assertNull(planAt(steady))
        assertIs<OutnumberedPlan.Retreat>(planAt(low))
        assertIs<OutnumberedPlan.Retreat>(planAt(tired))
        player.health = healed
        outnumbered.tick(agent)
        assertNull(outnumbered.plan)
    }

    @Test
    fun `retreats below three fifths of its health until it has four fifths`() {
        check(20.0, steady = 12f, low = 11.5f, tired = 15.5f, healed = 16f)
        check(40.0, steady = 24f, low = 23.5f, tired = 31.5f, healed = 32f)
    }

    @Test
    fun `runs only where its own body fits`() {
        fun retreat(scale: Double): Vec3? {
            val level = TestLevel(TestWorld.flat().fill(-20, 4, -20, 20, 4, 20))
            val player = level.playerNamed("Me", Vec3(0.5, 1.0, 0.5))
            checkNotNull(player.getAttribute(Attributes.SCALE)).baseValue = scale
            player.refreshDimensions()
            val foes = listOf(level.playerNamed("Foe1", Vec3(4.5, 1.0, 0.5)).toAgent())
            return Outnumbered(Targets(senses)).retreatPoint(testAgent(FakeAgentBody(player)), foes)
        }
        assertEquals(-7.5, retreat(1.0)?.x)
        assertNull(retreat(2.0))
    }
}
