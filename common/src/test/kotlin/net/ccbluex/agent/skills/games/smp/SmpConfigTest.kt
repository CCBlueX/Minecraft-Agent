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

import java.util.function.BooleanSupplier
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.stations.Anvil
import net.ccbluex.agent.skills.stations.Stasis
import net.ccbluex.agent.skills.stations.Station
import net.ccbluex.agent.tick.waitTicks
import net.minecraft.world.level.block.Blocks as McBlocks

/**
 * @agent claude-opus-5-6
 */
class SmpConfigTest {
    private val server = MockSmpServer().livingAt(HOME)
    private val log = ArrayList<String>()

    /**
     * Does its work once.
     *
     * @agent claude-opus-5-6
     */
    private inner class Chore(name: String) : Task(name) {
        override fun canUse(session: Session): Boolean = session.done(name) == 0

        override suspend fun run(session: Session): Int {
            waitTicks(3)
            log += name
            return 2
        }

        override fun onEvent(session: Session, event: ServerEvent) {
            log += "$name heard $event"
        }
    }

    private inner class Bell : Station {
        override val name = "Ringing"

        override fun canUse(agent: Agent, center: BlockPos): Boolean = center == HOME && log.isEmpty()

        override suspend fun use(agent: Agent, center: BlockPos, abort: BooleanSupplier): Int {
            log += name
            return 1
        }
    }

    private fun play(config: SmpConfig, ticks: Int = 30): Smp = Smp(server.senses, config).also {
        server.runFor(it, ticks)
    }

    private val SmpConfig.names get() = tasks.map { it.name }

    @Test
    fun `runs a host's task before another one`() {
        val config = SmpConfig(tasks = emptyList()).withTask(Chore("Sweeping")).withTask(Chore("Waving"), "Sweeping")
        assertEquals(listOf("Waving", "Sweeping"), config.names)

        val smp = play(config)
        assertEquals(listOf("Waving", "Sweeping"), log)
        assertEquals(2, smp.done("Waving"))
        assertEquals("Idle", smp.phase)
    }

    @Test
    fun `runs a host's task among its own ones`() {
        server.place(McBlocks.DIRT, BlockPos(302, 9, 300))
        server.place(McBlocks.BAMBOO, BlockPos(302, 10, 300), BlockPos(302, 11, 300))
        val smp = play(SmpConfig().withTask(Chore("Waving"), before = "Farming"), ticks = 100)
        assertEquals(listOf("Waving"), log)
        assertTrue(smp.done("Farming") >= 1)
    }

    @Test
    fun `replaces a task of the same name and knows all others`() {
        val config = SmpConfig().withTask(Chore("Farming"), before = "Evacuating")
        assertEquals("Farming", config.names.first())
        assertEquals(1, config.names.count { it == "Farming" })
        assertFailsWith<IllegalArgumentException> { config.withTask(Chore("Waving"), before = "Swimming") }
    }

    @Test
    fun `leaves out a removed task`() {
        server.place(McBlocks.DIRT, BlockPos(302, 9, 300))
        server.place(McBlocks.BAMBOO, BlockPos(302, 10, 300), BlockPos(302, 11, 300))
        val config = SmpConfig().withoutTasks("Farming", "ExpandingFarm")
        assertEquals(Tasks.DEFAULT.size - 2, config.tasks.size)

        val smp = play(config, ticks = 100)
        assertEquals(0, smp.done("Farming"))
        assertFalse(server.world.getBlockState(BlockPos(302, 11, 300)).isAir)
    }

    @Test
    fun `the order of the tasks is their priority`() {
        val config = SmpConfig(tasks = listOf(Chore("Waving"), Chore("Sweeping")))
        play(config.withTasks(config.tasks.reversed()))
        assertEquals(listOf("Sweeping", "Waving"), log)
    }

    @Test
    fun `tasks hear what the server says`() {
        val smp = play(SmpConfig(rules = sampleRules, tasks = listOf(Chore("Waving"))))
        log.clear()
        smp.onActionBar("Combat Timer: 10s")
        assertEquals(listOf("Waving heard ${ServerEvent.CombatTagUpdated(200)}"), log)
    }

    @Test
    fun `ticks a task without coroutines until it is done`() {
        var ticks = 0
        val ticking = Task.ticking("Counting", { it.done("Counting") == 0 }) { ++ticks == 5 }
        val smp = play(SmpConfig(tasks = listOf(ticking)))
        assertEquals(5, ticks)
        assertEquals(1, smp.done("Counting"))
    }

    @Test
    fun `uses a host's station at its base`() {
        val smp = play(SmpConfig().withStations(Bell()))
        assertEquals(listOf("Ringing"), log)
        assertEquals(1, smp.done("Ringing"))
    }

    @Test
    fun `stations come after the kit and rescues after leaving a raided base`() {
        val names = SmpConfig().withStations(Bell(), Anvil(), Stasis(emptyList())).names
        val kit = names.indexOf("RenewingKit")
        assertEquals(listOf("RenewingKit", "Ringing", Anvil().name), names.subList(kit, kit + 3))
        assertEquals(listOf("Evacuating", Stasis(emptyList()).name), names.take(2))
    }

    /** @agent gemini-4-neon */
    @Test
    fun `places stations after existing tasks when RenewingKit is missing`() {
        val names = SmpConfig()
            .withoutTasks(Tasks.RENEW_KIT)
            .withStations(Bell(), Anvil(), Stasis(emptyList()))
            .names
        assertEquals(listOf(Tasks.EVACUATE, Stasis(emptyList()).name), names.take(2))
        assertEquals(listOf("Ringing", Anvil().name), names.takeLast(2))
    }

    @Test
    fun `a role leaves out the tasks of others`() {
        val config = SmpConfig(tasks = listOf(object : Task("Guarding", roles = setOf(Role.WATCHER)) {
            override fun canUse(session: Session): Boolean = true

            override suspend fun run(session: Session): Int = 1
        }))
        assertEquals(0, play(config, ticks = 5).done("Guarding"))
        assertTrue(play(config.withRole(Role.WATCHER), ticks = 5).done("Guarding") >= 1)
    }
}
