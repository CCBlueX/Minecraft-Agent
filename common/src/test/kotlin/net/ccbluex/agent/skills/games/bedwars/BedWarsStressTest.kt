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

package net.ccbluex.agent.skills.games.bedwars

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.Skills
import net.ccbluex.agent.skills.TestInventories
import net.ccbluex.agent.skills.games.FakeAgentBody
import net.ccbluex.agent.skills.games.FakeRoundFacts
import net.ccbluex.agent.skills.games.RoundState
import net.ccbluex.agent.skills.games.playerNamed
import net.ccbluex.agent.skills.games.testAgent
import net.ccbluex.agent.skills.voidrescue.VoidRescue
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.ccbluex.agent.world.entity.Entity
import net.ccbluex.agent.world.entity.Player
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Blocks
import org.junit.jupiter.api.Test
import java.util.Random
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Multi-phase Bed Wars stress tests covering void-clutch yielding during bridge fights, immediate intruder
 * detection before approach-sampling boundaries, and bed-defense escalation while committed to a rush.
 *
 * @agent gemini-4-neon
 */
internal class BedWarsStressTest {

    companion object {
        init {
            TestInventories.bootstrap()
        }
    }

    private class FakeTeam(
        override val name: String,
        override val spawn: Vec3,
        override val bed: BlockPos?,
        override var isBedAlive: Boolean,
        override val members: List<Player>,
    ) : BedWarsTeam {
        override val shopkeeper: Vec3? = null
        override val upgrader: Vec3? = null
        override val chest: BlockPos? = null
    }

    private class FakeSenses : FakeRoundFacts(), Senses {
        override var ownTeam: BedWarsTeam? = null
        override var teams: List<BedWarsTeam> = emptyList()
        override var generators: List<Generator> = emptyList()
        override var isRespawning: Boolean = false
        override val isSpectator: Boolean = false
        override val ownSpawn: Vec3? get() = ownTeam?.spawn

        override fun teamOf(player: Player): BedWarsTeam? = teams.firstOrNull { player in it.members }
        override fun isOpponent(entity: Entity): Boolean = entity is Player && teamOf(entity) != ownTeam
        override fun isTeammate(entity: Entity): Boolean = entity is Player && teamOf(entity) == ownTeam
        override fun isBot(player: Player): Boolean = super<FakeRoundFacts>.isBot(player)
        override fun isPlayerPlaced(pos: BlockPos): Boolean = false
    }

    private class ToggleVoidRescue : VoidRescue {
        override var isRescuing: Boolean = false
        override fun tick(agent: Agent) = Unit
    }

    @Test
    fun `bedWars yields control and disengages fight while voidRescue is clutching a bridge fall`() {
        val world = TestWorld()
            .fill(-4, 60, -4, 4, 64, 4)
            .fill(5, 64, 0, 14, 64, 0)
        val level = TestLevel(world)
        val me = level.playerNamed("Me", Vec3(8.5, 65.0, 0.5))
        val foe = level.playerNamed("Foe", Vec3(10.5, 65.0, 0.5))
        val ownTeam = FakeTeam(
            name = "Red", spawn = Vec3(0.5, 65.0, 0.5), bed = BlockPos(0, 65, 1),
            isBedAlive = true, members = listOf(me.toAgent()),
        )
        val enemyTeam = FakeTeam(
            name = "Blue", spawn = Vec3(24.5, 65.0, 0.5), bed = BlockPos(24, 65, 1),
            isBedAlive = true, members = listOf(foe.toAgent()),
        )
        val senses = FakeSenses().apply {
            state = RoundState.PLAYING
            matchSeconds = 60
            this.ownTeam = ownTeam
            teams = listOf(ownTeam, enemyTeam)
        }
        val body = FakeAgentBody(me)
        val rescue = ToggleVoidRescue()
        val fight = Skills.builtIn(body).fight
        val agent = testAgent(body, Skills(fight = fight, voidRescue = rescue))
        val match = Match(Random(1))
        val activities = Activities(
            game = BedWars(senses, match), agent = agent, senses = senses, match = match,
            strategy = Strategy.ADAPTIVE, callouts = Callouts.NONE, random = Random(1),
        )

        // Settle respawn landing ticks, then engage the bridge opponent
        repeat(Activities.MIN_RESPAWN_TICKS + 3) { activities.tick() }
        assertTrue(activities.fighting, "Expected bridge opponent within fight range to be engaged")

        // Knocked off the bridge: voidRescue starts clutching
        rescue.isRescuing = true
        activities.tick()
        assertFalse(activities.fighting, "Expected BedWars not to fight while voidRescue is clutching")
        assertFalse(activities.engaged, "Expected BedWars to disengage fight during void clutch")
        assertNull(fight?.target, "Expected fight target to be cleared while voidRescue owns look and hotbar")
        assertEquals("Recovering from the void", activities.goal)
    }

    @Test
    fun `intruder inside alert range is detected immediately and breaks rush commitment when reaching bed`() {
        val world = TestWorld.flat()
            .set(0, 1, 1, Blocks.BED.red().defaultBlockState())
            .set(40, 1, 1, Blocks.BED.blue().defaultBlockState())
        val level = TestLevel(world)
        val me = level.playerNamed("Me", Vec3(12.5, 1.0, 0.5)).apply {
            inventory.setItem(0, ItemStack(Items.IRON_SWORD))
            inventory.setItem(1, ItemStack(Blocks.WOOL.white().asItem(), 32))
        }
        val foe = level.playerNamed("Rusher", Vec3(34.5, 1.0, 0.5))
        val ownTeam = FakeTeam(
            name = "Red", spawn = Vec3(0.5, 1.0, 0.5), bed = BlockPos(0, 1, 1),
            isBedAlive = true, members = listOf(me.toAgent()),
        )
        val enemyTeam = FakeTeam(
            name = "Blue", spawn = Vec3(40.5, 1.0, 0.5), bed = BlockPos(40, 1, 1),
            isBedAlive = true, members = listOf(foe.toAgent()),
        )
        val senses = FakeSenses().apply {
            state = RoundState.PLAYING
            matchSeconds = 60
            this.ownTeam = ownTeam
            teams = listOf(ownTeam, enemyTeam)
        }
        val body = FakeAgentBody(me)
        val agent = testAgent(body, Skills(fight = Skills.builtIn(body).fight))
        val match = Match(Random(1))
        val activities = Activities(
            game = BedWars(senses, match), agent = agent, senses = senses, match = match,
            strategy = Strategy.ADAPTIVE, callouts = Callouts.NONE, random = Random(1),
        )

        // First settle respawn landing ticks with foe far away (34b -> no intruder yet)
        repeat(Activities.MIN_RESPAWN_TICKS + 3) { activities.tick() }
        assertNull(activities.intruder)

        // Move foe to 16 blocks from bed (inside ALERT_RANGE=20) on a non-multiple of APPROACH_TICKS=20
        foe.snapTo(Vec3(16.5, 1.0, 1.5).toMinecraft(), 0f, 0f)
        activities.tick()
        assertNotNull(activities.intruder, "Expected enemy inside ALERT_RANGE to trigger intruder immediately")

        // Force RUSH commitment while off-island, then move foe right onto the bed (< GUARD_RANGE=12)
        activities.activity = Activity.RUSH
        foe.snapTo(Vec3(3.5, 1.0, 1.5).toMinecraft(), 0f, 0f)
        activities.tick()

        assertEquals(
            Activity.DEFEND,
            activities.activity,
            "Expected intruder crossing inside GUARD_RANGE to break RUSH commitment and switch to DEFEND",
        )
    }
}
