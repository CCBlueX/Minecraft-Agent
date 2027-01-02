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

import net.ccbluex.agent.natives.SharedLevel
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.navigation.Body
import net.ccbluex.agent.navigation.BodyTraits
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.navigation.Navigator
import net.ccbluex.agent.navigation.Teleporter
import net.ccbluex.agent.navigation.Turning
import net.ccbluex.agent.pathfinder.TestLevel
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
import net.minecraft.world.item.BlockItem
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.block.state.properties.BlockStateProperties
import java.util.concurrent.Executor
import net.minecraft.core.BlockPos as McBlockPos

/**
 * Copies all blocks for the library in one tick, so a walk does not depend on how fast that goes.
 *
 * @agent claude-opus-5-6
 */
internal fun Level.copyAtOnce() {
    val blocks = (this as? SharedLevel)?.liveBlocks ?: return
    blocks.sliceNanos = 1_000_000_000_000
    blocks.executor = Executor(Runnable::run)
}

/**
 * A player in [testLevel] the game itself moves by the keys and looks of the last tick, as a bot on a server is. It
 * breaks a block in some ticks, places the blocks it holds and opens doors. Without [isNative] the library walks no
 * step of it.
 *
 * @agent claude-opus-5-6
 */
internal class SimulatedBody(
    private val testLevel: TestLevel,
    start: Vec3,
    isNative: Boolean,
    override val turning: Turning = Turning.linear(Turning.CALM_TURN),
    yRot: Float = 0f,
) : Body {

    val handle = SimulatedPlayer.fromPlayer(testLevel.player(start, yRot), SimulatedInput(Input.EMPTY), false)
    override val player: Player = handle.toAgent()
    override val level: Level = player.level().let { if (isNative) it else object : Level by it {} }
    var pressed: Input = Input.EMPTY
        private set
    private var requested: Pair<ViewRotation, LookPurpose>? = null
    private var breaking: Pair<BlockPos, Int>? = null

    /**
     * The blocks changed by this body the level has not confirmed yet.
     */
    private val unconfirmed = ArrayList<McBlockPos>()

    private fun change(pos: McBlockPos, state: BlockState) {
        testLevel.change(pos, state)
        unconfirmed += pos
    }

    fun confirm(navigator: Navigator) {
        for (pos in unconfirmed) navigator.blockConfirmed(pos.toAgent(), testLevel.getBlockState(pos).toAgent())
        unconfirmed.clear()
    }

    fun turn() {
        val (rotation, purpose) = requested ?: return
        val turned = turning.turn(sentRotation, rotation, purpose)
        handle.yRot += Mth.wrapDegrees(turned.yRot - handle.yRot)
        handle.xRot = turned.xRot.coerceIn(-90f, 90f)
        requested = null
    }

    fun move() {
        handle.input = SimulatedInput(pressed, forceStayOnGroundSurface = safeWalk)
        handle.tick()
        handle.tickCount++
        testLevel.ticks++
    }

    override val sentRotation: ViewRotation get() = ViewRotation(handle.yRot, handle.xRot)
    override var safeWalk = false
    override val latencyMillis = 0
    override val traits = BodyTraits(exactSimulation = false, navigatesInMovementTick = false)
    override val teleporter: Teleporter? = null

    override fun press(input: Input, exact: Boolean) {
        pressed = input
    }

    override fun look(rotation: ViewRotation, purpose: LookPurpose) {
        if (RANKS.indexOf(purpose) >= (requested?.second?.let(RANKS::indexOf) ?: 0)) requested = rotation to purpose
    }

    override fun selectHotbarSlot(slot: Int) {
        handle.inventory.selectedSlot = slot
    }

    override fun releaseHotbarSlot() = Unit

    override fun startDestroy(pos: BlockPos, face: Direction): Boolean = continueDestroy(pos, face)

    override fun continueDestroy(pos: BlockPos, face: Direction): Boolean {
        val ticks = (breaking?.takeIf { it.first == pos }?.second ?: 0) + 1
        breaking = pos to ticks
        if (ticks >= BREAK_TICKS) change(pos.toMinecraft(), Blocks.AIR.defaultBlockState())
        return true
    }

    override fun stopDestroy() {
        breaking = null
    }

    override fun useItemOn(hand: InteractionHand, hit: BlockHitResult): Boolean {
        val clicked = hit.blockPos.toMinecraft()
        val state = testLevel.getBlockState(clicked)
        val skipsBlock = handle.isShiftKeyDown && !handle.mainHandItem.isEmpty
        if (state.hasProperty(BlockStateProperties.OPEN) && !skipsBlock) {
            val opened = state.cycle(BlockStateProperties.OPEN)
            for (pos in listOf(clicked, clicked.above(), clicked.below())) {
                val other = testLevel.getBlockState(pos)
                if (other.block === state.block) {
                    change(pos, other.setValue(BlockStateProperties.OPEN, opened.getValue(BlockStateProperties.OPEN)))
                }
            }
            return true
        }
        val block = (handle.mainHandItem.item as? BlockItem)?.block ?: return false
        val pos = hit.blockPos.relative(hit.direction).toMinecraft()
        val placed = block.defaultBlockState()
        if (!testLevel.getBlockState(pos).canBeReplaced()) return false
        val shape = placed.getCollisionShape(testLevel, pos)
        if (!shape.isEmpty && shape.bounds().move(pos).intersects(handle.boundingBox)) return false
        change(pos, placed)
        handle.mainHandItem.shrink(1)
        return true
    }

    override fun useItem(hand: InteractionHand) = false
    override fun interact(entity: Entity, hand: InteractionHand) = false
    override fun attack(target: Entity) = Unit
    override fun swapWithHotbar(inventorySlot: Int, hotbarSlot: Int) = Unit

    override fun simulate(input: SimulatedInput, yRot: Float): PlayerSimulation.Steered =
        throw UnsupportedOperationException("a server body predicts with PlayerMotion")

    private companion object {
        const val BREAK_TICKS = 10
        val RANKS = listOf(LookPurpose.VIEW, LookPurpose.MOVEMENT, LookPurpose.AIM, LookPurpose.STEER)
    }
}
