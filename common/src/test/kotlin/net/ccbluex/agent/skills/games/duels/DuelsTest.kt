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

package net.ccbluex.agent.skills.games.duels

import net.ccbluex.agent.math.AABB
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.skills.SkillLevel
import net.ccbluex.agent.skills.Skills
import net.ccbluex.agent.skills.TestInventories
import net.ccbluex.agent.skills.games.FakeAgentBody
import net.ccbluex.agent.skills.games.FakeRoundFacts
import net.ccbluex.agent.skills.games.RoundState
import net.ccbluex.agent.skills.games.playerNamed
import net.ccbluex.agent.skills.games.testAgent
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.world.entity.Entity
import net.ccbluex.agent.world.entity.LivingEntity
import net.ccbluex.agent.world.entity.Player
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Verifies Duels state loop resilience on countdown cancel back to lobby, hotbar release leaving countdown, and
 * adaptive rating recording when ending early from countdown.
 *
 * @agent gemini-4-neon
 */
internal class DuelsTest {

    companion object {
        init {
            TestInventories.bootstrap()
        }
    }

    private class FakeDuelsSenses : FakeRoundFacts(), Senses {
        override var opponent: LivingEntity? = null
        override var mode: Mode = Mode.CLASSIC
        override var fallHeight: Double = 0.0
        override var battleArea: AABB? = null
        override var timeLimitSeconds: Int? = null
        override var result: Outcome? = null
        override val isSpectator: Boolean = false
        override val ownSpawn: Vec3? = null

        override fun isOpponent(entity: Entity): Boolean = entity == opponent

        override fun isTeammate(entity: Entity): Boolean = false

        override fun isBot(player: Player): Boolean = super<FakeRoundFacts>.isBot(player)
    }

    @Test
    fun `duels handles countdown cancel back to lobby without ending and releases hotbar slot`() {
        val level = TestLevel(TestWorld.flat())
        val me = level.playerNamed("Me", Vec3(0.5, 1.0, 0.5))
        me.inventory.setItem(0, ItemStack(Items.IRON_SWORD))
        val foe = level.playerNamed("Foe", Vec3(5.5, 1.0, 0.5))
        val body = FakeAgentBody(me)
        val agent = testAgent(body, Skills(fight = Skills.builtIn(body).fight), skillLevel = SkillLevel.NORMAL)
        val senses = FakeDuelsSenses().apply {
            state = RoundState.COUNTDOWN
            opponent = foe.toAgent()
        }
        val duels = Duels(senses)

        duels.tick(agent)
        assertEquals("COUNTDOWN", duels.phase)
        assertEquals(0, body.selectedHotbar)

        senses.state = RoundState.LOBBY
        duels.tick(agent)
        assertEquals("WAITING", duels.phase)
        assertTrue(body.releaseHotbarCalls > 0)

        senses.state = RoundState.COUNTDOWN
        duels.tick(agent)
        assertEquals("COUNTDOWN", duels.phase)

        senses.state = RoundState.PLAYING
        duels.tick(agent)
        assertEquals("FIGHTING", duels.phase)
        assertTrue(body.releaseHotbarCalls >= 2)
    }

    @Test
    fun `duels ending from countdown records opponent captured during standReady`() {
        val level = TestLevel(TestWorld.flat())
        val me = level.playerNamed("Me", Vec3(0.5, 1.0, 0.5))
        val foe = level.playerNamed("Foe", Vec3(5.5, 1.0, 0.5))
        val body = FakeAgentBody(me)
        val agent = testAgent(body, skillLevel = SkillLevel.NORMAL)
        val senses = FakeDuelsSenses().apply {
            state = RoundState.COUNTDOWN
            opponent = foe.toAgent()
        }
        val adaptive = AdaptiveSkillLevel(SkillLevel.NORMAL)
        val duels = Duels(senses, adaptive = adaptive, modeKey = "CLASSIC")

        duels.tick(agent)
        assertEquals("COUNTDOWN", duels.phase)

        senses.state = RoundState.ENDED
        senses.result = Outcome.LOST
        duels.tick(agent)
        assertEquals("ENDED", duels.phase)
        assertEquals(SkillLevel.HARD, adaptive.skillLevel(foe.uuid, "CLASSIC"))
    }
}
