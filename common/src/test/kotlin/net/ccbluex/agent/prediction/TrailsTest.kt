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

package net.ccbluex.agent.prediction

import com.mojang.authlib.GameProfile
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.v26_4_1.toAgent
import net.minecraft.core.component.DataComponents
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.component.DyedItemColor
import net.minecraft.world.level.GameType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID
import kotlin.test.assertNotNull

/**
 * What is known about players who are watched tick by tick.
 */
class TrailsTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }

        private const val RED = 0xB02E26
        private const val BLUE = 0x3C44AA
    }

    private val level = TestLevel(TestWorld.flat())
    private val shooter = level.player(TestWorld.feet(0, 1, 0))
    private val runner = level.player(TestWorld.feet(0, 1, 20))
    private val trails = Trails()
    private var tick = 0

    private fun watch(ticks: Int, step: Double = 0.0, rise: Double = 0.0) = repeat(ticks) {
        runner.setPos(runner.position().add(step, rise, 0.0))
        trails.record(level.players().map { it.toAgent() }, ++tick)
    }

    private fun kinematics() = trails.kinematics(runner.uuid, shooter.uuid)

    private fun player(x: Int, y: Int = 1, color: Int? = null): Player =
        level.player(TestWorld.feet(x, y, 20)).apply { if (color != null) wear(color) }

    private fun Player.wear(color: Int) {
        val boots = ItemStack(Items.LEATHER_BOOTS)
        boots.set(DataComponents.DYED_COLOR, DyedItemColor(color))
        setItemSlot(EquipmentSlot.FEET, boots)
    }

    @Test
    fun `a player is known once it was seen twice`() {
        watch(ticks = 1)
        assertNull(kinematics())
        watch(ticks = 1, step = 0.2)
        assertEquals(0.2, assertNotNull(kinematics()).velocity.x, 1.0E-6)
    }

    @Test
    fun `who is gone is forgotten`() {
        watch(ticks = 5)
        trails.record(listOf(shooter.toAgent()), ++tick)
        assertNull(trails[runner.uuid])
    }

    @Test
    fun `a spectator is not seen`() {
        val spectator = object : Player(level, GameProfile(UUID.randomUUID(), "Spectator")) {
            override fun gameMode() = GameType.SPECTATOR
        }
        spectator.setPos(runner.position())
        level.add(spectator)
        watch(ticks = 5)
        assertNull(trails[spectator.uuid])
        assertNull(assertNotNull(kinematics()).nearestOther)
    }

    @Test
    fun `a teleport starts anew`() {
        watch(ticks = 30, step = 0.2)
        watch(ticks = 1, step = 8.0)
        assertNull(kinematics())
        assertEquals(1, assertNotNull(trails[runner.uuid]).size)
    }

    @Test
    fun `who runs back and forth stays around the middle`() {
        repeat(5) {
            watch(ticks = 4, step = 0.25)
            watch(ticks = 4, step = -0.25)
        }
        val habits = assertNotNull(kinematics()).habits
        assertEquals(2, habits.reversals)
        assertTrue(habits.confinement < 1.0)
        assertTrue(habits.straightness < 0.5)
    }

    @Test
    fun `who stays in the air at one height hovers`() {
        runner.setOnGround(false)
        watch(ticks = 14, step = 0.2)
        assertFalse(assertNotNull(trails[runner.uuid]).isHovering)
        watch(ticks = 1, step = 0.2)
        assertTrue(assertNotNull(trails[runner.uuid]).isHovering)
        runner.setOnGround(true)
        watch(ticks = 1, step = 0.2)
        assertFalse(assertNotNull(trails[runner.uuid]).isHovering)
    }

    @Test
    fun `a missing packet is no news, standing still for four ticks is`() {
        watch(ticks = 10, step = 0.2)
        val trail = assertNotNull(trails[runner.uuid])
        val fresh = (1..5).map {
            watch(ticks = 1)
            trail.isFresh(tick)
        }
        assertEquals(listOf(false, false, false, true, true), fresh)
        assertEquals(5, trail.stillTicks())
    }

    @Test
    fun `a block placed close by is a bridge in the making`() {
        watch(ticks = 5, step = 0.1)
        assertFalse(assertNotNull(kinematics()).isBuilding)
        trails.blockPlaced(BlockPos(30, 0, 20), tick)
        assertFalse(assertNotNull(kinematics()).isBuilding)
        trails.blockPlaced(BlockPos(2, 0, 20), tick)
        assertTrue(assertNotNull(kinematics()).isBuilding)
        watch(ticks = 17, step = 0.1)
        assertFalse(assertNotNull(kinematics()).isBuilding)
    }

    @Test
    fun `who builds itself up is known to rise`() {
        watch(ticks = 12, step = 0.1, rise = 0.05)
        val velocity = assertNotNull(kinematics()).habits.averageVelocity
        assertEquals(0.0, velocity.distanceTo(Vec3(0.1, 0.05, 0.0)), 1.0E-9)
    }

    @Test
    fun `the nearest other is neither the shooter nor a teammate, nor far above`() {
        watch(ticks = 5)
        assertNull(assertNotNull(kinematics()).nearestOther)
        runner.wear(RED)
        player(x = 2, color = RED)
        player(x = 1, y = 6, color = BLUE)
        val rival = player(x = -6, color = BLUE)
        player(x = 9)
        watch(ticks = 1)
        val nearest = assertNotNull(assertNotNull(kinematics()).nearestOther)
        assertEquals(rival.toAgent().position(), nearest.pos)
        assertEquals(6.0, nearest.distance, 1.0E-9)
        assertEquals(Vec3.ZERO, nearest.velocity)
    }
}
