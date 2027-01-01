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

import net.ccbluex.agent.bukkit.BotBody
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.navigation.BodyTraits
import net.ccbluex.agent.navigation.Teleporter
import net.ccbluex.agent.simulation.PlayerSimulation
import net.ccbluex.agent.simulation.SimulatedInput
import net.ccbluex.agent.world.BlockHitResult
import net.ccbluex.agent.world.ContainerInput
import net.ccbluex.agent.world.ContainerMenu
import net.ccbluex.agent.world.Input
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.entity.Entity
import net.ccbluex.agent.world.entity.Player
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.entity.Projectile
import org.bukkit.inventory.ItemStack
import org.bukkit.entity.Entity as BukkitEntity
import org.bukkit.entity.Player as BukkitPlayer

/**
 * @agent gemini-4-neon
 */
internal class StubBotBody(
    override val level: Level,
    override val player: Player,
) : BotBody() {
    override val entity: BukkitPlayer
        get() = error("The stub has no Bukkit player")
    override var anchored: Boolean = false
    override var knockback: Boolean = true
    override var immortal: Boolean = false
    override var tabEntry: Boolean = false
    override var isShiftKeyDown: Boolean = false
    override var isSprinting: Boolean = false
    override val isOnGround: Boolean = true
    override val fallDistance: Float = 0f
    override val isBlocking: Boolean = false
    override var safeWalk: Boolean = false
    override val traits: BodyTraits = BodyTraits(exactSimulation = false)
    override val teleporter: Teleporter? = null
    override val isUsingItem: Boolean = false
    override val attackStrength: Float = 1f
    override val minAttackReach: Double = 0.0
    override val maxAttackReach: Double = 3.0
    override val isCombat1_8: Boolean = false
    override val containerMenu: ContainerMenu? = null

    override fun push(x: Double, y: Double, z: Double) = Unit
    override fun move(forward: Float, strafe: Float, jump: Boolean) = Unit
    override fun attack(target: BukkitEntity): Boolean = false
    override fun stopUsingItem() = Unit
    override fun launch(item: ItemStack): Projectile? = null
    override fun placeBlock(against: Block, face: BlockFace, item: ItemStack): Boolean = false
    override fun destroyProgress(block: Block): Float = 0f
    override fun showDestroyProgress(block: Block, progress: Float) = Unit
    override fun destroyBlock(block: Block): Boolean = false
    override fun useItemOn(block: Block, face: BlockFace, item: ItemStack): Boolean = false
    override fun useItem(item: ItemStack): Boolean = false
    override fun rotate(yRot: Float, xRot: Float) = Unit
    override fun teleport(x: Double, y: Double, z: Double, yRot: Float, xRot: Float) = Unit
    override fun remove() = Unit
    override fun press(input: Input, exact: Boolean) = Unit
    override fun simulate(input: SimulatedInput, yRot: Float): PlayerSimulation.Steered = error("unused")
    override fun selectHotbarSlot(slot: Int) = Unit
    override fun releaseHotbarSlot() = Unit
    override fun startDestroy(pos: BlockPos, face: Direction): Boolean = false
    override fun continueDestroy(pos: BlockPos, face: Direction): Boolean = false
    override fun stopDestroy() = Unit
    override fun useItemOn(hand: InteractionHand, hit: BlockHitResult): Boolean = false
    override fun useItem(hand: InteractionHand): Boolean = false
    override fun attack(target: Entity) = Unit
    override fun swapWithHotbar(inventorySlot: Int, hotbarSlot: Int) = Unit
    override fun swing(hand: InteractionHand) = Unit
    override fun stab() = Unit
    override fun startUsingItem(hand: InteractionHand): Boolean = false
    override fun releaseUsingItem() = Unit
    override fun swapWithOffhand(inventorySlot: Int) = Unit
    override fun drop(inventorySlot: Int, wholeStack: Boolean) = Unit
    override fun takeFromContainer(containerSlot: Int) = Unit
    override fun clickContainer(containerSlot: Int, button: Int, type: ContainerInput) = Unit
    override fun clickInventory(menuSlot: Int, button: Int, type: ContainerInput) = Unit
    override fun closeContainer() = Unit
}
