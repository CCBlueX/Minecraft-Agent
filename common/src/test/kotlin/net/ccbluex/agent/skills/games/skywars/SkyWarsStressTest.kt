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

package net.ccbluex.agent.skills.games.skywars

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.FightingStyle
import net.ccbluex.agent.skills.Personality
import net.ccbluex.agent.skills.Skills
import net.ccbluex.agent.skills.TestInventories
import net.ccbluex.agent.skills.games.FakeAgentBody
import net.ccbluex.agent.skills.games.RoundState
import net.ccbluex.agent.skills.games.WayCost
import net.ccbluex.agent.skills.games.playerNamed
import net.ccbluex.agent.skills.games.testAgent
import net.ccbluex.agent.skills.loot.Chests
import net.ccbluex.agent.skills.loot.Loot
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.world.entity.Entity
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Stress tests for Sky Wars chest-vs-fight timing and mid-island pressure under partial gear.
 *
 * @agent gemini-4-neon
 */
internal class SkyWarsStressTest {

    companion object {
        init {
            TestInventories.bootstrap()
        }
    }

    private class FakeSenses : Senses {
        override var state: RoundState = RoundState.PLAYING
        override var countdownSeconds: Int? = null
        override var matchSeconds: Int = 20
        override var isSpectator: Boolean = false
        override var ownSpawn: Vec3? = Vec3(0.5, 65.0, 0.5)
        override var cages: List<Vec3> = emptyList()
        override var middle: Vec3? = Vec3(30.5, 65.0, 0.5)
        override var chests: Collection<BlockPos> = emptyList()
        override var refills: Int = 0
        override var secondsToRefill: Int? = null
        override var isDoom: Boolean = false

        override fun isOpponent(entity: Entity): Boolean = true
        override fun isTeammate(entity: Entity): Boolean = false
    }

    private class FakeLoot(override val chests: Chests = Chests()) : Loot {
        var looting: Boolean = false
        override val isLooting: Boolean get() = looting
        override fun open(chest: BlockPos): Boolean = looting
        override fun tick(agent: Agent) = Unit
    }

    @Test
    fun `unequipped looter carrying snowballs finishes spawn chests instead of shooting distant bridgers`() {
        val world = TestWorld()
            .fill(-3, 60, -3, 3, 64, 3)
            .fill(16, 64, 0, 26, 64, 0)
        val level = TestLevel(world)
        val me = level.playerNamed("Me", Vec3(0.5, 65.0, 0.5)).apply {
            inventory.setItem(0, ItemStack(Items.SNOWBALL, 16))
        }
        val distantBridger = level.playerNamed("Distant", Vec3(18.5, 65.0, 0.5))
        val body = FakeAgentBody(me)
        val loot = FakeLoot().apply { looting = true }
        val agent = testAgent(
            body,
            Skills(fight = Skills.builtIn(body).fight, loot = loot),
            personality = Personality(
                aggression = 0.5, greed = 0.5, caution = 0.5, opportunism = 0.5,
                patience = 0.5, ranged = 0.9, whim = 0.0, fighting = FightingStyle.NONE,
            ),
        )
        val round = Round(agent, FakeSenses(), Options())
        round.tick()

        assertNull(
            round.threats.pick(),
            "Expected unequipped spawn looter not to drop chest looting to throw snowballs at $distantBridger",
        )

        // Once geared with sword + armor, the same bridging opponent becomes a valid ranged shot target
        me.inventory.setItem(1, ItemStack(Items.IRON_SWORD))
        me.inventory.setItem(38, ItemStack(Items.IRON_CHESTPLATE))
        assertEquals(distantBridger.toAgent(), round.threats.pick())
    }

    @Test
    fun `empty spawn island without armor bridges to clear middle but prefers empty raid over contested middle`() {
        val balanced = Personality(
            aggression = 0.5, greed = 0.5, caution = 0.5, opportunism = 0.5,
            patience = 0.5, ranged = 0.5, whim = 0.0, fighting = FightingStyle.NONE,
        )
        val plain = WayCost(distance = 24.0, climb = 0.0, voidColumns = 10, longestVoid = 10.0, bridgeBlocks = 10)
        val middle = Place(Vec3(24.0, 0.0, 0.0), plain)
        val raidWay = WayCost(distance = 20.0, climb = 0.0, voidColumns = 8, longestVoid = 8.0, bridgeBlocks = 8)
        val raid = Place(Vec3(-20.0, 0.0, 0.0), raidWay, listOf(BlockPos(-20, 1, 0)))

        val clearMiddle = Situation(
            position = Vec3.ZERO, island = Vec3.ZERO, health = 20.0, gear = 9.0, blocks = 32,
            hasWeapon = true, pearls = 0, apples = 0, seconds = 35, secondsToRefill = null, doom = false,
            middle = middle, ownChests = emptyList(), middleChests = listOf(BlockPos(24, 1, 0)),
            raids = emptyList(), enemies = emptyList(), strayTeammates = emptyList(),
            digCandidate = null, pickup = null, looted = true, heldTicks = 0, holdTicks = 600, hasArmor = false,
        )
        val clearPlans = Plans.score(clearMiddle, balanced)
        assertNotNull(
            clearPlans.firstOrNull { it.activity == Activity.MIDDLE },
            "Expected looted empty spawn island without armor to bridge to uncontested middle chests",
        )

        val midFoes = listOf(
            Foe(
                id = 1, position = Vec3(24.0, 0.0, 1.0), health = 20.0, gear = 16.0,
                onGround = true, reachable = false, way = plain, fightingOther = false, teammatesNear = 0,
            ),
            Foe(
                id = 2, position = Vec3(24.0, 0.0, -1.0), health = 20.0, gear = 16.0,
                onGround = true, reachable = false, way = plain, fightingOther = false, teammatesNear = 0,
            ),
        )
        val contested = Situation(
            position = Vec3.ZERO, island = Vec3.ZERO, health = 20.0, gear = 9.0, blocks = 32,
            hasWeapon = true, pearls = 0, apples = 0, seconds = 35, secondsToRefill = null, doom = false,
            middle = middle, ownChests = emptyList(), middleChests = listOf(BlockPos(24, 1, 0)),
            raids = listOf(raid), enemies = midFoes, strayTeammates = emptyList(),
            digCandidate = null, pickup = null, looted = true, heldTicks = 0, holdTicks = 600, hasArmor = false,
        )
        val contestedPlans = Plans.score(contested, balanced)
        val best = contestedPlans.maxBy { it.score }
        assertTrue(
            best.activity == Activity.RAID,
            "Expected unarmored player to raid empty neighbor island over heavily contested middle, got $best",
        )
    }
}
