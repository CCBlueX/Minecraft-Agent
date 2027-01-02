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

package net.ccbluex.agent.skills.stations

import kotlinx.coroutines.launch
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.copy
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.skills.games.playerNamed
import net.ccbluex.agent.skills.games.smp.HOME
import net.ccbluex.agent.skills.games.smp.MockSmpServer
import net.ccbluex.agent.skills.games.smp.Mode
import net.ccbluex.agent.skills.games.smp.PartyOptions
import net.ccbluex.agent.skills.games.smp.Role
import net.ccbluex.agent.skills.games.smp.SharedWorldEnv
import net.ccbluex.agent.skills.games.smp.Smp
import net.ccbluex.agent.skills.games.smp.StashState
import net.ccbluex.agent.skills.games.smp.Stat
import net.ccbluex.agent.skills.games.smp.count
import net.ccbluex.agent.skills.games.smp.done
import net.ccbluex.agent.skills.games.smp.homeServer
import net.ccbluex.agent.skills.games.smp.quickOptions
import net.ccbluex.agent.skills.games.smp.smpOf
import net.ccbluex.agent.tick.TickScope
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.world.block.BlockStateProperties
import net.ccbluex.agent.world.item.Items
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import net.minecraft.world.level.block.Blocks as McBlocks
import net.minecraft.world.level.block.TrapDoorBlock as McTrapDoorBlock

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
class StasisTest {

    @Test
    fun `brings an ambushed teammate home and lets only teammates teleport`() {
        val world = homeAndField()
        val level = TestLevel(world)
        val watcher = partyBot("BaseWatcher", world, level)
        val farmer = partyBot("FieldFarmer", world, level)
        farmer.mcPlayer.snapTo(460.5, 10.0, 460.5, 0f, 0f)
        farmer.giveItem(Items.DIAMOND, 32)
        watcher.giveItem(Items.DIAMOND, 16)
        val stasis = Stasis(listOf(StasisChamber("FieldFarmer", TRAPDOOR)))
        val watching = play(watcher, Role.WATCHER, "FieldFarmer", stasis)
        play(farmer, Role.FARMER, "BaseWatcher", Stasis(emptyList()))
        watcher.stations.onStasisClosed = { pos ->
            if (pos == TRAPDOOR) farmer.mcPlayer.snapTo(HOME.x + 0.5, HOME.y.toDouble(), HOME.z + 0.5, 0f, 0f)
        }

        val raider = level.playerNamed("AmbushRaider", Vec3(463.0, 10.0, 460.5))
        farmer.opponents += "AmbushRaider"
        farmer.triggerPvpHit(raider, damage = 14f)
        val rescuedAfter = ticksUntilRescue(farmer, watcher)
        raider.discard()

        assertTrue(rescuedAfter in 1..40, "came home after $rescuedAfter ticks")
        assertEquals(1, watching.done("Stasis"))
        assertEquals(false, world.getBlockState(TRAPDOOR).getOptionalValue(BlockStateProperties.OPEN))

        watcher.chat.emitMessage("FieldFarmer has requested to teleport to you.")
        watcher.chat.emitMessage("RandomTrapper sent a tpahere request.")
        repeat(6) { watcher.tick() }
        assertTrue(watching.count(Stat.TELEPORT_REQUESTS_ACCEPTED) >= 1, "let the teammate come")
        assertTrue(watching.count(Stat.TELEPORT_REQUESTS_DENIED) >= 1, "refused the stranger")
    }

    /** @agent gemini-4-neon */
    @Test
    fun `keeps a rescue call when interrupted before the trapdoor closes`() {
        val world = homeAndField()
        val farTrapdoor = BlockPos(308, 10, 300)
        world.set(
            farTrapdoor.x,
            farTrapdoor.y,
            farTrapdoor.z,
            McBlocks.OAK_TRAPDOOR.defaultBlockState().setValue(McTrapDoorBlock.OPEN, true),
        )
        val level = TestLevel(world)
        val watcher = partyBot("BaseWatcher", world, level)
        val stasis = Stasis(listOf(StasisChamber("FieldFarmer", farTrapdoor)))
        stasis.call("FieldFarmer")

        val scope = TickScope()
        var aborted = false
        var firstResult = -1
        val job = scope.launch { firstResult = stasis.use(watcher.agent, HOME) { aborted } }
        repeat(2) {
            watcher.tick()
            scope.tick()
        }
        aborted = true
        repeat(10) {
            if (job.isCompleted) return@repeat
            watcher.tick()
            scope.tick()
        }
        assertEquals(0, firstResult)
        assertEquals(true, world.getBlockState(farTrapdoor).getOptionalValue(BlockStateProperties.OPEN))
        assertTrue(stasis.canUse(watcher.agent, HOME), "forgot the rescue call before carrying it out")

        var retryResult = 0
        val retry = scope.launch { retryResult = stasis.use(watcher.agent, HOME) { false } }
        repeat(60) {
            if (retry.isCompleted) return@repeat
            watcher.tick()
            scope.tick()
        }
        assertEquals(1, retryResult)
        assertEquals(false, world.getBlockState(farTrapdoor).getOptionalValue(BlockStateProperties.OPEN))
    }

    private fun homeAndField(): TestWorld {
        val world = TestWorld()
            .fill(290, 4, 290, 315, 9, 315, McBlocks.STONE.defaultBlockState())
            .fill(295, 10, 295, 310, 13, 310, McBlocks.AIR.defaultBlockState())
            .fill(450, 4, 450, 470, 9, 470, McBlocks.STONE.defaultBlockState())
            .fill(450, 10, 450, 470, 13, 470, McBlocks.AIR.defaultBlockState())
        val open = McBlocks.OAK_TRAPDOOR.defaultBlockState().setValue(McTrapDoorBlock.OPEN, true)
        world.set(TRAPDOOR.x, TRAPDOOR.y, TRAPDOOR.z, open)
        return world
    }

    private fun partyBot(name: String, world: TestWorld, level: TestLevel) =
        homeServer(2_000.0, SharedWorldEnv(world, level, HashMap(), name), mode = Mode.COOP)

    private fun play(server: MockSmpServer, role: Role, teammate: String, stasis: Stasis): Smp {
        val smp = smpOf(
            senses = server.senses,
            options = quickOptions().copy(mode = Mode.COOP),
            stash = StashState(HOME),
            party = PartyOptions(role, trustedTeammates = setOf(teammate)),
            stations = listOf(stasis),
        )
        server.agent.game = smp
        return smp
    }

    private fun ticksUntilRescue(farmer: MockSmpServer, watcher: MockSmpServer): Int {
        var heard = 0
        var rescuedAfter = -1
        for (tick in 1..80) {
            farmer.tick()
            val said = farmer.commandLog.drop(heard)
            heard += said.size
            said.filter { it.startsWith("/tc ") }.forEach {
                watcher.chat.emitChat(farmer.playerName, it.removePrefix("/tc "))
            }
            watcher.tick()
            val isHome = HOME.closerToCenterThan(farmer.mcPlayer.position().toAgent(), 4.0)
            if (rescuedAfter < 0 && isHome) rescuedAfter = tick
        }
        return rescuedAfter
    }

    private companion object {
        val TRAPDOOR = BlockPos(302, 10, 300)
    }
}
