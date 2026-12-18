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
import net.ccbluex.agent.navigation.FollowState
import net.ccbluex.agent.navigation.Listener
import net.ccbluex.agent.navigation.MovementKeys
import net.ccbluex.agent.navigation.NavigationContext
import net.ccbluex.agent.navigation.Options
import net.ccbluex.agent.navigation.RouteReport
import net.ccbluex.agent.navigation.TestBody
import net.ccbluex.agent.navigation.captureWalk
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.pathfinder.advanceToEnd
import net.ccbluex.agent.pathfinder.completePath
import net.ccbluex.agent.pathfinder.route.BlockDestination
import net.ccbluex.agent.pathfinder.route.Limits
import net.ccbluex.agent.pathfinder.route.Outcome
import net.ccbluex.agent.pathfinder.walk.Move
import net.ccbluex.agent.pathfinder.walk.RouteSearch
import net.ccbluex.agent.pathfinder.walk.Step
import net.ccbluex.agent.pathfinder.walkAbilities
import net.ccbluex.agent.simulation.MotionTraits
import net.ccbluex.agent.simulation.PlayerMotion
import net.ccbluex.agent.v26_3.toAgent
import net.ccbluex.agent.v26_3.toMinecraft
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
internal class FollowerTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }

        private const val MAX_TICKS = 600
        private const val ARRIVAL = 0.8
        private val LIMITS = Limits(maxLength = 64.0, maxVisitedNodes = 50_000, maxComputeNanos = Long.MAX_VALUE)
    }

    /**
     * A host that moves [player] as the game does, but walking [speedFactor] times as fast on the ground, and turns it
     * at most [turn] degrees a tick towards where the walk heads.
     *
     * @agent claude-opus-5-5
     */
    private class Host(val player: Player, world: TestWorld, speedFactor: Double, val turn: Float) {
        private val default = MotionTraits.DEFAULT
        val motion = PlayerMotion(
            world.terrain(),
            MotionTraits((default.walkingSpeed * speedFactor).toFloat(), default.jumpStrength, default.jumpBoostPower),
        )

        val position: Vec3 get() = player.position().toAgent()

        init {
            motion.reset(position, PlayerMotion.RESTING, onGround = true)
        }

        fun turnTo(target: Vec3?) {
            val wanted = target?.takeIf { it.horizontalDistanceTo(position) > 0.75 }
                ?.subtract(position)?.yRot ?: return
            player.yRot += Mth.wrapDegrees(wanted - player.yRot).coerceIn(-turn, turn)
        }

        fun move(keys: MovementKeys, sprint: Boolean) {
            val input = keys.directionalInput
            val forward = (if (input.forward) 1 else 0) - (if (input.backward) 1 else 0)
            val strafe = (if (input.left) 1 else 0) - (if (input.right) 1 else 0)
            motion.tick(player.yRot, forward, strafe, keys.jump, sprint, keys.sneak)
            player.setPos(motion.position.toMinecraft())
            player.deltaMovement = motion.deltaMovement.toMinecraft()
            player.setOnGround(motion.onGround)
            player.horizontalCollision = motion.horizontalCollision
            player.isSprinting = motion.isSprinting
            player.pose = if (motion.crouching) Pose.CROUCHING else Pose.STANDING
            player.tickCount++
        }
    }

    /**
     * Follows the route from [start] to [goal] in [world] with [host]; the ticks it took, or fails when the player fell
     * below [floor] or did not get there.
     */
    private fun follow(world: TestWorld, host: Host, start: Vec3, goal: BlockPos, floor: Double): Int {
        val search = RouteSearch(
            world.terrain(),
            start,
            BlockDestination(listOf(goal)),
            walkAbilities(canParkour = true, riskyJumps = true),
            LIMITS,
        )
        val path = completePath(search.advanceToEnd())
        val body = TestBody(host.player)
        val context = body.context()
        val follower = Follower(context, BlockActions(context))
        follower.follow(path, 0)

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
            host.turnTo(follower.target)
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
        assertTrue(ticks <= 56, "Took $ticks ticks")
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
        val host = Host(level.player(start, 180f), world, 1.0, turn = 3f)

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
        assertTrue(shouldJump(step, inWater, hopping = false))
    }

    @Test
    fun `shouldJump uses partial rise clearance for step-ups and full block clearance for hopping`() {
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
        val flatStep = Step(
            from = BlockPos(0, 1, 0),
            to = BlockPos(1, 1, 0),
            move = Move.TRAVERSE,
            feet = Vec3(1.5, 1.4, 0.5),
            breaks = emptyList(),
            places = emptyList(),
            opens = emptyList(),
            cost = 1.0,
        )
        assertTrue(shouldJump(partialRiseStep, player, hopping = false))
        assertFalse(shouldJump(flatStep, player, hopping = true))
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
        val fullHealthSearch = RouteSearch(
            terrain = world.terrain(),
            start = start,
            goal = destination,
            abilities = context.captureWalk(LongSets.emptySet(), LongSets.emptySet()),
            limits = LIMITS,
        )
        assertIs<Outcome.Found<*>>(fullHealthSearch.advanceToEnd())

        player.health = 10f
        val lowHealthSearch = RouteSearch(
            terrain = world.terrain(),
            start = start,
            goal = destination,
            abilities = context.captureWalk(LongSets.emptySet(), LongSets.emptySet()),
            limits = LIMITS,
        )
        assertIs<Outcome.Failed>(lowHealthSearch.advanceToEnd())
    }

    /**
     * Replicates MoveMC headhitter sprint-jumping under a two-block ceiling: faster than plain sprinting (~71 ticks).
     *
     * @agent gemini-4-neon
     */
    @Test
    fun `headhitter sprint jumping under a two-block ceiling beats plain sprinting`() {
        val world = TestWorld.flat().fill(0, 3, -1, 24, 3, 1)
        val start = Vec3(0.5, 1.0, 0.5)
        val host = Host(TestLevel(world).player(start, -90f), world, 1.0, turn = 180f)

        val ticks = follow(world, host, start, BlockPos(20, 1, 0), floor = 0.5)
        assertTrue(ticks < 60, "Expected headhitter sprint-jumping under 60 ticks, took $ticks")
    }

    /**
     * Replicates MoveMC undulating terrain: 1-block step-ups, a two-block canopy, and 1-block step-downs.
     *
     * @agent gemini-4-neon
     */
    @Test
    fun `forest speedrun terrain with step-ups and low canopy is cleared smoothly`() {
        val world = TestWorld.flat()
        // Rising hillside steps (x = 4..10)
        world.fill(4, 1, -2, 10, 1, 2)
        world.fill(7, 2, -2, 10, 2, 2)
        // Low two-block tree canopy over the ridge (x = 7..15, y = 5 over feet at y = 3)
        world.fill(11, 2, -2, 16, 2, 2)
        world.fill(11, 1, -2, 16, 1, 2)
        world.fill(7, 5, -2, 16, 5, 2)
        // Step down to finish (x = 17..22)
        world.fill(17, 1, -2, 19, 1, 2)

        val start = Vec3(0.5, 1.0, 0.5)
        val host = Host(TestLevel(world).player(start, -90f), world, 1.0, turn = 180f)

        val ticks = follow(world, host, start, BlockPos(21, 1, 0), floor = 0.5)
        assertTrue(ticks <= 85, "Expected fast undulating traversal within 85 ticks, took $ticks")
    }

    /**
     * Verifies the pathfinder prefers a two-block headhitter ceiling corridor over an equal-length open lane.
     *
     * @agent gemini-4-neon
     */
    @Test
    fun `route search prefers a two-block headhitter corridor when sprinting`() {
        val world = TestWorld.flat()
        // Divider wall along z = 0 from x = 2..14 forces a choice between open z = -1 and headhitter z = 1.
        world.fill(2, 1, 0, 14, 2, 0)
        // Low ceiling at z = 1 from x = 2..14 (feet at y = 1, ceiling at y = 3).
        world.fill(2, 3, 1, 14, 3, 1)
        val start = Vec3(0.5, 1.0, 0.5)
        val search = RouteSearch(
            world.terrain(), start, BlockDestination(listOf(BlockPos(16, 1, 0))),
            walkAbilities(canParkour = false, riskyJumps = false), LIMITS,
        )
        val path = completePath(search.advanceToEnd())
        val underCanopy = path.steps.count { it.to.z == 1 && it.to.x in 2..14 }
        assertTrue(underCanopy >= 8, "Expected route to use headhitter corridor (z=1), only $underCanopy steps did")
    }
}
