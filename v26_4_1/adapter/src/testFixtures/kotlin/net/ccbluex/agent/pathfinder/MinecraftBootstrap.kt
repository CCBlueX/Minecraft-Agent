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

package net.ccbluex.agent.pathfinder

import net.ccbluex.agent.v26_4_1.VanillaPack
import net.ccbluex.agent.v26_4_1.defineFuels
import net.ccbluex.agent.v26_4_1.defineGameTypes
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.world.item.Recipes
import net.minecraft.SharedConstants
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.data.registries.VanillaRegistries
import net.minecraft.server.Bootstrap
import net.minecraft.server.RegistryLayer
import net.minecraft.server.packs.PackType
import net.minecraft.server.packs.repository.ServerPacksSource
import net.minecraft.server.packs.resources.MultiPackResourceManager
import net.minecraft.tags.TagLoader

/**
 * Bootstraps the vanilla registries, data components, and vanilla tags once per JVM, for tests that read blocks or items.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
public object MinecraftBootstrap {

    private val bootstrapped by lazy {
        SharedConstants.tryDetectVersion()
        Bootstrap.bootStrap()
        defineGameTypes()
        defineFuels { pack.burnTicks(it) }
        BuiltInRegistries.DATA_COMPONENT_INITIALIZERS
            .build(VanillaRegistries.createWorldLookup())
            .forEach { it.apply() }
        val vanilla = ServerPacksSource.createVanillaPackSource().fullResources()
        val resources = MultiPackResourceManager(PackType.SERVER_DATA, listOf(vanilla))
        val staticAccess = RegistryLayer.createRegistryAccess().getLayer(RegistryLayer.STATIC)
        TagLoader.loadTagsForExistingRegistries(resources, staticAccess)
            .forEach { it.apply() }
    }

    private val pack by lazy { VanillaPack.load().join() }

    /**
     * The recipes of the game.
     */
    public val recipes: Recipes by lazy {
        ensureInitialized()
        pack.recipes.toAgent()
    }

    public fun ensureInitialized() {
        bootstrapped
    }
}
