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

package net.ccbluex.agent.v1_8_8.spigot

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.natives.LiveBlocks
import net.ccbluex.agent.natives.NativeRegistry
import net.ccbluex.agent.natives.NativeWorld
import net.ccbluex.agent.world.WorldBorder
import net.minecraft.server.v1_8_R3.BlockPosition
import net.minecraft.server.v1_8_R3.World
import net.minecraft.server.v1_8_R3.WorldServer
import java.lang.ref.WeakReference
import java.util.WeakHashMap

/**
 * The chunks around the players of [source] the library walks. A changed block also changes the shapes of fences,
 * panes and stairs beside it.
 *
 * @agent claude-opus-5-6
 */
internal class LiveChunks private constructor(
    private val source: WeakReference<World>,
    registry: NativeRegistry,
) : LiveBlocks(registry) {

    private val world: World get() = checkNotNull(source.get()) { "The world is gone" }

    override val border: WorldBorder get() = LevelView.of(world).worldBorder

    override val gameTime: Long get() = world.time

    override fun newWorld(registry: NativeRegistry): NativeWorld = world.toNative(registry)

    override fun putSection(world: NativeWorld, x: Int, y: Int, z: Int): Boolean {
        val chunk = (this.world as WorldServer).chunkProviderServer.getChunkIfLoaded(x, z) ?: return false
        if (y !in chunk.sections.indices) return false
        world.putSection(chunk, y)
        return true
    }

    override fun putBlock(world: NativeWorld, pos: BlockPos) {
        world.setBlock(this.world, BlockPosition(pos.x, pos.y, pos.z))
        for (side in Direction.entries) {
            val beside = pos.relative(side)
            world.setBlock(this.world, BlockPosition(beside.x, beside.y, beside.z))
        }
    }

    override fun stateIdAt(pos: BlockPos): Int = (LevelView.of(world).getBlockState(pos) as StateView).stateId

    companion object {
        private val worlds = WeakHashMap<World, LiveChunks>()

        /**
         * The chunks of [world]; null before the first search made the registry.
         */
        fun of(world: World): LiveChunks? {
            val registry = LevelSnapshot.REGISTRIES.last ?: return null
            worlds[world]?.takeIf { it.registry === registry }?.let { return it }
            return LiveChunks(WeakReference(world), registry).also { worlds[world] = it }
        }

        fun blockChanged(world: World, pos: BlockPos) {
            worlds[world]?.blockChanged(pos)
        }

        fun columnChanged(world: World, x: Int, z: Int) {
            worlds[world]?.columnChanged(x, z)
        }

        fun forget(world: World) {
            worlds.remove(world)
        }
    }
}
