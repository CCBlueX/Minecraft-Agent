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
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.pathfinder.walk.BreakTimes
import net.ccbluex.agent.simulation.BlockGrid
import net.ccbluex.agent.simulation.PlayerMotion
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.ccbluex.agent.world.BlockHitResult
import net.ccbluex.agent.world.Input
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.Level
import net.minecraft.world.entity.Pose
import net.minecraft.world.item.BlockItem
import net.minecraft.world.level.block.Blocks

/**
 * A player in [world] that walks, turns, digs and places blocks as its [navigator] says, one [tick] at a time.
 *
 * @agent claude-opus-5-6
 */
internal class WalkingBody private constructor(
    private val world: TestWorld,
    private val base: TestBody,
    options: Options,
) : Body by base {

    @JvmOverloads
    constructor(
        world: TestWorld,
        feet: Vec3,
        options: Options = Options(canBreak = true, canPlace = true),
    ) : this(world, TestBody(TestLevel(world).player(feet)), options)

    val handle = base.handle
    private val motion = PlayerMotion(object : BlockGrid {
        override val generation get() = handle.tickCount.toLong()
        override fun state(x: Int, y: Int, z: Int) = world.getBlockState(BlockPos(x, y, z))
        override fun shape(x: Int, y: Int, z: Int) =
            BlockPos(x, y, z).let { world.getBlockState(it).getCollisionShape(world, it) }
    })

    /**
     * Whether the keys still move this player.
     */
    var canMove = true

    /**
     * After how many ticks the server answers for a block placed.
     */
    var answerTicks = 0
    private val unanswered = ArrayDeque<Pair<Int, BlockPos>>()

    private val looks = HashMap<LookPurpose, ViewRotation>()
    private var digging: BlockPos? = null
    private var digTicks = 0

    override val level: Level = object : Level by base.level {
        override fun snapshot(minX: Int, minY: Int, minZ: Int, maxX: Int, maxY: Int, maxZ: Int) = world
    }

    val navigator = Navigator(this, options)

    override val sentRotation: ViewRotation
        get() = ViewRotation(handle.yRot, handle.xRot)

    override fun look(rotation: ViewRotation, purpose: LookPurpose) {
        looks[purpose] = rotation
    }

    override fun selectHotbarSlot(slot: Int) {
        handle.inventory.selectedSlot = slot
    }

    override fun swapWithHotbar(inventorySlot: Int, hotbarSlot: Int) {
        val inventory = handle.inventory
        val held = inventory.getItem(hotbarSlot)
        inventory.setItem(hotbarSlot, inventory.getItem(inventorySlot))
        inventory.setItem(inventorySlot, held)
    }

    override fun startDestroy(pos: BlockPos, face: Direction): Boolean = continueDestroy(pos, face)

    override fun continueDestroy(pos: BlockPos, face: Direction): Boolean {
        if (digging != pos) digTicks = 0
        digging = pos
        return true
    }

    override fun stopDestroy() {
        digging = null
    }

    override fun useItemOn(hand: InteractionHand, hit: BlockHitResult): Boolean {
        val block = (handle.mainHandItem.item as? BlockItem)?.block ?: return false
        val cell = hit.blockPos.relative(hit.direction)
        if (!world.getBlockState(cell).isAir) return false
        world.set(cell.x, cell.y, cell.z, block.defaultBlockState())
        handle.mainHandItem.shrink(1)
        navigator.blockChanged(cell)
        unanswered += handle.tickCount + answerTicks to cell
        answer()
        return true
    }

    private fun answer() {
        while (unanswered.isNotEmpty() && unanswered.first().first <= handle.tickCount) {
            val (_, pos) = unanswered.removeFirst()
            navigator.blockConfirmed(pos, world.getBlockState(pos))
        }
    }

    fun tick() {
        answer()
        base.press(Input.EMPTY, exact = true)
        navigator.tick()
        STRONGEST_FIRST.firstNotNullOfOrNull(looks::get)?.let {
            handle.yRot = it.yRot
            handle.xRot = it.xRot
        }
        looks.clear()
        dig()
        walk(if (canMove) base.pressed else Input.EMPTY)
        handle.tickCount++
        Thread.sleep(1)
    }

    private fun dig() {
        val pos = digging ?: return
        val needed = BreakTimes.capture(listOf(handle.mainHandItem.toAgent())).applyAsDouble(world.getBlockState(pos))
        if (++digTicks < needed) return
        world.set(pos.x, pos.y, pos.z, Blocks.AIR.defaultBlockState())
        navigator.blockChanged(pos)
        digging = null
    }

    private fun walk(input: Input) {
        motion.reset(player)
        motion.tick(
            handle.yRot, input.forwardImpulse, input.strafeImpulse, input.jump, input.sprint, input.shift,
        )
        handle.setPos(motion.position.toMinecraft())
        handle.deltaMovement = motion.deltaMovement.toMinecraft()
        handle.setOnGround(motion.onGround)
        handle.horizontalCollision = motion.horizontalCollision
        handle.isSprinting = motion.isSprinting
        handle.pose = if (motion.crouching) Pose.CROUCHING else Pose.STANDING
    }

    /**
     * Walks to [goal] and how that ended, null when it takes longer than [ticks]; [each] runs after every one.
     */
    fun walkTo(goal: Vec3, radius: Double, ticks: Int = 1000, each: () -> Unit = {}): Ending? {
        var ending: Ending? = null
        navigator.moveTo(goal, radius) { ending = it }
        repeat(ticks) {
            if (ending == null) {
                tick()
                each()
            }
        }
        return ending
    }

    private companion object {
        val STRONGEST_FIRST = listOf(LookPurpose.STEER, LookPurpose.AIM, LookPurpose.MOVEMENT, LookPurpose.VIEW)
    }
}
