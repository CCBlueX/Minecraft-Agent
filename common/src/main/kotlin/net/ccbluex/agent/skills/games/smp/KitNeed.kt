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

import net.ccbluex.agent.skills.ItemMatch
import net.ccbluex.agent.skills.count
import net.ccbluex.agent.skills.eat.Eat
import net.ccbluex.agent.skills.isGoldenApple
import net.ccbluex.agent.world.entity.EquipmentSlot
import net.ccbluex.agent.world.entity.Player
import net.ccbluex.agent.world.item.ItemStack
import net.ccbluex.agent.world.item.Items

/**
 * What a combat kit consists of, in the order it is restored.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal enum class KitNeed(
    private val armorSlot: EquipmentSlot?,
    private val minimum: (KitOptions) -> Int,
    private val item: ItemMatch,
) {
    HELMET(EquipmentSlot.HEAD),
    CHESTPLATE(EquipmentSlot.CHEST),
    LEGGINGS(EquipmentSlot.LEGS),
    BOOTS(EquipmentSlot.FEET),
    TOTEMS({ it.minTotems }, ItemMatch.of(Items.TOTEM_OF_UNDYING)),
    GOLDEN_APPLES({ it.minGoldenApples }, ItemMatch { it.isGoldenApple }),
    ENDER_PEARLS({ it.minEnderPearls }, ItemMatch.of(Items.ENDER_PEARL)),
    FIREWORK_ROCKETS({ it.minFireworkRockets }, ItemMatch.of(Items.FIREWORK_ROCKET)),
    OBSIDIAN({ it.minObsidian }, ItemMatch.of(Items.OBSIDIAN)),
    FOOD({ it.minFood }, ItemMatch { Eat.isFood(it) }),
    ;

    constructor(armorSlot: EquipmentSlot) : this(armorSlot, { 1 }, ItemMatch { false })

    constructor(minimum: (KitOptions) -> Int, item: ItemMatch) : this(null, minimum, item)

    fun matches(stack: ItemStack, kit: KitOptions): Boolean =
        if (armorSlot == null) item.matches(stack) else stack.isHealthyArmor(armorSlot, kit.minArmorDurabilityRatio)

    fun missing(player: Player, kit: KitOptions): Int {
        if (armorSlot == null) return minimum(kit) - player.inventory.count(item)
        val worn = player.getItemBySlot(armorSlot)
        val isFine = if (worn.isEmpty) !kit.requireFullArmor else matches(worn, kit)
        return if (isFine) 0 else 1
    }
}

/**
 * What [player] lacks of this kit, and how many of each.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal fun KitOptions.missing(player: Player): Map<KitNeed, Int> =
    KitNeed.entries.associateWith { it.missing(player, this) }.filterValues { it > 0 }

/**
 * @agent claude-opus-5-6
 */
internal fun Session.missingKit(): Map<KitNeed, Int> = options.kit?.missing(agent.body.player).orEmpty()

/**
 * Whether nothing of the kit is missing; true as well when no kit is kept.
 *
 * @agent claude-opus-5-6
 */
internal fun Session.isCombatReady(): Boolean = missingKit().isEmpty()
