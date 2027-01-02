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

package net.ccbluex.agent.pathfinder.level

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.natives.BlockRegistry
import net.ccbluex.agent.natives.LevelSections
import net.ccbluex.agent.natives.LiveBlocks
import net.ccbluex.agent.v26_4_1.putStates
import net.ccbluex.agent.v26_4_1.setBlock
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.ccbluex.agent.v26_4_1.toNative
import net.ccbluex.agent.world.WorldBorder
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.chunk.status.ChunkStatus
import java.lang.ref.WeakReference

/**
 * The sections around the players of [source] the library walks.
 *
 * @agent claude-opus-5-6
 */
internal class LiveSections(private val source: WeakReference<Level>, registry: BlockRegistry) : LiveBlocks(registry) {

    private val level: Level get() = checkNotNull(source.get()) { "The level is gone" }

    override val border: WorldBorder get() = level.toAgent().worldBorder

    override val gameTime: Long get() = level.gameTime

    override fun newWorld(registry: BlockRegistry): LevelSections = level.toNative(registry)

    override fun copySection(x: Int, y: Int, z: Int): ((LevelSections) -> Unit)? {
        val level = level
        if (y !in level.minSectionY..level.maxSectionY) return null
        val chunk = level.getChunk(x, z, ChunkStatus.FULL, false) ?: return null
        val section = chunk.getSection(level.getSectionIndexFromSectionY(y))
        if (section.hasOnlyAir()) return { it.putAir(x, y, z) }
        val states = section.states.copy()
        return { it.putStates(x, y, z, states) }
    }

    override fun sectionMissed(x: Int, y: Int, z: Int) = SectionCache.sectionChanged(level, x, y, z)

    override fun putBlock(world: LevelSections, pos: BlockPos) {
        val at = pos.toMinecraft()
        world.setBlock(at, level.getBlockState(at))
    }

    override fun stateIdAt(pos: BlockPos): Int = Block.getId(level.getBlockState(pos.toMinecraft()))
}
