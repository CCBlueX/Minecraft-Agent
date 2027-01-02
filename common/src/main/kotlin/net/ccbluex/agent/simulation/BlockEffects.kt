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

package net.ccbluex.agent.simulation

import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet
import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.world.TagKey
import net.ccbluex.agent.world.block.Block
import net.ccbluex.agent.world.block.BlockKind
import net.ccbluex.agent.world.block.BlockState
import net.ccbluex.agent.world.block.BlockStateProperties
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.entity.Entity.Companion.DELTA_AFFECTED_BY_BLOCKS_BELOW_0_2
import net.ccbluex.agent.world.entity.Entity.Companion.DELTA_AFFECTED_BY_BLOCKS_BELOW_0_5
import kotlin.math.abs
import kotlin.math.sqrt

private const val SLIME_STEP_MOTION = 0.1
private const val SLIME_STEP_BASE = 0.4
private const val SLIME_STEP_FACTOR = 0.2
internal const val CLIMB_MAX_SPEED: Double = 0.15f.toDouble()
internal const val CLIMB_UP_SPEED: Double = 0.2

private val SCAFFOLDING: Block = Block.of("scaffolding")
private val CLIMBABLE_TAG: TagKey<Block> = TagKey.of("climbable")
private val CLIMBABLE_BLOCKS = ReferenceOpenHashSet<Block>(
    listOf(
        Blocks.LADDER,
        Blocks.VINE,
        Blocks.WEEPING_VINES,
        Blocks.WEEPING_VINES_PLANT,
        Blocks.TWISTING_VINES,
        Blocks.TWISTING_VINES_PLANT,
        Blocks.CAVE_VINES,
        Blocks.CAVE_VINES_PLANT,
        SCAFFOLDING,
    ),
)

/**
 * Whether [block] is directly climbable, either by vanilla block id or the climbable tag.
 *
 * @agent gemini-4-neon
 */
internal fun isClimbableBlock(block: Block): Boolean = block in CLIMBABLE_BLOCKS || block.`is`(CLIMBABLE_TAG)

/**
 * LivingEntity.onClimbable: whether the player's block position is climbable or an open trapdoor above a matching
 * ladder.
 *
 * @agent gemini-4-neon
 */
internal fun PlayerMotion.onClimbable(): Boolean {
    val bx = Mth.floor(x)
    val by = Mth.floor(y)
    val bz = Mth.floor(z)
    val state = terrain.state(bx, by, bz)
    if (isClimbableBlock(state.block)) return true
    return state.`is`(BlockKind.TRAPDOOR) && isTrapdoorLadder(bx, by, bz, state)
}

/**
 * Whether [state] at [x] [y] [z] is an open trapdoor facing the same way as a ladder directly below it.
 *
 * @agent gemini-4-neon
 */
private fun PlayerMotion.isTrapdoorLadder(x: Int, y: Int, z: Int, state: BlockState): Boolean {
    if (state.getOptionalValue(BlockStateProperties.OPEN) != true) return false
    val below = terrain.state(x, y - 1, z)
    return below.`is`(BlockKind.LADDER) &&
        below.getOptionalValue(BlockStateProperties.HORIZONTAL_FACING) ==
        state.getOptionalValue(BlockStateProperties.HORIZONTAL_FACING)
}

/**
 * LivingEntity.handleOnClimbable: clamps velocity and resets fall distance when inside a climbable block.
 *
 * @agent gemini-4-neon
 */
internal fun PlayerMotion.handleOnClimbable(around: Surroundings = surroundings()) {
    if (isPlainIn(around) || !onClimbable()) return
    peakY = y
    deltaX = deltaX.coerceIn(-CLIMB_MAX_SPEED, CLIMB_MAX_SPEED)
    deltaZ = deltaZ.coerceIn(-CLIMB_MAX_SPEED, CLIMB_MAX_SPEED)
    if (deltaY < -CLIMB_MAX_SPEED) deltaY = -CLIMB_MAX_SPEED
    if (deltaY < 0.0 && sneaking && terrain.state(Mth.floor(x), Mth.floor(y), Mth.floor(z)).block !== SCAFFOLDING) {
        deltaY = 0.0
    }
}

/**
 * Checks whether a fast movement segment passed through a climbable block that resets fall distance, matching
 * Entity.move's FALLDAMAGE_RESETTING ray check.
 *
 * @agent gemini-4-neon
 */
internal fun PlayerMotion.passedClimbable(dx: Double, dy: Double, dz: Double): Boolean {
    val distSqr = dx * dx + dy * dy + dz * dz
    if (distSqr < 1.0) return false
    val dist = sqrt(distSqr)
    val limit = minOf(dist, 8.0)
    val steps = Mth.ceil(limit * 4.0)
    val stepX = dx / dist * (limit / steps)
    val stepY = dy / dist * (limit / steps)
    val stepZ = dz / dist * (limit / steps)
    var px = x
    var py = y
    var pz = z
    for (s in 0..steps) {
        val bx = Mth.floor(px)
        val by = Mth.floor(py)
        val bz = Mth.floor(pz)
        val state = terrain.state(bx, by, bz)
        if (isClimbableBlock(state.block)) return true
        px += stepX
        py += stepY
        pz += stepZ
    }
    return false
}

/**
 * Block.fallOn: the part of a fall onto the block landed on that hurts; none onto slime unless sneaking.
 *
 * From LiquidBounce: [PlayerMotion.kt](https://github.com/CCBlueX/LiquidBounce/blob/fcbd131fe5a86aa31cb999a75abf563b4c35bf7e/src/main/kotlin/net/ccbluex/liquidbounce/utils/entity/PlayerMotion.kt#L395-L398)
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal fun PlayerMotion.fallScale(around: Surroundings = surroundings()): Double {
    if (isPlainIn(around)) {
        return 1.0
    }
    val block = onPosLegacy()
    return if (block.`is`(BlockKind.SLIME) && !sneaking) 0.0 else 1.0 - block.fallDistanceReduction
}

/**
 * Vertical motion after hitting a floor or ceiling: none, or the rebound of a bouncy floor unless sneaking.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal fun PlayerMotion.bounce(moved: Double, around: Surroundings = surroundings()): Double {
    val gravity = traits.effectiveGravity(deltaY)
    val restitution = when {
        sneaking || onGround && -deltaY <= gravity -> 0.0
        !onGround || isPlainIn(around) -> traits.bounciness
        else -> maxOf(traits.bounciness, onPosLegacy().bounceRestitution.toDouble())
    }
    if (restitution <= 0.0) {
        return 0.0
    }

    val portion = moved / deltaY
    val compensation = portion * gravity
    val drag = Mth.lerp(portion, 1.0, traits.verticalDrag.toDouble())
    return (compensation - deltaY) * drag * restitution
}

/**
 * The motion along one axis after hitting a wall at [speed].
 *
 * @agent claude-opus-5-6
 */
internal fun PlayerMotion.rebound(speed: Double): Double =
    if (sneaking || traits.bounciness == 0.0) 0.0 else speed * -traits.bounciness

/**
 * Whether stepping on the current support block deals magma floor damage, matching MagmaBlock.stepOn.
 *
 * @agent gemini-4-neon
 */
internal fun PlayerMotion.isHurtByMagma(): Boolean =
    onGround && !sneaking && !isAmongPlain && onPosLegacy() === Blocks.MAGMA_BLOCK

/**
 * Whether the player currently stands on or is descending onto a magma block where sneaking avoids damage.
 *
 * @agent gemini-4-neon
 */
internal fun PlayerMotion.isOverMagma(): Boolean {
    if (onGround) return !isAmongPlain && onPosLegacy() === Blocks.MAGMA_BLOCK
    if (deltaY > 0.0) return false
    val nextY = Mth.floor(y + deltaY - DELTA_AFFECTED_BY_BLOCKS_BELOW_0_2)
    return terrain.state(Mth.floor(x), nextY, Mth.floor(z)).block === Blocks.MAGMA_BLOCK
}

/**
 * SlimeBlock.stepOn, which Entity.applyEffectsFromBlocks runs after the whole move.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal fun PlayerMotion.stepOn(around: Surroundings = surroundings()) {
    if (!sneaking && !isPlainIn(around) && onPosLegacy().`is`(BlockKind.SLIME) && abs(deltaY) < SLIME_STEP_MOTION) {
        val scale = SLIME_STEP_BASE + abs(deltaY) * SLIME_STEP_FACTOR
        deltaX *= scale
        deltaZ *= scale
    }
}

/**
 * Entity.getOnPosLegacy: the block a landing falls on and the feet step on.
 *
 * From LiquidBounce: [PlayerMotion.kt](https://github.com/CCBlueX/LiquidBounce/blob/fcbd131fe5a86aa31cb999a75abf563b4c35bf7e/src/main/kotlin/net/ccbluex/liquidbounce/utils/entity/PlayerMotion.kt#L401-L412)
 *
 * @agent claude-opus-5-5
 */
internal fun PlayerMotion.onPosLegacy(): Block {
    val below = Mth.floor(y - DELTA_AFFECTED_BY_BLOCKS_BELOW_0_2)
    if (!hasSupport) {
        return terrain.state(Mth.floor(x), below, Mth.floor(z)).block
    }

    val support = terrain.state(supportX, supportY, supportZ).block
    if (support.`is`(BlockKind.FENCE) || support.`is`(BlockKind.WALL) || support.`is`(BlockKind.FENCE_GATE)) {
        return support
    }
    return terrain.state(supportX, below, supportZ).block
}

/**
 * Entity.getBlockPosBelowThatAffectsMyMovement
 *
 * From LiquidBounce: [PlayerMotion.kt](https://github.com/CCBlueX/LiquidBounce/blob/fcbd131fe5a86aa31cb999a75abf563b4c35bf7e/src/main/kotlin/net/ccbluex/liquidbounce/utils/entity/PlayerMotion.kt#L415-L426)
 *
 * @agent claude-opus-5-5
 */
internal fun PlayerMotion.movementBlock(): Block {
    val below = Mth.floor(y - DELTA_AFFECTED_BY_BLOCKS_BELOW_0_5)
    if (!hasSupport) {
        return terrain.state(Mth.floor(x), below, Mth.floor(z)).block
    }

    val support = terrain.state(supportX, supportY, supportZ).block
    if (support.`is`(BlockKind.WALL) || support.`is`(BlockKind.FENCE_GATE)) {
        return support
    }
    return terrain.state(supportX, below, supportZ).block
}

/**
 * From LiquidBounce: [PlayerMotion.kt](https://github.com/CCBlueX/LiquidBounce/blob/fcbd131fe5a86aa31cb999a75abf563b4c35bf7e/src/main/kotlin/net/ccbluex/liquidbounce/utils/entity/PlayerMotion.kt#L428-L431)
 *
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
internal fun PlayerMotion.jumpFactor(around: Surroundings = surroundings()): Float {
    if (isPlainIn(around)) {
        return 1f
    }
    val here = terrain.state(Mth.floor(x), Mth.floor(y), Mth.floor(z)).block.jumpFactor
    return if (here == 1f) movementBlock().jumpFactor else here
}

/**
 * From LiquidBounce: [PlayerMotion.kt](https://github.com/CCBlueX/LiquidBounce/blob/fcbd131fe5a86aa31cb999a75abf563b4c35bf7e/src/main/kotlin/net/ccbluex/liquidbounce/utils/entity/PlayerMotion.kt#L433-L440)
 *
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 * @agent gemini-4-neon
 */
internal fun PlayerMotion.speedFactor(around: Surroundings = surroundings()): Double {
    if (isPlainIn(around)) {
        return 1.0
    }
    val here = terrain.state(Mth.floor(x), Mth.floor(y), Mth.floor(z))
    val factor = here.block.speedFactor
    if (factor != 1f || !here.fluidState.isEmpty) {
        return Mth.lerp(traits.movementEfficiency, factor, 1f).toDouble()
    }
    return Mth.lerp(traits.movementEfficiency, movementBlock().speedFactor, 1f).toDouble()
}
