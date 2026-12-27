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

import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.navigation.Navigator
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.AgentBody
import net.ccbluex.agent.skills.FightingStyle
import net.ccbluex.agent.skills.Personality
import net.ccbluex.agent.skills.SkillLevel
import net.ccbluex.agent.skills.Skills
import net.ccbluex.agent.skills.TestInventories
import net.ccbluex.agent.skills.TestInventories.stack
import net.ccbluex.agent.skills.games.FakeAgentBody
import net.ccbluex.agent.skills.games.playerNamed
import net.ccbluex.agent.skills.games.testAgent
import net.ccbluex.agent.v26_3.toAgent
import net.ccbluex.agent.world.entity.Entity
import net.ccbluex.agent.world.entity.LivingEntity
import net.ccbluex.agent.world.entity.Player
import net.ccbluex.agent.world.item.ItemStack
import net.ccbluex.agent.world.item.Items
import java.lang.reflect.Proxy
import java.util.Random
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A kiter holds back only for a bow or rod it carries and could use on the target: without one it closes in.
 *
 * A hard bot against a beginner on a 25-block island over the void: it had circled to the outside of its rival,
 * jumped for a crit 0.6 blocks from the east edge with its back to the void, and the rival's sprint hit carried it
 * 6 blocks off.
 *
 * @agent claude-opus-5-5
 * @agent claude-sonnet-5-5
 * @agent gemini-4-neon
 */
class FootworkTest {

    @BeforeTest
    fun bootstrap() = TestInventories.bootstrap()

    private val target = proxy<LivingEntity> { error("the keep distance does not read the target: $it") }

    @Test
    fun `a kiter with only a sword closes in`() {
        assertEquals(0.0, keep(stack(Items.DIAMOND_SWORD)))
    }

    @Test
    fun `a kiter holds back for a rod or a loaded bow in sight`() {
        assertTrue(keep(stack(Items.DIAMOND_SWORD), stack(Items.FISHING_ROD)) > 0)
        assertTrue(keep(stack(Items.BOW), stack(Items.ARROW)) > 0)
    }

    @Test
    fun `a bow without arrows is no reason to hold back`() {
        assertEquals(0.0, keep(stack(Items.DIAMOND_SWORD), stack(Items.BOW)))
    }

    @Test
    fun `a kiter closes in on a target out of sight`() {
        assertEquals(0.0, keep(stack(Items.FISHING_ROD), stack(Items.BOW), stack(Items.ARROW), sees = false))
    }

    private fun hasGround(point: Vec3) = Mth.floor(point.x) in 20468..20492 && Mth.floor(point.z) in 756..780

    private val edge = Vec3(20492.372, 100.0, 772.193)
    private val rival = Vec3(20489.781, 100.827, 773.301)

    @Test
    fun `a sprint hit knocks the fighter off with its back to the edge, not in the middle`() {
        assertTrue(Footwork.canKnockOff(rival, edge, ::hasGround))
        assertFalse(Footwork.canKnockOff(Vec3(20489.0, 100.0, 772.0), Vec3(20486.0, 100.0, 772.0), ::hasGround))
    }

    @Test
    fun `the middle of the ground lies inland of the edge`() {
        val centre = assertNotNull(Footwork.groundCentre(edge, ::hasGround))
        assertTrue(centre.x < edge.x - 2, "inland: $centre")
    }

    /**
     * @agent gemini-4-neon
     */
    @Test
    fun `cornerCentre guards against a nearby flanker knocking the fighter into the void`() {
        val world = TestWorld().fill(-6, 63, -6, 6, 63, 6)
        val level = TestLevel(world)
        val me = level.playerNamed("Me", Vec3(5.4, 64.0, 0.5)).apply { yRot = -90f; setOnGround(true) }
        val target = level.playerNamed("Target", Vec3(6.4, 64.0, 0.5))
        level.playerNamed("Flanker", Vec3(2.5, 64.0, 0.5))
        val body = FakeAgentBody(me).apply { instantLook = true }
        val fight = BuiltInFight(body, SkillLevel.HARD, Personality.BALANCED, Rules.DEFAULT, Random(1))
        val agent = testAgent(body)

        fight.engage(target.toAgent())
        fight.tick(agent)

        assertTrue(fight.footwork.isCornered, "Expected flanker behind fighter near void edge to trigger isCornered")
    }

    /**
     * @agent gemini-4-neon
     */
    @Test
    fun `outnumbered strafe herds away from a flanker on the side`() {
        val world = TestWorld.flat()
        for (seed in 1L..10L) {
            val level = TestLevel(world)
            val me = level.playerNamed("Me", Vec3(0.5, 1.0, 0.5)).apply { yRot = 0f; setOnGround(true) }
            val target = level.playerNamed("Target", Vec3(0.5, 1.0, 4.0))
            level.playerNamed("Flanker", Vec3(3.0, 1.0, 1.0))
            val body = FakeAgentBody(me).apply { instantLook = true }
            val fight = BuiltInFight(body, SkillLevel.HARD, Personality.BALANCED, Rules.DEFAULT, Random(seed))
            val agent = testAgent(body)

            fight.engage(target.toAgent())
            fight.tick(agent)

            assertTrue(
                fight.strafe < 0f,
                "Seed $seed: expected strafe right away from left flanker, got ${fight.strafe}",
            )
        }
    }

    /**
     * @agent gemini-4-neon
     */
    @Test
    fun `crit jumps are suppressed while a flanker is within melee reach`() {
        val world = TestWorld.flat()
        val level = TestLevel(world)
        val me = level.playerNamed("Me", Vec3(0.5, 1.0, 0.5)).apply { yRot = 0f; setOnGround(true) }
        val target = level.playerNamed("Target", Vec3(0.5, 1.0, 3.0))
        level.playerNamed("Flanker", Vec3(-2.0, 1.0, 0.5))
        val body = FakeAgentBody(me).apply {
            instantLook = true
            attackStrength = 1f
        }
        val rules = Rules.DEFAULT.copy(crits = true, critChance = 1.0, reaction = 0.0)
        val fight = BuiltInFight(body, SkillLevel.HARD, Personality.BALANCED, rules, Random(1))
        val agent = testAgent(body)
        fight.engage(target.toAgent())

        var jumped = false
        repeat(20) {
            fight.tick(agent)
            if (fight.jump) jumped = true
        }

        assertFalse(jumped, "Expected no crit jump while flanked within melee reach")
    }

    /**
     * @agent gemini-4-neon
     */
    @Test
    fun `modern melee holds swing during invulnerability frames and peels a close attacker`() {
        val world = TestWorld.flat()
        val level = TestLevel(world)
        val me = level.playerNamed("Me", Vec3(0.5, 1.0, 0.5)).apply { yRot = 0f; setOnGround(true) }
        val target = level.playerNamed("Target", Vec3(0.5, 1.0, 2.8)).apply { hurtTime = 6 }
        val flanker = level.playerNamed("Flanker", Vec3(2.4, 1.0, 0.5))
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
        val rules = Rules.DEFAULT.copy(reaction = 0.0, crits = false)
        val fight = BuiltInFight(body, SkillLevel.HARD, Personality.BALANCED, rules, Random(1))
        val agent = Agent(body, Navigator(body), Skills.builtIn(body))
        fight.engage(target.toAgent())

        // Without flanker having attacked, target is invulnerable so no swing is wasted
        fight.tick(agent)
        assertTrue(attacked.isEmpty(), "Expected swing to wait while target.hurtTime=6, attacked=$attacked")

        // Once flanker hits us, fighter peels the close flanker while primary is invulnerable
        fight.damaged(agent, flanker.toAgent())
        repeat(3) { fight.tick(agent) }
        assertTrue(flanker.id in attacked, "Expected fighter to peel close attacker ${flanker.id}, attacked=$attacked")
    }

    /**
     * @agent gemini-4-neon
     */
    @Test
    fun `outnumbered spacing does not back up toward a void edge`() {
        val world = TestWorld().fill(-6, 63, -6, 6, 63, 6)
        val level = TestLevel(world)
        val me = level.playerNamed("Me", Vec3(4.5, 64.0, 0.5)).apply { yRot = 90f; setOnGround(true) }
        val target = level.playerNamed("Target", Vec3(2.0, 64.0, 0.5)).apply { hurtTime = 6 }
        level.playerNamed("Flanker", Vec3(1.5, 64.0, 2.5))
        val body = FakeAgentBody(me).apply { instantLook = true }
        val fight = BuiltInFight(body, SkillLevel.HARD, Personality.BALANCED, Rules.DEFAULT, Random(1))
        val agent = testAgent(body)

        fight.engage(target.toAgent())
        fight.tick(agent)

        assertTrue(
            fight.forward >= 0f,
            "Expected fighter not to back up toward void edge, got forward=${fight.forward}",
        )
    }

    private fun keep(vararg stacks: ItemStack, sees: Boolean = true): Double {
        val inventory = TestInventories.of(*stacks)
        val player = proxy<Player> {
            when (it) {
                "getInventory" -> inventory
                "getMainHandItem" -> inventory.getItem(0)
                "getOffhandItem" -> ItemStack.EMPTY
                "hasLineOfSight" -> sees
                else -> error("the keep distance does not read the player's $it")
            }
        }
        val body = proxy<AgentBody> {
            when (it) {
                "getPlayer" -> player
                "getAttackStrength" -> 1f
                "isCombat1_8" -> false
                else -> error("the keep distance does not touch the body: $it")
            }
        }
        val personality = Personality.BALANCED.copy(fighting = FightingStyle.KITER)
        return BuiltInFight(body, SkillLevel.HARD, personality, Rules.DEFAULT, Random(1)).footwork.keep(target)
    }

    private inline fun <reified T> proxy(crossinline answer: (String) -> Any?): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ ->
            answer(method.name)
        } as T
}
