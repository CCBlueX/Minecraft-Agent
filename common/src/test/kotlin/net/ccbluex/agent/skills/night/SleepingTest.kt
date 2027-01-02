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

@file:OptIn(ExperimentalAgentApi::class)

package net.ccbluex.agent.skills.night

import kotlinx.coroutines.launch
import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.skills.Skills
import net.ccbluex.agent.skills.TestInventories
import net.ccbluex.agent.skills.games.FakeAgentBody
import net.ccbluex.agent.skills.games.playerNamed
import net.ccbluex.agent.skills.games.testAgent
import net.ccbluex.agent.tick.TickScope
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.ccbluex.agent.world.Level
import org.slf4j.helpers.NOPLogger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import net.minecraft.world.level.block.Blocks as McBlocks

/**
 * Whether a player that woke up slept through the night.
 *
 * @agent claude-opus-5-6
 */
class SleepingTest {

    init {
        TestInventories.bootstrap()
    }

    private val bed = BlockPos(0, 1, 1)

    private fun sleepIn(wakesAfter: Int, clearsAfter: Int, wakesAt: Long? = null): Pair<Boolean?, Int> {
        val world = TestWorld.flat().set(bed.x, bed.y, bed.z, McBlocks.BED.red().defaultBlockState())
        val level = TestLevel(world)
        val player = level.playerNamed("Me", Vec3(0.5, 1.0, 0.5))
        player.setSleepingPos(bed.toMinecraft())
        var ticks = 0
        val body = FakeAgentBody(player).apply {
            levelOverride = object : Level by level.toAgent() {
                override val isDarkOutside get() = ticks < clearsAfter
                override val dayTime get() = wakesAt?.takeIf { ticks >= wakesAfter } ?: (14_000L + ticks)
            }
        }
        val agent = testAgent(body)
        val scope = TickScope(NOPLogger.NOP_LOGGER)
        var slept: Boolean? = null
        scope.launch { slept = agent.sleepIn(bed, limitTicks = 400) }
        while (slept == null && ticks < 600) {
            if (++ticks == wakesAfter) player.clearSleepingPos()
            scope.tick()
        }
        return slept to ticks
    }

    @Test
    fun `sleeps on while the sky clears of rain after the night`() {
        assertEquals(true to 200, sleepIn(wakesAfter = 100, clearsAfter = 200))
    }

    @Test
    fun `a player woken in the night did not sleep through it`() {
        val (slept, ticks) = sleepIn(wakesAfter = 100, clearsAfter = Int.MAX_VALUE)
        assertEquals(false, slept)
        assertEquals(true, ticks in 200..202)
    }

    /**
     * @agent claude-opus-5-6
     */
    @Test
    fun `a night skipped while a storm goes on was slept through`() {
        val (slept, ticks) = sleepIn(wakesAfter = 100, clearsAfter = Int.MAX_VALUE, wakesAt = 24_000)
        assertEquals(true, slept)
        assertEquals(true, ticks in 100..102)
    }

    /**
     * @agent claude-opus-5-6
     */
    @Test
    fun `a night is waited out for a day of the level at most`() {
        for (dayTicks in listOf(0, 300)) {
            val level = TestLevel(TestWorld.flat())
            val body = FakeAgentBody(level.playerNamed("Me", Vec3(0.5, 1.0, 0.5))).apply {
                instantLook = true
                levelOverride = object : Level by level.toAgent() {
                    override val isDarkOutside get() = true
                    override val dayTicks get() = dayTicks
                }
            }
            val agent = testAgent(body, Skills())
            val scope = TickScope(NOPLogger.NOP_LOGGER)
            val run = scope.launch { agent.waitForMorning() }
            while (!run.isCompleted && agent.ticks < 2_000) {
                agent.tick()
                scope.tick()
            }
            assertEquals(true, run.isCompleted && agent.ticks in dayTicks..dayTicks + 200, "after ${agent.ticks} ticks")
        }
    }

    /**
     * @agent claude-opus-5-6
     */
    @Test
    fun `an evening that never ends is given up after a day`() {
        val world = TestWorld.flat().set(bed.x, bed.y, bed.z, McBlocks.BED.red().defaultBlockState())
        val level = TestLevel(world)
        val body = FakeAgentBody(level.playerNamed("Me", Vec3(0.5, 1.0, 0.5))).apply {
            instantLook = true
            levelOverride = object : Level by level.toAgent() {
                override val isDarkOutside get() = false
                override val isEvening get() = true
                override val dayTicks get() = 6_000
            }
        }
        val agent = testAgent(body, Skills())
        val scope = TickScope(NOPLogger.NOP_LOGGER)
        val run = scope.launch { assertNull(agent.sleepThroughNight(bed, takeBack = false)) }
        while (!run.isCompleted && agent.ticks < 10_000) {
            agent.tick()
            scope.tick()
        }
        assertEquals(true, run.isCompleted && agent.ticks in 6_000L..6_500L, "gave up after ${agent.ticks} ticks")
    }

    @Test
    fun `a player still asleep at the limit slept`() {
        assertEquals(true, sleepIn(wakesAfter = Int.MAX_VALUE, clearsAfter = Int.MAX_VALUE).first)
    }
}
