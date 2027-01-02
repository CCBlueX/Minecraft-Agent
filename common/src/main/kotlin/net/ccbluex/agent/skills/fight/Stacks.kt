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

package net.ccbluex.agent.skills.fight

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.skills.isWeapon
import net.ccbluex.agent.world.EmptyBlockGetter
import net.ccbluex.agent.world.block.BlockKind
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.entity.Attributes
import net.ccbluex.agent.world.entity.MobEffect
import net.ccbluex.agent.world.item.Enchantment
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.ItemStack
import net.ccbluex.agent.world.item.ItemTags
import net.ccbluex.agent.world.item.Items


/**
 * Blocks that are no use for building: blasts, light and what a skill places on purpose.
 */
private val NOT_FOR_BUILDING = setOf(Blocks.OBSIDIAN, Blocks.RESPAWN_ANCHOR, Blocks.GLOWSTONE, Blocks.TNT)

internal val ItemStack.isSword: Boolean get() = `is`(ItemTags.SWORDS)
internal val ItemStack.isAxe: Boolean get() = `is`(ItemTags.AXES)

/**
 * Whether it stabs, and charges when held out.
 *
 * @agent claude-opus-5-6
 */
internal val ItemStack.isSpear: Boolean get() = isKinetic && isPiercing

/**
 * Whether it hits harder than a bare hand without stabbing, being a mace or a tool for something else.
 *
 * @agent claude-opus-5-6
 */
internal val ItemStack.isBlade: Boolean get() = isWeapon && !isPiercing && !`is`(Items.MACE)

/**
 * A full block without gravity to bridge, wall and pillar with.
 */
internal val ItemStack.isBuildingBlock: Boolean
    get() {
        val block = item.block ?: return false
        if (block.`is`(BlockKind.FALLING) || block in NOT_FOR_BUILDING) return false
        return block.defaultBlockState().isCollisionShapeFullBlock(EmptyBlockGetter, BlockPos.ZERO)
    }

internal fun ItemStack.isOf(item: Item): Boolean = !isEmpty && `is`(item)

internal fun ItemStack.enchantLevel(enchantment: Enchantment): Int = getEnchantmentLevel(enchantment)

/**
 * Whether the splash potion carries [effect].
 */
internal fun ItemStack.splashes(effect: MobEffect): Boolean {
    if (!`is`(Items.SPLASH_POTION)) return false
    return potionEffects?.any { it.effect == effect } == true
}

/**
 * Which weapon the fight holds between skills: 3 for a sword, a spear and what else hits hard, 2 for an axe or mace,
 * 1 for a tool, 0 for what hits no harder than a bare hand.
 *
 * @agent claude-opus-5-6
 */
internal val ItemStack.weaponRank: Int
    get() = when {
        attackDamage <= 0f -> 0
        !isWeapon -> 1
        isAxe || `is`(Items.MACE) -> 2
        else -> 3
    }

/**
 * Damage per second of charged hits with this item under 1.9 rules for who attacks [attackSpeed] times a second with
 * a bare hand: a wooden sword's 6.4 loses to a stone axe's 7.2, a diamond sword's 11.2 beats a diamond axe's 9.
 *
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
internal fun ItemStack.damagePerSecond(attackSpeed: Double = Attributes.DEFAULT_ATTACK_SPEED): Double =
    attackDamage * attackSpeed(attackSpeed)
