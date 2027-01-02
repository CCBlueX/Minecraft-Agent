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

package net.ccbluex.agent.navigation

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.simulation.PlayerMotion
import net.ccbluex.agent.simulation.PlayerSimulation
import net.ccbluex.agent.simulation.SimulatedInput
import net.ccbluex.agent.simulation.SimulatedPlayer
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.ccbluex.agent.world.BlockHitResult
import net.ccbluex.agent.world.Input
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.entity.Entity
import net.ccbluex.agent.world.entity.Player
import net.minecraft.world.entity.Pose
import org.slf4j.LoggerFactory
import java.util.Optional
import net.minecraft.world.entity.player.Player as McPlayer

/**
 * A [Body] over a [handle] the test moves itself: it keeps the keys pressed, the rotation looked for last and the
 * blocks used.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal class TestBody @JvmOverloads constructor(
    val handle: McPlayer,
    override val isFlying: Boolean = false,
    override val teleporter: Teleporter? = null,
    var canDestroy: Boolean = false,
    override val turning: Turning? = null,
) : Body {

    override val player: Player = handle.toAgent()

    var pressed: Input = Input.EMPTY
        private set

    var looked: ViewRotation? = null
        private set

    var stopDestroyCalls = 0
        private set

    /**
     * The blocks used, in order; the uses change nothing.
     */
    val used = ArrayList<BlockHitResult>()

    override val sentRotation: ViewRotation
        get() = ViewRotation(player.yRot, player.xRot)
    override var safeWalk = false
    override val latencyMillis = 0
    override val traits = BodyTraits(exactSimulation = false)

    override fun press(input: Input, exact: Boolean) {
        pressed = input
    }

    override fun look(rotation: ViewRotation, purpose: LookPurpose) {
        looked = rotation
    }

    override fun selectHotbarSlot(slot: Int) = Unit
    override fun releaseHotbarSlot() = Unit

    /**
     * @agent gemini-4-neon
     */
    override fun startDestroy(pos: BlockPos, face: Direction) = canDestroy

    /**
     * @agent gemini-4-neon
     */
    override fun continueDestroy(pos: BlockPos, face: Direction) = canDestroy

    /**
     * @agent gemini-4-neon
     */
    override fun stopDestroy() {
        stopDestroyCalls++
    }

    override fun useItemOn(hand: InteractionHand, hit: BlockHitResult): Boolean {
        used += hit
        return false
    }

    override fun useItem(hand: InteractionHand) = false
    override fun interact(entity: Entity, hand: InteractionHand) = false
    override fun attack(target: Entity) = Unit
    override fun swapWithHotbar(inventorySlot: Int, hotbarSlot: Int) = Unit

    override fun simulate(input: SimulatedInput, yRot: Float): PlayerSimulation.Steered =
        SimulatedPlayer.fromPlayer(handle, input, traits.navigatesInMovementTick, simulationHooks)
            .also { it.yRot = yRot }

    /**
     * What the parts of a navigator over this body share, with default options.
     */
    fun context(): NavigationContext = NavigationContext(
        body = this,
        route = RouteReport(Listener.NONE),
        options = { Options() },
        listener = Listener.NONE,
        logger = LoggerFactory.getLogger("Test"),
    )
}

/**
 * Puts the player where [motion] got to, a tick later.
 *
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
internal fun McPlayer.follow(motion: PlayerMotion) {
    setPos(motion.position.toMinecraft())
    deltaMovement = motion.deltaMovement.toMinecraft()
    setOnGround(motion.onGround)
    mainSupportingBlockPos = Optional.ofNullable(motion.supportingBlock?.toMinecraft())
    horizontalCollision = motion.horizontalCollision
    isSprinting = motion.isSprinting
    pose = if (motion.crouching) Pose.CROUCHING else Pose.STANDING
    tickCount++
}
