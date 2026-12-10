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
import net.ccbluex.agent.skills.itemId
import net.ccbluex.agent.world.entity.EquipmentSlot
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.entity.LivingEntity
import net.ccbluex.agent.world.entity.Player
import net.ccbluex.agent.world.item.Enchantment
import net.ccbluex.agent.world.item.Enchantments
import net.ccbluex.agent.world.item.ItemStack
import java.util.Locale

/**
 * How well someone is equipped, as far as it can be seen from outside: armor points and weapon damage by tier and
 * enchantment level, scaled down with missing health to compare two players.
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
         */
        fun own(player: Player): GearScore =
            GearScore(wornArmor(player), bestWeapon(player.inventory), healthOf(player))

        /**
         * [entity] by its worn armor and the weapon in its hand, or the best one [memory] saw it hold.
         */
        fun of(entity: LivingEntity, memory: WeaponMemory? = null): GearScore {
            val held = weaponScore(entity.mainHandItem).takeIf { it > 0.0 } ?: UNSEEN_WEAPON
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

        fun bestWeapon(inventory: Inventory): Double = CARRIED_SLOTS.maxOf { weaponScore(inventory.getItem(it)) }

        /**
         * About the damage of a hit with the item, sharpness, knockback and fire aspect included; 0 for non-weapons.
         *
         * @agent gemini-4-neon
         */
        fun weaponScore(stack: ItemStack): Double {
            if (stack.isEmpty) return 0.0
            val name = name(stack)
            val base = when {
                name.endsWith("_sword") -> tier(name, 4.0, 4.0, 5.0, 6.0, 7.0, 8.0)
                name.endsWith("_axe") -> tier(name, 3.5, 3.5, 4.5, 5.5, 6.5, 7.5)
                name.endsWith("_spear") -> tier(name, 3.5, 3.5, 4.5, 5.5, 6.5, 7.5)
                name == "mace" -> 6.0
                name == "trident" -> 7.0
                else -> return 0.0
            }
            val sharpness = level(stack, Enchantments.SHARPNESS)
            val sharpnessBonus = if (sharpness > 0) 0.5 + 0.5 * sharpness else 0.0
            val extra = level(stack, Enchantments.KNOCKBACK) * 0.5 + level(stack, FIRE_ASPECT) * 0.5
            return base + sharpnessBonus + extra
        }

        /**
         * Armor points of a piece with its protection; 0 for anything else.
         *
         * @agent gemini-4-neon
         */
        fun armorScore(stack: ItemStack): Double {
            val slot = armorSlot(stack) ?: return 0.0
            val name = name(stack)
            var points = armorPoints(slot, name)
            if (name.startsWith("netherite")) points += 0.5
            return points + level(stack, Enchantments.PROTECTION) * 0.5
        }

        private fun armorPoints(slot: EquipmentSlot, name: String): Double {
            if (name == "turtle_helmet") return 2.5
            if (name.startsWith("leather")) return leatherPoints(slot)
            return when {
                name.startsWith("netherite") || name.startsWith("diamond") -> when (slot) {
                    EquipmentSlot.HEAD, EquipmentSlot.FEET -> 3.0
                    EquipmentSlot.CHEST -> 8.0
                    else -> 6.0
                }
                name.startsWith("iron") -> when (slot) {
                    EquipmentSlot.HEAD, EquipmentSlot.FEET -> 2.0
                    EquipmentSlot.CHEST -> 6.0
                    else -> 5.0
                }
                name.startsWith("chainmail") -> when (slot) {
                    EquipmentSlot.HEAD -> 2.0
                    EquipmentSlot.CHEST -> 5.0
                    EquipmentSlot.LEGS -> 4.0
                    else -> 1.0
                }
                name.startsWith("golden") || name.startsWith("gold") -> when (slot) {
                    EquipmentSlot.HEAD -> 2.0
                    EquipmentSlot.CHEST -> 5.0
                    EquipmentSlot.LEGS -> 3.0
                    else -> 1.0
                }
                name.startsWith("copper") -> when (slot) {
                    EquipmentSlot.HEAD -> 2.0
                    EquipmentSlot.CHEST -> 4.0
                    EquipmentSlot.LEGS -> 3.0
                    else -> 1.0
                }
                else -> leatherPoints(slot)
            }
        }

        private fun leatherPoints(slot: EquipmentSlot): Double = when (slot) {
            EquipmentSlot.CHEST -> 3.0
            EquipmentSlot.LEGS -> 2.0
            else -> 1.0
        }

        /**
         * The armor slot the piece goes on; null for anything that is not head, chest, legs or feet armor.
         */
        fun armorSlot(stack: ItemStack): EquipmentSlot? {
            if (stack.isEmpty) return null
            val slot = stack.equipmentSlot ?: return null
            return slot.takeIf { it in ARMOR_SLOTS && name(stack).let(::isArmorName) }
        }

        /**
         * Whether [stack] beats what [inventory] holds: armor better than the worn and carried pieces of its slot,
         * or a weapon better than its best one.
         */
        fun isUpgrade(inventory: Inventory, stack: ItemStack): Boolean {
            val slot = armorSlot(stack)
            if (slot != null) {
                val worn = armorScore(inventory.getItem(wornIndex(slot)))
                val carried = CARRIED_SLOTS.maxOf { carriedSlot ->
                    val owned = inventory.getItem(carriedSlot)
                    if (armorSlot(owned) == slot) armorScore(owned) else 0.0
                }
                return armorScore(stack) > maxOf(worn, carried)
            }
            val weapon = weaponScore(stack)
            return weapon > 0.0 && weapon > bestWeapon(inventory)
        }

        /**
         * The inventory index [slot] is worn at.
         */
        fun wornIndex(slot: EquipmentSlot): Int = slot.getIndex(Inventory.INVENTORY_SIZE)

        private fun isArmorName(name: String) = name.endsWith("_helmet") ||
            name.endsWith("_chestplate") ||
            name.endsWith("_leggings") ||
            name.endsWith("_boots")

        private fun healthOf(entity: LivingEntity): Double {
            val health = entity.health
            return if (health > 0f) (health / entity.maxHealth).toDouble().coerceIn(0.0, 1.0) else 1.0
        }

        private fun name(stack: ItemStack) = stack.itemId

        private fun tier(
            name: String,
            wood: Double,
            gold: Double,
            stone: Double,
            iron: Double,
            diamond: Double,
            netherite: Double,
        ) = when {
            name.startsWith("netherite") -> netherite
            name.startsWith("diamond") -> diamond
            name.startsWith("iron") -> iron
            name.startsWith("stone") || name.startsWith("copper") -> stone
            name.startsWith("golden") || name.startsWith("gold") -> gold
            else -> wood
        }

        private fun level(stack: ItemStack, enchantment: Enchantment): Int = stack.getEnchantmentLevel(enchantment)
    }
}
