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

package net.ccbluex.agent.skills.gear

import net.ccbluex.agent.skills.CARRIED_SLOTS
import net.ccbluex.agent.skills.isWeapon
import net.ccbluex.agent.world.entity.Attributes
import net.ccbluex.agent.world.entity.EquipmentSlot
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.entity.LivingEntity
import net.ccbluex.agent.world.entity.Player
import net.ccbluex.agent.world.entity.baseAttackSpeed
import net.ccbluex.agent.world.item.Enchantment
import net.ccbluex.agent.world.item.Enchantments
import net.ccbluex.agent.world.item.ItemStack
import net.ccbluex.agent.world.item.Items
import java.util.Locale

/**
 * How well someone is equipped, as far as it can be seen from outside: armor points and weapon damage,
 * scaled down with missing health to compare two players.
 *
 * From LiquidBounce: [Gear.kt](https://github.com/CCBlueX/LiquidBounce/blob/e603d93ac11c603588968fa504b27a5393341104/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/player/gamebot/Gear.kt#L43-L86)
 *
 * @property armor armor points of the worn pieces with their protection
 * @property weapon about the damage of a hit with the weapon, sharpness included
 * @property health 0 to 1; 1 where it is unknown
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal class GearScore(val armor: Double, val weapon: Double, val health: Double) {

    val equipment = armor + weapon * WEAPON_WEIGHT

    /**
     * [equipment] scaled down with missing health.
     */
    val score = equipment * (HEALTH_FLOOR + (1.0 - HEALTH_FLOOR) * health)

    /**
     * 1 with nothing, down to 0 once [equipment] reaches [GOOD].
     */
    val weakness = (1.0 - equipment / GOOD).coerceIn(0.0, 1.0)

    override fun toString() = "%.1f[a%.1f w%.1f hp%.0f%%]".format(Locale.ROOT, score, armor, weapon, health * 100)

    companion object {

        /**
         * Full iron armor and an iron sword.
         */
        const val GOOD = 24.0

        /**
         * What an empty or non-weapon hand of someone else counts as: they keep their sword elsewhere while building.
         */
        const val UNSEEN_WEAPON = 5.0

        private const val WEAPON_WEIGHT = 1.5
        private const val HEALTH_FLOOR = 0.5
        private val FIRE_ASPECT = Enchantment.of("fire_aspect")

        val ARMOR_SLOTS = arrayOf(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET)

        /**
         * The player with the best weapon anywhere in its inventory.
         *
         * @agent claude-opus-5-6
         */
        fun own(player: Player): GearScore =
            GearScore(wornArmor(player), bestWeapon(player.inventory, player.baseAttackSpeed), healthOf(player))

        /**
         * [entity] by its worn armor and the weapon in its hand, or the best one [memory] saw it hold.
         *
         * @agent claude-opus-5-6
         */
        fun of(entity: LivingEntity, memory: WeaponMemory? = null): GearScore {
            val held = weaponScore(entity.mainHandItem, entity.baseAttackSpeed).takeIf { it > 0.0 } ?: UNSEEN_WEAPON
            val weapon = maxOf(held, memory?.best(entity.uuid) ?: 0.0)
            return GearScore(wornArmor(entity), weapon, healthOf(entity))
        }

        fun wornArmor(entity: LivingEntity): Double = ARMOR_SLOTS.sumOf { armorScore(entity.getItemBySlot(it)) }

        /**
         * Whether [player] carries a piece of armor that beats the one worn in its slot.
         */
        fun hasArmorToWear(player: Player): Boolean = CARRIED_SLOTS.any { slot ->
            val stack = player.inventory.getItem(slot)
            val armorSlot = armorSlot(stack)
            armorSlot != null && armorScore(stack) > armorScore(player.getItemBySlot(armorSlot))
        }

        /** @agent claude-opus-5-6 */
        fun bestWeapon(inventory: Inventory, attackSpeed: Double = Attributes.DEFAULT_ATTACK_SPEED): Double =
            CARRIED_SLOTS.maxOf { weaponScore(inventory.getItem(it), attackSpeed) }

        /**
         * About the damage of a hit with the item at the pace of a sword, its enchantments included, for who attacks
         * [attackSpeed] times a second with a bare hand; 0 for non-weapons.
         *
         * @agent gemini-4-neon
         * @agent claude-opus-5-6
         */
        fun weaponScore(stack: ItemStack, attackSpeed: Double = Attributes.DEFAULT_ATTACK_SPEED): Double {
            if (!stack.isWeapon) return 0.0
            val pace = if (stack.`is`(Items.MACE)) 1.0 else minOf(1.0, stack.attackSpeed(attackSpeed) / (4.0 - 2.4f))
            val extra = level(stack, Enchantments.KNOCKBACK) * 0.5 + level(stack, FIRE_ASPECT) * 0.5
            return stack.attackDamage * pace + extra
        }

        /**
         * Armor points of a piece with its toughness and protection; 0 for anything else.
         *
         * @agent gemini-4-neon
         * @agent claude-opus-5-6
         */
        fun armorScore(stack: ItemStack): Double {
            val slot = armorSlot(stack) ?: return 0.0
            return stack.computeAttribute(Attributes.ARMOR, 0.0, slot) +
                stack.computeAttribute(Attributes.ARMOR_TOUGHNESS, 0.0, slot) * 0.2 +
                level(stack, Enchantments.PROTECTION) * 0.5
        }

        /**
         * The slot the piece is worn in; null for anything that protects nobody from head to feet.
         *
         * @agent claude-opus-5-6
         */
        fun armorSlot(stack: ItemStack): EquipmentSlot? = stack.equipmentSlot?.takeIf { slot ->
            slot in ARMOR_SLOTS && stack.computeAttribute(Attributes.ARMOR, 0.0, slot) > 0.0
        }

        /**
         * Whether [stack] beats what [inventory] holds: armor better than the worn and carried pieces of its slot,
         * or a weapon better than its best one.
         *
         * @agent claude-opus-5-6
         */
        fun isUpgrade(
            inventory: Inventory,
            stack: ItemStack,
            attackSpeed: Double = Attributes.DEFAULT_ATTACK_SPEED,
        ): Boolean {
            val slot = armorSlot(stack)
            if (slot != null) {
                val worn = armorScore(inventory.getItem(wornIndex(slot)))
                val carried = CARRIED_SLOTS.maxOf { carriedSlot ->
                    val owned = inventory.getItem(carriedSlot)
                    if (armorSlot(owned) == slot) armorScore(owned) else 0.0
                }
                return armorScore(stack) > maxOf(worn, carried)
            }
            val weapon = weaponScore(stack, attackSpeed)
            return weapon > 0.0 && weapon > bestWeapon(inventory, attackSpeed)
        }

        /**
         * The inventory index [slot] is worn at.
         */
        fun wornIndex(slot: EquipmentSlot): Int = slot.getIndex(Inventory.INVENTORY_SIZE)

        private fun healthOf(entity: LivingEntity): Double {
            val health = entity.health
            return if (health > 0f) (health / entity.maxHealth).toDouble().coerceIn(0.0, 1.0) else 1.0
        }

        private fun level(stack: ItemStack, enchantment: Enchantment): Int = stack.getEnchantmentLevel(enchantment)
    }
}
