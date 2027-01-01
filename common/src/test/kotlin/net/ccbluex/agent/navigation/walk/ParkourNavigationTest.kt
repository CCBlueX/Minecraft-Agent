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
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.math.turned
import net.ccbluex.agent.navigation.Body
import net.ccbluex.agent.navigation.BodyTraits
import net.ccbluex.agent.navigation.Ending
import net.ccbluex.agent.navigation.LedgeSneak
import net.ccbluex.agent.navigation.Listener
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.navigation.Navigator
import net.ccbluex.agent.navigation.Options
import net.ccbluex.agent.navigation.Teleporter
import net.ccbluex.agent.navigation.Turning
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.pathfinder.walk.Route
import net.ccbluex.agent.simulation.MotionTraits
import net.ccbluex.agent.simulation.PlayerMotion
import net.ccbluex.agent.simulation.PlayerSimulation
import net.ccbluex.agent.simulation.SimulatedInput
import net.ccbluex.agent.simulation.SimulatedPlayer
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.ccbluex.agent.world.BlockHitResult
import net.ccbluex.agent.world.Input
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.entity.Entity
import net.ccbluex.agent.world.entity.Player
import net.minecraft.resources.Identifier
import net.minecraft.world.entity.Pose
import net.minecraft.world.entity.ai.attributes.AttributeModifier
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.level.block.Blocks
import org.junit.jupiter.api.Test
import java.util.Optional
import java.util.Random
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import net.minecraft.world.entity.player.Player as McPlayer

/**
 * Verifies parkour navigation reliability under eased human-paced turning, mouse quantization, gaze, Speed II,
 * down jumps, and multi-jump single-block void courses.
 *
 * @agent gemini-4-neon
 */
internal class ParkourNavigationTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }

        private const val VIEW_STEP = 0.15f
        private const val MAX_TICKS = 1200
    }

    private class EasedClientBody(
        private val world: TestWorld,
        private val mcPlayer: McPlayer,
        speedMultiplier: Double = 1.0,
    ) : Body {
        private val paced = Turning.humanPaced(Turning.eased())
        private val ledge = LedgeSneak()
        private val motionTerrain = world.terrain()

        override val player: Player = mcPlayer.toAgent()
        override val level: Level = object : Level by player.level() {
            override fun snapshot(minX: Int, minY: Int, minZ: Int, maxX: Int, maxY: Int, maxZ: Int) = world
        }
        override val traits = BodyTraits(jumpClimbsLadders = true, exactSimulation = false)
        override val teleporter: Teleporter? = null
        override val latencyMillis = 0
        override val isViewTakenOver = true
        override val viewStep = VIEW_STEP
        override var safeWalk = false
            set(value) {
                field = value
                if (!value) ledge.reset()
            }

        private var nextRotation: ViewRotation? = null
        private var nextPurpose: LookPurpose? = null
        private var lastSent = ViewRotation(mcPlayer.yRot, mcPlayer.xRot)
        private var pressed: Input? = null
        private var pressedYRot = 0f
        val motion: PlayerMotion

        init {
            if (speedMultiplier != 1.0) {
                mcPlayer.getAttribute(Attributes.MOVEMENT_SPEED)?.addTransientModifier(
                    AttributeModifier(
                        Identifier.withDefaultNamespace("parkour_speed_test"),
                        speedMultiplier - 1.0,
                        AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL,
                    ),
                )
            }
            motion = PlayerMotion(motionTerrain, MotionTraits.capture(player))
            motion.reset(player.position(), PlayerMotion.RESTING, onGround = true)
            sync()
        }

        override val sentRotation: ViewRotation get() = lastSent
        override val movementYRot: Float get() = nextRotation?.yRot ?: mcPlayer.yRot

        override fun press(input: Input, exact: Boolean) {
            pressed = input
            pressedYRot = inputYRot
        }

        override fun look(rotation: ViewRotation, purpose: LookPurpose) {
            if (purpose == LookPurpose.VIEW) {
                mcPlayer.yRot = rotation.yRot
                mcPlayer.xRot = rotation.xRot.coerceIn(-90f, 90f)
                return
            }
            if (purpose == LookPurpose.STEER || nextPurpose == null || nextPurpose == LookPurpose.MOVEMENT) {
                val from = ViewRotation(mcPlayer.yRot, mcPlayer.xRot)
                val turned = paced.turn(from, rotation, purpose)
                val dy = (Mth.wrapDegrees(turned.yRot - from.yRot) / VIEW_STEP).roundToInt() * VIEW_STEP
                val dx = ((turned.xRot - from.xRot) / VIEW_STEP).roundToInt() * VIEW_STEP
                nextRotation = ViewRotation(from.yRot + dy, (from.xRot + dx).coerceIn(-90f, 90f))
                nextPurpose = purpose
            }
        }

        override fun selectHotbarSlot(slot: Int) {
            mcPlayer.inventory.selectedSlot = slot
        }

        override fun releaseHotbarSlot() = Unit
        override fun startDestroy(pos: BlockPos, face: Direction) = false
        override fun continueDestroy(pos: BlockPos, face: Direction) = false
        override fun stopDestroy() = Unit
        override fun useItemOn(hand: InteractionHand, hit: BlockHitResult) = false
        override fun useItem(hand: InteractionHand) = false
        override fun attack(target: Entity) = Unit
        override fun swapWithHotbar(inventorySlot: Int, hotbarSlot: Int) = Unit
        override fun simulate(input: SimulatedInput, yRot: Float): PlayerSimulation.Steered =
            SimulatedPlayer.fromPlayer(mcPlayer, input, traits.navigatesInMovementTick, simulationHooks)
                .also { it.yRot = yRot }

        fun step() {
            nextRotation?.let {
                mcPlayer.yRot = it.yRot
                mcPlayer.xRot = it.xRot
            }
            nextRotation = null
            nextPurpose = null
            val raw = pressed?.turned(pressedYRot, mcPlayer.yRot) ?: Input.EMPTY
            pressed = null
            val keys = if (safeWalk) ledge.keys(this, raw) else raw.also { ledge.reset() }
            val fwd = (if (keys.forward) 1 else 0) - (if (keys.backward) 1 else 0)
            val str = (if (keys.left) 1 else 0) - (if (keys.right) 1 else 0)
            motion.tick(mcPlayer.yRot, fwd, str, keys.jump, keys.sprint, keys.shift)
            sync()
            mcPlayer.isShiftKeyDown = keys.shift
            mcPlayer.tickCount++
            lastSent = ViewRotation(mcPlayer.yRot, mcPlayer.xRot)
        }

        private fun sync() {
            mcPlayer.setPos(motion.position.toMinecraft())
            mcPlayer.deltaMovement = motion.deltaMovement.toMinecraft()
            mcPlayer.setOnGround(motion.onGround)
            mcPlayer.horizontalCollision = motion.horizontalCollision
            mcPlayer.isSprinting = motion.isSprinting
            mcPlayer.pose = if (motion.crouching) Pose.CROUCHING else Pose.STANDING
            mcPlayer.mainSupportingBlockPos = Optional.ofNullable(motion.supportingBlock?.toMinecraft())
        }
    }

    private fun runCourse(
        world: TestWorld,
        start: Vec3,
        goal: Vec3,
        lowest: Double,
        speedMultiplier: Double = 1.0,
        startYRot: Float = -90f,
    ): String? {
        val level = TestLevel(world)
        val player = level.player(start, startYRot)
        player.foodData.foodLevel = 20
        val body = EasedClientBody(world, player, speedMultiplier)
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
        val navigator = Navigator(body, Options(canParkour = true, riskyJumps = true), listener)
        var ending: Ending? = null
        navigator.moveTo(goal, 0.5) { ending = it }
        try {
            for (tick in 1..MAX_TICKS) {
                navigator.tick()
                awaitSearch(navigator, { searching }, { ending != null })
                body.step()
                val pos = player.position().toAgent()
                if (pos.y < lowest) return "fell at $pos (t=$tick)"
                ending?.let { return if (it == Ending.ARRIVED) null else "$it at $pos (t=$tick)" }
                if (arrivedAt(pos, goal)) return null
            }
            return "timeout at ${player.position().toAgent()}"
        } finally {
            navigator.stop()
        }
    }

    private fun awaitSearch(navigator: Navigator, searching: () -> Boolean, ended: () -> Boolean) {
        var waited = 0
        while (searching() && waited < 400 && !ended()) {
            Thread.sleep(5)
            navigator.tick()
            waited++
        }
    }

    private fun arrivedAt(pos: Vec3, goal: Vec3): Boolean =
        pos.subtract(goal).horizontalDistance() <= 0.6 && abs(pos.y - goal.y) < 1.0

    @Test
    fun `straight, down, diagonal, thin and Speed II down parkour courses pass every run`() {
        val straight = TestWorld().apply {
            for (x in listOf(0, 2, 5, 9, 12)) set(x, 24, 0, TestWorld.STONE)
        }
        val down = TestWorld().apply {
            for ((x, y) in listOf(0 to 24, 4 to 23, 8 to 22, 12 to 21, 14 to 20)) set(x, y, 0, TestWorld.STONE)
        }
        val diagonal = TestWorld().apply {
            for ((x, z) in listOf(0 to 0, 2 to 1, 4 to 3, 7 to 4, 9 to 6, 12 to 8)) set(x, 24, z, TestWorld.STONE)
        }
        val thin = TestWorld().apply {
            set(0, 24, 0, TestWorld.STONE)
            set(3, 24, 0, Blocks.OAK_FENCE.defaultBlockState())
            set(6, 24, 0, TestWorld.STONE)
            set(9, 24, 0, Blocks.GLASS_PANE.defaultBlockState())
            set(12, 24, 0, TestWorld.STONE)
            set(15, 24, 0, Blocks.COBBLESTONE_WALL.defaultBlockState())
            set(17, 24, 0, TestWorld.STONE)
        }

        val failures = ArrayList<String>()
        repeat(15) { i ->
            runCourse(straight, Vec3(0.5, 25.0, 0.5), Vec3(12.5, 25.0, 0.5), 24.0)?.let {
                failures += "straight#$i: $it"
            }
            runCourse(down, Vec3(0.5, 25.0, 0.5), Vec3(14.5, 21.0, 0.5), 20.0)?.let {
                failures += "down#$i: $it"
            }
            runCourse(down, Vec3(0.5, 25.0, 0.5), Vec3(14.5, 21.0, 0.5), 20.0, speedMultiplier = 1.4)?.let {
                failures += "speed2-down#$i: $it"
            }
            runCourse(diagonal, Vec3(0.5, 25.0, 0.5), Vec3(12.5, 25.0, 8.5), 24.0)?.let {
                failures += "diagonal#$i: $it"
            }
            runCourse(thin, Vec3(0.5, 25.0, 0.5), Vec3(17.5, 25.0, 0.5), 24.0)?.let {
                failures += "thin#$i: $it"
            }
        }
        assertEquals(emptyList(), failures, "Parkour courses failed: $failures")
    }

    @Test
    fun `single-block multi-jump parkour courses over void pass every seed`() {
        val failures = ArrayList<String>()
        for (seed in 1L..10L) {
            val (world, start, goal, lowest) = singleBlockCourse(seed, jumps = 12, maxGap = 3, maxSide = 2, maxDown = 3)
            runCourse(world, start, goal, lowest)?.let { failures += "seed=$seed: $it" }
        }
        assertTrue(failures.isEmpty(), "Single-block parkour failed: $failures")
    }

    private data class CourseSpec(val world: TestWorld, val start: Vec3, val goal: Vec3, val lowest: Double)

    private fun singleBlockCourse(
        seed: Long,
        jumps: Int,
        maxGap: Int,
        maxSide: Int,
        maxDown: Int,
    ): CourseSpec {
        val random = Random(seed)
        val world = TestWorld().fill(-2, 20, -1, -1, 20, 1)
        var x = -1
        var y = 20
        var z = 0
        var minY = y
        repeat(jumps) {
            var placed = false
            for (attempt in 0 until 20) {
                val gap = 1 + random.nextInt(maxGap)
                val rise = random.nextInt(maxDown + 2) - maxDown
                val side = random.nextInt(maxSide * 2 + 1) - maxSide
                val nx = x + 1 + gap
                val ny = y + rise
                val nz = z + side
                val length = hypot(gap + 1.0, side.toDouble()) - 1.0
                if (rise <= 1 && length <= 3.0 + 1e-9) {
                    x = nx
                    y = ny
                    z = nz
                    world.set(x, y, z, TestWorld.STONE)
                    minY = minOf(minY, y)
                    placed = true
                    break
                }
            }
            if (!placed) {
                x += 3
                world.set(x, y, z, TestWorld.STONE)
            }
        }
        world.fill(x + 3, y, z - 1, x + 5, y, z + 1)
        return CourseSpec(world, Vec3(-1.5, 21.0, 0.5), Vec3(x + 4.5, (y + 1).toDouble(), z + 0.5), minY - 1.0)
    }
}
