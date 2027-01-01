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

import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.world.ContainerMenu
import net.ccbluex.agent.world.Mechanics
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Items
import net.minecraft.core.Holder
import net.minecraft.core.component.DataComponents
import net.minecraft.world.item.alchemy.Potion
import net.minecraft.world.item.alchemy.Potions
import net.minecraft.world.item.ItemStack as McItemStack

/**
 * Simulated brewing stand with the game's fuel (one blaze powder for 20 brews, none in 1.8) and reagents.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal class MockSmpBrewing(server: MockSmpServer) : MockStation(server, size = 5, keepsItems = true) {

    private var fuelCharges = 0
    private var progress = 0

    private val isLegacy: Boolean get() = server.world.mechanics == Mechanics.V1_8
    override val slotCount: Int get() = if (isLegacy) 4 else 5

    override fun view(): ContainerMenu = View()

    fun tick() {
        if (!isLegacy && fuelCharges <= 0 && items[4].item.toAgent() == BLAZE_POWDER) {
            items[4].shrink(1)
            fuelCharges = 20
        }
        val reagent = items[3].item.toAgent()
        val hasFuel = isLegacy || fuelCharges > 0
        val isBrewing = hasFuel && !items[3].isEmpty && (0..2).any { brewed(items[it], reagent) != null }
        progress = if (isBrewing) progress + 1 else 0
        if (progress < BREW_TICKS) return
        progress = 0
        for (slot in 0..2) brewed(items[slot], reagent)?.let { items[slot] = it }
        items[3].shrink(1)
        if (!isLegacy) fuelCharges--
    }

    private fun brewed(bottle: McItemStack, reagent: Item): McItemStack? {
        val potion = bottle.get(DataComponents.POTION_CONTENTS)?.potion()?.orElse(null) ?: return null
        val isSplash = bottle.item.toAgent() == Items.SPLASH_POTION
        if (reagent == Item.of("gunpowder") && !isSplash && potion != Potions.WATER && potion != Potions.AWKWARD) {
            return MockSmpItems.potion(potion, splash = true)
        }
        return nextPotion(potion, reagent)?.let { MockSmpItems.potion(it, isSplash) }
    }

    private fun nextPotion(potion: Holder<Potion>, reagent: Item): Holder<Potion>? = when (potion) {
        Potions.WATER -> if (reagent == Items.NETHER_WART) Potions.AWKWARD else null
        Potions.AWKWARD -> when (reagent) {
            Item.of("magma_cream") -> Potions.FIRE_RESISTANCE
            BLAZE_POWDER -> Potions.STRENGTH
            Item.of("sugar") -> Potions.SWIFTNESS
            else -> null
        }
        else -> when (reagent) {
            Item.of("redstone") -> LONGER[potion]
            Item.of("glowstone_dust") -> STRONGER[potion]
            else -> null
        }
    }

    private companion object {
        private const val BREW_TICKS = 4

        private val BLAZE_POWDER = Item.of("blaze_powder")

        private val LONGER = mapOf(
            Potions.FIRE_RESISTANCE to Potions.LONG_FIRE_RESISTANCE,
            Potions.STRENGTH to Potions.LONG_STRENGTH,
            Potions.SWIFTNESS to Potions.LONG_SWIFTNESS,
        )
        private val STRONGER = mapOf(
            Potions.STRENGTH to Potions.STRONG_STRENGTH,
            Potions.SWIFTNESS to Potions.STRONG_SWIFTNESS,
        )
    }
}
