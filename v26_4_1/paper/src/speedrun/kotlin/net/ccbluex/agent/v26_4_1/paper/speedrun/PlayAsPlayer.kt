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

package net.ccbluex.agent.v26_4_1.paper.speedrun

import net.ccbluex.agent.v26_4_1.paper.PaperBody
import net.ccbluex.agent.v26_4_1.paper.body.joinBotPlayerList
import net.minecraft.core.SectionPos

/**
 * Lets the world treat the body as a player who joined: mobs spawn around it, spawners and the dragon fight run, and
 * the chunks within [CHUNK_RADIUS] of it are there before the next tick.
 *
 * @agent claude-opus-5-6
 */
internal fun PaperBody.playAsPlayer() {
    val level = handle.level()
    if (handle !in level.players()) {
        handle.joinBotPlayerList()
        entity.setAffectsSpawning(true)
    }
    val centerX = SectionPos.blockToSectionCoord(handle.blockX)
    val centerZ = SectionPos.blockToSectionCoord(handle.blockZ)
    for (x in centerX - CHUNK_RADIUS..centerX + CHUNK_RADIUS) {
        for (z in centerZ - CHUNK_RADIUS..centerZ + CHUNK_RADIUS) {
            if (level.chunkSource.getChunkNow(x, z) == null) level.getChunk(x, z)
        }
    }
}

private const val CHUNK_RADIUS = 6
