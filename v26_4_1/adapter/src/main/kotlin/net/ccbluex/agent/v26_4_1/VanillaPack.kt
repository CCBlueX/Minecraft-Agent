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

import net.ccbluex.agent.InternalAgentApi
import net.minecraft.core.HolderGetter
import net.minecraft.core.HolderLookup
import net.minecraft.core.component.DataComponents
import net.minecraft.core.registries.Registries
import net.minecraft.data.registries.VanillaRegistries
import net.minecraft.resources.RegistryDataLoader
import net.minecraft.server.RegistryLayer
import net.minecraft.server.packs.PackType
import net.minecraft.server.packs.repository.ServerPacksSource
import net.minecraft.server.packs.resources.MultiPackResourceManager
import net.minecraft.tags.TagLoader
import net.minecraft.util.RandomSource
import net.minecraft.util.Util
import net.minecraft.util.context.ContextMap
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.component.CookingFuel
import net.minecraft.world.item.crafting.TransmuteRecipe
import net.minecraft.world.item.crafting.display.RecipeDisplay
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.storage.loot.LootContext
import net.minecraft.world.level.storage.loot.LootParams
import net.minecraft.world.level.storage.loot.parameters.LootContextParams
import net.minecraft.world.level.storage.loot.providers.number.floats.ResolvableFloat
import net.minecraft.world.level.storage.loot.providers.number.ints.ResolvableInt
import java.util.concurrent.CompletableFuture

/**
 * The recipes and fuels of the data pack in the game's jar, for a client, whose server does not send them.
 *
 * @agent claude-opus-5-6
 */
@InternalAgentApi
public class VanillaPack private constructor(private val registries: HolderLookup.Provider) {

    /**
     * All but those that change an item and keep its data, which show only once a server bound the tags.
     */
    public val recipes: List<RecipeDisplay> =
        registries.lookupOrThrow(Registries.RECIPE).listElements().sorted(compareBy { it.key().identifier() })
            .map { it.value() }.filter { it !is TransmuteRecipe }.flatMap { it.display().stream() }.toList()

    /**
     * How many ticks of smelting one of [stack] is good for in a plain furnace.
     */
    public fun burnTicks(stack: ItemStack): Int {
        val furnace = ContextMap.builder().set(LootContextParams.BLOCK_STATE, Blocks.FURNACE.defaultBlockState())
        val params = newParams.newInstance(null, furnace.build(), emptyMap<Any, Any>(), 0f)
        val context = newContext.newInstance(params, RandomSource.create(), registries)
        val fuel = DataComponents.COOKING_FUEL
        val speed = ResolvableFloat.getFromItem(stack, fuel, CookingFuel::speedMultiplier, context, 1f)
        return burnTicks(ResolvableInt.getFromItem(stack, fuel, CookingFuel::burnTime, context, 0), speed)
    }

    @InternalAgentApi
    public companion object {
        private val newParams = LootParams::class.java.constructors.single()
        private val newContext = LootContext::class.java
            .getDeclaredConstructor(LootParams::class.java, RandomSource::class.java, HolderGetter.Provider::class.java)
            .apply { isAccessible = true }

        /**
         * Reads it on the game's background threads, once the registries are frozen.
         */
        public fun load(): CompletableFuture<VanillaPack> = CompletableFuture.supplyAsync({
            val pack = ServerPacksSource.createVanillaPackSource().fullResources()
            val resources = MultiPackResourceManager(PackType.SERVER_DATA, listOf(pack))
            val static = RegistryLayer.createRegistryAccess().getLayer(RegistryLayer.STATIC)
            val tagged = TagLoader.loadTagsForExistingRegistries(resources, static).map { it.lookup() }
            val context = VanillaRegistries.createWorldLookup().listRegistries().toList() + tagged
            val registries = setOf(
                Registries.RECIPE,
                Registries.PREDICATE,
                Registries.CONTEXT_INT_PROVIDER,
                Registries.CONTEXT_FLOAT_PROVIDER,
            )
            val data = RegistryDataLoader.RELOADABLE_REGISTRIES.filter { it.key() in registries }
            RegistryDataLoader.load(resources, context, data, Util.backgroundExecutor())
        }, Util.backgroundExecutor()).thenCompose { it }.thenApply(::VanillaPack)
    }
}
