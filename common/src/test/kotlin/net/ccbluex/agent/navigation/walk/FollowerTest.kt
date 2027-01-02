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
import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.horizontalDistanceTo
import net.ccbluex.agent.math.yRot
import net.ccbluex.agent.natives.copyAtOnce
import net.ccbluex.agent.navigation.FollowState
import net.ccbluex.agent.navigation.LedgeSneak
import net.ccbluex.agent.navigation.Listener
import net.ccbluex.agent.navigation.MovementKeys
import net.ccbluex.agent.navigation.NavigationContext
import net.ccbluex.agent.navigation.Options
import net.ccbluex.agent.navigation.RouteReport
import net.ccbluex.agent.navigation.TestBody
import net.ccbluex.agent.navigation.Turning
import net.ccbluex.agent.navigation.captureWalk
import net.ccbluex.agent.navigation.follow
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.Searcher
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.pathfinder.advanceToEnd
import net.ccbluex.agent.pathfinder.completePath
import net.ccbluex.agent.pathfinder.route.BlockDestination
import net.ccbluex.agent.pathfinder.route.Limits
import net.ccbluex.agent.pathfinder.route.Outcome
import net.ccbluex.agent.pathfinder.walk.Move
import net.ccbluex.agent.pathfinder.walk.Step
import net.ccbluex.agent.pathfinder.walkAbilities
import net.ccbluex.agent.simulation.MotionTraits
import net.ccbluex.agent.simulation.PlayerMotion
import net.ccbluex.agent.simulation.SimulatedInput
import net.ccbluex.agent.simulation.SimulatedPlayer
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.minecraft.world.entity.Pose
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Blocks
import it.unimi.dsi.fastutil.longs.LongSets
import net.ccbluex.agent.world.entity.Player as AgentPlayer
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.slf4j.LoggerFactory
import java.util.Random
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * A walk with jumps over gaps followed by a player who walks faster or slower than vanilla, as a speed feature of
 * the host makes it, or who turns slower than the bodies of the library do: it lands every jump and gets to the end.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal open class FollowerTest {

    protected open val searcher: Searcher get() = Searcher.KOTLIN

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }

        private const val MAX_TICKS = 660
        private const val ARRIVAL = 0.8
        private val LIMITS = Limits(maxLength = 240.0, maxVisitedNodes = 250_000, maxComputeNanos = Long.MAX_VALUE)
    }

    /**
     * A host that moves [player] as the game does, but walking [speedFactor] times as fast on the ground, and turns it
     * at most [turn] degrees a tick towards where the walk heads.
     *
     * @agent claude-opus-5-5
     */
    private class Host(
        val player: Player,
        world: TestWorld,
        speedFactor: Double,
        val turn: Float,
        val declaresTurn: Boolean = true,
    ) {
        private val default = MotionTraits.DEFAULT
        val motion = PlayerMotion(
            world.terrain(),
            MotionTraits((default.walkingSpeed * speedFactor).toFloat(), default.jumpStrength, default.jumpBoostPower),
        )

        val position: Vec3 get() = player.position().toAgent()

        var deepestFall = 0.0
            private set

        init {
            motion.reset(position, PlayerMotion.RESTING, onGround = true)
        }

        fun turnTo(follower: Follower) {
            val wanted = follower.look?.yRot
                ?: follower.target?.takeIf { it.horizontalDistanceTo(position) > 0.75 }?.subtract(position)?.yRot
                ?: return
            player.yRot += Mth.wrapDegrees(wanted - player.yRot).coerceIn(-turn, turn)
        }

        /**
         * @agent claude-opus-5-5
         * @agent claude-opus-5-6
         */
        fun move(keys: MovementKeys, sprint: Boolean) {
            val input = keys.directionalInput
            val forward = (if (input.forward) 1 else 0) - (if (input.backward) 1 else 0)
            val strafe = (if (input.left) 1 else 0) - (if (input.right) 1 else 0)
            motion.tick(player.yRot, forward, strafe, keys.jump, sprint, keys.sneak)
            deepestFall = maxOf(deepestFall, motion.landingFall)
            player.follow(motion)
        }
    }

    /**
     * Follows the route from [start] to [goal] in [world] with [host]; the ticks it took, or fails when the player fell
     * below [floor] or did not get there.
     *
     * @agent claude-opus-5-5
     * @agent claude-opus-5-6
     */
    private fun follow(
        world: TestWorld,
        host: Host,
        start: Vec3,
        goal: BlockPos,
        floor: Double,
        canParkour: Boolean = true,
    ): Int {
        val search = searcher.search(
            searcher.terrain(world),
            start,
            BlockDestination(listOf(goal)),
            walkAbilities(canParkour = canParkour, riskyJumps = true),
            LIMITS,
        )
        val path = completePath(search.advanceToEnd())
        val body = TestBody(host.player, turning = Turning.linear(host.turn).takeIf { host.declaresTurn })
        val context = body.context()
        val follower = Follower(context, BlockActions(context))
        follower.follow(path, 0)
        body.level.copyAtOnce()

        repeat(MAX_TICKS) { tick ->
            val keys = MovementKeys()
            val state = follower.tick(keys, host.player.yRot)
            if (state == FollowState.FINISHED) {
                val end = Vec3.atBottomCenterOf(goal)
                val at = host.position
                assertTrue(at.horizontalDistanceTo(end) <= ARRIVAL, "Ended at $at, not at $end")
                return tick
            }
            assertTrue(state != FollowState.STUCK, "Gave up a step at ${host.position}")
            host.move(keys, follower.sprint)
            host.turnTo(follower)
            assertTrue(host.player.y > floor, "Fell at ${host.position}")
        }
        error("Did not get to $goal in $MAX_TICKS ticks, at ${host.position}")
    }

    @Test
    fun `jumps down single blocks take off again right after landing`() {
        val world = TestWorld()
        for ((index, x) in listOf(0, 4, 8, 12, 14).withIndex()) {
            world.set(x, 10 - index, 0, TestWorld.STONE)
        }
        val start = Vec3(0.5, 11.0, 0.5)
        val host = Host(TestLevel(world).player(start, -90f), world, 1.0, turn = 180f)

        val ticks = follow(world, host, start, BlockPos(14, 7, 0), floor = 5.0)
        assertTrue(ticks <= 70, "Took $ticks ticks")
    }

    @ParameterizedTest(name = "walking {0} times as fast")
    @ValueSource(doubles = [0.75, 2.5, 3.0])
    fun `a player faster or slower than vanilla lands every jump`(speedFactor: Double) {
        val world = TestWorld().fill(-4, 0, -1, 0, 0, 1).set(4, 0, 0, TestWorld.STONE).fill(8, 0, -1, 11, 0, 1)
        val start = Vec3(-3.5, 1.0, 0.5)
        val level = TestLevel(world)
        val host = Host(level.player(start, -90f), world, speedFactor, turn = 180f)

        follow(world, host, start, BlockPos(9, 1, 0), floor = 0.5)
    }

    @Test
    fun `a host turning slower than the library's turning still gets its walk followed`() {
        val world = TestWorld.flat()
        val start = Vec3(0.5, 1.0, 0.5)
        val level = TestLevel(world)
        val host = Host(level.player(start, 180f), world, 1.0, turn = 3f, declaresTurn = false)

        follow(world, host, start, BlockPos(8, 1, 12), floor = 0.5)
    }

    @Test
    fun `a chain of small islands at changing heights is jumped across`() {
        val world = TestWorld()
        val random = Random(5)
        var x = 0
        var y = 10
        var z = 0
        repeat(14) { index ->
            val gap = 1 + random.nextInt(3)
            if (index > 0) {
                x += 2 + gap
                z = (z + random.nextInt(3) - 1).coerceIn(-8, 8)
                y = (y + random.nextInt(3) - 1).coerceIn(9, 12)
            }
            world.fill(x, y, z, x + 1, y, z + 1)
        }
        val start = Vec3(0.5, 11.0, 0.5)
        val host = Host(TestLevel(world).player(start, -90f), world, 1.0, turn = 180f)

        follow(world, host, start, BlockPos(x, y + 1, z), floor = 8.0)
    }

    @Test
    fun `shouldJump allows jumping in water even when a solid block sits overhead`() {
        val world = TestWorld()
            .set(0, 0, 0, Blocks.WATER.defaultBlockState())
            .set(0, 3, 0, TestWorld.STONE)
        val player = TestLevel(world).player(TestWorld.feet(0, 1, 0)).toAgent()
        val inWater = object : AgentPlayer by player {
            override val isInWater = true
        }
        val step = Step(
            from = BlockPos(0, 1, 0),
            to = BlockPos(1, 2, 0),
            move = Move.ASCEND,
            feet = TestWorld.feet(1, 2, 0),
            breaks = emptyList(),
            places = emptyList(),
            opens = emptyList(),
            cost = 1.0,
        )
        assertTrue(shouldJump(step, inWater))
    }

    /**
     * @agent claude-opus-5-6
     */
    @Test
    fun `floats at a level step but does not swim up a waterfall on it`() {
        val feet = TestWorld.feet(1, 1, 0)
        val step = Step(
            from = BlockPos(0, 1, 0),
            to = BlockPos(1, 1, 0),
            move = Move.TRAVERSE,
            feet = feet,
            breaks = emptyList(),
            places = emptyList(),
            opens = emptyList(),
            cost = 1.0,
        )
        assertTrue(wantsJump(step, feet, stable = false, inWater = true, sprinting = false))
        assertFalse(wantsJump(step, feet.add(0.0, 1.5, 0.0), stable = false, inWater = true, sprinting = false))
    }

    @Test
    fun `shouldJump only needs room to rise as high as the step`() {
        val world = TestWorld.flat().set(0, 4, 0, TestWorld.STONE)
        val player = TestLevel(world).player(Vec3(0.5, 1.4, 0.5)).toAgent()
        val partialRiseStep = Step(
            from = BlockPos(0, 1, 0),
            to = BlockPos(1, 2, 0),
            move = Move.ASCEND,
            feet = Vec3(1.5, 2.1, 0.5),
            breaks = emptyList(),
            places = emptyList(),
            opens = emptyList(),
            cost = 1.0,
        )
        assertTrue(shouldJump(partialRiseStep, player))
    }

    @Test
    fun `safeBridges refuses to bridge over a deadly drop when health is low`() {
        val world = TestWorld()
            .fill(0, 10, 0, 0, 10, 0)
            .fill(0, 2, 0, 7, 2, 0)
            .set(7, 10, 0, TestWorld.STONE)
        val player = TestLevel(world).player(TestWorld.feet(0, 11, 0))
        player.inventory.setItem(0, ItemStack(Items.COBBLESTONE, 64))
        val context = NavigationContext(
            body = TestBody(player),
            route = RouteReport(Listener.NONE),
            options = { Options(canPlace = true, canParkour = false) },
            listener = Listener.NONE,
            logger = LoggerFactory.getLogger("Test"),
        ).apply { safeBridges = true }
        val start = TestWorld.feet(0, 11, 0)
        val destination = BlockDestination(listOf(BlockPos(7, 11, 0)))

        player.health = 20f
        val fullHealthSearch = searcher.search(
            terrain = searcher.terrain(world),
            start = start,
            goal = destination,
            abilities = context.captureWalk(LongSets.emptySet(), LongSets.emptySet()),
            limits = LIMITS,
        )
        assertIs<Outcome.Found<*>>(fullHealthSearch.advanceToEnd())

        player.health = 10f
        val lowHealthSearch = searcher.search(
            terrain = searcher.terrain(world),
            start = start,
            goal = destination,
            abilities = context.captureWalk(LongSets.emptySet(), LongSets.emptySet()),
            limits = LIMITS,
        )
        assertIs<Outcome.Failed>(lowHealthSearch.advanceToEnd())
    }

    /**
     * @agent gemini-4-neon
     * @agent claude-opus-5-6
     */
    @Test
    fun `short hops under a ceiling two blocks high are faster than sprinting`() {
        val world = TestWorld.flat().fill(0, 3, -1, 24, 3, 1)
        val start = Vec3(0.5, 1.0, 0.5)
        val host = Host(TestLevel(world).player(start, -90f), world, 1.0, turn = 180f)

        val ticks = follow(world, host, start, BlockPos(20, 1, 0), floor = 0.5)
        assertTrue(ticks <= 50, "Took $ticks ticks")
    }

    /**
     * @agent claude-opus-5-6
     */
    @Test
    fun `blocks one up are jumped onto without losing the sprint`() {
        val world = TestWorld.flat().fill(10, 1, -2, 30, 1, 2).fill(14, 2, -2, 30, 2, 2)
        val start = Vec3(0.5, 1.0, 0.5)
        val host = Host(TestLevel(world).player(start, -90f), world, 1.0, turn = 180f)

        val ticks = follow(world, host, start, BlockPos(22, 3, 0), floor = 0.5)
        assertTrue(ticks <= 72, "Took $ticks ticks")
    }

    /**
     * @agent claude-opus-5-6
     */
    @Test
    fun `a ledge one down is landed on before a deeper drop`() {
        val world = TestWorld().fill(-8, 9, 0, 0, 9, 0).set(1, 8, 0, TestWorld.STONE).fill(2, 5, 0, 9, 5, 0)
        for (x in listOf(-7.5, -7.3, -7.1, -6.9, -6.7)) {
            val start = Vec3(x, 10.0, 0.5)
            val host = Host(TestLevel(world).player(start, -90f), world, 1.0, turn = 180f)

            follow(world, host, start, BlockPos(9, 6, 0), floor = 5.5, canParkour = false)
            assertTrue(host.deepestFall <= 3.0, "Fell ${host.deepestFall} blocks from $x")
        }
    }

    /**
     * @agent gemini-4-neon
     * @agent claude-opus-5-6
     */
    @Test
    fun `a forest parkour course is run to its end`() {
        val course = TestCourse.read("forest_13")
        val host = Host(TestLevel(course.world).player(course.start, -90f), course.world, 1.0, turn = 180f)

        follow(course.world, host, course.start, course.goal, floor = 50.0)
    }

    /**
     * Without exact game simulation, land-only motion prediction must not falsely mark surface swimming as stuck.
     *
     * @agent gemini-4-neon
     */
    @Test
    fun `getsAhead does not mark surface swimming stuck without exact simulation`() {
        val world = TestWorld()
            .fill(-2, 60, -2, 12, 60, 2, TestWorld.STONE)
            .fill(0, 61, -2, 10, 63, 2, Blocks.WATER.defaultBlockState())
        val player = TestLevel(world).player(Vec3(2.5, 62.7, 0.5), -90f).apply {
            setOnGround(false)
            setDeltaMovement(0.0, -0.04, 0.0)
        }
        val context = TestBody(player).context()
        val step = Step(
            from = BlockPos(2, 63, 0),
            to = BlockPos(3, 63, 0),
            move = Move.SWIM,
            feet = Vec3(3.5, 63.0, 0.5),
            breaks = emptyList(),
            places = emptyList(),
            opens = emptyList(),
            cost = 1.0,
        )
        val keys = MovementKeys().apply {
            directionalInput = centerInput(Vec3(2.5, 62.7, 0.5), step.feet, -90f)
            jump = true
        }
        assertTrue(context.getsAhead(keys, -90f, step, Movement(step.feet, sprint = true)))
    }

    /**
     * Without exact game simulation, land-only motion prediction must not falsely mark climbing a ladder as stuck.
     *
     * @agent gemini-4-neon
     */
    @Test
    fun `getsAhead does not mark climbing a ladder stuck without exact simulation`() {
        val world = TestWorld.flat()
            .fill(2, 1, 0, 2, 6, 0, TestWorld.STONE)
            .fill(1, 1, 0, 1, 6, 0, Blocks.LADDER.defaultBlockState())
        val player = TestLevel(world).player(Vec3(1.5, 2.5, 0.5), -90f).apply {
            setOnGround(false)
            setDeltaMovement(0.0, 0.0, 0.0)
        }
        val context = TestBody(player).context()
        val step = Step(
            from = BlockPos(1, 2, 0),
            to = BlockPos(1, 3, 0),
            move = Move.CLIMB_UP,
            feet = Vec3(1.5, 3.5, 0.5),
            breaks = emptyList(),
            places = emptyList(),
            opens = emptyList(),
            cost = 1.0,
        )
        val keys = MovementKeys().apply { jump = true }
        assertTrue(context.getsAhead(keys, -90f, step, Movement(step.feet, sprint = false)))
    }

    /** @agent gemini-4-neon */
    @Test
    fun `server-side body walks across a row of scaffolding without stuck or sneaking`() {
        val scaffolding = Blocks.SCAFFOLDING.defaultBlockState()
        val world = TestWorld()
            .fill(0, 8, 0, 0, 8, 0)
            .fill(1, 8, 0, 5, 8, 0, scaffolding)
            .fill(6, 8, 0, 6, 8, 0)
        val start = Vec3(0.5, 9.0, 0.5)
        val goal = BlockPos(6, 9, 0)
        val search = searcher.search(
            searcher.terrain(world), start, BlockDestination(listOf(goal)), walkAbilities(), LIMITS,
        )
        val path = completePath(search.advanceToEnd())
        val player = TestLevel(world).player(start, -90f).apply {
            setOnGround(true)
            deltaMovement = PlayerMotion.RESTING.toMinecraft()
        }
        val body = TestBody(player)
        val context = body.context()
        val midStep = path.steps.first { it.from == BlockPos(2, 9, 0) }
        val midPlayer = TestLevel(world).player(Vec3(2.5, 9.0, 0.5), -90f).apply {
            setOnGround(true)
            deltaMovement = PlayerMotion.RESTING.toMinecraft()
        }
        val midKeys = MovementKeys().apply {
            directionalInput = centerInput(Vec3(2.5, 9.0, 0.5), midStep.feet, -90f)
        }
        assertTrue(
            TestBody(midPlayer).context().getsAhead(midKeys, -90f, midStep, Movement(midStep.feet, sprint = true)),
            "Expected motion prediction not to report stuck while standing on scaffolding",
        )

        val follower = Follower(context, BlockActions(context))
        val ledge = LedgeSneak()
        follower.follow(path, 0)

        var reached = false
        for (tick in 0 until 200) {
            val keys = MovementKeys()
            val state = follower.tick(keys, player.yRot)
            if (state == FollowState.FINISHED) {
                reached = true
                break
            }
            assertFalse(state == FollowState.STUCK, "Server-side body got stuck on scaffolding at ${player.position()}")
            val raw = keys.toInput(follower.sprint)
            val pressed = if (follower.safeWalk) ledge.keys(body, raw) else raw.also { ledge.reset() }
            assertFalse(pressed.shift, "Expected no sneak while walking across scaffolding at ${player.position()}")
            val stepped = SimulatedPlayer.fromPlayer(player, SimulatedInput(pressed), false).apply {
                yRot = player.yRot
                tick()
            }
            player.setPos(stepped.predictedPos.toMinecraft())
            player.deltaMovement = stepped.player.deltaMovement.toMinecraft()
            player.setOnGround(stepped.player.onGround())
            player.isSprinting = stepped.player.isSprinting
            player.isShiftKeyDown = pressed.shift
            player.tickCount++
            assertTrue(player.y > 8.9, "Sank into scaffolding at tick $tick: ${player.position()}")
        }
        assertTrue(reached, "Did not finish walking across scaffolding, ended at ${player.position()}")
    }
}
