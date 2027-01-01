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

package net.ccbluex.agent.skills.maps

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.Interaction
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.DoorBlock
import net.minecraft.world.level.block.TrapDoorBlock
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * What the map did around a player standing on a flat floor.
 *
 * @agent claude-sonnet-5-5
 */
internal class ChangesTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }
    }

    private val level = TestLevel(TestWorld.flat())
    private val handle = level.player(TestWorld.feet(0, 1, 0))
    private val player = handle.toAgent()
    private val changes = Changes()

    @Test
    fun `a jump of many blocks in one tick is a teleport from where the player was`() {
        changes.tick(player)
        val mark = changes.mark()
        handle.snapTo(Vec3(30.5, 1.0, 0.5).toMinecraft(), 0f, 0f)
        changes.tick(player)
        val teleport = changes.since(mark).single()
        assertEquals(Changes.Kind.TELEPORT, teleport.kind)
        assertEquals(Vec3(0.5, 1.0, 0.5), teleport.position)
    }

    @Test
    fun `walking on is no teleport`() {
        changes.tick(player)
        val mark = changes.mark()
        handle.snapTo(Vec3(0.5, 1.0, 1.5).toMinecraft(), 0f, 0f)
        changes.tick(player)
        assertTrue(changes.since(mark).isEmpty())
    }

    @Test
    fun `a chat line is kept without colours and a scene talks for a while`() {
        changes.tick(player)
        assertFalse(changes.isTalking)
        changes.chat("\u00a7aWelcome!")
        assertEquals("Welcome!", changes.lastChat)
        assertTrue(changes.isTalking)
        repeat(401) { changes.tick(player) }
        assertFalse(changes.isTalking)
    }

    @Test
    fun `blocks the server took away and set are told apart, far ones are not noticed`() {
        changes.tick(player)
        val mark = changes.mark()
        changes.tick(player)
        val here = player.position()
        changes.blockChanged(BlockPos(2, 0, 0), Blocks.AIR.defaultBlockState().toAgent(), here)
        changes.blockChanged(BlockPos(3, 1, 0), Blocks.STONE.defaultBlockState().toAgent(), here)
        changes.blockChanged(BlockPos(300, 1, 0), Blocks.STONE.defaultBlockState().toAgent(), here)
        assertEquals(setOf(Changes.Kind.SET, Changes.Kind.REMOVED), changes.since(mark).map { it.kind }.toSet())
        assertEquals(BlockPos(2, 0, 0), BlockPos.containing(changes.removed.single().position))
    }

    @Test
    fun `an entity that comes up near the player is told once the first scan is done`() {
        val first = Interaction(EntityTypes.INTERACTION, level).also { it.setPos(5.5, 1.0, 0.5) }
        level.add(first)
        repeat(5) { changes.tick(player) }
        assertTrue(changes.appeared.isEmpty())
        val second = Interaction(EntityTypes.INTERACTION, level).also { it.setPos(-5.5, 1.0, 0.5) }
        level.add(second)
        repeat(5) { changes.tick(player) }
        assertEquals(listOf(second.id), changes.appeared.map { it.entity })
    }

    @Test
    fun `a player put back where it was long ago is sent back, not on`() {
        repeat(221) { changes.tick(player) }
        handle.snapTo(Vec3(30.5, 1.0, 0.5).toMinecraft(), 0f, 0f)
        changes.tick(player)
        assertEquals(Changes.Kind.TELEPORT, changes.since(220).single().kind)
        val mark = changes.mark()
        handle.snapTo(Vec3(0.5, 1.0, 0.5).toMinecraft(), 0f, 0f)
        changes.tick(player)
        assertEquals(Changes.Kind.RETURNED, changes.since(mark).single().kind)
        assertEquals(changes.ticks, changes.returnedAt)
    }

    @Test
    fun `chat of the last ticks is told oldest first, places not visited are far from every place visited`() {
        changes.tick(player)
        changes.chat("one")
        repeat(30) { changes.tick(player) }
        changes.chat("two")
        assertEquals(listOf("two"), changes.recentChat(10))
        assertEquals(listOf("one", "two"), changes.recentChat(100))
        assertTrue(changes.unvisited(Vec3(40.5, 1.0, 0.5)) > 30.0)
        repeat(20) { changes.tick(player) }
        assertTrue(changes.unvisited(Vec3(0.5, 1.0, 0.5)) < 1.0)
    }

    /**
     * @agent gemini-4-neon
     */
    @Test
    fun `an opened iron door or trapdoor registers as removed opening while a closed one stays set`() {
        changes.tick(player)
        val mark = changes.mark()
        changes.tick(player)
        val here = player.position()
        val closedDoor = Blocks.IRON_DOOR.defaultBlockState().setValue(DoorBlock.OPEN, false).toAgent()
        val openDoor = Blocks.IRON_DOOR.defaultBlockState().setValue(DoorBlock.OPEN, true).toAgent()
        val openTrap = Blocks.OAK_TRAPDOOR.defaultBlockState().setValue(TrapDoorBlock.OPEN, true).toAgent()

        changes.blockChanged(BlockPos(3, 1, 0), closedDoor, here)
        assertTrue(changes.removed.isEmpty())

        changes.blockChanged(BlockPos(3, 1, 0), openDoor, here)
        changes.blockChanged(BlockPos(4, 0, 0), openTrap, here)
        assertEquals(
            setOf(BlockPos(3, 1, 0), BlockPos(4, 0, 0)),
            changes.removed.map { BlockPos.containing(it.position) }.toSet(),
        )
        assertTrue(changes.since(mark).any { it.kind == Changes.Kind.REMOVED })
    }
}
