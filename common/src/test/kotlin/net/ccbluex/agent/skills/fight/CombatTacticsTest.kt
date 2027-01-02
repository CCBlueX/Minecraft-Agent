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
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import java.util.Random
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Regression tests for ring center control, invulnerability spacing, lethal crit suppression, outnumbered lunge
 * gating, and focus-finishing.
 *
 * @agent gemini-4-neon
 */
class CombatTacticsTest {

    @BeforeTest
    fun bootstrap() = TestInventories.bootstrap()

    @Test
    fun `ring fighter near centre is not falsely cornered on a sumo platform`() {
        val world = TestWorld().fill(-6, 63, -6, 6, 63, 6)
        val level = TestLevel(world)
        val me = level.playerNamed("Me", Vec3(-0.3, 64.0, 0.5)).apply { yRot = -90f; setOnGround(true) }
        val rival = level.playerNamed("Rival", Vec3(2.8, 64.0, 0.5)).apply { yRot = 90f; setOnGround(true) }
        val body = FakeAgentBody(me).apply { instantLook = true }
        val rules = Kits.SUMO.rules.copy(ringCentre = Vec3(0.5, 64.0, 0.5), reaction = 0.0)
        val fight = BuiltInFight(body, SkillLevel.HARD, Personality.BALANCED, rules, Random(1))
        val agent = testAgent(body)

        fight.engage(rival.toAgent())
        fight.tick(agent)

        assertFalse(fight.footwork.isCornered, "Expected fighter within 1 block of ring centre not to be cornered")
    }

    @Test
    fun `modern fighter spaces outside opponent reach while opponent is invulnerable`() {
        val world = TestWorld().fill(-12, 63, -12, 12, 63, 12)
        val level = TestLevel(world)
        val me = level.playerNamed("Me", Vec3(0.5, 64.0, 0.5)).apply { yRot = -90f; setOnGround(true) }
        val rival = level.playerNamed("Rival", Vec3(3.8, 64.0, 0.5)).apply {
            yRot = 90f
            hurtTime = 5
            setOnGround(true)
        }
        val body = FakeAgentBody(me).apply {
            instantLook = true
            attackStrength = 1f
        }
        val rules = Rules.DEFAULT.copy(crits = false, reaction = 0.0)
        val fight = BuiltInFight(body, SkillLevel.HARD, Personality.BALANCED, rules, Random(1))
        val agent = testAgent(body)

        fight.engage(rival.toAgent())
        fight.tick(agent)

        assertTrue(
            fight.forward <= 0f,
            "Expected fighter not to sprint into invulnerable opponent's reach, got forward=${fight.forward}",
        )
    }

    @Test
    fun `outnumbered kiting keeps kiting while weapon is still charging instead of lunging early`() {
        val world = TestWorld().fill(-12, 63, -12, 12, 63, 12)
        val level = TestLevel(world)
        val me = level.playerNamed("Me", Vec3(0.5, 64.0, 0.5)).apply {
            yRot = -90f
            setOnGround(true)
            inventory.setItem(0, ItemStack(Items.IRON_SWORD))
        }
        val near = level.playerNamed("Near", Vec3(4.0, 64.0, 0.5)).apply { yRot = 90f }
        val other = level.playerNamed("Other", Vec3(6.5, 64.0, 4.5)).apply { yRot = 135f }
        val body = FakeAgentBody(me).apply {
            instantLook = true
            attackStrength = 0.5f
        }
        val rules = Rules.DEFAULT.copy(reaction = 0.0)
        val fight = BuiltInFight(body, SkillLevel.HARD, Personality.BALANCED, rules, Random(1))
        val agent = testAgent(body)
        fight.engage(near.toAgent())
        fight.damaged(agent, other.toAgent())

        fight.tick(agent)

        assertTrue(fight.forward <= 0f, "Expected no lunge into reach at half charge, got forward=${fight.forward}")
    }

    @Test
    fun `outnumbered kiting refuses to trade with its back to a void edge`() {
        val world = TestWorld().fill(-12, 63, -12, 12, 63, 12)
        val level = TestLevel(world)
        val me = level.playerNamed("Me", Vec3(9.5, 64.0, 9.5)).apply { yRot = 135f; setOnGround(true) }
        val inland = level.playerNamed("Inland", Vec3(6.8, 64.0, 6.8)).apply { yRot = -45f }
        val other = level.playerNamed("Other", Vec3(3.5, 64.0, 5.5)).apply { yRot = -45f }
        val body = FakeAgentBody(me).apply {
            instantLook = true
            attackStrength = 1f
        }
        val rules = Rules.DEFAULT.copy(reaction = 0.0)
        val fight = BuiltInFight(body, SkillLevel.HARD, Personality.BALANCED, rules, Random(1))
        val agent = testAgent(body)
        fight.engage(inland.toAgent())
        fight.damaged(agent, other.toAgent())

        fight.tick(agent)

        assertTrue(fight.forward >= 0f, "Expected no step back towards the void, got forward=${fight.forward}")
    }

    @Test
    fun `combat focus switches to finish a nearby one-shot rival over a healthier primary`() {
        val world = TestWorld.flat()
        val level = TestLevel(world)
        val me = level.playerNamed("Me", Vec3(0.5, 1.0, 0.5)).apply {
            yRot = 0f
            setOnGround(true)
            inventory.setItem(0, ItemStack(Items.IRON_SWORD))
        }
        val healthy = level.playerNamed("Healthy", Vec3(0.5, 1.0, 4.5)).apply { health = 16f }
        val oneShot = level.playerNamed("OneShot", Vec3(4.5, 1.0, 2.5)).apply { health = 2f }
        val body = FakeAgentBody(me).apply {
            instantLook = true
            attackStrength = 1f
        }
        val rules = Rules.DEFAULT.copy(reaction = 0.0)
        val fight = BuiltInFight(body, SkillLevel.HARD, Personality.BALANCED, rules, Random(1))
        val agent = testAgent(body)
        fight.engage(healthy.toAgent())
        fight.damaged(agent, oneShot.toAgent())

        fight.tick(agent)

        assertTrue(
            fight.flankers.any { it.id == healthy.id } && fight.flankers.none { it.id == oneShot.id },
            "Expected focus switch to 2 HP rival over 16 HP primary, flankers=${fight.flankers.map { it.id }}",
        )
    }

    @Test
    fun `airborne knockback does not apply s-tap or hand off to navigator chasing`() {
        val world = TestWorld().fill(-12, 63, -12, 12, 63, 12)
        val level = TestLevel(world)
        val me = level.playerNamed("Me", Vec3(-3.0, 64.5, 0.5)).apply {
            yRot = -90f
            hurtTime = 9
            setOnGround(false)
        }
        val rival = level.playerNamed("Rival", Vec3(6.0, 64.0, 0.5)).apply { yRot = 90f; setOnGround(true) }
        val body = FakeAgentBody(me).apply { instantLook = true }
        val rules = Rules.DEFAULT.copy(reaction = 0.0)
        val fight = BuiltInFight(body, SkillLevel.HARD, Personality.BALANCED, rules, Random(1))
        val agent = testAgent(body)

        fight.engage(rival.toAgent())
        fight.footwork.startWtap()
        fight.tick(agent)

        assertFalse(fight.footwork.chasing, "Expected airborne knockback not to hand off to navigator chasing")
        assertTrue(fight.forward > 0f && fight.sprint, "Expected full forward air-brake during knockback")
    }

    @Test
    fun `modern fighter does not start a head-on crit jump into an open facing opponent`() {
        val world = TestWorld.flat()
        val level = TestLevel(world)
        val me = level.playerNamed("Me", Vec3(0.5, 1.0, 0.5)).apply {
            yRot = 0f
            setOnGround(true)
            inventory.setItem(0, ItemStack(Items.IRON_SWORD))
        }
        val rival = level.playerNamed("Rival", Vec3(0.5, 1.0, 3.8)).apply {
            yRot = 180f
            yHeadRot = 180f
            health = 20f
            hurtTime = 0
            setOnGround(true)
        }
        val body = FakeAgentBody(me).apply {
            instantLook = true
            attackStrength = 1f
        }
        val rules = Rules.DEFAULT.copy(crits = true, critChance = 1.0, reaction = 0.0)
        val fight = BuiltInFight(body, SkillLevel.HARD, Personality.BALANCED, rules, Random(1))
        val agent = testAgent(body)

        // Arm wantCrit with a first hit from within reach, then pull rival back to 3.3 blocks facing us with hurtTime=0
        rival.setPos(0.5, 1.0, 2.8)
        fight.engage(rival.toAgent())
        fight.tick(agent)

        rival.setPos(0.5, 1.0, 3.8)
        rival.hurtTime = 0
        body.attackStrength = 1f
        fight.tick(agent)

        assertFalse(fight.jump, "Expected no head-on crit jump against open facing opponent at 3.3 blocks")
    }

    @Test
    fun `edge guard preserves sprint when sprinting parallel along a single arena edge`() {
        val world = TestWorld().fill(-12, 63, -12, 12, 63, 12)
        val level = TestLevel(world)
        val me = level.playerNamed("Me", Vec3(-11.9, 64.0, 0.5)).apply { yRot = 0f; setOnGround(true) }
        val rival = level.playerNamed("Rival", Vec3(-11.9, 64.0, 6.0)).apply { yRot = 180f; setOnGround(true) }
        val body = FakeAgentBody(me).apply { instantLook = true }
        val rules = Rules.DEFAULT.copy(reaction = 0.0)
        val fight = BuiltInFight(body, SkillLevel.HARD, Personality.BALANCED, rules, Random(1))
        val agent = testAgent(body)

        fight.engage(rival.toAgent())
        fight.tick(agent)

        assertTrue(fight.sprint, "Expected sprinting along single edge not to be disabled as narrow bridge")
    }

    @Test
    fun `outnumbered fighter peels an attacker inside swing reach even near a void edge`() {
        val world = TestWorld().fill(-12, 63, -12, 12, 63, 12)
        val level = TestLevel(world)
        val me = level.playerNamed("Me", Vec3(-11.5, 64.0, -5.0)).apply { yRot = 0f; setOnGround(true) }
        val attacker = level.playerNamed("Attacker", Vec3(-9.2, 64.0, -5.0)).apply { yRot = 90f; setOnGround(true) }
        val other = level.playerNamed("Other", Vec3(-7.0, 64.0, -3.5)).apply { yRot = 120f; setOnGround(true) }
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
        val rules = Rules.DEFAULT.copy(reaction = 0.0)
        val fight = BuiltInFight(body, SkillLevel.HARD, Personality.BALANCED, rules, Random(1))
        val agent = Agent(body, Navigator(body), Skills.builtIn(body))

        fight.engage(attacker.toAgent())
        fight.damaged(agent, other.toAgent())
        fight.tick(agent)
        fight.tick(agent)

        assertEquals(attacker.id, attacked.firstOrNull(), "Expected defensive peel hit on attacker inside reach")
    }

    /** @agent gemini-4-neon */
    @Test
    fun `a hit on a non-target focus counts in stats and triggers w-tap`() {
        val level = TestLevel(TestWorld.flat())
        val me = level.playerNamed("Me", Vec3(0.5, 1.0, 0.5)).apply {
            yRot = 0f
            setOnGround(true)
            inventory.setItem(0, ItemStack(Items.IRON_SWORD))
        }
        val primary = level.playerNamed("Primary", Vec3(0.5, 1.0, 4.0)).apply { health = 20f; setOnGround(true) }
        val weak = level.playerNamed("Weak", Vec3(0.5, 1.0, 2.5)).apply {
            yRot = 180f
            health = 8f
            setOnGround(true)
        }
        val base = FakeAgentBody(me).apply {
            instantLook = true
            attackStrength = 1f
        }
        val body = object : AgentBody by base {
            override fun attack(target: Entity) {
                if (target.id == weak.id) {
                    weak.hurtTime = 10
                    weak.health = 4f
                }
            }
        }
        val rules = Rules.DEFAULT.copy(reaction = 0.0, crits = false, wtapChance = 1.0)
        val fight = BuiltInFight(body, SkillLevel.HARD, Personality.BALANCED, rules, Random(1))
        val agent = Agent(body, Navigator(body), Skills.builtIn(body))
        fight.engage(primary.toAgent())
        fight.damaged(agent, weak.toAgent())

        fight.tick(agent)
        assertEquals(weak.id, fight.focus?.id)
        assertEquals(1, fight.stats.hits, "Expected hit on non-target focus to count in stats")
        assertTrue(fight.stats.damageDealt >= 4.0, "Expected focus hit damage to be tallied")

        weak.setPos(0.5, 1.0, 4.2)
        fight.tick(agent)
        assertTrue(fight.forward <= 0f, "Expected w-tap after landing a hit on non-target focus")
    }
}
