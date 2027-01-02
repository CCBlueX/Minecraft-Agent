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
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.world.entity.Entity
import net.ccbluex.agent.world.entity.LivingEntity
import net.ccbluex.agent.world.entity.Player
import net.ccbluex.agent.world.item.ItemStack
import net.ccbluex.agent.world.item.Items
import java.lang.reflect.Proxy
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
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
        val middle = Vec3(20486.0, 100.0, 772.0)
        assertTrue(EdgeGuard.canKnockOff(rival, edge, 6.0, ::hasGround))
        assertFalse(EdgeGuard.canKnockOff(Vec3(20489.0, 100.0, 772.0), middle, 6.0, ::hasGround))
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

        fight.tick(agent)
        assertTrue(attacked.isEmpty(), "Expected swing to wait while target.hurtTime=6, attacked=$attacked")

        fight.damaged(agent, flanker.toAgent())
        repeat(3) { fight.tick(agent) }
        assertTrue(flanker.id in attacked, "Expected fighter to peel close attacker ${flanker.id}, attacked=$attacked")
    }

    /** @agent claude-opus-5-6 */
    @Test
    fun `strikes only what the look reaches, as a click of the game does`() {
        assertEquals(0, strikes(at = Vec3(3.65, 3.0, 1.2)), "only the nearest corner is in reach")
        assertTrue(strikes(at = Vec3(3.3, 3.0, 1.2)) > 0)
    }

    /** @agent claude-opus-5-6 */
    private fun strikes(at: Vec3): Int {
        val level = TestLevel(TestWorld.flat())
        val me = level.playerNamed("Me", Vec3(0.5, 1.0, 0.5)).apply { setOnGround(true) }
        val target = level.playerNamed("Target", at)
        var strikes = 0
        val base = FakeAgentBody(me).apply {
            instantLook = true
            attackStrength = 1f
        }
        val body = object : AgentBody by base {
            override fun attack(target: Entity) {
                strikes++
            }
        }
        val skillLevel = SkillLevel.HARD.copy(reach = 1.0, spread = 0.0, miss = 0.0, noise = 0.0)
        val rules = Rules.DEFAULT.copy(reaction = 0.0, crits = false)
        val fight = BuiltInFight(body, skillLevel, Personality.BALANCED, rules, Random(1))
        fight.engage(target.toAgent())
        val agent = Agent(body, Navigator(body), Skills.builtIn(body))
        repeat(20) { fight.tick(agent) }
        return strikes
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

    /**
     * @agent gemini-4-neon
     */
    @Test
    fun `cornered triggers at 4 blocks from void edge even on a large platform`() {
        val world = TestWorld().fill(-12, 63, -12, 12, 63, 12)
        val level = TestLevel(world)
        val me = level.playerNamed("Me", Vec3(0.5, 64.0, -8.0)).apply { yRot = 0f; setOnGround(true) }
        val target = level.playerNamed("Target", Vec3(0.5, 64.0, -4.0))
        val body = FakeAgentBody(me).apply { instantLook = true }
        val fight = BuiltInFight(body, SkillLevel.HARD, Personality.BALANCED, Rules.DEFAULT, Random(1))
        val agent = testAgent(body)

        fight.engage(target.toAgent())
        fight.tick(agent)

        assertTrue(
            fight.footwork.isCornered,
            "Expected 4 blocks from void edge with inland attacker to trigger isCornered",
        )
    }

    /**
     * @agent gemini-4-neon
     */
    @Test
    fun `does not freeze in chasing mode when primary is far but a confirmed flanker is close`() {
        val world = TestWorld().fill(-12, 63, -12, 12, 63, 12)
        val level = TestLevel(world)
        val me = level.playerNamed("Me", Vec3(9.5, 64.0, -11.5)).apply { yRot = 0f; setOnGround(true) }
        val farPrimary = level.playerNamed("Primary", Vec3(9.0, 64.0, 0.0))
        val closeFlanker = level.playerNamed("Flanker", Vec3(7.0, 64.0, -9.0))
        val body = FakeAgentBody(me).apply { instantLook = true }
        val fight = BuiltInFight(body, SkillLevel.HARD, Personality.BALANCED, Rules.DEFAULT, Random(1))
        val agent = testAgent(body)

        fight.engage(farPrimary.toAgent())
        fight.damaged(agent, closeFlanker.toAgent())
        fight.tick(agent)

        assertFalse(
            fight.footwork.chasing,
            "Expected fighter not to hand off to navigator chasing while close flanker is nearby on void edge",
        )
    }

    /**
     * @agent gemini-4-neon
     */
    @Test
    fun `combat focus finishes low-hp hostile target within reach over full-hp primary`() {
        val world = TestWorld.flat()
        val level = TestLevel(world)
        val me = level.playerNamed("Me", Vec3(0.5, 1.0, 0.5)).apply { yRot = 0f; setOnGround(true) }
        val fullHp = level.playerNamed("FullHp", Vec3(0.5, 1.0, 2.8)).apply { health = 20f }
        val lowHp = level.playerNamed("LowHp", Vec3(2.3, 1.0, 1.5)).apply { health = 4f }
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
        fight.engage(fullHp.toAgent())
        fight.damaged(agent, lowHp.toAgent())

        repeat(3) { fight.tick(agent) }

        assertEquals(
            lowHp.id,
            attacked.firstOrNull(),
            "Expected fighter to focus-finish 4 HP rival before hitting 20 HP primary, attacked=$attacked",
        )
    }

    /**
     * @agent gemini-4-neon
     */
    @Test
    fun `outnumbered kiting turns away from pincer while charging instead of walking into both rivals`() {
        val world = TestWorld().fill(-12, 63, -12, 12, 63, 12)
        val level = TestLevel(world)
        val me = level.playerNamed("Me", Vec3(0.5, 64.0, 0.5)).apply { yRot = -90f; setOnGround(true) }
        val east = level.playerNamed("East", Vec3(4.2, 64.0, 0.5)).apply { yRot = 90f }
        val west = level.playerNamed("West", Vec3(-3.2, 64.0, 0.5)).apply { yRot = -90f }
        val body = FakeAgentBody(me).apply {
            instantLook = true
            attackStrength = 0.2f
        }
        val rules = Rules.DEFAULT.copy(reaction = 0.0)
        val fight = BuiltInFight(body, SkillLevel.HARD, Personality.BALANCED, rules, Random(1))
        val agent = testAgent(body)
        fight.engage(east.toAgent())
        fight.damaged(agent, west.toAgent())

        val yawBefore = fight.yRot
        fight.tick(agent)

        val move = moveDirection(fight, yawBefore)
        assertNotNull(move, "Expected non-zero kiting movement while pincered and charging")
        assertTrue(
            abs(move.z) > abs(move.x),
            "Expected perpendicular escape along Z out of E/W pincer, got move=$move",
        )
    }

    /**
     * @agent gemini-4-neon
     */
    @Test
    fun `a fighter steps inland instead of freezing when standing right on a void edge`() {
        val world = TestWorld().fill(-12, 63, -12, 12, 63, 12)
        val level = TestLevel(world)
        val me = level.playerNamed("Me", Vec3(0.5, 64.0, -11.7)).apply { yRot = 180f; setOnGround(true) }
        val enemy = level.playerNamed("Enemy", Vec3(0.5, 64.0, -7.0))
        val body = FakeAgentBody(me).apply { instantLook = true }
        val fight = BuiltInFight(body, SkillLevel.HARD, Personality.BALANCED, Rules.DEFAULT, Random(1))
        val agent = testAgent(body)
        fight.engage(enemy.toAgent())
        val yawBefore = fight.yRot
        fight.tick(agent)

        val moved = moveDirection(fight, yawBefore)
        assertNotNull(moved, "Expected a step inland instead of freezing at zero input")
        assertTrue(moved.z > 0.3, "Expected inland recovery toward +Z, got moved=$moved")
    }

    /**
     * @agent gemini-4-neon
     */
    @Test
    fun `outnumbered kiting orbits inland instead of hugging a void edge`() {
        val world = TestWorld().fill(-12, 63, -12, 12, 63, 12)
        val level = TestLevel(world)
        val me = level.playerNamed("Me", Vec3(0.5, 64.0, 9.5)).apply { yRot = -90f; setOnGround(true) }
        val r1 = level.playerNamed("R1", Vec3(3.5, 64.0, 5.5)).apply { yRot = 35f }
        val r2 = level.playerNamed("R2", Vec3(-2.5, 64.0, 5.5)).apply { yRot = -35f }
        val body = FakeAgentBody(me).apply {
            instantLook = true
            attackStrength = 0.2f
        }
        val rules = Rules.DEFAULT.copy(reaction = 0.0)
        val fight = BuiltInFight(body, SkillLevel.HARD, Personality.BALANCED, rules, Random(1))
        val agent = testAgent(body)
        fight.engage(r1.toAgent())
        fight.damaged(agent, r2.toAgent())

        val yawBefore = fight.yRot
        fight.tick(agent)

        val moved = moveDirection(fight, yawBefore)
        assertNotNull(moved, "Expected kiting movement near void edge")
        assertTrue(moved.z < 0.0, "Expected kiting near z=+13 void edge to steer inland (-Z), got moved=$moved")
    }

    /** @agent claude-opus-5-6 */
    private fun islandFight(rivalX: Double, rules: Rules): Pair<BuiltInFight, Agent> {
        val world = TestWorld().fill(-12, 63, -6, 12, 63, 6)
        val level = TestLevel(world)
        val me = level.playerNamed("Me", Vec3(-9.5, 64.0, 0.5)).apply { yRot = -90f; setOnGround(true) }
        val rival = level.playerNamed("Rival", Vec3(rivalX, 64.0, 0.5)).apply { yRot = 90f; setOnGround(true) }
        val body = FakeAgentBody(me).apply { instantLook = true }
        val fight = BuiltInFight(
            body, SkillLevel.HARD, Personality.BALANCED, rules.copy(reaction = 0.0, guardsEdges = true), Random(1),
        )
        val agent = testAgent(body)
        fight.engage(rival.toAgent())
        fight.damaged(agent, rival.toAgent())
        return fight to agent
    }

    /** @agent claude-opus-5-6 */
    @Test
    fun `a hit near the void edge is met with a jump`() {
        val jumps = (1..20).count {
            val (fight, agent) = islandFight(rivalX = -6.5, rules = Kits.SUMO.rules)
            repeat(it) { fight.random.nextDouble() }
            fight.tick(agent)
            fight.jump
        }

        assertTrue(jumps > 10, "Expected a jump after most hits, got $jumps of 20")
    }

    /** @agent claude-opus-5-6 */
    @Test
    fun `a far fight near the void edge walks inland itself`() {
        val (fight, agent) = islandFight(rivalX = 9.5, rules = Rules.DEFAULT)
        fight.tick(agent)

        assertFalse(fight.footwork.chasing)
        assertEquals(1f, fight.forward)
    }

    /**
     * @agent gemini-4-neon
     */
    @Test
    fun `combat focus prefers knocking a vulnerable flanker off a void edge`() {
        val world = TestWorld().fill(-12, 63, -12, 12, 63, 12)
        val level = TestLevel(world)
        val me = level.playerNamed("Me", Vec3(7.0, 64.0, 0.5)).apply { yRot = 90f; setOnGround(true) }
        val inlandPrimary = level.playerNamed("Inland", Vec3(4.5, 64.0, 0.5))
        val edgeFlanker = level.playerNamed("Edge", Vec3(9.6, 64.0, 0.5))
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
        fight.engage(inlandPrimary.toAgent())
        fight.damaged(agent, edgeFlanker.toAgent())

        repeat(3) { fight.tick(agent) }

        assertEquals(
            edgeFlanker.id,
            attacked.firstOrNull(),
            "Expected fighter to knock edge flanker off void before hitting inland primary, attacked=$attacked",
        )
    }

    /** @agent gemini-4-neon */
    @Test
    fun `single-side strafe rule never flips weave direction to the disallowed side`() {
        val world = TestWorld.flat()
        for (rule in listOf(Rules.Strafe.LEFT, Rules.Strafe.RIGHT)) {
            val expectedSide = if (rule == Rules.Strafe.LEFT) 1 else -1
            for (seed in 1L..10L) {
                val level = TestLevel(world)
                val me = level.playerNamed("Me", Vec3(0.5, 1.0, 0.5)).apply { yRot = 0f; setOnGround(true) }
                val target = level.playerNamed("Target", Vec3(0.5, 1.0, 3.5)).apply { setOnGround(true) }
                val body = FakeAgentBody(me).apply { instantLook = true }
                var sawWeave = false
                val tactics = Tactics.DEFAULT.withMoves(
                    listOf(
                        Factor("weave", 1.0) { move ->
                            if (move.strafe == expectedSide && move.isWeaving) sawWeave = true
                            if (move.isWeaving) 1.0 else 0.0
                        },
                    ),
                )
                val fight = BuiltInFight(
                    body = body,
                    skillLevel = SkillLevel.HARD.copy(strafe = 1.0),
                    personality = Personality.BALANCED,
                    rules = Rules.DEFAULT.copy(strafe = rule, reaction = 0.0),
                    random = Random(seed),
                    tactics = tactics,
                )
                fight.engage(target.toAgent())
                fight.tick(testAgent(body))
                assertTrue(sawWeave, "Rule $rule seed $seed: expected strafeDir to stay on side $expectedSide")
            }
        }
    }

    private fun moveDirection(fight: BuiltInFight, yRot: Float = fight.yRot): Vec3? {
        val radians = yRot.toDouble() * (PI / 180.0)
        val x = fight.strafe * cos(radians) - fight.forward * sin(radians)
        val z = fight.forward * cos(radians) + fight.strafe * sin(radians)
        val len = hypot(x, z)
        return if (len < 0.01) null else Vec3(x / len, 0.0, z / len)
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
