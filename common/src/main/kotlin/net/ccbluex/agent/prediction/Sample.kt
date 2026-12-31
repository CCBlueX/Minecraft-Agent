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

package net.ccbluex.agent.prediction

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.world.block.BlockTags
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.entity.EquipmentSlot
import net.ccbluex.agent.world.entity.Player

/**
 * A player in one tick, as the server last sent it.
 *
 * From LiquidBounce: [AutoBowMotionHistory.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowMotionHistory.kt#L41-L65)
 */
internal class Sample(
    val tick: Int,
    val pos: Vec3,
    val yRot: Float,
    val xRot: Float,
    private val flags: Int,
    val hurtTime: Int = 0,
    val armorColor: Int? = null,
) {
    val onGround: Boolean get() = flags and ON_GROUND != 0
    val isSneaking: Boolean get() = flags and SNEAKING != 0
    val isSprinting: Boolean get() = flags and SPRINTING != 0
    val isUsingItem: Boolean get() = flags and USING_ITEM != 0
    val isHoldingBlock: Boolean get() = flags and HOLDING_BLOCK != 0

    /**
     * In a fluid, on a ladder or in a cobweb, where it neither runs nor falls as elsewhere.
     */
    val isSlowed: Boolean get() = flags and SLOWED != 0

    companion object {
        const val ON_GROUND = 1
        const val SNEAKING = 2
        const val SPRINTING = 4
        const val USING_ITEM = 8
        const val HOLDING_BLOCK = 16
        const val SLOWED = 32

        /**
         * From LiquidBounce: [AutoBowMotionHistory.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowMotionHistory.kt#L255-L278)
         */
        fun of(player: Player, tick: Int): Sample {
            val pos = player.serverPosition
            val rotation = player.serverRotation
            return Sample(
                tick = tick,
                pos = pos,
                yRot = Mth.wrapDegrees(rotation.yRot),
                xRot = rotation.xRot,
                flags = flags(player, pos),
                hurtTime = player.hurtTime,
                armorColor = armorColor(player),
            )
        }

        /**
         * From LiquidBounce: [AutoBowMotionHistory.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowMotionHistory.kt#L280-L293)
         */
        private fun flags(player: Player, pos: Vec3): Int {
            val feet = player.level().getBlockState(BlockPos.containing(pos))
            val isSlowed = player.isInWater || !feet.fluidState.isEmpty ||
                feet.`is`(BlockTags.CLIMBABLE) || feet.`is`(Blocks.COBWEB)
            val isHoldingBlock = player.mainHandItem.item.block != null || player.offhandItem.item.block != null
            var flags = 0
            if (player.onGround()) flags = flags or ON_GROUND
            if (player.isShiftKeyDown) flags = flags or SNEAKING
            if (player.isSprinting) flags = flags or SPRINTING
            if (player.isUsingItem) flags = flags or USING_ITEM
            if (isHoldingBlock) flags = flags or HOLDING_BLOCK
            if (isSlowed) flags = flags or SLOWED
            return flags
        }

        /**
         * The colour of the topmost dyed armour, which team games dye in the colour of the team.
         *
         * From LiquidBounce: [AutoBowMotionMetrics.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowMotionMetrics.kt#L136-L141)
         */
        private fun armorColor(player: Player): Int? =
            ARMOR.firstNotNullOfOrNull { player.getItemBySlot(it).dyedColor }

        private val ARMOR = listOf(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET)
    }
}
