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

package net.ccbluex.agent.v26_4_1

import com.google.gson.JsonParser
import com.mojang.serialization.JsonOps
import net.minecraft.core.RegistryAccess
import net.minecraft.core.component.DataComponents
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.server.packs.PackType
import net.minecraft.server.packs.repository.ServerPacksSource
import net.minecraft.server.packs.resources.MultiPackResourceManager
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.alchemy.PotionContents
import net.minecraft.world.item.alchemy.Potions
import net.minecraft.world.item.crafting.BrewingInput
import net.minecraft.world.item.crafting.BrewingRecipe

/**
 * The brewing recipes in the game's jar; a client never gets those of its server.
 */
private val recipes: List<BrewingRecipe> by lazy {
    val ops = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY)
        .createSerializationContext(JsonOps.INSTANCE)
    val vanilla = ServerPacksSource.createVanillaPackSource().fullResources()
    MultiPackResourceManager(PackType.SERVER_DATA, listOf(vanilla))
        .listResources("recipe/brewing") { it.path.endsWith(".json") }.values
        .map { resource ->
            val json = resource.openAsReader().use(JsonParser::parseReader)
            BrewingRecipe.MAP_CODEC.codec().parse(ops, json).orThrow
        }
}

/**
 * What [potion] brews into with one [reagent]; empty when nothing.
 *
 * @agent claude-opus-5-6
 */
internal fun brew(potion: ItemStack, reagent: Item): ItemStack {
    val contents = potion.getOrDefault(DataComponents.POTION_CONTENTS, PotionContents.EMPTY)
    val bottle = if (contents.potion().isPresent) potion else PotionContents.createItemStack(potion.item, Potions.WATER)
    val input = BrewingInput(bottle, ItemStack(reagent))
    return recipes.firstOrNull { it.matches(input) }?.assemble(input) ?: ItemStack.EMPTY
}
