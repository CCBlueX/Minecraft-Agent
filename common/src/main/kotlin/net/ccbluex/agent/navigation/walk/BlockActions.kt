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
import net.ccbluex.agent.natives.BlockInteractions
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.navigation.NavigationContext
import net.ccbluex.agent.navigation.pick
import net.ccbluex.agent.pathfinder.walk.Step
import net.ccbluex.agent.world.BlockHitResult
import net.ccbluex.agent.world.HitResult
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.block.BlockState
import net.ccbluex.agent.world.block.BlockStateProperties
import net.ccbluex.agent.world.block.DoubleBlockHalf
import net.ccbluex.agent.world.entity.Inventory

/**
 * Mines, places and opens the blocks a walking path changes, one at a time: aims in [aim], acts in [tick] once the
 * server has the aim. A placed block counts as unconfirmed until the server sends it back ([answer]) or verdicts
 * expire, as a server that refuses it only says so with an update to air.
 *
 * From LiquidBounce: [BlockActions.kt](https://github.com/CCBlueX/LiquidBounce/blob/d240e1012aaaca32895a341eab69595685510175/src/main/kotlin/net/ccbluex/liquidbounce/utils/navigation/walk/BlockActions.kt#L76-L298)
 *
 * @agent claude-opus-5-5
 * @agent claude-fable-5-2
 * @agent gemini-4-neon
 */
internal class BlockActions(private val context: NavigationContext) : BlockInteractions {

    private val targets = BlockTargets(context)
    private val verdicts = BlockVerdicts(context)
    private val body get() = context.body
    private val level get() = context.body.level

    private var action: Action? = null

    /**
     * The aim of the current action, null while there is nothing to aim at.
     */
    var rotation: ViewRotation? = null
        private set

    /**
     * Whether the tool to dig with is in the hand, which takes standing still when it lies in the backpack.
     */
    private var isToolReady = true
    private var useCooldown = 0
    private var ticks = 0

    val unbreakable: LongOpenHashSet get() = verdicts.unbreakable
    val placement: PlacedBlock? get() = verdicts.placement
    val rejectedInRow: Int get() = verdicts.rejectedInRow
    val rejections: Int get() = verdicts.rejections

    val isActive: Boolean
        get() = action != null

    /**
     * Whether the library walks and says what to do to blocks.
     */
    val isGuided: Boolean
        get() = action is Action.Guided

    fun isUnconfirmed(pos: BlockPos) = verdicts.isUnconfirmed(pos)

    /**
     * Whether the block at [pos] was dug and the server has not kept it broken yet; the walk does not step in.
     */
    fun isDugUnconfirmed(pos: BlockPos) = verdicts.isDugUnconfirmed(pos)

    /**
     * Whether the block at [pos] was used to open it and the server has not sent its new state yet.
     */
    fun isOpenUnconfirmed(pos: BlockPos) = verdicts.isOpenUnconfirmed(pos)

    fun forgetRejections() = verdicts.forgetRejections()

    fun mine(pos: BlockPos) {
        if (pos.asLong() in verdicts.unbreakable) {
            idle()
            return
        }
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

    /**
     * The library changes a block on the way to [pos] itself and aims along [view].
     *
     * @agent claude-opus-5-6
     */
    fun guide(pos: BlockPos, view: ViewRotation) {
        if (action !is Action.Guided) action = Action.Guided(pos)
        rotation = view
        body.look(view, LookPurpose.AIM)
    }

    /**
     * Whether the server has not answered yet what was done to a block of [step].
     *
     * @agent claude-opus-5-6
     */
    fun awaitsAnswer(step: Step): Boolean = step.breaks.any { verdicts.isDug(it) } ||
        step.opens.any(verdicts::isOpenUnconfirmed) || step.places.any(verdicts::isUnconfirmed)

    fun idle() {
        val stopped = action ?: return
        action = null
        rotation = null
        if (stopped is Action.Mine || stopped is Action.Guided) {
            verdicts.stopDigging()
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
            is Action.Guided -> null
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
        verdicts.expire(ticks)

        when (val action = action) {
            is Action.Mine -> {
                holdTool(action.pos)
                breakTick(action.pos)
            }
            is Action.Open -> openTick(action.pos)
            is Action.Place -> if (action.ready) {
                val plan = if (action.held != null) targets.heldClick(action.pos, body.sentRotation) else action.plan
                plan?.let(::placeTick)
            }
            is Action.Guided, null -> Unit
        }
    }

    /**
     * @agent gemini-4-neon
     * @agent claude-opus-5-6
     */
    private fun breakTick(pos: BlockPos) {
        val state = level.getBlockState(pos)
        if (state.getCollisionShape(level, pos).isEmpty) {
            if (verdicts.digging == pos) verdicts.recordDug(pos, ticks)
            return
        }

        if (!isToolReady) return
        val reach = body.player.blockInteractionRange() + 1.0
        val hit = body.player.pick(body.sentRotation, reach)
        if (hit.type != HitResult.Type.BLOCK || hit.blockPos != pos) {
            return
        }
        if (verdicts.digging == pos) {
            if (!body.continueDestroy(pos, hit.direction)) {
                verdicts.digging = null
            }
        } else if (body.startDestroy(pos, hit.direction)) {
            verdicts.digging = pos
            verdicts.lastDigging = pos
        } else {
            return
        }
        if (level.getBlockState(pos).getCollisionShape(level, pos).isEmpty) {
            verdicts.recordDug(pos, ticks)
        }
    }

    /**
     * @agent claude-opus-5-6
     */
    override fun holdTool(pos: BlockPos) {
        val wanted = targets.diggingSlot(level.getBlockState(pos))
        val slot = wanted?.let(context::toHotbar)
        isToolReady = wanted == null || slot != null
        slot?.let(body::selectHotbarSlot)
    }

    override fun destroy(hit: BlockHitResult) {
        if (hit.blockPos.asLong() !in verdicts.unbreakable) breakTick(hit.blockPos)
    }

    override fun stopDestroying() = verdicts.stopDigging()

    override fun holdBlock(): Boolean {
        val slot = targets.placeableSlot() ?: return false
        if (slot >= 0) body.selectHotbarSlot(slot)
        return true
    }

    /**
     * Opens the block [hit], or places one against it.
     */
    override fun useItemOn(hit: BlockHitResult): Boolean {
        if (level.getBlockState(hit.blockPos).hasProperty(BlockStateProperties.OPEN)) return openTick(hit.blockPos)
        val plan = targets.heldClick(hit.blockPos.relative(hit.direction), body.sentRotation) ?: return false
        return placeTick(plan)
    }

    /**
     * Whether it clicked the door, trapdoor or fence gate at [pos].
     *
     * @agent claude-opus-5-5
     * @agent gemini-4-neon
     * @agent claude-opus-5-6
     */
    private fun openTick(pos: BlockPos): Boolean {
        val state = level.getBlockState(pos)
        if (useCooldown > 0 || state.isOpenOrGone) {
            return false
        }

        val hit = body.player.pick(body.sentRotation, body.player.blockInteractionRange())
        if (hit.type != HitResult.Type.BLOCK || !hit.blockPos.isPartOf(pos, state)) return false
        if (body.useItemOn(InteractionHand.MAIN_HAND, hit)) {
            verdicts.recordOpened(pos, ticks)
        }
        useCooldown = USE_COOLDOWN_TICKS
        return true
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

    /**
     * Whether it placed the block.
     *
     * @agent gemini-4-neon
     * @agent claude-opus-5-6
     */
    private fun placeTick(plan: BlockTargets.Plan): Boolean {
        if (!level.getBlockState(plan.pos).canBeReplaced() || body.player.boundingBox.intersects(AABB(plan.pos))) {
            return false
        }
        val stackSlot = if (plan.slot < 0) Inventory.SLOT_OFFHAND else plan.slot
        if (!context.options().placeableBlocks.isPlaceable(body.player.inventory.getItem(stackSlot))) {
            return false
        }
        val hit = body.pick(plan.against, plan.face) ?: return false
        if (plan.slot >= 0) {
            body.selectHotbarSlot(plan.slot)
        }
        val isPlaced = body.useItemOn(plan.hand, hit)
        if (isPlaced) verdicts.recordPlaced(hit.blockPos.relative(hit.direction), ticks)
        return isPlaced
    }

    /**
     * The server's word on the block at [pos]; whether it put back a block broken there.
     *
     * @agent claude-opus-5-5
     * @agent gemini-4-neon
     */
    fun answer(pos: BlockPos, state: BlockState): Boolean = verdicts.answer(pos, state)

    /**
     * The server refused to let the block last dug break, as where only blocks players placed may; the block it was,
     * null without one.
     *
     * @agent claude-opus-5-5
     * @agent gemini-4-neon
     */
    fun breakRefused(): BlockPos? = verdicts.breakRefused()?.also {
        if ((action as? Action.Mine)?.pos == it) idle()
    }

    fun levelChanged() {
        action = null
        rotation = null
        verdicts.clear()
    }

    private sealed class Action(val pos: BlockPos) {
        class Mine(pos: BlockPos) : Action(pos)
        class Open(pos: BlockPos) : Action(pos)
        class Guided(pos: BlockPos) : Action(pos)
        class Place(pos: BlockPos, var ready: Boolean) : Action(pos) {
            var plan: BlockTargets.Plan? = null
            var held: ViewRotation? = null
        }
    }

    private companion object {
        const val USE_COOLDOWN_TICKS = 10
    }
}
