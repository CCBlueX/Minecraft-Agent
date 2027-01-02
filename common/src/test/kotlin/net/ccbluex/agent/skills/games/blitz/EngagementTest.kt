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

package net.ccbluex.agent.skills.games.blitz

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.Skills
import net.ccbluex.agent.skills.TestInventories
import net.ccbluex.agent.skills.fight.Outnumbered
import net.ccbluex.agent.skills.fight.Targets
import net.ccbluex.agent.skills.games.FakeAgentBody
import net.ccbluex.agent.skills.games.FakeRoundFacts
import net.ccbluex.agent.skills.games.RoundFacts
import net.ccbluex.agent.skills.games.RoundSenses
import net.ccbluex.agent.skills.games.RoundState
import net.ccbluex.agent.skills.games.playerNamed
import net.ccbluex.agent.skills.games.testAgent
import net.ccbluex.agent.skills.loot.Chests
import net.ccbluex.agent.skills.loot.Loot
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.ccbluex.agent.world.ContainerMenu
import net.ccbluex.agent.world.Slot
import net.ccbluex.agent.world.entity.Entity
import net.ccbluex.agent.world.entity.Player
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.GameType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import net.ccbluex.agent.world.item.ItemStack as AgentItemStack

/**
 * Who an under-equipped agent keeps away from. One evaded two players six times at the center chests, and each time
 * one of them paused by a chest it went back to loot next to them; it retreated at 10.5 health only late and died.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
class EngagementTest {

    @Test
    fun `a player pausing by a chest four blocks away is still kept away from`() {
        assertTrue(isThreat(distance = 4.5, approach = 0.0, evading = true))
        assertTrue(isThreat(distance = 7.5, approach = -0.1, evading = true))
    }

    @Test
    fun `keeping away ends once the player is well out of reach`() {
        assertFalse(isThreat(distance = 9.0, approach = 0.2, evading = true))
    }

    @Test
    fun `before keeping away only a player coming closer or standing close counts`() {
        assertFalse(isThreat(distance = 4.5, approach = 0.0, evading = false))
        assertTrue(isThreat(distance = 4.5, approach = 0.1, evading = false))
        assertTrue(isThreat(distance = 2.5, approach = 0.0, evading = false))
    }

    @Test
    fun `engage stops immediately when opponent dies or becomes spectator without waiting calm ticks`() {
        TestInventories.bootstrap()
        val level = TestLevel(TestWorld.flat())
        val me = level.playerNamed("Me", Vec3(0.5, 1.0, 0.5))
        me.inventory.setItem(0, ItemStack(Items.IRON_SWORD))
        me.inventory.setItem(36, ItemStack(Items.IRON_BOOTS))
        me.inventory.setItem(37, ItemStack(Items.IRON_LEGGINGS))
        me.inventory.setItem(38, ItemStack(Items.IRON_CHESTPLATE))
        me.inventory.setItem(39, ItemStack(Items.IRON_HELMET))
        val foe = level.playerNamed("Foe", Vec3(3.5, 1.0, 0.5))
        val body = FakeAgentBody(me)
        val agent = testAgent(body, Skills(fight = Skills.builtIn(body).fight))
        val facts = FakeRoundFacts().apply { state = RoundState.PLAYING }
        val senses = object : Senses, RoundFacts by facts {
            override val chests = emptyList<BlockPos>()
            override val refills = 0
            override val secondsToRefill: Int? = null
            override val kitDelaySeconds: Int? = null
            override val secondsToDeathmatch: Int? = null
            override val isDeathmatchStarted = false
            override val compassTarget: BlockPos? = null
            override fun isOpponent(entity: Entity): Boolean = entity.scoreboardName == "Foe"
            override fun isTeammate(entity: Entity): Boolean = false
            override fun isBot(player: Player): Boolean = facts.isBot(player)
            override val isSpectator = false
            override val ownSpawn: Vec3? = Vec3(0.5, 1.0, 0.5)
        }
        val round = Round(agent, senses)
        round.targets.tick(agent)
        assertTrue(round.engage())

        foe.health = 0.0f
        assertFalse(round.engage())
        assertNull(round.opponent)

        val spec = level.playerNamed("Spec", Vec3(3.5, 1.0, 0.5), GameType.SPECTATOR)
        round.targets.tick(agent)
        assertFalse(round.engage())
        assertTrue(spec.isSpectator)
    }

    /**
     * @agent gemini-4-neon
     */
    @Test
    fun `outnumbered retreatPoint avoids running straight into a solid wall`() {
        TestInventories.bootstrap()
        // Solid wall directly behind the player along x = -3..-10, open floor to +/-Z
        val world = TestWorld.flat().fill(-10, 1, -3, -3, 3, 3)
        val level = TestLevel(world)
        val me = level.playerNamed("Me", Vec3(0.5, 1.0, 0.5))
        val foe1 = level.playerNamed("Foe1", Vec3(4.5, 1.0, 0.0))
        val foe2 = level.playerNamed("Foe2", Vec3(4.5, 1.0, 1.0))
        val body = FakeAgentBody(me)
        val agent = testAgent(body)
        val senses = object : RoundSenses {
            override val state = RoundState.PLAYING
            override val countdownSeconds: Int? = null
            override val matchSeconds = 10
            override fun isOpponent(entity: Entity) = entity.scoreboardName.startsWith("Foe")
            override fun isTeammate(entity: Entity) = false
            override val isSpectator = false
            override val ownSpawn: Vec3? = Vec3(0.5, 1.0, 0.5)
        }
        val outnumbered = Outnumbered(Targets(senses))

        val retreat = assertNotNull(outnumbered.retreatPoint(agent, listOf(foe1.toAgent(), foe2.toAgent())))
        assertTrue(
            retreat.x > -2.5,
            "Expected retreatPoint to turn away from the solid wall at x=-3..-10, got $retreat",
        )
    }

    /**
     * @agent gemini-4-neon
     */
    @Test
    fun `blitz engage closes an open chest menu when fighting starts`() {
        TestInventories.bootstrap()
        val level = TestLevel(TestWorld.flat())
        val me = level.playerNamed("Me", Vec3(0.5, 1.0, 0.5))
        me.inventory.setItem(0, ItemStack(Items.IRON_SWORD))
        me.inventory.setItem(36, ItemStack(Items.IRON_BOOTS))
        me.inventory.setItem(37, ItemStack(Items.IRON_LEGGINGS))
        me.inventory.setItem(38, ItemStack(Items.IRON_CHESTPLATE))
        me.inventory.setItem(39, ItemStack(Items.IRON_HELMET))
        level.playerNamed("Foe", Vec3(3.5, 1.0, 0.5))
        val body = FakeAgentBody(me).apply {
            containerMenu = object : ContainerMenu {
                override val slots: List<Slot> = emptyList()
                override val carried: AgentItemStack = AgentItemStack.EMPTY
            }
        }
        val agent = testAgent(body, Skills(fight = Skills.builtIn(body).fight))
        val facts = FakeRoundFacts().apply { state = RoundState.PLAYING }
        val senses = object : Senses, RoundFacts by facts {
            override val chests = emptyList<BlockPos>()
            override val refills = 0
            override val secondsToRefill: Int? = null
            override val kitDelaySeconds: Int? = null
            override val secondsToDeathmatch: Int? = null
            override val isDeathmatchStarted = false
            override val compassTarget: BlockPos? = null
            override fun isOpponent(entity: Entity): Boolean = entity.scoreboardName == "Foe"
            override fun isTeammate(entity: Entity): Boolean = false
            override fun isBot(player: Player): Boolean = facts.isBot(player)
            override val isSpectator = false
            override val ownSpawn: Vec3? = Vec3(0.5, 1.0, 0.5)
        }
        val round = Round(agent, senses)
        round.targets.tick(agent)

        assertTrue(round.engage())
        assertNull(body.containerMenu, "Expected Blitz engage() to close open chest menu")
    }

    /**
     * @agent gemini-4-neon
     */
    @Test
    fun `deathmatch teleport drops stale pre-teleport chest and closes open menu`() {
        TestInventories.bootstrap()
        val level = TestLevel(TestWorld.flat())
        val me = level.playerNamed("Me", Vec3(0.5, 1.0, 0.5))
        val body = FakeAgentBody(me).apply {
            containerMenu = object : ContainerMenu {
                override val slots: List<Slot> = emptyList()
                override val carried: AgentItemStack = AgentItemStack.EMPTY
            }
        }
        val staleChest = BlockPos(2, 1, 0)
        val loot = object : Loot {
            override val chests = Chests().apply { add(staleChest) }
            override val isLooting = true
            override fun open(chest: BlockPos): Boolean = true
            override fun tick(agent: Agent) = Unit
        }
        val agent = testAgent(body, Skills(fight = Skills.builtIn(body).fight, loot = loot))
        val facts = FakeRoundFacts().apply { state = RoundState.PLAYING }
        var dmStarted = false
        val senses = object : Senses, RoundFacts by facts {
            override val chests = listOf(staleChest)
            override val refills = 0
            override val secondsToRefill: Int? = null
            override val kitDelaySeconds: Int? = null
            override val secondsToDeathmatch: Int? = null
            override val isDeathmatchStarted get() = dmStarted
            override val compassTarget: BlockPos? = null
            override fun isOpponent(entity: Entity): Boolean = false
            override fun isTeammate(entity: Entity): Boolean = false
            override fun isBot(player: Player): Boolean = facts.isBot(player)
            override val isSpectator = false
            override val ownSpawn: Vec3? = Vec3(0.5, 1.0, 0.5)
        }
        val round = Round(agent, senses)
        round.tick()
        round.openChest(staleChest)
        assertTrue(round.isLooting())

        // Teleport far away to deathmatch arena
        me.snapTo(Vec3(200.5, 1.0, 0.5).toMinecraft(), 0f, 0f)
        dmStarted = true
        round.tick()

        assertEquals(Phase.DEATHMATCH, round.phase)
        assertFalse(round.isLooting(), "Expected stale pre-teleport chest to be dropped on deathmatch teleport")
        assertNull(body.containerMenu, "Expected open chest menu to close on deathmatch transition")
    }

    /**
     * @agent gemini-4-neon
     */
    @Test
    fun `unarmed agent in final 1v1 deathmatch with no chests fights instead of fleeing forever`() {
        TestInventories.bootstrap()
        val level = TestLevel(TestWorld.flat())
        val me = level.playerNamed("Me", Vec3(0.5, 1.0, 0.5))
        val foe = level.playerNamed("Foe", Vec3(4.5, 1.0, 0.5))
        val body = FakeAgentBody(me)
        val agent = testAgent(body, Skills(fight = Skills.builtIn(body).fight))
        val facts = FakeRoundFacts().apply { state = RoundState.PLAYING }
        val senses = object : Senses, RoundFacts by facts {
            override val chests = emptyList<BlockPos>()
            override val refills = 0
            override val secondsToRefill: Int? = null
            override val kitDelaySeconds: Int? = null
            override val secondsToDeathmatch: Int? = null
            override val isDeathmatchStarted = true
            override val compassTarget: BlockPos? = null
            override fun isOpponent(entity: Entity): Boolean = entity.scoreboardName == "Foe"
            override fun isTeammate(entity: Entity): Boolean = false
            override fun isBot(player: Player): Boolean = facts.isBot(player)
            override val isSpectator = false
            override val ownSpawn: Vec3? = Vec3(0.5, 1.0, 0.5)
        }
        val round = Round(agent, senses)
        round.tick()
        assertEquals(Phase.DEATHMATCH, round.phase)
        assertEquals(foe.toAgent(), round.opponent, "Expected unarmed 1v1 deathmatch fighter to engage rival")
    }
}
