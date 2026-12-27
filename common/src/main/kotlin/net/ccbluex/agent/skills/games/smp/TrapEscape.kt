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

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.ItemMatch
import net.ccbluex.agent.skills.diggingSlot
import net.ccbluex.agent.skills.hold
import net.ccbluex.agent.skills.seenPoint
import net.ccbluex.agent.skills.sentHit
import net.ccbluex.agent.skills.slotOf
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.Input
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.block.Fluid
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.entity.MobEffects
import net.ccbluex.agent.world.entity.Player
import net.ccbluex.agent.world.item.ItemTags
import net.ccbluex.agent.world.item.Items
import java.util.WeakHashMap
import java.util.function.BooleanSupplier
import kotlin.math.atan2
import kotlin.math.sqrt

/**
 * Class of active PvP or environmental movement trap pinning the agent.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public enum class TrapKind {
    COBWEB,
    LAVA,
    BOXED_IN,
}

/**
 * Concrete escape action taken on one tick to break free from a [TrapSituation].
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public enum class EscapeAction {
    WATER_CLEAR,
    BREAK_WEB,
    DRINK_FIRE_RESISTANCE,
    WATER_EXTINGUISH,
    STEP_OUT_LAVA,
    CHORUS_ESCAPE,
    BREAK_WALL,
    NONE,
}

/**
 * Detected trap pinning the player at or around [targetPos].
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public data class TrapSituation @JvmOverloads constructor(
    public val kind: TrapKind,
    public val targetPos: BlockPos,
    public val canWalkOut: Boolean = false,
)

/**
 * Reactive and suspend escape routines for modern SMP PvP traps: cobweb foot-traps (water-bucket wash or fast
 * shears/sword cut), lava-at-feet dumps (fire-resistance buff, water-bucket extinguish and dry-ground step-out),
 * and obsidian/block box-ins (chorus fruit teleport or pickaxe breakout).
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public object TrapEscape {

    private const val DOWN_PITCH = 88f
    private const val DOWN_PITCH_READY = 80f
    private const val OWN_BASE_SAFE_RADIUS = 5.0
    private const val HARD_BLOCK_SPEED = 20f
    private val activeBreakPos = WeakHashMap<Agent, BlockPos>()

    /**
     * Inspects blocks and fluids around the player for an active cobweb, lava or box-in trap; null when free.
     * Own sealed bases at [ownBasePos] are ignored unless [underThreat] or combat-tagged.
     */
    @JvmStatic
    @JvmOverloads
    public fun detect(
        agent: Agent,
        senses: Senses,
        underThreat: Boolean = false,
        ownBasePos: BlockPos? = null,
    ): TrapSituation? {
        val player = agent.body.player
        val level = agent.body.level
        detectLavaTrap(level, player)?.let { return it }
        detectCobwebTrap(level, player)?.let { return it }
        return detectBoxInTrap(level, player, senses, underThreat, ownBasePos)
    }

    /**
     * Executes one reactive tick to escape [trap] without blocking combat-tag or totem reactions.
     */
    @JvmStatic
    public fun escapeStep(agent: Agent, senses: Senses, trap: TrapSituation): EscapeAction {
        agent.skills.fight?.disengage()
        Combat.ensureOffhandTotem(agent)
        return when (trap.kind) {
            TrapKind.LAVA -> escapeLavaStep(agent, senses, trap)
            TrapKind.COBWEB -> escapeCobwebStep(agent, senses, trap)
            TrapKind.BOXED_IN -> escapeBoxInStep(agent, senses, trap)
        }
    }

    /**
     * Runs [escapeStep] across ticks until no trap remains, [abort] fires, or [maxTicks] elapse; returns true once
     * free of traps (also scooping back water placed to wash a cobweb when convenient).
     */
    @JvmStatic
    @JvmOverloads
    public suspend fun escape(
        agent: Agent,
        senses: Senses,
        maxTicks: Int = 120,
        underThreat: Boolean = true,
        abort: BooleanSupplier = BooleanSupplier { false },
    ): Boolean {
        var usedWaterForWeb = false
        for (tick in 0 until maxTicks) {
            if (abort.asBoolean || !agent.body.player.isAlive) return false
            val trap = detect(agent, senses, underThreat = underThreat)
            if (trap == null) {
                if (usedWaterForWeb) scoopFeetWater(agent)
                agent.body.stopDestroy()
                agent.body.releaseHotbarSlot()
                return true
            }
            val action = escapeStep(agent, senses, trap)
            if (action == EscapeAction.WATER_CLEAR) usedWaterForWeb = true
            waitTicks(1)
        }
        agent.body.stopDestroy()
        agent.body.releaseHotbarSlot()
        return detect(agent, senses, underThreat = underThreat) == null
    }

    private fun detectLavaTrap(level: Level, player: Player): TrapSituation? {
        val feet = player.blockPosition()
        val head = feet.above()
        val feetLava = isLavaAt(level, feet)
        val headLava = isLavaAt(level, head)
        if (!feetLava && !headLava) return null
        val target = if (feetLava) feet else head
        return TrapSituation(TrapKind.LAVA, target, canWalkOut = findDrySafeCell(level, feet) != null)
    }

    private fun detectCobwebTrap(level: Level, player: Player): TrapSituation? {
        val feet = player.blockPosition()
        val direct = listOf(feet, feet.above()).firstOrNull { level.getBlockState(it).`is`(Blocks.COBWEB) }
        if (direct != null) return TrapSituation(TrapKind.COBWEB, direct)
        val box = player.boundingBox.deflate(0.05)
        val web = BlockPos.betweenClosed(
            BlockPos.containing(box.minX, box.minY, box.minZ),
            BlockPos.containing(box.maxX, box.maxY, box.maxZ),
        ).firstOrNull { level.getBlockState(it).`is`(Blocks.COBWEB) }?.immutable()
        return web?.let { TrapSituation(TrapKind.COBWEB, it) }
    }

    private fun detectBoxInTrap(
        level: Level,
        player: Player,
        senses: Senses,
        underThreat: Boolean,
        ownBasePos: BlockPos?,
    ): TrapSituation? {
        val feet = player.blockPosition()
        val inOwnBase = ownBasePos != null && ownBasePos.closerToCenterThan(player.position(), OWN_BASE_SAFE_RADIUS)
        if (inOwnBase && !underThreat && !senses.isCombatTagged) return null
        val enclosed = isHorizontallyEnclosed(level, feet)
        if (!enclosed) return null
        val obsidianBox = isObsidianWallPresent(level, feet)
        if (!underThreat && !senses.isCombatTagged && !obsidianBox) return null
        val breakTarget = pickWallBreakTarget(level, feet) ?: feet.north()
        return TrapSituation(TrapKind.BOXED_IN, breakTarget, canWalkOut = false)
    }

    private fun escapeLavaStep(agent: Agent, senses: Senses, trap: TrapSituation): EscapeAction {
        val player = agent.body.player
        val level = agent.body.level
        if (!player.hasEffect(MobEffects.FIRE_RESISTANCE)) {
            val fireRes = CombatBuffs.findFireResistanceSlot(player)
            if (fireRes != null) {
                CombatBuffs.applyBuffStep(agent, fireRes.first, fireRes.second)
                return EscapeAction.DRINK_FIRE_RESISTANCE
            }
        }
        if (tryPourWaterAtFeet(agent, senses, trap.targetPos)) {
            return EscapeAction.WATER_EXTINGUISH
        }
        val dry = findDrySafeCell(level, player.blockPosition())
        if (dry != null) {
            agent.walkTo(Vec3.atBottomCenterOf(dry), 0.5)
        }
        agent.body.press(
            Input(
                forward = true,
                backward = false,
                left = false,
                right = false,
                jump = true,
                shift = false,
                sprint = true,
            ),
            exact = false,
        )
        return EscapeAction.STEP_OUT_LAVA
    }

    private fun escapeCobwebStep(agent: Agent, senses: Senses, trap: TrapSituation): EscapeAction {
        if (tryPourWaterAtFeet(agent, senses, trap.targetPos)) {
            return EscapeAction.WATER_CLEAR
        }
        val slot = bestWebBreakSlot(agent.body.player)
        if (slot >= 0) agent.body.hold(slot)
        aimAndBreakBlock(agent, trap.targetPos)
        return EscapeAction.BREAK_WEB
    }

    private fun escapeBoxInStep(agent: Agent, senses: Senses, trap: TrapSituation): EscapeAction {
        val player = agent.body.player
        val level = agent.body.level
        val wallState = level.getBlockState(trap.targetPos)
        val wallHardness = wallState.getDestroySpeed(level, trap.targetPos)
        val hardWall = wallHardness < 0f || wallHardness >= HARD_BLOCK_SPEED ||
            wallState.`is`(Blocks.OBSIDIAN) || wallState.`is`(Blocks.BEDROCK)
        val chorusSlot = player.inventory.slotOf(ItemMatch.of(Items.CHORUS_FRUIT))
        val canChorus = chorusSlot >= 0 && !player.cooldowns.isOnCooldown(Items.CHORUS_FRUIT)
        if (canChorus && (hardWall || senses.isCombatTagged)) {
            val hotbar = agent.body.hold(chorusSlot)
            agent.body.selectHotbarSlot(hotbar)
            if (!agent.body.isUsingItem || !player.useItem.`is`(Items.CHORUS_FRUIT)) {
                agent.body.startUsingItem(InteractionHand.MAIN_HAND)
            }
            return EscapeAction.CHORUS_ESCAPE
        }
        if (wallHardness < 0f) return EscapeAction.NONE
        val digSlot = agent.diggingSlot(wallState)
        if (digSlot >= 0) agent.body.hold(digSlot)
        aimAndBreakBlock(agent, trap.targetPos)
        return EscapeAction.BREAK_WALL
    }

    private fun tryPourWaterAtFeet(agent: Agent, senses: Senses, pos: BlockPos): Boolean {
        val level = agent.body.level
        if (level.dimension() == Level.NETHER || !senses.canModify(pos)) return false
        val player = agent.body.player
        val waterSlot = player.inventory.slotOf(ItemMatch.of(Items.WATER_BUCKET))
        if (waterSlot < 0) return false
        val hotbar = agent.body.hold(waterSlot)
        agent.body.selectHotbarSlot(hotbar)
        agent.body.look(ViewRotation(player.yRot, DOWN_PITCH), LookPurpose.AIM)
        if (agent.body.sentRotation.xRot >= DOWN_PITCH_READY) {
            agent.body.useItem(InteractionHand.MAIN_HAND)
            agent.body.swing(InteractionHand.MAIN_HAND)
        }
        return true
    }

    private suspend fun scoopFeetWater(agent: Agent) {
        val player = agent.body.player
        val level = agent.body.level
        val feet = player.blockPosition()
        val hasWater = level.getFluidState(feet).type == Fluid.WATER ||
            level.getFluidState(feet.above()).type == Fluid.WATER
        if (!hasWater) return
        val bucketSlot = player.inventory.slotOf(ItemMatch.of(Items.BUCKET))
        if (bucketSlot < 0) return
        val hotbar = agent.body.hold(bucketSlot)
        repeat(6) {
            if (player.inventory.getItem(hotbar).`is`(Items.WATER_BUCKET)) return
            agent.body.selectHotbarSlot(hotbar)
            agent.body.look(ViewRotation(player.yRot, DOWN_PITCH), LookPurpose.AIM)
            if (agent.body.sentRotation.xRot >= DOWN_PITCH_READY) {
                agent.body.useItem(InteractionHand.MAIN_HAND)
            }
            waitTicks(1)
        }
    }

    private fun aimAndBreakBlock(agent: Agent, pos: BlockPos) {
        val player = agent.body.player
        val point = agent.seenPoint(pos, null) ?: Vec3.atCenterOf(pos)
        agent.body.look(rotationToward(player.eyePosition, point), LookPurpose.AIM)
        val hit = agent.sentHit(pos, null) ?: return
        val started = activeBreakPos[agent] == pos
        val ok = if (started) {
            agent.navigator.continueDestroy(pos, hit.direction)
        } else {
            agent.navigator.startDestroy(pos, hit.direction)
        }
        if (ok) activeBreakPos[agent] = pos else activeBreakPos.remove(agent)
    }

    private fun bestWebBreakSlot(player: Player): Int {
        val inv = player.inventory
        val shears = inv.slotOf(ItemMatch.of(Items.SHEARS))
        if (shears >= 0) return shears
        return (0 until Inventory.INVENTORY_SIZE)
            .filter { inv.getItem(it).`is`(ItemTags.SWORDS) }
            .maxByOrNull { inv.getItem(it).getDestroySpeed(Blocks.COBWEB.defaultBlockState()) }
            ?: -1
    }

    private fun isHorizontallyEnclosed(level: Level, feet: BlockPos): Boolean {
        val roofBlocked = !isPassable(level, feet.above(2))
        for (dir in Direction.Plane.HORIZONTAL) {
            val sideFeet = feet.relative(dir)
            val sideHead = sideFeet.above()
            val canStepFlat = isPassable(level, sideFeet) && isPassable(level, sideHead)
            val canStepUp = !roofBlocked && isPassable(level, sideHead) && isPassable(level, sideHead.above())
            if (canStepFlat || canStepUp) return false
        }
        return true
    }

    private fun isObsidianWallPresent(level: Level, feet: BlockPos): Boolean =
        Direction.Plane.HORIZONTAL.any { dir ->
            val state = level.getBlockState(feet.relative(dir))
            val above = level.getBlockState(feet.relative(dir).above())
            state.`is`(Blocks.OBSIDIAN) || state.`is`(Blocks.BEDROCK) ||
                above.`is`(Blocks.OBSIDIAN) || above.`is`(Blocks.BEDROCK)
        }

    private fun pickWallBreakTarget(level: Level, feet: BlockPos): BlockPos? =
        Direction.Plane.HORIZONTAL
            .flatMap { dir -> listOf(feet.relative(dir).above(), feet.relative(dir)) }
            .filter { pos -> !isPassable(level, pos) && level.getBlockState(pos).getDestroySpeed(level, pos) >= 0f }
            .minByOrNull { pos -> level.getBlockState(pos).getDestroySpeed(level, pos) }

    private fun findDrySafeCell(level: Level, origin: BlockPos): BlockPos? =
        BlockPos.betweenClosed(origin.offset(-4, 0, -4), origin.offset(4, 1, 4))
            .asSequence()
            .filter { pos -> pos != origin && isDrySafeStandingCell(level, pos) }
            .minByOrNull { it.distSqr(origin) }
            ?.immutable()

    private fun isDrySafeStandingCell(level: Level, pos: BlockPos): Boolean {
        val below = pos.below()
        return !isLavaAt(level, pos) && !isLavaAt(level, pos.above()) && !isLavaAt(level, below) &&
            isPassable(level, pos) && isPassable(level, pos.above()) &&
            level.getBlockState(below).isFaceSturdy(level, below, Direction.UP)
    }

    private fun isLavaAt(level: Level, pos: BlockPos): Boolean =
        level.getFluidState(pos).type == Fluid.LAVA || level.getBlockState(pos).`is`(Blocks.LAVA)

    private fun isPassable(level: Level, pos: BlockPos): Boolean =
        level.getBlockState(pos).getCollisionShape(level, pos).isEmpty

    private fun rotationToward(from: Vec3, to: Vec3): ViewRotation {
        val dx = to.x - from.x
        val dy = to.y - from.y
        val dz = to.z - from.z
        val horiz = sqrt(dx * dx + dz * dz).coerceAtLeast(1.0E-6)
        return ViewRotation(
            Math.toDegrees(atan2(-dx, dz)).toFloat(),
            Math.toDegrees(-atan2(dy, horiz)).toFloat(),
        )
    }
}
