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

import net.ccbluex.agent.world.entity.EquipmentSlot
import net.ccbluex.agent.world.entity.Player

private val ARMOR = listOf(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET)

private fun armorColor(player: Player): Int? = ARMOR.firstNotNullOfOrNull { player.getItemBySlot(it).dyedColor }

/**
 * Who fights on the same side, as the host knows it.
 *
 * @agent claude-opus-5-6
 */
public fun interface Teams {

    public fun areAllies(first: Player, second: Player): Boolean

    public companion object {
        /**
         * Goes by the colour of the topmost dyed armour, which team games dye in the colour of the team.
         *
         * From LiquidBounce: [AutoBowMotionMetrics.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowMotionMetrics.kt#L136-L141)
         */
        @JvmField
        public val BY_ARMOR_COLOR: Teams = Teams { first, second ->
            val color = armorColor(first)
            color != null && color == armorColor(second)
        }
    }
}
