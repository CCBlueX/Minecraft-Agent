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

import it.unimi.dsi.fastutil.longs.LongOpenHashSet
import net.ccbluex.agent.math.AABB
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.navigation.NavigationContext
import net.ccbluex.agent.navigation.pick
import net.ccbluex.agent.world.HitResult
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.block.BlockState
import net.ccbluex.agent.world.block.BlockStateProperties
import net.ccbluex.agent.world.block.DoubleBlockHalf

/**
 * Mines, places and opens the blocks a walking path changes, one at a time: aims in [aim], acts in [tick] once the
 * server has the aim. A placed block counts as unconfirmed until the server sends it back ([answer]) or
 * [verdictTicks] pass, as a server that refuses it only says so with an update to air.
 *
 * From LiquidBounce: [BlockActions.kt](https://github.com/CCBlueX/LiquidBounce/blob/d240e1012aaaca32895a341eab69595685510175/src/main/kotlin/net/ccbluex/liquidbounce/utils/navigation/walk/BlockActions.kt#L76-L298)
 *
 * @agent claude-opus-5-5
 * @agent claude-fable-5-2
 */
internal class BlockActions(private val context: NavigationContext) {

    private val targets = BlockTargets(context)
    private val body get() = context.body
    private val level get() = context.body.level

    private var action: Action? = null

    /**
     * The aim of the current action, null while there is nothing to aim at.
     */
    var rotation: ViewRotation? = null
        private set

    private var useCooldown = 0
    private var ticks = 0

    /**
     * The block being dug, so the dig goes on rather than starting again.
     */
    private var digging: BlockPos? = null

    /**
     * The block a dig last started on, kept after the dig ends for the server's refusal to come.
     */
    private var lastDigging: BlockPos? = null

    /**
     * Blocks the client broke, by the tick, until the server keeps them broken or puts them back.
     */
    private val dug = HashMap<BlockPos, Int>()

    /**
     * Blocks the server put back after they were broken, by how often; one put back twice, such as a map a game
     * protects, routes never break again ([unbreakable]).
     */
    private val restored = HashMap<BlockPos, Int>()

    val unbreakable = LongOpenHashSet()

    private val unconfirmed = HashMap<BlockPos, PlacedBlock>()

    /**
     * Doors, trapdoors and fence gates used, by the tick, until the server sends their new state.
     */
    private val unconfirmedOpens = HashMap<BlockPos, Int>()

    /**
     * The block placed last.
     */
    var placement: PlacedBlock? = null
        private set

    /**
     * Placements the server refused since it last kept one.
     */
    var rejectedInRow = 0
        private set

    /**
     * Placements the server refused, ever; a crossing tells a new refusal by it.
     */
    var rejections = 0
        private set

    val isActive: Boolean
        get() = action != null

    fun isUnconfirmed(pos: BlockPos) = pos in unconfirmed

    /**
     * Whether the block at [pos] was dug and the server has not kept it broken yet; the walk does not step in.
     */
    fun isDugUnconfirmed(pos: BlockPos) = pos in dug || digging == pos

    /**
     * Whether the block at [pos] was used to open it and the server has not sent its new state yet.
     */
    fun isOpenUnconfirmed(pos: BlockPos) = pos in unconfirmedOpens

    fun forgetRejections() {
        rejectedInRow = 0
    }

    fun mine(pos: BlockPos) {
        if ((action as? Action.Mine)?.pos != pos) {
            idle()
            action = Action.Mine(pos)
        }
    }

    /**
     * Places a block at [pos] once [ready]; until then only aims. With [held], the view stays there and the block
     * is placed once the crosshair is on a face that places it, as a player holding still for the click does.
     *
     * @agent claude-opus-5-5
     */
    fun place(pos: BlockPos, ready: Boolean, held: ViewRotation? = null) {
        val placing = action as? Action.Place
        if (placing?.pos == pos) {
            placing.ready = ready
            placing.held = held
            return
        }

        // From one block to the next, the aim and the slot stay.
        if (placing == null) {
            idle()
        }
        action = Action.Place(pos, ready).also { it.held = held }
    }

    /**
     * Uses the door, trapdoor or fence gate at [pos].
     */
    fun open(pos: BlockPos) {
        if (action !is Action.Open) {
            idle()
        }
        action = Action.Open(pos)
    }

    fun idle() {
        val stopped = action ?: return
        action = null
        rotation = null
        if (stopped is Action.Mine && digging != null) {
            digging = null
            body.stopDestroy()
        }
        body.releaseHotbarSlot()
    }

    /**
     * Aims at the block of the current action; once per tick, before the walk decides on the next one. A door open
     * already is not aimed at, so the view turns back to the way on while the server confirms it.
     *
     * @agent claude-opus-5-5
     */
    fun aim() {
        rotation = null
        val action = action ?: return
        val aim = when (action) {
            is Action.Place -> action.held ?: run {
                action.plan = targets.placeableSlot()?.let { targets.planPlacement(action.pos, it) }
                action.plan?.rotation
            }

            is Action.Open -> if (level.getBlockState(action.pos).isOpenOrGone) null else targets.aimAt(action.pos)
            is Action.Mine -> targets.aimAt(action.pos)
        } ?: return

        rotation = aim
        body.look(aim, LookPurpose.AIM)
    }

    /**
     * Acts with the rotation the server has; once per tick, before [aim].
     */
    fun tick() {
        ticks++
        if (useCooldown > 0) {
            useCooldown--
        }
        expireVerdicts()

        when (val action = action) {
            is Action.Mine -> breakTick(action.pos)
            is Action.Open -> openTick(action.pos)
            is Action.Place -> if (action.ready) {
                val plan = if (action.held != null) targets.heldClick(action.pos, body.sentRotation) else action.plan
                plan?.let(::placeTick)
            }
            null -> Unit
        }
    }

    private fun breakTick(pos: BlockPos) {
        val state = level.getBlockState(pos)
        if (state.getCollisionShape(level, pos).isEmpty) {
            if (digging == pos) dug.putIfAbsent(pos, ticks)
            return
        }

        targets.diggingSlot(state)?.let(body::selectHotbarSlot)

        // The action goes out before this tick's rotation, so it has to match the rotation the server has.
        val reach = body.player.blockInteractionRange() + 1.0
        val hit = targets.raycast(body.sentRotation, reach)
        if (hit.type != HitResult.Type.BLOCK || hit.blockPos != pos) {
            return
        }
        if (digging == pos) {
            body.continueDestroy(pos, hit.direction)
        } else {
            digging = pos
            lastDigging = pos
            body.startDestroy(pos, hit.direction)
        }
    }

    /**
     * @agent claude-opus-5-5
     */
    private fun openTick(pos: BlockPos) {
        val state = level.getBlockState(pos)
        if (useCooldown > 0 || state.isOpenOrGone) {
            return
        }

        val hit = targets.raycast(body.sentRotation, body.player.blockInteractionRange())
        if (hit.type == HitResult.Type.BLOCK && hit.blockPos.isPartOf(pos, state)) {
            if (body.useItemOn(InteractionHand.MAIN_HAND, hit)) {
                // The client shows it open at once; the walk goes through once the server says so too.
                unconfirmedOpens[pos] = ticks
            }
            // The server gets time to answer before another use, which would close the block again.
            useCooldown = USE_COOLDOWN_TICKS
        }
    }

    /**
     * Whether this is [pos] or, for the door [state] at [pos], its other half: using either opens both.
     *
     * @agent claude-opus-5-5
     */
    private fun BlockPos.isPartOf(pos: BlockPos, state: BlockState): Boolean = when (this) {
        pos -> true
        pos.above() -> state.getOptionalValue(BlockStateProperties.DOUBLE_BLOCK_HALF) == DoubleBlockHalf.LOWER
        pos.below() -> state.getOptionalValue(BlockStateProperties.DOUBLE_BLOCK_HALF) == DoubleBlockHalf.UPPER
        else -> false
    }

    private fun placeTick(plan: BlockTargets.Plan) {
        // The game refuses a block in the player's own box, yet sends the click; the server's answer to it would
        // arrive after a later click placed the block and judge that one refused.
        if (body.player.boundingBox.intersects(AABB(plan.pos))) {
            return
        }
        val hit = body.pick(plan.against, plan.face) ?: return
        if (plan.slot >= 0) {
            body.selectHotbarSlot(plan.slot)
        }
        if (body.useItemOn(plan.hand, hit)) {
            val placed = PlacedBlock(hit.blockPos.relative(hit.direction), ticks)
            unconfirmed[placed.pos] = placed
            placement = placed
            context.listener.blockPlaced(placed)
        }
    }

    /**
     * The server's word on the block at [pos]; whether it put back a block broken there.
     *
     * @agent claude-opus-5-5
     */
    fun answer(pos: BlockPos, state: BlockState): Boolean {
        unconfirmed.remove(pos)?.let { judge(it, kept = !state.canBeReplaced()) }
        unconfirmedOpens.remove(pos)
        if (digging == pos) digging = null
        if (dug.remove(pos) == null) {
            return false
        }
        if (state.getCollisionShape(level, pos).isEmpty) {
            return false
        }
        val times = restored.merge(pos, 1, Int::plus)!!
        context.logger.warn("The server put back the block broken at {} ({} times)", pos, times)
        if (times < 2) {
            return false
        }
        unbreakable.add(pos.asLong())
        return true
    }

    /**
     * The server refused to let the block last dug break, as where only blocks players placed may; the block it was,
     * null without one.
     *
     * @agent claude-opus-5-5
     */
    fun breakRefused(): BlockPos? {
        val pos = lastDigging ?: return null
        lastDigging = null
        dug.remove(pos)
        unbreakable.add(pos.asLong())
        context.logger.warn("The server refused to break the block at {}", pos)
        return pos
    }

    /**
     * Without an answer, a placed block counts as kept if it is still there, and a used door as the client shows it.
     *
     * @agent claude-opus-5-5
     */
    private fun expireVerdicts() {
        if (unconfirmed.isEmpty() && unconfirmedOpens.isEmpty() && dug.isEmpty()) {
            return
        }

        val timeout = verdictTicks()
        unconfirmedOpens.values.removeIf { ticks - it > timeout }
        dug.entries.removeIf { (pos, tick) -> (ticks - tick > timeout).also { if (it && digging == pos) digging = null } }
        val iterator = unconfirmed.values.iterator()
        while (iterator.hasNext()) {
            val placed = iterator.next()
            if (ticks - placed.tick > timeout) {
                iterator.remove()
                judge(placed, kept = !level.getBlockState(placed.pos).canBeReplaced())
            }
        }
    }

    private fun judge(placed: PlacedBlock, kept: Boolean) {
        placed.verdict = if (kept) PlacedBlock.Verdict.KEPT else PlacedBlock.Verdict.REJECTED
        rejectedInRow = if (kept) 0 else rejectedInRow + 1
        if (kept) {
            context.listener.blockKept(placed)
        } else {
            rejections++
            context.logger.warn("The server took back the block placed at {}", placed.pos)
            context.listener.blockRejected(placed)
        }
    }

    /**
     * Twice the round trip and some ticks for the server to get to it.
     */
    private fun verdictTicks() = VERDICT_TICKS + body.latencyMillis / MILLIS_PER_TICK * 2

    fun levelChanged() {
        action = null
        rotation = null
        digging = null
        lastDigging = null
        unconfirmed.clear()
        unconfirmedOpens.clear()
        dug.clear()
        restored.clear()
        unbreakable.clear()
        placement = null
        rejectedInRow = 0
    }

    private sealed class Action(val pos: BlockPos) {
        class Mine(pos: BlockPos) : Action(pos)
        class Open(pos: BlockPos) : Action(pos)
        class Place(pos: BlockPos, var ready: Boolean) : Action(pos) {
            var plan: BlockTargets.Plan? = null
            var held: ViewRotation? = null
        }
    }

    private companion object {
        const val USE_COOLDOWN_TICKS = 10
        const val VERDICT_TICKS = 10
        const val MILLIS_PER_TICK = 50
    }

}

/**
 * A block placed at [pos] in [tick], and whether the server kept it.
 *
 * From LiquidBounce: [BlockActions.kt](https://github.com/CCBlueX/LiquidBounce/blob/d240e1012aaaca32895a341eab69595685510175/src/main/kotlin/net/ccbluex/liquidbounce/utils/navigation/walk/BlockActions.kt#L307-L311)
 *
 * @agent claude-fable-5-2
 */
public class PlacedBlock(public val pos: BlockPos, public val tick: Int) {
    public var verdict: Verdict = Verdict.PENDING
        internal set

    public enum class Verdict(public val tag: String) {
        PENDING("pending"),
        KEPT("kept"),
        REJECTED("rejected"),
    }
}
