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

package net.ccbluex.agent.natives

import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.minecraft.world.entity.projectile.FireworkRocketEntity
import net.minecraft.world.item.ItemStack
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import kotlin.io.path.Path
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.assertTrue
import net.minecraft.world.phys.Vec3 as McVec3

/**
 * Glides with random looks through the native tick and the game's own. They agree but for the last bits of the one
 * cosine that Java leaves open.
 *
 * @agent claude-opus-5-6
 */
class NativeElytraTest {

    companion object {
        private const val RUNS = 200
        private const val TICKS = 100
        private const val ROUNDING = 1e-15

        init {
            MinecraftBootstrap.ensureInitialized()
        }
    }

    @Test
    fun `glides as the game does`() = compare(isBoosted = false)

    @Test
    fun `glides on rockets as the game does`() = compare(isBoosted = true)

    private fun compare(isBoosted: Boolean) {
        assumeTrue(NativeLibrary.load(Path("")), "the native library is not built")
        val random = Random(1)
        val level = TestLevel(TestWorld.flat())
        val player = level.player(Vec3(0.5, 200.0, 0.5))
        player.setOnGround(false)
        player.startFallFlying()
        repeat(RUNS) { run ->
            val (x, y) = random.nextDouble(-2.0, 2.0) to random.nextDouble(-2.0, 2.0)
            player.deltaMovement = McVec3(x, y, random.nextDouble())
            player.xRot = random.nextFloat() * 180f - 90f
            player.yRot = random.nextFloat() * 360f - 180f
            repeat(TICKS) { tick ->
                if (random.nextInt(4) == 0) {
                    player.xRot = (player.xRot + random.nextFloat() * 20f - 10f).coerceIn(-90f, 90f)
                    player.yRot += random.nextFloat() * 20f - 10f
                }
                val before = player.deltaMovement.toAgent()
                player.setPos(0.5, 200.0, 0.5)
                player.travel(McVec3.ZERO)
                if (isBoosted) FireworkRocketEntity(level, ItemStack.EMPTY, player).tick()
                val game = player.deltaMovement.toAgent()
                val native = NativeElytra.tick(before, player.yRot, player.xRot, isBoosted)
                val error = maxOf(abs(native.x - game.x), abs(native.y - game.y), abs(native.z - game.z))
                assertTrue(error <= ROUNDING, "run $run, tick $tick: $native instead of $game from $before")
                player.deltaMovement = game.toMinecraft()
            }
        }
    }
}
