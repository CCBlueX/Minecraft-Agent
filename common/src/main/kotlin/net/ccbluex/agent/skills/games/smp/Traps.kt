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

package net.ccbluex.agent.skills.games.smp

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.rotationTo
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.skills.bestSlot
import net.ccbluex.agent.skills.diggingSlot
import net.ccbluex.agent.skills.hold
import net.ccbluex.agent.skills.seenPoint
import net.ccbluex.agent.skills.sentHit
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.block.Block
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.entity.MobEffects
import net.ccbluex.agent.world.isLava
import net.ccbluex.agent.world.isPassable
import net.ccbluex.agent.world.isRoom
import net.ccbluex.agent.world.isStandable
import net.ccbluex.agent.world.item.ItemTags
import net.ccbluex.agent.world.item.Items

private val CRYING_OBSIDIAN: Block = Block.of("crying_obsidian")

/**
 * @agent gemini-4-neon
 */
internal enum class TrapKind {
    COBWEB,
    LAVA,
    BOXED_IN,
}

/**
 * What holds the bot, with the block to clear at [pos].
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal data class Trap(val kind: TrapKind, val pos: BlockPos)

/**
 * @agent claude-opus-5-6
 */
internal fun Level.isWeb(pos: BlockPos): Boolean = getBlockState(pos).`is`(Blocks.COBWEB)

/**
 * Whether the block at [pos] takes long to dig even with the right tool, if it breaks at all.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal fun Level.isHardWall(pos: BlockPos): Boolean {
    val state = getBlockState(pos)
    return state.block in listOf(Blocks.OBSIDIAN, Blocks.BEDROCK, CRYING_OBSIDIAN) ||
        state.getDestroySpeed(this, pos) >= 20f
}

/**
 * The block around [feet] that digs out fastest.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal fun Level.softestWall(feet: BlockPos): BlockPos? = wallsAround(feet)
    .filter { !isPassable(it) && getBlockState(it).getDestroySpeed(this, it) >= 0f }
    .minByOrNull { getBlockState(it).getDestroySpeed(this, it) }

private fun wallsAround(feet: BlockPos): List<BlockPos> =
    Direction.Plane.HORIZONTAL.flatMap { listOf(feet.relative(it).above(), feet.relative(it)) }

/**
 * Gets the bot out of webs, lava and boxes.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal class Traps(private val session: Session) {
    private val agent = session.agent
    private val senses = session.senses
    private val body get() = agent.body
    private val player get() = body.player
    private val level get() = body.level
    private var digging: BlockPos? = null

    /**
     * The trap the bot is stuck in. Its own base and a plain hole count as one only with [isThreatened].
     */
    fun find(isThreatened: Boolean): Trap? {
        val feet = player.blockPosition()
        val inside = listOf(feet, feet.above())
        inside.firstOrNull(level::isLava)?.let { return Trap(TrapKind.LAVA, it) }
        val box = player.boundingBox.deflate(0.05)
        val touched = inside.asSequence() +
            cells(BlockPos.containing(box.minX, box.minY, box.minZ), BlockPos.containing(box.maxX, box.maxY, box.maxZ))
        touched.firstOrNull(level::isWeb)?.let { return Trap(TrapKind.COBWEB, it) }
        val isHome = session.stash.home?.closerToCenterThan(player.position(), 5.0) == true
        return when {
            isHome && !isThreatened || !isBoxedIn(feet) -> null
            !isThreatened && wallsAround(feet).none(::isObsidian) -> null
            else -> Trap(TrapKind.BOXED_IN, level.softestWall(feet) ?: feet.north())
        }
    }

    private fun isObsidian(pos: BlockPos): Boolean =
        level.getBlockState(pos).block in listOf(Blocks.OBSIDIAN, Blocks.BEDROCK)

    private fun isBoxedIn(feet: BlockPos): Boolean = Direction.Plane.HORIZONTAL.all {
        val side = feet.relative(it)
        !level.isRoom(side) && !(level.isPassable(feet.above(2)) && level.isRoom(side.above()))
    }

    /**
     * One tick of getting out of [trap].
     */
    fun escape(trap: Trap) {
        agent.skills.fight?.disengage()
        session.equipTotem()
        when (trap.kind) {
            TrapKind.LAVA -> leaveLava(trap.pos)
            TrapKind.COBWEB -> if (!pourWater(trap.pos)) cutWeb(trap.pos)
            TrapKind.BOXED_IN -> breakOut(trap.pos)
        }
    }

    private fun leaveLava(pos: BlockPos) {
        val protection = if (player.hasEffect(MobEffects.FIRE_RESISTANCE)) null else Buff.againstFire(player)
        if (protection != null) {
            agent.take(protection)
            return
        }
        if (pourWater(pos)) return
        nearestShore(player.blockPosition())?.let { agent.walkTo(Vec3.atBottomCenterOf(it), 0.5) }
        body.press(runForward(jump = true), exact = false)
    }

    private fun nearestShore(feet: BlockPos): BlockPos? = cells(feet.offset(-4, 0, -4), feet.offset(4, 1, 4))
        .filter { it != feet && level.isStandable(it) && (-1..1).none { dy -> level.isLava(it.above(dy)) } }
        .minByOrNull { it.distSqr(feet) }

    private fun pourWater(pos: BlockPos): Boolean {
        val slot = player.usableSlot(Items.WATER_BUCKET)
        if (slot < 0 || level.dimension() == Level.NETHER || !senses.canModify(pos)) return false
        body.hold(slot)
        if (agent.lookDown()) {
            body.useItem(InteractionHand.MAIN_HAND)
            body.swing(InteractionHand.MAIN_HAND)
        }
        return true
    }

    private fun cutWeb(pos: BlockPos) {
        val web = Blocks.COBWEB.defaultBlockState()
        val slot = player.inventory.bestSlot {
            when {
                it.`is`(Items.SHEARS) -> Double.MAX_VALUE
                it.`is`(ItemTags.SWORDS) -> it.getDestroySpeed(web).toDouble()
                else -> 0.0
            }
        }
        if (slot >= 0) body.hold(slot)
        dig(pos)
    }

    private fun breakOut(wall: BlockPos) {
        val state = level.getBlockState(wall)
        val isUnbreakable = state.getDestroySpeed(level, wall) < 0f
        val chorus = player.usableSlot(Items.CHORUS_FRUIT)
        if (chorus >= 0 && (isUnbreakable || senses.isCombatTagged || level.isHardWall(wall))) {
            body.hold(chorus)
            if (!body.isUsingItem || !player.useItem.`is`(Items.CHORUS_FRUIT)) {
                body.startUsingItem(InteractionHand.MAIN_HAND)
            }
        } else if (!isUnbreakable) {
            val tool = agent.diggingSlot(state)
            if (tool >= 0) body.hold(tool)
            dig(wall)
        }
    }

    private fun dig(pos: BlockPos) {
        val point = agent.seenPoint(pos, null) ?: Vec3.atCenterOf(pos)
        body.look(player.eyePosition.rotationTo(point), LookPurpose.AIM)
        val face = agent.sentHit(pos, null)?.direction ?: return
        val isDigging = if (digging == pos) {
            agent.navigator.continueDestroy(pos, face)
        } else {
            agent.navigator.startDestroy(pos, face)
        }
        digging = pos.takeIf { isDigging }
    }
}
