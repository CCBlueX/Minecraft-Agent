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

package net.ccbluex.agent.v1_8_8.spigot.smoke

import net.ccbluex.agent.InternalAgentApi
import net.ccbluex.agent.bukkit.BotBody
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.forwardImpulse
import net.ccbluex.agent.math.strafeImpulse
import net.ccbluex.agent.natives.NativeInput
import net.ccbluex.agent.natives.NativePlayer
import net.ccbluex.agent.natives.NativeRegion
import net.ccbluex.agent.natives.NativeWorld
import net.ccbluex.agent.simulation.MotionTraits
import net.ccbluex.agent.v1_8_8.spigot.nativeRegistry
import net.ccbluex.agent.v1_8_8.spigot.putChunk
import net.ccbluex.agent.v1_8_8.spigot.toNative
import net.ccbluex.agent.world.Input
import net.minecraft.server.v1_8_R3.Entity
import net.minecraft.server.v1_8_R3.EntityPlayer
import org.bukkit.Material
import org.bukkit.World
import org.bukkit.craftbukkit.v1_8_R3.CraftWorld
import org.bukkit.craftbukkit.v1_8_R3.entity.CraftPlayer
import org.bukkit.enchantments.Enchantment
import org.bukkit.inventory.ItemStack
import java.lang.reflect.Field
import kotlin.random.Random
import net.minecraft.server.v1_8_R3.Material as McMaterial

/**
 * A walled square of random 1.8 [blocks] on which the native library and the server move a bot with the same keys.
 *
 * @agent claude-opus-5-6
 */
@OptIn(InternalAgentApi::class)
internal class NativeCourse(
    private val bukkit: World,
    x0: Int,
    private val ground: Int,
    z0: Int,
    private val blocks: List<Pair<Material, Int>>,
) {
    private val world = (bukkit as CraftWorld).handle
    private val random = Random(1)
    private val min = BlockPos(x0, ground - 1, z0)
    private val max = BlockPos(x0 + SIZE, ground + WALL, z0 + SIZE)

    var ticksInWater = 0
        private set
    var ticksInLava = 0
        private set
    var ticksClimbing = 0
        private set

    /**
     * Builds the course and plays it; the first difference of each run that had one, [body] being moved by the server.
     */
    fun play(body: BotBody): List<String> {
        build()
        return nativeRegistry().let(world::toNative).use { native ->
            for (x in (min.x shr 4)..(max.x shr 4)) {
                for (z in (min.z shr 4)..(max.z shr 4)) native.putChunk(world.getChunkAt(x, z))
            }
            checkBlocks(native)
            native.region(min, max).use { region -> (0 until RUNS).mapNotNull { run(region, body) } }
        }
    }

    private fun checkBlocks(native: NativeWorld) {
        for (pos in BlockPos.betweenClosed(min, max)) {
            val block = bukkit.getBlockAt(pos.x, pos.y, pos.z)
            @Suppress("DEPRECATION")
            val id = block.typeId shl 4 or block.data.toInt()
            check(native.getBlock(pos.x, pos.y, pos.z) == id) { "$block came back as another block" }
        }
    }

    private fun run(region: NativeRegion, body: BotBody): String? {
        val game = (body.entity as CraftPlayer).handle
        val (x, z) = listOf(min.x, min.z).map { random.nextDouble(it + 2.0, it + SIZE - 1.0) }
        val depthStrider = random.nextInt(4)
        body.entity.inventory.boots = boots(depthStrider)
        body.moveTo(x, ground + 4.0, z, 0f, 0f)
        press(body, NativeInput(Input.EMPTY, 0f))
        game.motX = 0.0
        game.motZ = 0.0
        game.fallDistance = 0f
        game.tickFluids()
        game.m()
        game.N = 0f
        NEXT_STEP.setInt(game, 1)
        val player = NativePlayer().also {
            it.pos = Vec3(game.locX, game.locY, game.locZ)
            it.deltaMovement = Vec3(game.motX, game.motY, game.motZ)
            it.onGround = game.onGround
            it.horizontalCollision = game.positionChanged
            it.fallDistance = game.fallDistance.toDouble()
        }
        val traits = MotionTraits(waterEfficiency = depthStrider / 3f)
        var input = NativeInput(Input.EMPTY, 0f)
        for (tick in 0 until TICKS) {
            if (random.nextInt(6) == 0) input = randomInput()
            val before = describe(game)
            press(body, input)
            // 1.8 carries its bounding box from tick to tick, the library works it out from the position
            game.setPosition(game.locX, game.locY, game.locZ)
            game.tickFluids()
            val isEyeInWater = game.a(McMaterial.WATER)
            game.m()
            region.tick(player, traits, listOf(input))
            val moved = listOf(
                player.pos, player.deltaMovement, player.onGround, player.horizontalCollision, player.fallDistance,
            )
            if (player.isEyeInWater != isEyeInWater) return "tick $tick, $input\n$before\neyes in water $isEyeInWater"
            if (moved != describe(game)) return "tick $tick, $input\n$before\n${describe(game)}\n$moved"
        }
        return null
    }

    private fun describe(game: EntityPlayer) = listOf(
        Vec3(game.locX, game.locY, game.locZ), Vec3(game.motX, game.motY, game.motZ), game.onGround,
        game.positionChanged, game.fallDistance.toDouble(),
    )

    /**
     * What Entity.K does about water and lava before the movement, without the damage.
     */
    private fun EntityPlayer.tickFluids() {
        if (W()) ticksInWater++
        if (ab()) {
            ticksInLava++
            fallDistance *= 0.5f
        }
        if (k_()) ticksClimbing++
    }

    private fun boots(depthStrider: Int) = ItemStack(Material.DIAMOND_BOOTS).apply {
        if (depthStrider > 0) addEnchantment(Enchantment.DEPTH_STRIDER, depthStrider)
    }

    private fun press(body: BotBody, input: NativeInput) {
        val keys = input.keys
        body.move(keys.forwardImpulse.toFloat(), keys.strafeImpulse.toFloat(), keys.jump)
        body.isShiftKeyDown = keys.shift
        body.isSprinting = keys.sprint
        (body.entity as CraftPlayer).handle.yaw = input.yRot
    }

    private fun randomInput() = NativeInput(
        Input(
            forward = random.nextInt(4) != 0, backward = random.nextInt(8) == 0, left = random.nextInt(4) == 0,
            right = random.nextInt(4) == 0, jump = random.nextInt(3) == 0, shift = random.nextInt(6) == 0,
            sprint = random.nextBoolean(),
        ),
        random.nextFloat() * 360f - 180f,
    )

    @Suppress("DEPRECATION")
    private fun build() {
        for (pos in BlockPos.betweenClosed(min, max)) {
            val isWall = pos.x == min.x || pos.x == max.x || pos.z == min.z || pos.z == max.z
            val (type, data) = when {
                isWall || pos.y < ground -> Material.STONE to 0
                pos.y < ground + 2 && random.nextInt(4) == 0 -> blocks.random(random)
                else -> Material.AIR to 0
            }
            bukkit.getBlockAt(pos.x, pos.y, pos.z).setTypeIdAndData(type.id, data.toByte(), false)
        }
    }

    companion object {
        /**
         * The distance walked at which the game next steps on a block, which is when slime slows a player.
         */
        private val NEXT_STEP: Field = Entity::class.java.getDeclaredField("h").apply { isAccessible = true }

        const val SIZE = 20
        private const val WALL = 6
        private const val RUNS = 1000
        private const val TICKS = 200

        val LAND = listOf(
            Material.STEP to 0, Material.STEP to 8, Material.COBBLESTONE_STAIRS to 0, Material.COBBLESTONE_STAIRS to 3,
            Material.COBBLESTONE_STAIRS to 6, Material.FENCE to 0, Material.COBBLE_WALL to 0, Material.THIN_GLASS to 0,
            Material.IRON_FENCE to 0, Material.CARPET to 0, Material.SNOW to 0, Material.SNOW to 5, Material.CHEST to 2,
            Material.ICE to 0, Material.SOUL_SAND to 0, Material.TRAP_DOOR to 0,
            Material.TRAP_DOOR to 4, Material.FENCE_GATE to 0, Material.FENCE_GATE to 4, Material.CACTUS to 0,
            Material.ANVIL to 0, Material.DAYLIGHT_DETECTOR to 0, Material.ENCHANTMENT_TABLE to 0, Material.STONE to 0,
            Material.LONG_GRASS to 1, Material.RAILS to 0, Material.CAKE_BLOCK to 2, Material.BREWING_STAND to 0,
            Material.WEB to 0, Material.SLIME_BLOCK to 0,
        )

        val FLUIDS = LAND + List(2) { Material.STATIONARY_LAVA to 0 } + List(3) { Material.VINE to 1 } +
            (2..5).map { Material.LADDER to it } + List(20) { Material.STATIONARY_WATER to 0 } +
            (1..15).flatMap { listOf(Material.WATER to it, Material.STATIONARY_WATER to it, Material.LAVA to it) }
    }
}
