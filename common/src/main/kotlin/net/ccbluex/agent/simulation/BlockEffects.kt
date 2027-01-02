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

import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.world.block.Block
import net.ccbluex.agent.world.block.BlockKind
import net.ccbluex.agent.world.entity.Entity.Companion.DELTA_AFFECTED_BY_BLOCKS_BELOW_0_2
import net.ccbluex.agent.world.entity.Entity.Companion.DELTA_AFFECTED_BY_BLOCKS_BELOW_0_5
import net.ccbluex.agent.world.entity.LivingEntity.Companion.BASE_VERTICAL_AIR_DRAG
import net.ccbluex.agent.world.entity.LivingEntity.Companion.DEFAULT_BASE_GRAVITY
import kotlin.math.abs

private const val SLIME_STEP_MOTION = 0.1
private const val SLIME_STEP_BASE = 0.4
private const val SLIME_STEP_FACTOR = 0.2

/**
 * Block.fallOn: the part of a fall onto the block landed on that hurts; none onto slime unless sneaking.
 *
 * From LiquidBounce: [PlayerMotion.kt](https://github.com/CCBlueX/LiquidBounce/blob/fcbd131fe5a86aa31cb999a75abf563b4c35bf7e/src/main/kotlin/net/ccbluex/liquidbounce/utils/entity/PlayerMotion.kt#L395-L398)
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal fun PlayerMotion.fallScale(): Double {
    if (isAmongPlain) {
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
internal fun PlayerMotion.bounce(moved: Double): Double {
    if (!onGround || sneaking || isAmongPlain) {
        return 0.0
    }

    val restitution = onPosLegacy().bounceRestitution.toDouble()
    if (-deltaY <= DEFAULT_BASE_GRAVITY || restitution <= 0.0) {
        return 0.0
    }

    val portion = moved / deltaY
    val compensation = portion * DEFAULT_BASE_GRAVITY
    val drag = Mth.lerp(portion, 1.0, BASE_VERTICAL_AIR_DRAG.toDouble())
    return (compensation - deltaY) * drag * restitution
}

/**
 * SlimeBlock.stepOn, which Entity.applyEffectsFromBlocks runs after the whole move.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal fun PlayerMotion.stepOn() {
    if (!sneaking && !isAmongPlain && onPosLegacy().`is`(BlockKind.SLIME) && abs(deltaY) < SLIME_STEP_MOTION) {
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
internal fun PlayerMotion.jumpFactor(): Float {
    if (isAmongPlain) {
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
 */
internal fun PlayerMotion.speedFactor(): Double {
    if (isAmongPlain) {
        return 1.0
    }
    val here = terrain.state(Mth.floor(x), Mth.floor(y), Mth.floor(z))
    val factor = here.block.speedFactor
    if (factor != 1f || !here.fluidState.isEmpty) {
        return factor.toDouble()
    }
    return movementBlock().speedFactor.toDouble()
}
