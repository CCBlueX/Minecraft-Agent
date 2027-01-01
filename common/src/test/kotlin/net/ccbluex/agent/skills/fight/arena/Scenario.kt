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

package net.ccbluex.agent.skills.fight.arena

import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.skills.SkillLevel
import net.ccbluex.agent.skills.fight.Kits
import net.ccbluex.agent.skills.fight.Rules
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items

/** @agent claude-opus-5-6 */
internal class Side(val name: String, val skillLevel: SkillLevel, val isScripted: Boolean = false) {
    override fun toString(): String = name
}

/** @agent claude-opus-5-6 */
internal enum class Armor(val pieces: List<Item>) {
    NONE(emptyList()),
    IRON(listOf(Items.IRON_HELMET, Items.IRON_CHESTPLATE, Items.IRON_LEGGINGS, Items.IRON_BOOTS)),
    NETHERITE(
        listOf(Items.NETHERITE_HELMET, Items.NETHERITE_CHESTPLATE, Items.NETHERITE_LEGGINGS, Items.NETHERITE_BOOTS),
    ),
}

/** @agent claude-opus-5-6 */
internal class Kit(
    private val items: () -> List<ItemStack>,
    val rules: Rules = Rules(),
    private val armor: Armor = Armor.IRON,
    val isHarmless: Boolean = false,
) {

    constructor(kit: Kits, armor: Armor = Armor.IRON, rules: Rules = kit.rules, isHarmless: Boolean = false) :
        this({ kit.items().map { it.toMinecraft() } }, rules, armor, isHarmless)

    val combat1_8: Boolean get() = rules.oldCombat

    fun equip(player: Player) {
        val stacks = items()
        val offhand = stacks.firstOrNull { it.`is`(Items.TOTEM_OF_UNDYING) }
            ?: stacks.firstOrNull { it.`is`(Items.SHIELD) }
        if (offhand != null) player.inventory.setItem(OFFHAND, offhand.split(1))
        stacks.filterNot(ItemStack::isEmpty).forEachIndexed(player.inventory::setItem)
        for ((slot, piece) in ARMOR_SLOTS.zip(armor.pieces)) player.setItemSlot(slot, ItemStack(piece))
    }

    private companion object {
        const val OFFHAND = 40
        val ARMOR_SLOTS = listOf(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET)
    }
}

/** @agent claude-opus-5-6 */
internal enum class Ground(private val apart: Double) {

    PLATFORM(7.0) {
        override fun build() = TestWorld().fill(-14, TOP, -14, 14, TOP, 14)
    },
    WALLED(7.0) {
        override fun build() = TestWorld().fill(-15, TOP, -15, 15, TOP + 5, 15)
            .fill(-14, FLOOR, -14, 14, TOP + 5, 14, TestWorld.AIR)
    },
    ISLAND(4.0) {
        override fun build() = TestWorld().fill(-7, TOP, -7, 7, TOP, 7)
    },
    BRIDGE(12.0) {
        override fun build() = TestWorld()
            .fill(-16, TOP, -4, -8, TOP, 4)
            .fill(8, TOP, -4, 16, TOP, 4)
            .fill(-7, TOP, -1, 7, TOP, 1)
    },
    RING(3.0) {
        override fun build() = TestWorld().apply {
            for (x in -6..6) for (z in -6..6) if (x * x + z * z <= 40) set(x, TOP, z, TestWorld.STONE)
        }
    };

    abstract fun build(): TestWorld

    fun start(ours: Boolean, aside: Double) =
        Vec3(if (ours) 0.5 - apart else 0.5 + apart, FLOOR.toDouble(), 0.5 + aside)

    companion object {
        const val FLOOR = 65
        const val TOP = FLOOR - 1
    }
}

/** @agent claude-opus-5-6 */
internal class Scenario(
    val name: String,
    val kit: Kit,
    val ground: Ground = Ground.PLATFORM,
    val theirs: Int = 1,
    val them: Side = NORMAL,
) {
    val us: Side = HARD
    val ours: Int = 1

    companion object {
        private val HARD = Side("hard", SkillLevel.HARD)
        private val NORMAL = Side("normal", SkillLevel.NORMAL, isScripted = true)
        private val EASY = Side("easy", SkillLevel.EASY, isScripted = true)

        private val SWORD = Kit(Kits.SWORD)
        private val SUMO =
            Kit(Kits.SUMO, Armor.NONE, Kits.SUMO.rules.copy(ringCentre = Vec3.ZERO), isHarmless = true)
        private val ANCHOR = Kit(
            {
                List(3) { ItemStack(Items.TOTEM_OF_UNDYING) } + listOf(
                    ItemStack(Items.NETHERITE_SWORD), ItemStack(Items.RESPAWN_ANCHOR, 64),
                    ItemStack(Items.GLOWSTONE, 64), ItemStack(Items.GOLDEN_APPLE, 64),
                )
            },
            Rules(blastWeight = 1.0), Armor.NETHERITE,
        )
        private val BLOCKS = Kit(
            {
                listOf(
                    ItemStack(Items.IRON_SWORD), ItemStack(Items.OAK_PLANKS, 64), ItemStack(Items.GOLDEN_APPLE, 3),
                    ItemStack(Items.ENDER_PEARL, 1),
                )
            },
        )

        val ALL: List<Scenario> = listOf(
            Scenario("fighter_1v1", Kit(Kits.FIGHTER)),
            Scenario("sword_1v1", SWORD),
            Scenario("axe_1v1", Kit(Kits.AXE)),
            Scenario("mace_1v1", Kit(Kits.MACE, Armor.NETHERITE)),
            Scenario("crystal_1v1", Kit(Kits.CRYSTAL, Armor.NETHERITE)),
            Scenario("anchor_1v1", ANCHOR),
            Scenario("diamond_smp_1v1", Kit(Kits.DIAMOND_SMP)),
            Scenario("uhc_1v1", Kit(Kits.UHC)),
            Scenario("pot_1v1", Kit(Kits.POT)),
            Scenario("soup_1v1", Kit(Kits.SOUP)),
            Scenario("classic_1v1", Kit(Kits.CLASSIC)),
            Scenario("sumo_1v1", SUMO, Ground.RING),
            Scenario("bridge_1v1", BLOCKS, Ground.BRIDGE),
            Scenario("sword_1v2_easy", SWORD, theirs = 2, them = EASY),
            Scenario("sword_1v2", SWORD, theirs = 2),
            Scenario("sword_1v3_easy", SWORD, theirs = 3, them = EASY),
            Scenario("sword_1v3", SWORD, theirs = 3),
            Scenario("sword_1v2_walled", SWORD, Ground.WALLED, theirs = 2),
            Scenario("sword_1v3_walled", SWORD, Ground.WALLED, theirs = 3),
            Scenario("axe_1v2", Kit(Kits.AXE), theirs = 2),
            Scenario("soup_1v2", Kit(Kits.SOUP), theirs = 2),
            Scenario("sumo_1v2_easy", SUMO, Ground.RING, theirs = 2, them = EASY),
            Scenario("blocks_1v2_island", BLOCKS, Ground.ISLAND, theirs = 2),
        )
    }
}
