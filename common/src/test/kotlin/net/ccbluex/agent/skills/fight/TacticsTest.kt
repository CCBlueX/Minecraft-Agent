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
import net.ccbluex.agent.skills.AgentListener
import net.ccbluex.agent.skills.Personality
import net.ccbluex.agent.skills.SkillLevel
import net.ccbluex.agent.skills.Skills
import net.ccbluex.agent.skills.TestInventories
import net.ccbluex.agent.skills.games.FakeAgentBody
import net.ccbluex.agent.skills.games.playerNamed
import net.ccbluex.agent.skills.games.testAgent
import net.ccbluex.agent.v26_4_1.toAgent
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** @agent claude-opus-5-6 */
class TacticsTest {

    private val decisions = ArrayList<Pair<String, String>>()
    private val listener = object : AgentListener {
        override fun decision(label: String, score: Double, reason: String) {
            decisions += label to reason
        }
    }

    @BeforeTest
    fun bootstrap() = TestInventories.bootstrap()

    private fun play(tactics: Tactics): FakeAgentBody {
        val level = TestLevel(TestWorld().fill(-14, 63, -14, 14, 63, 14))
        val me = level.playerNamed("Me", Vec3(0.5, 64.0, 0.5)).apply { yRot = 0f; setOnGround(true) }
        val near = level.playerNamed("Near", Vec3(0.5, 64.0, 2.5)).apply { yRot = 180f }
        val weak = level.playerNamed("Weak", Vec3(1.5, 64.0, 2.5)).apply { yRot = 180f; health = 3f }
        val body = FakeAgentBody(me).apply { instantLook = true; attackStrength = 1f }
        val rules = Rules.DEFAULT.copy(reaction = 0.0, crits = false)
        val fight = Fight.builtIn(body, SkillLevel.HARD, Personality.BALANCED, rules, tactics)
        val agent = testAgent(body, Skills.builtIn(body).withFight(fight), listener = listener)
        fight.engage(near.toAgent())
        fight.damaged(agent, weak.toAgent())
        fight.tick(agent)
        return body
    }

    @Test
    fun `the listener hears whom the fighter turns to and why`() {
        play(Tactics.DEFAULT)

        assertEquals("weak", decisions.toMap()["focus Weak"], "decisions: $decisions")
        assertTrue("move" in decisions.toMap(), "decisions: $decisions")
    }

    @Test
    fun `a host replaces the target choice`() {
        play(Tactics.DEFAULT.withTargets(listOf(Factor("engaged", 1.0) { if (it.isEngaged) 1.0 else 0.0 })))

        assertTrue(decisions.none { it.first.startsWith("focus") }, "decisions: $decisions")
    }

    @Test
    fun `a host adds a movement score that outweighs the others`() {
        val moves = Tactics.DEFAULT.moves + Factor("retreat", 100.0) { -it.forward.toDouble() }
        play(Tactics.DEFAULT.withMoves(moves))

        assertEquals("retreat", decisions.toMap()["move"], "decisions: $decisions")
    }

    @Test
    fun `a score keeps its name and value when weighed anew`() {
        val score = Factor<Int>("double", 1.0) { it * 2.0 }.withWeight(3.0)

        assertEquals("double", score.name)
        assertEquals(12.0, score.of(2))
    }
}
