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

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.navigation.Navigator
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.AgentBody
import net.ccbluex.agent.skills.Personality
import net.ccbluex.agent.skills.SkillLevel
import net.ccbluex.agent.skills.Skills
import net.ccbluex.agent.skills.TestInventories
import net.ccbluex.agent.skills.games.FakeAgentBody
import net.ccbluex.agent.skills.games.playerNamed
import net.ccbluex.agent.skills.games.testAgent
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.world.entity.Entity
import java.util.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Who the built-in fight goes for, and that the rules' defaults keep the old base rates.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
class TargetChoiceTest {

    private val distances = mapOf("attacker" to 6.0, "current" to 6.5, "near" to 5.0, "nearest" to 3.0)

    private fun choose(
        engaged: String? = null,
        attacker: String? = null,
        sinceHit: Long = 1000,
        current: String? = null,
        nearest: String? = null,
        hunts: Boolean = true,
        outside: Set<String> = emptySet(),
    ): String? = chooseTarget(
        TargetCandidates(engaged, attacker, sinceHit, current, nearest, hunts),
        { it !in outside },
        { distances.getValue(it) },
    )

    @Test
    fun `a recent attacker wins over everyone else`() {
        assertEquals("attacker", choose(attacker = "attacker", sinceHit = TURN_TICKS.toLong(),
            current = "current", nearest = "nearest"))
        assertEquals("current", choose(attacker = "attacker", sinceHit = TURN_TICKS + 1L,
            current = "current", nearest = "near"))
    }

    @Test
    fun `without hunting an older attacker is still fought`() {
        assertEquals("attacker", choose(attacker = "attacker", hunts = false, nearest = "nearest"))
        assertNull(choose(hunts = false, current = "current", nearest = "nearest"))
    }

    @Test
    fun `the current target stays unless another is more than two blocks closer`() {
        assertEquals("current", choose(current = "current", nearest = "near"))
        assertEquals("nearest", choose(current = "current", nearest = "nearest"))
        assertEquals("nearest", choose(nearest = "nearest"))
    }

    @Test
    fun `candidates outside the area are skipped`() {
        assertEquals("nearest", choose(attacker = "attacker", sinceHit = 0, nearest = "nearest",
            outside = setOf("attacker")))
        assertEquals("near", choose(current = "current", nearest = "near", outside = setOf("current")))
        assertEquals("attacker", choose(attacker = "attacker", nearest = "nearest", outside = setOf("nearest")))
        assertNull(choose(attacker = "attacker", hunts = false, outside = setOf("attacker")))
    }

    @Test
    fun `an engaged target is fought wherever it is`() {
        assertEquals("current", choose(engaged = "current", attacker = "attacker", sinceHit = 0,
            nearest = "nearest", outside = setOf("current")))
    }

    @Test
    fun `default rules keep the old base rates and limits`() {
        val rules = Rules.DEFAULT
        assertEquals(8.0, rules.cps)
        assertEquals(4.0, rules.reaction)
        assertEquals(0.5, rules.critChance)
        assertEquals(0.5, rules.wtapChance)
        assertEquals(0.0, rules.reach)
        assertEquals(Rules.Strafe.FREE, rules.strafe)
        assertNull(rules.area)
    }

    /** @agent gemini-4-neon */
    @Test
    fun `flankers outside the rules area are ignored`() {
        TestInventories.bootstrap()
        val level = TestLevel(TestWorld.flat())
        val me = level.playerNamed("Me", Vec3(0.5, 1.0, 0.5)).apply { yRot = 0f; setOnGround(true) }
        val target = level.playerNamed("Target", Vec3(0.5, 1.0, 3.0))
        val inside = level.playerNamed("Inside", Vec3(2.0, 1.0, 0.5))
        val outside = level.playerNamed("Outside", Vec3(6.0, 1.0, 0.5))
        val body = FakeAgentBody(me).apply { instantLook = true }
        val area = Area.box(BlockPos(-4, 0, -4), BlockPos(4, 10, 4))
        val fight = BuiltInFight(
            body, SkillLevel.HARD, Personality.BALANCED, Rules.DEFAULT.copy(area = area, hunts = true), Random(1),
        )
        val agent = testAgent(body)

        val flankers = fight.nearbyFlankers(agent, target.toAgent())
        assertTrue(flankers.any { it.id == inside.id })
        assertFalse(flankers.any { it.id == outside.id })
    }

    /** @agent gemini-4-neon */
    @Test
    fun `without senses or hunting a bystander looking at the fighter is not focused or hit`() {
        TestInventories.bootstrap()
        val level = TestLevel(TestWorld.flat())
        val me = level.playerNamed("Me", Vec3(0.5, 1.0, 0.5)).apply { yRot = 0f; setOnGround(true) }
        val target = level.playerNamed("Target", Vec3(0.5, 1.0, 3.2)).apply { health = 20f; hurtTime = 6 }
        val bystander = level.playerNamed("Bystander", Vec3(2.5, 1.0, 0.5)).apply {
            yRot = 90f
            yHeadRot = 90f
            health = 4f
        }
        val attacked = ArrayList<Int>()
        val base = FakeAgentBody(me).apply {
            instantLook = true
            attackStrength = 1f
        }
        val body = object : AgentBody by base {
            override fun attack(target: Entity) {
                attacked += target.id
            }
        }
        val rules = Rules.DEFAULT.copy(hunts = false, reaction = 0.0, crits = false)
        val fight = BuiltInFight(body, SkillLevel.HARD, Personality.BALANCED, rules, Random(1))
        val agent = Agent(body, Navigator(body), Skills.builtIn(body))
        fight.engage(target.toAgent())

        repeat(3) { fight.tick(agent) }

        assertEquals(target.id, fight.focus?.id)
        assertFalse(bystander.id in attacked, "Expected bystander not to be hit, attacked=$attacked")
    }
}
