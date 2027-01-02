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

package net.ccbluex.agent.skills.games.smp

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.skills.stations.Stasis
import net.ccbluex.agent.skills.voidrescue.EdgeHold
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.ccbluex.agent.world.BlockHitResult
import net.ccbluex.agent.world.Heightmap
import net.ccbluex.agent.world.Input
import net.ccbluex.agent.world.block.BlockState
import net.ccbluex.agent.world.block.BlockStateProperties
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.item.Items
import net.minecraft.world.item.BlockItem
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import net.minecraft.world.item.ItemStack as McItemStack
import net.minecraft.world.level.block.Blocks as McBlocks
import net.minecraft.world.level.block.TrapDoorBlock as McTrapDoorBlock

/**
 * Movement physics, terrain builder, block breaking/placing and pearl throwing helpers for [MockSmpServer].
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal fun MockSmpServer.applyMovementPhysics(input: Input) {
    if (combat.fly(input)) return
    val (nx, ny, nz) = stepHorizontal(input)
    val finalY = if (world.getBlockState(BlockPos.containing(nx, ny - 0.05, nz)).isAir) ny - 1.0 else ny
    mcPlayer.snapTo(nx, finalY, nz, mcPlayer.yRot, mcPlayer.xRot)
    mcPlayer.setOnGround(!world.getBlockState(BlockPos.containing(nx, finalY - 0.05, nz)).isAir)
}

private fun MockSmpServer.stepHorizontal(input: Input): Triple<Double, Double, Double> {
    val forward = axisDelta(input.forward, input.backward)
    val strafe = axisDelta(input.left, input.right)
    if (forward == 0.0 && strafe == 0.0) return Triple(mcPlayer.x, mcPlayer.y, mcPlayer.z)
    val speed = when {
        input.sprint -> 0.28
        input.shift -> 0.08
        else -> 0.22
    }
    val rad = Math.toRadians(mcPlayer.yRot.toDouble())
    val dx = -sin(rad) * forward + cos(rad) * strafe
    val dz = cos(rad) * forward + sin(rad) * strafe
    val len = sqrt(dx * dx + dz * dz).coerceAtLeast(1e-6)
    val nx = mcPlayer.x + dx / len * speed
    val nz = mcPlayer.z + dz / len * speed
    return when {
        isPassable(nx, mcPlayer.y, nz) -> Triple(nx, mcPlayer.y, nz)
        isPassable(nx, mcPlayer.y + 1.0, nz) -> Triple(nx, mcPlayer.y + 1.0, nz)
        else -> Triple(mcPlayer.x, mcPlayer.y, mcPlayer.z)
    }
}

private fun axisDelta(positive: Boolean, negative: Boolean): Double =
    (if (positive) 1.0 else 0.0) - (if (negative) 1.0 else 0.0)

private fun MockSmpServer.isPassable(x: Double, y: Double, z: Double): Boolean {
    val feet = BlockPos.containing(x, y, z)
    val head = BlockPos.containing(x, y + 1.0, z)
    return world.getBlockState(feet).getCollisionShape(level.toAgent(), feet).isEmpty &&
        world.getBlockState(head).getCollisionShape(level.toAgent(), head).isEmpty
}

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal fun MockSmpServer.breakBlockAt(pos: BlockPos): Boolean {
    if (!senses.canModify(pos)) return false
    val state = world.getBlockState(pos)
    if (state.isAir) return true
    val column = if (state.block.id.substringAfter(':') in COLUMN_PLANTS) {
        generateSequence(pos) { it.above() }.takeWhile { world.getBlockState(it).block == state.block }.toList()
    } else {
        listOf(pos)
    }
    for (block in column) world.set(block.x, block.y, block.z, Blocks.AIR.defaultBlockState())
    items.drop(pos, state.block.id, column.size)
    return true
}

private val COLUMN_PLANTS = setOf("bamboo", "sugar_cane", "cactus")

/**
 * @agent claude-opus-5-6
 */
internal fun MockSmpServer.handleUseBlock(hit: BlockHitResult): Boolean {
    val pos = hit.blockPos
    val state = world.getBlockState(pos)
    val station = menus.stationAt(pos, state)
    when {
        station != null -> menus.openStation(station)
        Stasis.isStasisTrapdoor(state) -> toggleStasisTrapdoor(pos, state)
        state.block.id.endsWith("shulker_box") -> menus.openShulkerContainer(pos)
        state.`is`(Blocks.CHEST) -> menus.openChest(pos)
        state.block.id == "minecraft:player_head" -> menus.openGraveLoot(pos)
        else -> return placeHeldBlock(pos.relative(hit.direction))
    }
    return true
}

/**
 * @agent claude-opus-5-6
 */
private fun MockSmpServer.placeHeldBlock(pos: BlockPos): Boolean {
    val held = heldItem()
    val block = (held.item as? BlockItem)?.block ?: return false
    if (!senses.canModify(pos) || !world.getBlockState(pos).canBeReplaced()) return false
    world.set(pos.x, pos.y, pos.z, block.defaultBlockState())
    if (held.item.toAgent().id.endsWith("shulker_box")) items.placeShulker(pos, held)
    if (block == McBlocks.CHEST) chests[pos] = emptyContainer()
    held.shrink(1)
    return true
}

private fun MockSmpServer.toggleStasisTrapdoor(pos: BlockPos, state: BlockState) {
    val wasOpen = state.getOptionalValue(BlockStateProperties.OPEN) ?: false
    val toggled = McBlocks.OAK_TRAPDOOR.defaultBlockState().setValue(McTrapDoorBlock.OPEN, !wasOpen)
    world.set(pos.x, pos.y, pos.z, toggled)
    if (wasOpen) stations.closeTrapdoor(pos)
}

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
internal fun MockSmpServer.handleUseItem(): Boolean {
    val held = heldItem()
    if (items.use(held) || combat.throwExperienceBottle(held)) return true
    if (held.item != Items.ENDER_PEARL.toMinecraft()) return false
    held.shrink(1)
    pearlsThrown++
    val landing = pearlLanding()
    mcPlayer.snapTo(landing.x, landing.y, landing.z, mcPlayer.yRot, mcPlayer.xRot)
    mcPlayer.setOnGround(true)
    return true
}

/**
 * @agent claude-opus-5-6
 */
private fun MockSmpServer.pearlLanding(): Vec3 {
    val (x, z) = ahead(14.0)
    val y = level.toAgent().getHeight(Heightmap.MOTION_BLOCKING_NO_LEAVES, x.toInt(), z.toInt()).toDouble()
    fun isLost(at: Vec3) = EdgeHold.isOverVoid(agent.body.player, at)
    val home = serverHome?.takeIf { isLost(Vec3(x, y, z)) && !isLost(Vec3.atBottomCenterOf(it)) }
    return home?.let(Vec3::atBottomCenterOf) ?: Vec3(x, y, z)
}

/**
 * Shared world, level and chest backing store allowing multiple [MockSmpServer] bots to co-exist in one SMP world.
 *
 * @agent gemini-4-neon
 */
internal data class SharedWorldEnv(
    val world: TestWorld,
    val level: TestLevel,
    val chests: HashMap<BlockPos, Array<McItemStack>>,
    val playerName: String = "Bot",
)

/**
 * @agent gemini-4-neon
 */
internal fun buildMockSmpTerrain(wild: BlockPos, evac: BlockPos): TestWorld {
    val dirt = McBlocks.DIRT.defaultBlockState()
    val stone = McBlocks.STONE.defaultBlockState()
    return TestWorld()
        .fill(-20, -4, -20, 20, 0, 20, stone)
        .fill(wild.x - 40, wild.y - 6, wild.z - 40, wild.x + 40, wild.y - 1, wild.z + 40, dirt)
        .fill(wild.x - 40, wild.y - 7, wild.z - 40, wild.x + 40, wild.y - 7, wild.z + 40, stone)
        .fill(evac.x - 40, evac.y - 6, evac.z - 40, evac.x + 40, evac.y - 1, evac.z + 40, dirt)
        .fill(evac.x - 40, evac.y - 7, evac.z - 40, evac.x + 40, evac.y - 7, evac.z + 40, stone)
}
