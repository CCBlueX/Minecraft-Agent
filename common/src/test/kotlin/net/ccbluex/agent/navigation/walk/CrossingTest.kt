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
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.navigation.Body
import net.ccbluex.agent.navigation.BodyTraits
import net.ccbluex.agent.navigation.Bridging
import net.ccbluex.agent.navigation.Listener
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.navigation.MovementKeys
import net.ccbluex.agent.navigation.NavigationContext
import net.ccbluex.agent.navigation.Navigator
import net.ccbluex.agent.navigation.Options
import net.ccbluex.agent.navigation.RouteReport
import net.ccbluex.agent.navigation.TestBody
import net.ccbluex.agent.navigation.Turning
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.pathfinder.walk.Move
import net.ccbluex.agent.pathfinder.walk.Route
import net.ccbluex.agent.pathfinder.walk.Step
import net.ccbluex.agent.simulation.MotionTraits
import net.ccbluex.agent.simulation.PlayerMotion
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.ccbluex.agent.world.BlockHitResult
import net.ccbluex.agent.world.Input
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.block.BlockState
import net.minecraft.world.entity.Pose
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Blocks
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import net.minecraft.world.entity.player.Player as McPlayer

/**
 * A crossing held at the edge by a server that has yet to keep its block, with a host that starts sprinting on a
 * double tap of forward, as the game does.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal class CrossingTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }
    }

    /**
     * @agent claude-opus-5-5
     * @agent gemini-4-neon
     */
    @Test
    fun `the press after the edge stop does not sprint the player off a rise turning aside`() {
        val world = TestWorld().fill(0, 0, 0, 0, 0, 0)
        val start = Vec3(0.692, 1.0, 1.102)
        val player = TestLevel(world).player(start, 0f)
        val body = TestBody(player)
        val context = NavigationContext(
            body = body,
            route = RouteReport(Listener.NONE),
            options = { Options() },
            listener = Listener.NONE,
            logger = LoggerFactory.getLogger("CrossingTest"),
        )
        val actions = BlockActions(context)
        val stride = Stride()
        val crossing = Crossing(context, actions, StepCheck(context, actions), stride)
        val to = BlockPos(0, 2, 1)
        val steps = listOf(
            Step(
                BlockPos(0, 1, 0),
                to,
                Move.ASCEND,
                Vec3.atBottomCenterOf(to),
                emptyList(),
                listOf(BlockPos(0, 0, 1), BlockPos(0, 1, 1)),
                emptyList(),
                1.0,
            ),
        )
        val motion = PlayerMotion(world.terrain(), MotionTraits.DEFAULT)
        motion.reset(start, Vec3(-0.067, PlayerMotion.RESTING.y, 0.080), onGround = true)
        syncPlayer(player, motion)

        var sprintTrigger = 3
        var wasForward = true
        repeat(40) { tick ->
            stride.tick(context.body.player, context.body.player.isSprinting)
            assertTrue(crossing.takes(steps, 0))
            val keys = MovementKeys()
            crossing.tick(keys, player.yRot, steps, 0)
            body.looked?.let { player.yRot = it.yRot }

            val forward = keys.directionalInput.forward && !keys.sneak
            val (sprint, nextTrigger) = nextSprintState(motion, forward, wasForward, sprintTrigger)
            sprintTrigger = nextTrigger
            wasForward = forward

            stepMotion(player, motion, keys, sprint)
            assertTrue(motion.position.y > 0.99, "Fell off the floor in tick $tick at ${player.position().toAgent()}")
        }
    }

    @Test
    fun `ninja bridge crosses flat gap with non-exact motion simulation`() {
        val world = TestWorld().fill(-2, 0, -1, 0, 0, 1).fill(7, 0, -1, 9, 0, 1)
        val terrain = world.terrain()
        val start = Vec3(-0.5, 1.0, 0.5)
        val player = TestLevel(world).player(start, -90f)
        player.inventory.setItem(0, ItemStack(Items.COBBLESTONE, 64))
        val base = TestBody(player)
        var confirmAction: ((BlockPos, BlockState) -> Unit)? = null
        val body = object : Body by base {
            override val traits = BodyTraits(jumpClimbsLadders = true, exactSimulation = false)
            override fun useItemOn(hand: InteractionHand, hit: BlockHitResult): Boolean {
                val target = hit.blockPos.relative(hit.direction)
                if (!world.getBlockState(target).canBeReplaced()) return false
                val placed = Blocks.COBBLESTONE.defaultBlockState()
                world.set(target.x, target.y, target.z, placed)
                val agentState = placed.toAgent()
                terrain.invalidate(target, agentState)
                confirmAction?.invoke(target, agentState)
                return true
            }
        }
        val context = NavigationContext(
            body = body,
            route = RouteReport(Listener.NONE),
            options = { Options() },
            listener = Listener.NONE,
            logger = LoggerFactory.getLogger("CrossingTest"),
        )
        val actions = BlockActions(context)
        confirmAction = actions::answer
        val check = StepCheck(context, actions)
        val stride = Stride()
        val crossing = Crossing(context, actions, check, stride)
        val steps = (0 until 6).map { x ->
            Step(
                BlockPos(x, 1, 0),
                BlockPos(x + 1, 1, 0),
                Move.TRAVERSE,
                Vec3(x + 1.5, 1.0, 0.5),
                emptyList(),
                listOf(BlockPos(x + 1, 0, 0)),
                emptyList(),
                1.0,
            )
        }
        val motion = PlayerMotion(terrain, MotionTraits.DEFAULT)
        motion.reset(start, PlayerMotion.RESTING, onGround = true)
        syncPlayer(player, motion)

        var index = 0
        repeat(300) { tick ->
            if (index >= steps.size) return
            while (index < steps.size && check.isReached(steps[index], steps.getOrNull(index + 1))) index++
            if (index >= steps.size) return
            stride.tick(context.body.player, pressedSprint = context.body.player.isSprinting)
            actions.tick()
            actions.aim()
            assertTrue(crossing.takes(steps, index))
            val keys = MovementKeys()
            crossing.tick(keys, player.yRot, steps, index)
            (actions.rotation ?: crossing.view ?: base.looked)?.let {
                player.yRot = it.yRot
                player.xRot = it.xRot
            }
            stepMotion(player, motion, keys, sprint = false)
            assertTrue(motion.position.y > 0.5, "Fell at tick $tick pos=${motion.position}")
        }
        assertTrue(index >= steps.size, "Stuck on step $index/${steps.size} at ${motion.position}")
    }

    /**
     * @agent gemini-4-neon
     */
    @Test
    fun `telly jumps off a coyote tick over air instead of stopping to place`() {
        val world = TestWorld().fill(0, 0, 0, 10, 0, 0)
        val player = TestLevel(world).player(Vec3(11.54, 1.0, 0.5), 90f)
        player.setOnGround(true)
        val body = TestBody(player)
        val context = body.context()
        val actions = BlockActions(context)
        val check = StepCheck(context, actions)
        val telly = Telly(context, actions, check)
        val steps = (0 until 15).map { x ->
            Step(
                BlockPos(x, 1, 0),
                BlockPos(x + 1, 1, 0),
                Move.TRAVERSE,
                Vec3(x + 1.5, 1.0, 0.5),
                emptyList(),
                listOf(BlockPos(x + 1, 0, 0)),
                emptyList(),
                1.0,
            )
        }
        val bridge = checkNotNull(Bridge.at(steps, 10))
        val keys = MovementKeys()

        telly.tick(keys, player.yRot, steps, bridge, 75f)

        assertTrue(keys.jump, "Expected Telly to jump off coyote tick over missing floor")
        assertTrue(keys.directionalInput != Input.EMPTY, "Expected directional input to carry forward off coyote tick")
    }

    /**
     * @agent gemini-4-neon
     */
    @Test
    fun `telly keeps aiming back instead of turning forward on a grazing landing`() {
        val world = TestWorld().fill(0, 64, 0, 6, 64, 0)
        val player = TestLevel(world).player(Vec3(6.32, 66.02, 0.50), 90f)
        player.setOnGround(false)
        player.deltaMovement = Vec3(0.25, -0.23, 0.0).toMinecraft()
        val body = TestBody(player)
        val context = body.context()
        val actions = BlockActions(context)
        val telly = Telly(context, actions, StepCheck(context, actions))
        val steps = flatBridgeSteps(65, 15)
        val bridge = checkNotNull(Bridge.at(steps, 6))
        val keys = MovementKeys()

        val move = telly.tick(keys, player.yRot, steps, bridge, 75f)

        assertEquals(BlockPos(7, 64, 0), telly.acting, "Expected Telly to keep placing pending block on grazing arc")
        assertFalse(move.sprint, "Expected Telly not to sprint forward when landing would overshoot edge")
    }

    /**
     * @agent gemini-4-neon
     */
    @Test
    fun `telly steers laterally back toward the bridge centerline when drifting off center`() {
        val world = TestWorld().fill(0, 64, 0, 10, 64, 0)
        val player = TestLevel(world).player(Vec3(5.0, 65.0, 0.88), -90f)
        player.setOnGround(true)
        val body = TestBody(player)
        val context = body.context()
        val actions = BlockActions(context)
        val telly = Telly(context, actions, StepCheck(context, actions))
        val steps = flatBridgeSteps(65, 15)
        val bridge = checkNotNull(Bridge.at(steps, 5))
        val keys = MovementKeys()

        telly.tick(keys, player.yRot, steps, bridge, 75f)

        assertTrue(keys.directionalInput.forward, "Expected forward movement along bridge")
        assertTrue(keys.directionalInput.left, "Expected left strafe (-Z) to pull back to centerline z=0.5")
    }

    /**
     * @agent gemini-4-neon
     */
    @Test
    fun `telly air-brakes backwards when falling below floor clearance with pending block unplaced`() {
        val world = TestWorld().fill(0, 64, 0, 6, 64, 0)
        val player = TestLevel(world).player(Vec3(7.25, 65.35, 0.50), 90f)
        player.setOnGround(false)
        player.deltaMovement = Vec3(0.24, -0.40, 0.0).toMinecraft()
        val body = TestBody(player)
        val context = body.context()
        val actions = BlockActions(context)
        val telly = Telly(context, actions, StepCheck(context, actions))
        val steps = flatBridgeSteps(65, 15)
        val bridge = checkNotNull(Bridge.at(steps, 6))
        val keys = MovementKeys()

        telly.tick(keys, player.yRot, steps, bridge, 75f)

        assertEquals(BlockPos(7, 64, 0), telly.acting, "Expected Telly to aim at pending block while recovering")
        assertTrue(
            keys.directionalInput.forward,
            "Facing +90 (-X), forward=true brakes back toward the rear face; got ${keys.directionalInput}",
        )
    }

    /**
     * @agent gemini-4-neon
     */
    @Test
    fun `telly brakes instead of sprinting off a grounded edge while facing backwards`() {
        val world = TestWorld().fill(0, 64, 0, 6, 64, 0)
        val player = TestLevel(world).player(Vec3(6.85, 65.0, 0.50), 90f)
        player.setOnGround(true)
        val body = TestBody(player)
        val context = body.context()
        val actions = BlockActions(context)
        val telly = Telly(context, actions, StepCheck(context, actions))
        val steps = flatBridgeSteps(65, 15)
        val bridge = checkNotNull(Bridge.at(steps, 6))
        val keys = MovementKeys()

        val move = telly.tick(keys, player.yRot, steps, bridge, 75f)

        assertFalse(move.sprint, "Expected Telly not to sprint off edge while facing backwards")
        assertTrue(keys.sneak || keys.directionalInput == Input.EMPTY, "Expected sneak/brake at edge when unaligned")
    }

    /**
     * @agent gemini-4-neon
     */
    @Test
    fun `telly brakes before the end of a partial bridge ending over void`() {
        val world = TestWorld().fill(0, 64, 0, 12, 64, 0)
        val player = TestLevel(world).player(Vec3(12.85, 65.0, 0.50), -90f)
        player.setOnGround(true)
        val body = TestBody(player)
        val context = body.context()
        val actions = BlockActions(context)
        val telly = Telly(context, actions, StepCheck(context, actions))
        val steps = flatBridgeSteps(65, 15)
        val bridge = checkNotNull(Bridge.at(steps, 12))
        val keys = MovementKeys()

        val move = telly.tick(keys, player.yRot, steps, bridge, 75f)

        assertFalse(keys.jump, "Expected Telly not to launch into void past the end of a partial route")
        assertFalse(move.sprint, "Expected Telly to brake before the end of a partial route over void")
        assertTrue(keys.sneak, "Expected sneak braking at the partial bridge edge")

        world.fill(16, 64, 0, 18, 64, 0)
        val landingKeys = MovementKeys()
        val landingMove = telly.tick(landingKeys, player.yRot, steps, bridge, 75f)
        assertTrue(landingKeys.jump, "Expected Telly to keep jumping when solid land lies beyond the bridge")
        assertTrue(landingMove.sprint, "Expected Telly to keep sprinting when solid land lies beyond the bridge")
        assertFalse(landingKeys.sneak, "Expected no sneak braking when solid land lies beyond the bridge")
    }

    /**
     * @agent gemini-4-neon
     */
    @Test
    fun `telly finishes placing and stops before a void end or corner across start offsets`() {
        val offsets = listOf(8.5, 11.2, 12.1, 12.3, 12.5, 12.75, 12.88, 12.92, 12.95, 12.99)
        val failures = ArrayList<String>()
        for (startX in offsets) {
            for (corner in listOf(false, true)) {
                runTellyEnd(startX, corner)?.let { failures += it }
            }
        }
        assertTrue(failures.isEmpty(), failures.joinToString("\n"))
    }

    private fun runTellyEnd(startX: Double, corner: Boolean): String? {
        val world = TestWorld().fill(0, 64, 0, 12, 64, 0)
        val terrain = world.terrain()
        val start = Vec3(startX, 65.0, 0.5)
        val player = TestLevel(world).player(start, -90f)
        player.inventory.setItem(0, ItemStack(Items.COBBLESTONE, 64))
        val base = TestBody(player)
        val placedQueue = ArrayList<Pair<BlockPos, BlockState>>()
        val body = object : Body by base {
            override val traits = BodyTraits(jumpClimbsLadders = true, exactSimulation = false)
            override fun useItemOn(hand: InteractionHand, hit: BlockHitResult): Boolean {
                val target = hit.blockPos.relative(hit.direction)
                if (!world.getBlockState(target).canBeReplaced()) return false
                val placed = Blocks.COBBLESTONE.defaultBlockState()
                world.set(target.x, target.y, target.z, placed)
                val agentState = placed.toAgent()
                terrain.invalidate(target, agentState)
                placedQueue += target to agentState
                return true
            }
        }
        val context = NavigationContext(
            body = body,
            route = RouteReport(Listener.NONE),
            options = { Options() },
            listener = Listener.NONE,
            logger = LoggerFactory.getLogger("CrossingTest"),
        )
        val actions = BlockActions(context)
        val check = StepCheck(context, actions)
        val telly = Telly(context, actions, check)
        val steps = tellyEndSteps(corner)
        val bridge = checkNotNull(Bridge.at(steps, 12))
        val motion = PlayerMotion(terrain, MotionTraits.DEFAULT)
        motion.reset(start, PlayerMotion.RESTING, onGround = true)
        syncPlayer(player, motion)

        for (tick in 0 until 200) {
            actions.tick()
            for ((pos, state) in placedQueue) actions.answer(pos, state)
            placedQueue.clear()
            actions.aim()
            val keys = MovementKeys()
            val move = telly.tick(keys, player.yRot, steps, bridge, 75f)
            (base.looked ?: actions.rotation)?.let {
                player.yRot = it.yRot
                player.xRot = it.xRot
            }
            stepMotion(player, motion, keys, sprint = move.sprint)
            if (motion.position.y <= 64.5) {
                return "Fell off at tick $tick (startX=$startX, corner=$corner) pos=${motion.position}"
            }
            if (check.isReached(steps[14], steps.getOrNull(15))) return null
        }
        return "Stalled (startX=$startX, corner=$corner) pos=${motion.position}"
    }

    private fun tellyEndSteps(corner: Boolean): List<Step> {
        val straight = flatBridgeSteps(65, 15)
        if (!corner) return straight
        return straight + (0 until 3).map { z ->
            Step(
                BlockPos(15, 65, z),
                BlockPos(15, 65, z + 1),
                Move.TRAVERSE,
                Vec3(15.5, 65.0, z + 1.5),
                emptyList(),
                listOf(BlockPos(15, 64, z + 1)),
                emptyList(),
                1.0,
            )
        }
    }

    /**
     * @agent gemini-4-neon
     */
    @Test
    fun `lookAhead yields while crossing aims back on a rising bridge`() {
        val world = TestWorld().fill(-4, 64, -2, 0, 64, 2).fill(10, 66, -1, 12, 66, 1)
        val player = TestLevel(world).player(Vec3(-1.5, 65.0, 0.5), -90f)
        player.inventory.setItem(0, ItemStack(Items.COBBLESTONE, 64))
        val paced = Turning.humanPaced(Turning.eased())
        val base = TestBody(player)
        var nextRot: ViewRotation? = null
        val body = object : Body by base {
            override val level = object : Level by base.level {
                override fun snapshot(minX: Int, minY: Int, minZ: Int, maxX: Int, maxY: Int, maxZ: Int) = world
            }
            override fun look(rotation: ViewRotation, purpose: LookPurpose) {
                if (purpose == LookPurpose.VIEW) {
                    player.yRot = rotation.yRot
                    player.xRot = rotation.xRot.coerceIn(-90f, 90f)
                } else {
                    nextRot = paced.turn(ViewRotation(player.yRot, player.xRot), rotation, purpose)
                }
            }
        }
        var searching = false
        val listener = object : Listener {
            override fun routeSearching(start: Vec3, goal: Vec3, radius: Double, preview: List<Vec3>?) {
                searching = true
            }
            override fun routeFound(path: Route) {
                searching = false
            }
            override fun routeDone() {
                searching = false
            }
            override fun routeInvalid() {
                searching = false
            }
        }
        val options = Options(canPlace = true, riskyBridges = true, bridging = Bridging.AUTO)
        val navigator = Navigator(body, options, listener)
        val motion = PlayerMotion(world.terrain(), MotionTraits.DEFAULT).apply {
            reset(Vec3(-1.5, 65.0, 0.5), PlayerMotion.RESTING, onGround = true)
        }
        navigator.moveTo(Vec3(11.5, 67.0, 0.5), 1.0)
        try {
            repeat(60) {
                navigator.tick()
                var waited = 0
                while (searching && waited < 400) {
                    Thread.sleep(5)
                    navigator.tick()
                    waited++
                }
                nextRot?.let {
                    player.yRot = it.yRot
                    player.xRot = it.xRot
                    nextRot = null
                }
                val keys = base.pressed
                motion.tick(
                    player.yRot,
                    (if (keys.forward) 1 else 0) - (if (keys.backward) 1 else 0),
                    (if (keys.left) 1 else 0) - (if (keys.right) 1 else 0),
                    keys.jump,
                    keys.sprint,
                    keys.shift,
                )
                syncPlayer(player, motion)
            }
            assertTrue(
                abs(player.xRot - 80f) < 5f,
                "Expected crossing pitch to settle near 80 deg without LookAhead pulling it away, got ${player.xRot}",
            )
        } finally {
            navigator.stop()
        }
    }

    private fun flatBridgeSteps(y: Int, count: Int): List<Step> = (0 until count).map { x ->
        Step(
            BlockPos(x, y, 0),
            BlockPos(x + 1, y, 0),
            Move.TRAVERSE,
            Vec3(x + 1.5, y.toDouble(), 0.5),
            emptyList(),
            listOf(BlockPos(x + 1, y - 1, 0)),
            emptyList(),
            1.0,
        )
    }

    private fun nextSprintState(
        motion: PlayerMotion,
        forward: Boolean,
        wasForward: Boolean,
        sprintTrigger: Int,
    ): Pair<Boolean, Int> {
        var trigger = if (sprintTrigger > 0) sprintTrigger - 1 else 0
        var sprint = motion.isSprinting
        if (forward && !wasForward && motion.onGround && !sprint) {
            if (trigger > 0) sprint = true else trigger = 7
        }
        return sprint to trigger
    }

    private fun stepMotion(player: McPlayer, motion: PlayerMotion, keys: MovementKeys, sprint: Boolean) {
        val input = keys.directionalInput
        val ahead = (if (input.forward) 1 else 0) - (if (input.backward) 1 else 0)
        val strafe = (if (input.left) 1 else 0) - (if (input.right) 1 else 0)
        motion.tick(player.yRot, ahead, strafe, keys.jump, sprint, keys.sneak)
        syncPlayer(player, motion)
        player.horizontalCollision = motion.horizontalCollision
        player.isSprinting = motion.isSprinting
        player.pose = if (motion.crouching) Pose.CROUCHING else Pose.STANDING
        player.tickCount++
    }

    private fun syncPlayer(player: McPlayer, motion: PlayerMotion) {
        player.setPos(motion.position.toMinecraft())
        player.deltaMovement = motion.deltaMovement.toMinecraft()
        player.setOnGround(motion.onGround)
    }
}
