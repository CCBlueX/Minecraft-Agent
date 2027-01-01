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
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.pathfinder.walk.Route
import net.ccbluex.agent.simulation.MotionTraits
import net.ccbluex.agent.simulation.PlayerMotion
import net.ccbluex.agent.simulation.PlayerSimulation
import net.ccbluex.agent.simulation.SimulatedInput
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.ccbluex.agent.world.BlockHitResult
import net.ccbluex.agent.world.Input
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.Mechanics
import net.ccbluex.agent.world.block.BlockState
import net.ccbluex.agent.world.entity.Entity
import net.ccbluex.agent.world.entity.Player
import net.minecraft.resources.Identifier
import net.minecraft.world.entity.Pose
import net.minecraft.world.entity.ai.attributes.AttributeModifier
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Blocks
import java.util.ArrayDeque
import java.util.Optional
import kotlin.math.abs
import kotlin.math.roundToInt
import net.minecraft.world.entity.player.Player as McPlayer

/**
 * Simulated [Body] running [Mechanics.V1_8] motion with optional confirmation delay for cross-version navigation tests.
 *
 * @agent gemini-4-neon
 */
internal class V1_8TestBody(
    private val world: TestWorld,
    private val mcPlayer: McPlayer,
    override val latencyMillis: Int = 0,
    private val confirmDelayTicks: Int = 0,
    speedMultiplier: Double = 1.0,
) : Body {

    private data class PendingAnswer(val dueTick: Int, val pos: BlockPos, val state: BlockState)

    private val paced = Turning.humanPaced(Turning.eased())
    private val ledge = LedgeSneak()
    private val motionTerrain = world.terrain()
    private val answers = ArrayDeque<PendingAnswer>()

    override val player: Player = mcPlayer.toAgent()
    override val level: Level = object : Level by player.level() {
        override val mechanics: Mechanics get() = Mechanics.V1_8
        override fun snapshot(minX: Int, minY: Int, minZ: Int, maxX: Int, maxY: Int, maxZ: Int) = world
    }
    override val traits = BodyTraits(
        jumpClimbsLadders = false,
        exactSimulation = false,
        navigatesInMovementTick = false,
    )
    override val teleporter: Teleporter? = null
    override val isViewTakenOver = true
    override val viewStep = VIEW_STEP
    override var safeWalk = false
        set(value) {
            field = value
            if (!value) ledge.reset()
        }

    var onAnswer: ((BlockPos) -> Unit)? = null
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
                    Identifier.withDefaultNamespace("v1_8_speed_test"),
                    speedMultiplier - 1.0,
                    AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL,
                ),
            )
        }
        val captured = MotionTraits.capture(player)
        motion = PlayerMotion(
            motionTerrain,
            MotionTraits(captured.walkingSpeed, captured.jumpStrength, captured.jumpBoostPower, Mechanics.V1_8),
        )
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
    override fun useItem(hand: InteractionHand) = false
    override fun attack(target: Entity) = Unit
    override fun swapWithHotbar(inventorySlot: Int, hotbarSlot: Int) = Unit

    override fun useItemOn(hand: InteractionHand, hit: BlockHitResult): Boolean {
        val target = hit.blockPos.relative(hit.direction)
        if (!world.getBlockState(target).canBeReplaced()) return false
        val placed = Blocks.COBBLESTONE.defaultBlockState()
        world.set(target.x, target.y, target.z, placed)
        val agentState = placed.toAgent()
        motionTerrain.invalidate(target, agentState)
        if (confirmDelayTicks <= 0) {
            onAnswer?.invoke(target)
        } else {
            answers.addLast(PendingAnswer(mcPlayer.tickCount + confirmDelayTicks, target, agentState))
        }
        return true
    }

    override fun simulate(input: SimulatedInput, yRot: Float): PlayerSimulation.Steered =
        throw UnsupportedOperationException("1.8 bodies predict via PlayerMotion")

    fun step() {
        while (answers.isNotEmpty() && answers.first().dueTick <= mcPlayer.tickCount) {
            val pos = answers.removeFirst().pos
            onAnswer?.invoke(pos)
        }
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
        motion.tick(
            yRot = mcPlayer.yRot, forward = fwd, strafe = str,
            jump = keys.jump, sprint = keys.sprint, sneak = keys.shift,
        )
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

    companion object {
        private const val VIEW_STEP = 0.15f
        private const val MAX_TICKS = 900

        /**
         * Walks [start] to [goal] in [world] under [Mechanics.V1_8]; returns null on success or a failure reason.
         */
        fun runWalk(
            world: TestWorld,
            start: Vec3,
            goal: Vec3,
            lowest: Double,
            options: Options,
            latencyMillis: Int = 0,
            confirmDelayTicks: Int = 0,
            speedMultiplier: Double = 1.0,
            blocks: Int = 0,
        ): String? {
            world.mechanics = Mechanics.V1_8
            val player = TestLevel(world).player(start, -90f)
            player.foodData.foodLevel = 20
            if (blocks > 0) player.inventory.setItem(0, ItemStack(Items.COBBLESTONE, blocks))
            val body = V1_8TestBody(
                world = world, mcPlayer = player, latencyMillis = latencyMillis,
                confirmDelayTicks = confirmDelayTicks, speedMultiplier = speedMultiplier,
            )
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
            val navigator = Navigator(body, options, listener)
            body.onAnswer = navigator::blockChanged
            var ending: Ending? = null
            navigator.moveTo(goal, 0.7) { ending = it }
            try {
                for (tick in 1..MAX_TICKS) {
                    navigator.tick()
                    var waited = 0
                    while (searching && waited < 400 && ending == null) {
                        Thread.sleep(5)
                        navigator.tick()
                        waited++
                    }
                    body.step()
                    val pos = player.position().toAgent()
                    if (pos.y < lowest) return "fell at $pos (t=$tick)"
                    ending?.let { return if (it == Ending.ARRIVED) null else "$it at $pos (t=$tick)" }
                    if (pos.subtract(goal).horizontalDistance() <= 0.8 && abs(pos.y - goal.y) < 1.0) return null
                }
                return "timeout at ${player.position().toAgent()}"
            } finally {
                navigator.stop()
            }
        }
    }
}
