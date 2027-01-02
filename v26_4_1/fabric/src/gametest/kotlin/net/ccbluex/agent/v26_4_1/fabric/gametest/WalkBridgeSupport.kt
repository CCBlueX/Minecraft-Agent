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

package net.ccbluex.agent.v26_4_1.fabric.gametest

import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.navigation.Listener
import net.ccbluex.agent.navigation.walk.PlacedBlock
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.ccbluex.gametest.harness.GameTestScope
import net.ccbluex.gametest.harness.action.fill
import net.fabricmc.fabric.api.event.player.UseBlockCallback
import net.minecraft.client.Minecraft
import net.minecraft.core.BlockPos
import net.minecraft.world.InteractionResult
import net.minecraft.world.level.ClipContext
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.HitResult
import org.slf4j.LoggerFactory
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import net.ccbluex.agent.math.BlockPos as AgentBlockPos

internal const val TELLY_BRIDGE_GAP = 20

private val clicks = LoggerFactory.getLogger("Agent/GameTest")

/**
 * The block the server refuses while [left] is above 0, counting each refusal down; the client still predicts it,
 * as a plugin protecting the spot or an anticheat would have it. Also counts the clicks the integrated server sees
 * hit a face its own ray from the player's eye does not hit first, in [throughBlocks].
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal object Refusals {
    @Volatile
    var active: Boolean = false

    @Volatile
    var pos: BlockPos? = null
    val left = AtomicInteger()
    val throughBlocks = AtomicInteger()

    init {
        UseBlockCallback.EVENT.register { player, level, _, hit ->
            if (!active || level.isClientSide) {
                return@register InteractionResult.PASS
            }
            val seen = player.pick(player.blockInteractionRange(), 1f, false) as? BlockHitResult
            if (seen == null || seen.blockPos != hit.blockPos || seen.direction != hit.direction) {
                clicks.warn(
                    "The server saw a click on {} {} hit {} {} first",
                    hit.blockPos,
                    hit.direction,
                    seen?.blockPos,
                    seen?.direction,
                )
                throughBlocks.incrementAndGet()
            }
            val refuses = hit.blockPos.relative(hit.direction) == pos &&
                left.getAndUpdate { maxOf(0, it - 1) } > 0
            if (refuses) InteractionResult.FAIL else InteractionResult.PASS
        }
    }

    fun refuse(pos: BlockPos, times: Int) {
        this.pos = pos
        left.set(times)
    }

    fun reset() {
        active = false
        pos = null
        left.set(0)
        throughBlocks.set(0)
    }
}

/**
 * How a crossing went: the blocks placed and how fast, the highest the view rose, the share of ticks sneaked and
 * how far the yaw kept off straight back along the way, from the first block placed to the last; and the blocks placed
 * through another.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal class Crossed(
    val blocks: Int,
    val blocksPerSecond: Double,
    val lowestXRot: Float,
    val sneakShare: Double,
    val yRotOff: Float,
    val airborne: Int,
    val throughBlocks: Int,
)

/**
 * One tick of a crossing.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal class Sample(
    val tick: Int,
    val sneaks: Boolean,
    val xRot: Float,
    val yRotOff: Float,
    val onGround: Boolean,
)

/**
 * The ticks blocks were placed at, by the player's tick count.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal class Placements(private val ticks: MutableList<Int> = CopyOnWriteArrayList()) :
    Listener,
    MutableList<Int> by ticks {

    val rejected: MutableList<Int> = CopyOnWriteArrayList()

    val throughBlocks = AtomicInteger()

    @Volatile
    var sentRotation: (() -> ViewRotation)? = null

    val stuck: MutableList<AgentBlockPos> = CopyOnWriteArrayList()

    override fun blockPlaced(block: PlacedBlock) {
        val player = Minecraft.getInstance().player
        add(player?.tickCount ?: 0)
        val rotation = sentRotation?.invoke() ?: return
        val eye = player?.eyePosition ?: return
        val end = eye.add(rotation.viewVector.toMinecraft().scale(player.blockInteractionRange()))
        val hit = player.level().clip(ClipContext(eye, end, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player))
        val clean = hit.type == HitResult.Type.BLOCK &&
            (hit.blockPos == block.pos.toMinecraft() || hit.blockPos.relative(hit.direction) == block.pos.toMinecraft())
        if (!clean) {
            clicks.warn("Clicked {} through {} from {} with {}", block.pos, hit.blockPos, eye, rotation)
            throughBlocks.incrementAndGet()
        }
    }

    override fun stuck(pos: AgentBlockPos) {
        stuck += pos
    }

    override fun blockRejected(block: PlacedBlock) {
        rejected += Minecraft.getInstance().player?.tickCount ?: 0
    }

    override fun clear() {
        ticks.clear()
        rejected.clear()
        stuck.clear()
        throughBlocks.set(0)
    }
}

/**
 * Pads twenty blocks over the ground, three blocks wide, with a gap between start and goal.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal fun GameTestScope.buildBridgeCourses(y: Int) {
    forceLoadArea(BlockPos(-2, y, -42), BlockPos(26, y, 72))
    fillArea(BlockPos(-2, y - 3, -42), BlockPos(26, y + 8, 72), "minecraft:air")
    pads(y, 0, 13)
    fill(BlockPos(0, y, 9), BlockPos(2, y, 11), "minecraft:stone")
    fill(BlockPos(8, y, 17), BlockPos(10, y, 19), "minecraft:stone")
    pads(y, -10, 19)
    pads(y, -20, 11)
    fill(BlockPos(0, y, -31), BlockPos(2, y, -29), "minecraft:stone")
    fill(BlockPos(11, y, -30), BlockPos(11, y, -24), "minecraft:stone")
    pads(y, -40, 11)
    fill(BlockPos(0, y, 19), BlockPos(2, y, 21), "minecraft:stone")
    fill(BlockPos(8, y + 3, 19), BlockPos(10, y + 3, 21), "minecraft:stone")
    pads(y, 30, 19)
    pads(y, 50, 19)
    fill(BlockPos(3, y - 3, 49), BlockPos(4, y - 3, 51), "minecraft:stone")
    pads(y, 40, 13)
    pads(y, 60, TELLY_BRIDGE_GAP + 3)
    pads(y, 70, TELLY_BRIDGE_GAP + 3)
    awaitServer("block 15 $y 41 minecraft:stone")
}

private fun GameTestScope.pads(y: Int, z: Int, goalX: Int) {
    fill(BlockPos(0, y, z - 1), BlockPos(2, y, z + 1), "minecraft:stone")
    fill(BlockPos(goalX, y, z - 1), BlockPos(goalX + 2, y, z + 1), "minecraft:stone")
}
