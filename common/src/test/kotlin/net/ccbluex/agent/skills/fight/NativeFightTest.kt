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
import net.ccbluex.agent.natives.NativeLibrary
import net.ccbluex.agent.natives.SharedSnapshot
import net.ccbluex.agent.navigation.TestBody
import net.ccbluex.agent.navigation.walk.copyAtOnce
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.AgentListener
import net.ccbluex.agent.skills.Personality
import net.ccbluex.agent.skills.SkillLevel
import net.ccbluex.agent.skills.Skills
import net.ccbluex.agent.skills.TestInventories
import net.ccbluex.agent.skills.games.FakeAgentBody
import net.ccbluex.agent.skills.games.playerNamed
import net.ccbluex.agent.skills.games.testAgent
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.world.entity.LivingEntity
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import org.junit.jupiter.api.Assumptions.assumeTrue
import kotlin.io.path.Path
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * @agent claude-opus-5-6
 */
class NativeFightTest {

    private val decisions = ArrayList<Pair<String, String>>()
    private val listener = object : AgentListener {
        override fun decision(label: String, score: Double, reason: String) {
            decisions += label to reason
        }
    }

    @BeforeTest
    fun load() {
        TestInventories.bootstrap()
        assumeTrue(NativeLibrary.load(Path("")), "the native library is not built")
    }

    private inner class Duel(tactics: Tactics = Tactics.DEFAULT, rules: Rules = Rules.DEFAULT) {
        private val level = TestLevel(TestWorld().fill(-14, 63, -14, 14, 63, 14))
        val me = level.playerNamed("Me", Vec3(0.5, 64.0, 0.5))
        private val near = level.playerNamed("Near", Vec3(0.5, 64.0, 2.5)).apply { yRot = 180f }
        val weak = level.playerNamed("Weak", Vec3(1.5, 64.0, 2.5)).apply { yRot = 180f; health = 3f }
        private val backing = TestBody(me)
        val body = FakeAgentBody(backing).apply { instantLook = true }
        val kotlin = BuiltInFight(
            body, SkillLevel.HARD, Personality.BALANCED, rules.copy(reaction = 0.0, crits = false), tactics = tactics,
        )
        val fight: Fight = NativeFight(kotlin)
        val agent: Agent = testAgent(body, Skills.builtIn(body).withFight(fight), listener = listener)
        val target: LivingEntity = near.toAgent()
        val pressed get() = backing.pressed

        init {
            (level.toAgent().snapshot(0, 0, 0, 0, 0, 0) as SharedSnapshot).registry
            level.toAgent().copyAtOnce()
            fight.engage(target)
            fight.damaged(agent, weak.toAgent())
        }

        fun tick() = fight.tick(agent)

        fun assertIsNative() {
            assertEquals(target.id, assertNotNull(fight.target).id)
            assertNull(kotlin.target)
        }
    }

    @Test
    fun `the library fights and the listener hears why`() {
        val duel = Duel()
        duel.tick()

        duel.assertIsNative()
        assertEquals("weak", decisions.toMap()["focus Weak"], "decisions: $decisions")
        assertTrue("move" in decisions.toMap(), "decisions: $decisions")
    }

    @Test
    fun `a score of the host outweighs the library's`() {
        val moves = Tactics.DEFAULT.moves + Score("retreat", 100.0) { -it.forward.toDouble() }
        val duel = Duel(Tactics.DEFAULT.withMoves(moves))
        duel.agent.tick()

        duel.assertIsNative()
        assertEquals("retreat", decisions.toMap()["move"], "decisions: $decisions")
        assertTrue(duel.pressed.backward, "${duel.pressed}")
    }

    @Test
    fun `a score sees the move it weighs`() {
        val seen = HashSet<Triple<Int, Int, Int>>()
        val look = Score<Move>("look", 1.0) { move ->
            seen += Triple(move.forward, move.strafe, move.situation.target.id)
            0.0
        }
        val duel = Duel(Tactics.DEFAULT.withMoves(listOf(look)))
        duel.tick()

        duel.assertIsNative()
        assertEquals((-1..1).flatMap { f -> (-1..1).map { Triple(f, it, duel.weak.id) } }.toSet(), seen)
    }

    @Test
    fun `scores the host left out do not count`() {
        Duel(Tactics.DEFAULT.withTargets(listOf(Score("engaged", 1.0) { if (it.isEngaged) 1.0 else 0.0 }))).tick()

        assertTrue(decisions.none { it.first.startsWith("focus") }, "decisions: $decisions")
    }

    @Test
    fun `what a score throws reaches the host`() {
        var throws = true
        val score = Score<Move>("broken", 1.0) { if (throws) error("No score") else 0.0 }
        val duel = Duel(Tactics.DEFAULT.withMoves(listOf(score)))

        assertEquals("No score", assertFailsWith<IllegalStateException> { duel.tick() }.message)
        throws = false
        duel.tick()
        duel.assertIsNative()
    }

    @Test
    fun `Kotlin fights with a kit only it knows`() {
        val duel = Duel()
        duel.me.inventory.setItem(4, ItemStack(Items.IRON_SPEAR))
        duel.tick()

        assertEquals(duel.target.id, assertNotNull(duel.kotlin.target).id)
        assertEquals(duel.target.id, assertNotNull(duel.fight.target).id)
    }

    @Test
    fun `the target stays when the fight changes hands`() {
        val duel = Duel()
        repeat(2) { duel.tick() }
        duel.assertIsNative()

        duel.me.inventory.setItem(4, ItemStack(Items.IRON_SPEAR))
        repeat(20) { duel.tick() }
        assertEquals(duel.target.id, assertNotNull(duel.kotlin.target).id)

        duel.me.inventory.setItem(4, ItemStack.EMPTY)
        repeat(20) { duel.tick() }
        duel.assertIsNative()
    }

    @Test
    fun `Kotlin fights in an area of the host's own shape`() {
        val duel = Duel(rules = Rules.DEFAULT.copy(area = Area { it.x < 100.0 }))
        duel.tick()

        assertNotNull(duel.kotlin.target)
    }

    @Test
    fun `lets go of the hotbar once disengaged`() {
        val duel = Duel()
        duel.me.inventory.setItem(3, ItemStack(Items.DIAMOND_SWORD))
        repeat(20) { duel.tick() }
        assertEquals(3, duel.body.selectedHotbar)
        duel.fight.disengage()

        assertNull(duel.fight.target)
        assertEquals(-1, duel.body.selectedHotbar)
    }
}
