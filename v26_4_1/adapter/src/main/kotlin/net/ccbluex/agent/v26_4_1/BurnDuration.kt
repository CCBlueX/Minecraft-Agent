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

import com.google.gson.JsonElement
import com.google.gson.JsonParser
import net.minecraft.core.component.DataComponents
import net.minecraft.resources.Identifier
import net.minecraft.world.item.Item
import net.minecraft.world.level.storage.loot.providers.number.ints.ResolvableInt

/**
 * How many ticks a plain furnace burns [fuel]. The item only names its time; a client never gets the server's times,
 * so they are read from the data in the game's jar.
 *
 * @agent claude-opus-5-6
 */
internal fun burnDuration(fuel: Item): Int =
    when (val time = fuel.defaultInstance.get(DataComponents.COOKING_FUEL)?.burnTime()) {
        is ResolvableInt.Constant -> time.value()
        is ResolvableInt.Reference -> vanillaInt(time.key().identifier())
        else -> 0
    }

private fun vanillaInt(id: Identifier): Int {
    val path = "/data/${id.namespace}/context_int_provider/${id.path}.json"
    val json = Item::class.java.getResourceAsStream(path)?.reader()?.use(JsonParser::parseReader) ?: return 0
    return value(json)
}

/**
 * The value of a provider in a plain furnace, which cooks at the normal speed.
 */
private fun value(json: JsonElement): Int {
    if (json.isJsonPrimitive) {
        return if (json.asJsonPrimitive.isNumber) json.asInt else vanillaInt(Identifier.parse(json.asString))
    }
    val provider = json.asJsonObject
    return when (provider["type"].asString) {
        "minecraft:div" -> value(provider["left"]) / value(provider["right"])
        "minecraft:conditional" -> value(provider["on_false"])
        else -> 0
    }
}
