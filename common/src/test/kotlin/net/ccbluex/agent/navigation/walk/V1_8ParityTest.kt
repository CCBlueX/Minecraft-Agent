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

package net.ccbluex.agent.navigation.walk

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.navigation.Body
import net.ccbluex.agent.navigation.BodyTraits
import net.ccbluex.agent.navigation.Bridging
import net.ccbluex.agent.navigation.Listener
import net.ccbluex.agent.navigation.MovementKeys
import net.ccbluex.agent.navigation.NavigationContext
import net.ccbluex.agent.navigation.Navigator
import net.ccbluex.agent.navigation.Options
import net.ccbluex.agent.navigation.RouteReport
import net.ccbluex.agent.navigation.TestBody
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.pathfinder.walk.Move
import net.ccbluex.agent.pathfinder.walk.Step
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.AgentBody
import net.ccbluex.agent.skills.Personality
import net.ccbluex.agent.skills.SkillLevel
import net.ccbluex.agent.skills.Skills
import net.ccbluex.agent.skills.TestInventories
import net.ccbluex.agent.skills.fight.BuiltInFight
import net.ccbluex.agent.skills.fight.Rules
import net.ccbluex.agent.skills.games.FakeAgentBody
import net.ccbluex.agent.skills.games.playerNamed
import net.ccbluex.agent.v26_3.toAgent
import net.ccbluex.agent.world.Mechanics
import net.ccbluex.agent.world.entity.Entity
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.LadderBlock
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import java.util.Random
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import net.minecraft.core.Direction as McDirection

/**
 * Cross-version parity and latency-stress tests under [Mechanics.V1_8]: parkour, risky bridging with delayed server
 * confirmations, ladder climbing without jump-climbing, and 1.8 CPS combat.
 *
 * @agent gemini-4-neon
 */
internal class V1_8ParityTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
            TestInventories.bootstrap()
        }
    }

    @Test
    fun `parkour courses pass under Mechanics V1_8 with zero and 150ms latency`() {
        val straight = TestWorld().apply {
            for (x in listOf(0, 2, 5, 9, 12)) set(x, 24, 0, TestWorld.STONE)
        }
        val down = TestWorld().apply {
            for ((x, y) in listOf(0 to 24, 4 to 23, 8 to 22, 12 to 21, 14 to 20)) set(x, y, 0, TestWorld.STONE)
        }
        val diagonal = TestWorld().apply {
            for ((x, z) in listOf(0 to 0, 2 to 1, 4 to 3, 7 to 4, 9 to 6, 12 to 8)) set(x, 24, z, TestWorld.STONE)
        }
        val opts = Options(canParkour = true, riskyJumps = true)
        val failures = ArrayList<String>()
        for (latency in listOf(0, 150)) {
            V1_8TestBody.runWalk(
                world = straight, start = Vec3(0.5, 25.0, 0.5), goal = Vec3(12.5, 25.0, 0.5),
                lowest = 24.0, options = opts, latencyMillis = latency,
            )?.let { failures += "straight@${latency}ms: $it" }
            V1_8TestBody.runWalk(
                world = down, start = Vec3(0.5, 25.0, 0.5), goal = Vec3(14.5, 21.0, 0.5),
                lowest = 20.0, options = opts, latencyMillis = latency,
            )?.let { failures += "down@${latency}ms: $it" }
            V1_8TestBody.runWalk(
                world = down, start = Vec3(0.5, 25.0, 0.5), goal = Vec3(14.5, 21.0, 0.5),
                lowest = 20.0, options = opts, latencyMillis = latency, speedMultiplier = 1.4,
            )?.let { failures += "speed2-down@${latency}ms: $it" }
            V1_8TestBody.runWalk(
                world = diagonal, start = Vec3(0.5, 25.0, 0.5), goal = Vec3(12.5, 25.0, 8.5),
                lowest = 24.0, options = opts, latencyMillis = latency,
            )?.let { failures += "diagonal@${latency}ms: $it" }
        }
        assertEquals(emptyList(), failures, "V1_8 parkour failures: $failures")
    }

    @Test
    fun `bridging methods cross void gaps under Mechanics V1_8 at zero and 3-tick confirmation delay`() {
        val methods = listOf(Bridging.NINJA, Bridging.BREEZILY, Bridging.MOONWALK, Bridging.GODBRIDGE, Bridging.TELLY)
        val failures = ArrayList<String>()
        for (method in methods) {
            for (delay in listOf(0, 3)) {
                val world = TestWorld().fill(-3, 63, -2, 0, 63, 2).fill(11, 63, -2, 14, 63, 2)
                val opts = Options(canPlace = true, riskyBridges = true, bridging = method)
                V1_8TestBody.runWalk(
                    world = world,
                    start = Vec3(-1.5, 64.0, 0.5),
                    goal = Vec3(12.5, 64.0, 0.5),
                    lowest = 62.5,
                    options = opts,
                    latencyMillis = delay * 50,
                    confirmDelayTicks = delay,
                    blocks = 64,
                )?.let { failures += "$method@${delay}t: $it" }
            }
        }
        assertEquals(emptyList(), failures, "V1_8 bridging failures: $failures")
    }

    @Test
    fun `one-stack rising bridge succeeds under Mechanics V1_8 with delayed confirmations`() {
        val failures = ArrayList<String>()
        for (delay in listOf(0, 3)) {
            val world = TestWorld().fill(-3, 63, -2, 0, 63, 2).fill(7, 68, -2, 10, 68, 2)
            val opts = Options(canPlace = true, riskyBridges = true, bridging = Bridging.ONE_STACK)
            V1_8TestBody.runWalk(
                world = world,
                start = Vec3(-1.5, 64.0, 0.5),
                goal = Vec3(8.5, 69.0, 0.5),
                lowest = 62.5,
                options = opts,
                latencyMillis = delay * 50,
                confirmDelayTicks = delay,
                blocks = 64,
            )?.let { failures += "one-stack@${delay}t: $it" }
        }
        assertEquals(emptyList(), failures, "V1_8 rising bridge failures: $failures")
    }

    @Test
    fun `ladder climb pushes into backing wall for V1_8 horizontal collision climbing`() {
        val world = TestWorld().apply {
            mechanics = Mechanics.V1_8
            fill(-1, 63, -1, 2, 63, 1)
            fill(1, 64, 0, 1, 68, 0)
            val ladder = Blocks.LADDER.defaultBlockState().setValue(LadderBlock.FACING, McDirection.WEST)
            for (y in 64..68) set(0, y, 0, ladder)
        }
        val player = TestLevel(world).player(Vec3(0.5, 64.0, 0.5), -90f)
        val base = TestBody(player)
        val body = object : Body by base {
            override val traits = BodyTraits(jumpClimbsLadders = false, exactSimulation = false)
        }
        val context = NavigationContext(
            body = body,
            route = RouteReport(Listener.NONE),
            options = { Options() },
            listener = Listener.NONE,
            logger = LoggerFactory.getLogger("V1_8ParityTest"),
        )
        val upStep = Step(
            from = BlockPos(0, 64, 0), to = BlockPos(0, 65, 0), move = Move.CLIMB_UP,
            feet = Vec3(0.5, 65.0, 0.5), breaks = emptyList(), places = emptyList(),
            opens = emptyList(), cost = 1.0,
        )
        val upKeys = MovementKeys()
        val upMove = context.climbUp(upKeys, -90f, upStep)

        assertTrue(upMove.target != null && upMove.target.x > 1.0, "Expected V1_8 ladder climb to press into +X wall")
        assertTrue(upKeys.directionalInput.forward, "Expected forward press toward +X backing wall")
        assertFalse(upKeys.sneak, "Expected sneak off while climbing up ladder")

        val downStep = Step(
            from = BlockPos(0, 65, 0), to = BlockPos(0, 64, 0), move = Move.CLIMB_DOWN,
            feet = Vec3(0.5, 64.0, 0.5), breaks = emptyList(), places = emptyList(),
            opens = emptyList(), cost = 1.0,
        )
        val downKeys = MovementKeys()
        context.climbDown(downKeys, -90f, downStep)
        assertFalse(downKeys.sneak, "Expected sneak off while descending ladder so rungs do not stall descent")
    }

    @Test
    fun `V1_8 combat swings on CPS cadence regardless of low attack charge and latency`() {
        val world = TestWorld.flat().apply { mechanics = Mechanics.V1_8 }
        val level = TestLevel(world)
        val me = level.playerNamed("Me", Vec3(0.5, 1.0, 0.5)).apply {
            yRot = 0f
            setOnGround(true)
            inventory.setItem(0, ItemStack(Items.IRON_SWORD))
        }
        val rival = level.playerNamed("Rival", Vec3(0.5, 1.0, 2.8)).apply { setOnGround(true) }
        var attacks = 0
        val base = FakeAgentBody(me).apply {
            instantLook = true
            isCombat1_8 = true
            attackStrength = 0.1f
        }
        val body = object : AgentBody by base {
            override val latencyMillis: Int = 150
            override fun attack(target: Entity) {
                attacks++
            }
        }
        val fight = BuiltInFight(
            body = body,
            skillLevel = SkillLevel.HARD,
            personality = Personality.BALANCED,
            rules = Rules.DEFAULT.copy(reaction = 0.0),
            random = Random(1),
        )
        val agent = Agent(body, Navigator(body), Skills.builtIn(body))
        fight.engage(rival.toAgent())

        repeat(20) { fight.tick(agent) }

        assertTrue(attacks >= 5, "Expected 1.8 CPS combat to land repeated hits at low attackStrength, got $attacks")
    }
}
