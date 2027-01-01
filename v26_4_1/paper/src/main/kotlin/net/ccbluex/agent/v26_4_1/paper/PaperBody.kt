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

package net.ccbluex.agent.v26_4_1.paper

import net.ccbluex.agent.bukkit.BotBody
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.math.forwardImpulse
import net.ccbluex.agent.math.strafeImpulse
import net.ccbluex.agent.navigation.BodyTraits
import net.ccbluex.agent.navigation.Teleporter
import net.ccbluex.agent.simulation.PlayerSimulation
import net.ccbluex.agent.simulation.SimulatedInput
import net.ccbluex.agent.simulation.SimulatedPlayer
import net.ccbluex.agent.v26_4_1.paper.body.BotPlayer
import net.ccbluex.agent.v26_4_1.paper.body.Digging
import net.ccbluex.agent.v26_4_1.paper.body.InventoryClicks
import net.ccbluex.agent.v26_4_1.paper.body.PositionTeleporter
import net.ccbluex.agent.v26_4_1.paper.body.launch
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.ccbluex.agent.world.ContainerMenu
import net.minecraft.core.component.DataComponents
import net.minecraft.world.InteractionHand
import net.minecraft.world.InteractionResult
import net.minecraft.world.entity.player.Player
import net.minecraft.world.inventory.ContainerInput
import net.minecraft.world.inventory.MerchantMenu as McMerchantMenu
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.craftbukkit.entity.CraftEntity
import org.bukkit.craftbukkit.inventory.CraftItemStack
import org.bukkit.entity.Projectile
import kotlin.math.max
import net.ccbluex.agent.math.BlockPos as AgentBlockPos
import net.ccbluex.agent.math.Direction as AgentDirection
import net.ccbluex.agent.world.BlockHitResult as AgentBlockHitResult
import net.ccbluex.agent.world.ContainerInput as AgentContainerInput
import net.ccbluex.agent.world.Input as AgentInput
import net.ccbluex.agent.world.InteractionHand as AgentInteractionHand
import net.ccbluex.agent.world.entity.Entity as AgentEntity
import net.ccbluex.agent.world.entity.Player as AgentPlayer
import org.bukkit.entity.Entity as BukkitEntity
import org.bukkit.entity.Player as BukkitPlayer
import org.bukkit.inventory.ItemStack as BukkitItemStack

/**
 * The body of a server bot on Paper 26.4.1: besides what every [BotBody] does, it fights as a modern player does, with
 * jabs and shields.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
public class PaperBody internal constructor(internal val handle: BotPlayer) : BotBody() {

    /**
     * The Bukkit side of the body, for equipment, health and plugins.
     */
    override val entity: BukkitPlayer
        get() = handle.bukkitEntity

    override val player: AgentPlayer
        get() = handle.toAgent()

    /**
     * The level's players and the other living bot bodies in it, which the level keeps out of its player list.
     */
    override fun players(): List<AgentPlayer> {
        val level = handle.level()
        val bodies = BotPlayer.spawned.filter { it !== handle && it.level() === level && it.isAlive && !it.isRemoved }
        return (if (bodies.isEmpty()) level.players() else level.players() + bodies).map(Player::toAgent)
    }

    private val digging = Digging(handle)
    private val clicks = InventoryClicks(handle)
    private var releasedSlot = -1

    /**
     * A server bot has no host features to change keys, so [exact] changes nothing.
     *
     * @agent gemini-4-neon
     */
    override fun press(input: AgentInput, exact: Boolean) {
        handle.forward = input.forwardImpulse.toFloat()
        handle.strafe = input.strafeImpulse.toFloat()
        handle.jump = input.jump
        handle.isShiftKeyDown = input.shift
        handle.sprintKey = input.sprint
    }

    override val sentRotation: ViewRotation
        get() = ViewRotation(handle.yRot, handle.xRot)

    override var safeWalk: Boolean
        get() = handle.safeWalk
        set(value) {
            handle.safeWalk = value
        }

    override val traits: BodyTraits
        get() = TRAITS

    /**
     * Holds [slot] until [releaseHotbarSlot], which goes back to the slot held before.
     */
    override fun selectHotbarSlot(slot: Int) {
        if (releasedSlot < 0) releasedSlot = handle.inventory.selectedSlot
        handle.holdSlot(slot)
    }

    override fun releaseHotbarSlot() {
        if (releasedSlot < 0) return
        handle.holdSlot(releasedSlot)
        releasedSlot = -1
    }

    override fun startDestroy(pos: AgentBlockPos, face: AgentDirection): Boolean =
        digging.start(pos.toMinecraft(), face.toMinecraft())

    override fun continueDestroy(pos: AgentBlockPos, face: AgentDirection): Boolean =
        digging.proceed(pos.toMinecraft(), face.toMinecraft())

    override fun stopDestroy() {
        digging.stop()
    }

    override fun useItemOn(hand: AgentInteractionHand, hit: AgentBlockHitResult): Boolean =
        handle.performUseItemOn(hand.toMinecraft(), hit.toMinecraft(), ::touched)

    override fun useItem(hand: AgentInteractionHand): Boolean = handle.performUseItem(hand.toMinecraft())

    override fun simulate(input: SimulatedInput, yRot: Float): PlayerSimulation.Steered =
        SimulatedPlayer.fromPlayer(handle, input, TRAITS.navigatesInMovementTick, simulationHooks)
            .also { it.yRot = yRot }

    override fun interact(entity: AgentEntity, hand: AgentInteractionHand): Boolean {
        val target = entity.toMinecraft()
        val game = hand.toMinecraft()
        val stack = handle.getItemInHand(game)
        if (!stack.isItemEnabled(handle.level().enabledFeatures())) return false
        val animation = stack.interactAnimation
        val result = handle.interactOn(target, game, target.boundingBox.center.subtract(target.position()))
        if (result is InteractionResult.Success && result.shouldSwing()) {
            handle.swingAndResetAttackStrength(game, animation, false)
        }
        return result.consumesAction()
    }

    override val teleporter: Teleporter = PositionTeleporter(handle)

    override var anchored: Boolean
        get() = handle.anchored
        set(value) {
            handle.setAnchored(value)
        }

    override var knockback: Boolean
        get() = handle.knockback
        set(value) {
            handle.knockback = value
        }

    override var immortal: Boolean
        get() = handle.immortal
        set(value) {
            handle.immortal = value
        }

    override var tabEntry: Boolean
        get() = handle.tabEntry
        set(value) {
            handle.tabEntry = value
        }

    override var isShiftKeyDown: Boolean
        get() = handle.isShiftKeyDown
        set(value) {
            handle.isShiftKeyDown = value
        }

    override var isSprinting: Boolean
        get() = handle.isSprinting
        set(value) {
            handle.holdsSprint = value
            if (!value) handle.isSprinting = false
        }

    override val isOnGround: Boolean
        get() = handle.onGround()

    override val fallDistance: Float
        get() = handle.fallDistance.toFloat()

    override fun rotate(yRot: Float, xRot: Float) {
        handle.look(yRot, xRot)
    }

    override fun teleport(x: Double, y: Double, z: Double, yRot: Float, xRot: Float) {
        handle.moveTo(x, y, z, yRot, xRot)
    }

    override fun push(x: Double, y: Double, z: Double) {
        handle.applyImpulse(x, y, z)
    }

    /**
     * Holds analog movement keys until the next [move] or [press]: [forward] and [strafe] in -1 to 1, [strafe]
     * positive to the left, as a controller would give them; a walking speed below a player's is a [forward] under 1.
     *
     * @agent claude-opus-5-5
     */
    override fun move(forward: Float, strafe: Float, jump: Boolean) {
        handle.forward = forward.coerceIn(-1f, 1f)
        handle.strafe = strafe.coerceIn(-1f, 1f)
        handle.jump = jump
    }

    override fun swing(hand: AgentInteractionHand) {
        handle.swingHand(hand.toMinecraft())
    }

    override fun attack(target: BukkitEntity): Boolean = handle.attackAsPlayer((target as CraftEntity).handle)

    override fun attack(target: AgentEntity) {
        handle.attackAsPlayer(target.toMinecraft())
    }

    /**
     * A spear's jab where the body looks, as the client's stab action (ServerGamePacketListenerImpl): hits whatever
     * is along the main hand item's attack range, then its jab effects such as Lunge. False when it can't jab now.
     *
     * @agent gemini-4-neon
     */
    public fun jab(): Boolean = handle.performJab()

    override fun stab() {
        jab()
    }

    override val attackStrength: Float
        get() = handle.getAttackStrengthScale(0.5f)

    override val isCombat1_8: Boolean
        get() = false

    override fun startUsingItem(hand: AgentInteractionHand): Boolean {
        val mcHand = hand.toMinecraft()
        val item = handle.getItemInHand(mcHand)
        if (item.isEmpty || handle.isUsingItem || handle.cooldowns.isOnCooldown(item)) return false
        handle.startUsingItem(mcHand)
        return handle.isUsingItem
    }

    override fun stopUsingItem() {
        handle.stopUsingItem()
    }

    override fun releaseUsingItem() {
        handle.releaseUsingItem()
    }

    override val isUsingItem: Boolean
        get() = handle.isUsingItem

    override fun swapWithHotbar(inventorySlot: Int, hotbarSlot: Int) {
        clicks.swapWithHotbar(inventorySlot, hotbarSlot)
    }

    override fun swapWithOffhand(inventorySlot: Int) {
        clicks.swapWithOffhand(inventorySlot)
    }

    override fun drop(inventorySlot: Int, wholeStack: Boolean) {
        clicks.drop(inventorySlot, wholeStack)
    }

    override val containerMenu: ContainerMenu?
        get() = handle.containerMenu.takeIf { it !== handle.inventoryMenu }?.toAgent()

    override val inventoryMenu: ContainerMenu
        get() = handle.inventoryMenu.toAgent()

    override fun clickInventory(menuSlot: Int, button: Int, type: AgentContainerInput) {
        if (containerMenu == null) clicks.click(menuSlot, button, type.toMinecraft())
    }

    /**
     * @agent gemini-4-neon
     */
    override fun takeFromContainer(containerSlot: Int) {
        if (containerMenu != null) clicks.click(containerSlot, 0, ContainerInput.QUICK_MOVE)
    }

    /**
     * @agent gemini-4-neon
     */
    override fun clickContainer(containerSlot: Int, button: Int, type: AgentContainerInput) {
        if (containerMenu != null) clicks.click(containerSlot, button, type.toMinecraft())
    }

    /**
     * @agent gemini-4-neon
     */
    override fun selectMerchantTrade(index: Int) {
        val menu = handle.containerMenu as? McMerchantMenu ?: return
        menu.setSelectionHint(index)
        menu.tryMoveItems(index)
    }

    /**
     * @agent gemini-4-neon
     */
    override fun clickMenuButton(buttonId: Int) {
        val menu = handle.containerMenu.takeIf { it !== handle.inventoryMenu } ?: return
        if (menu.clickMenuButton(handle, buttonId)) menu.broadcastChanges()
    }

    override fun closeContainer() {
        if (handle.containerMenu !== handle.inventoryMenu) handle.closeContainer()
    }

    override val isBlocking: Boolean
        get() = handle.isBlocking

    override val minAttackReach: Double
        get() {
            val range = handle.getAttackRangeWith(handle.mainHandItem)
            return max(0.0, (range.effectiveMinRange(handle) - range.hitboxMargin()).toDouble())
        }

    override val maxAttackReach: Double
        get() {
            val range = handle.getAttackRangeWith(handle.mainHandItem)
            return (range.effectiveMaxRange(handle) + range.hitboxMargin()).toDouble()
        }

    public val shieldCooldown: Int
        get() {
            val cooldowns = handle.cooldowns
            return InteractionHand.entries.maxOf { hand ->
                val item = handle.getItemInHand(hand)
                if (item.has(DataComponents.BLOCKS_ATTACKS)) {
                    cooldowns.getRemainingCooldown(cooldowns.getCooldownGroup(item))
                } else {
                    0
                }
            }
        }

    override fun launch(item: BukkitItemStack): Projectile? =
        handle.launch(CraftItemStack.asNMSCopy(item))?.bukkitEntity as? Projectile

    override fun placeBlock(against: Block, face: BlockFace, item: BukkitItemStack): Boolean =
        handle.performPlaceBlock(against, face, item, ::touched)

    override fun destroyProgress(block: Block): Float {
        val pos = block.blockPos()
        return handle.level().getBlockState(pos).getDestroyProgress(handle, handle.level(), pos)
    }

    override fun showDestroyProgress(block: Block, progress: Float) {
        val stage = if (progress < 0f) -1 else minOf(9, (progress * 10).toInt())
        handle.level().destroyBlockProgress(handle.id, block.blockPos(), stage)
    }

    override fun destroyBlock(block: Block): Boolean {
        if (!handle.gameMode.destroyBlock(block.blockPos())) return false
        handle.swingHand(InteractionHand.MAIN_HAND)
        return true
    }

    override fun useItemOn(block: Block, face: BlockFace, item: BukkitItemStack): Boolean {
        if (item.type.isAir) return false
        handle.holdInMainHand(item)
        return handle.performUseItemOn(InteractionHand.MAIN_HAND, block.hitOn(face), ::touched)
    }

    override fun useItem(item: BukkitItemStack): Boolean {
        if (item.type.isAir) return false
        handle.holdInMainHand(item)
        return handle.performUseItem(InteractionHand.MAIN_HAND)
    }

    override val turnsAtOnce: Boolean
        get() = handle.isFallFlying

    override fun remove() {
        if (!handle.isRemoved) handle.discard()
    }

    private companion object {
        private val TRAITS = BodyTraits(
            jumpClimbsLadders = true,
            exactSimulation = false,
            navigatesInMovementTick = false,
        )
    }
}
