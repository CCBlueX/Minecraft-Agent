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

package net.ccbluex.agent.skills.games.smp

import java.util.function.Consumer
import java.util.function.LongSupplier
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.skills.games.playerNamed
import net.ccbluex.agent.v26_4_1.toAgent

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
class LevelSensesTest {
    private val server = MockSmpServer(mode = Mode.LIFESTEAL, startingHearts = null)
    private val sent = ArrayList<String>()
    private val config = SmpConfig(
        options = Options(mode = Mode.LIFESTEAL, restock = RestockOptions.NONE),
        commands = server.senses.commands,
        rules = sampleRules,
        party = PartyOptions(trustedTeammates = setOf("AllyMate")),
        spawn = Vec3(0.5, 1.0, 0.5),
        spawnRadius = 16.0,
    )
    private val senses = LevelSenses(
        level = server.agent.body.level,
        ownName = server.playerName,
        config = config,
        commandSink = Consumer { sent += it },
        clock = LongSupplier { server.clockMillis },
    )

    @Test
    fun `tells teammates, opponents, spawn and graves apart`() {
        server.mcPlayer.snapTo(300.5, 10.0, 300.5, 0f, 0f)
        val ally = server.level.playerNamed("AllyMate", Vec3(304.5, 10.0, 300.5)).toAgent()
        val raider = server.level.playerNamed("RaiderFoe", Vec3(308.5, 10.0, 300.5)).toAgent()
        senses.tick()
        assertTrue(senses.isTeammate(ally))
        assertFalse(senses.isTeammate(raider))
        assertTrue(senses.isOpponent(raider))
        assertFalse(senses.isInSpawn)
        assertTrue(senses.canModify(BlockPos(300, 9, 300)))
        assertFalse(senses.canModify(BlockPos(3, 1, 3)))
        assertNotNull(senses.economy)

        senses.onDeath(BlockPos(310, 10, 310))
        val grave = assertNotNull(senses.activeGrave)
        assertEquals(BlockPos(310, 10, 310), grave.pos)
        senses.onGraveCleared(grave)
        assertNull(senses.activeGrave)
    }

    @Test
    fun `a bot plays from what the server writes`() {
        server.mcPlayer.snapTo(300.5, 10.0, 300.5, 0f, 0f)
        val smp = Smp(senses, config)
        server.agent.game = smp
        server.chat.scoreboardLines +=
            listOf("§6SMP", "§eBalance: §a$12.5K", "§bCrops Multiplier: §a2.5x", "§cHearts: §f14")
        assertEquals(listOf<ServerEvent>(ServerEvent.CombatTagUpdated(200)), smp.onActionBar("§cCombat Timer: 10s"))
        smp.onServerMessage("§cStrangerTrap has requested that you teleport to them.")
        repeat(5) {
            senses.tick()
            server.tick()
        }
        val session = assertNotNull(smp.session)
        assertTrue("/tpdeny" in sent, "sent $sent")
        assertTrue(smp.count(Stat.SERVER_EVENTS) >= 4)
        assertEquals(12_500.0, session.economy?.balance)
        assertEquals(14, session.senses.hearts)
        assertTrue(session.senses.isCombatTagged)
    }
}
