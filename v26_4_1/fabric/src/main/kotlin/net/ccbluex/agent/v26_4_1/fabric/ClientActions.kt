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

package net.ccbluex.agent.v26_4_1.fabric

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.ccbluex.agent.world.BlockHitResult
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.entity.Entity
import net.minecraft.client.Minecraft
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.component.DataComponents
import net.minecraft.network.protocol.game.ServerboundPunchPacket
import net.minecraft.world.InteractionResult
import net.minecraft.world.phys.EntityHitResult
import net.minecraft.world.InteractionHand as McInteractionHand

/**
 * Block breaking, item use, entity attack and interaction actions delegated by [ClientBody].
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal class ClientActions(
    private val body: ClientBody,
    private val view: ClientView,
) {

    private val minecraft: Minecraft
        get() = Minecraft.getInstance()

    private val localPlayer: LocalPlayer
        get() = checkNotNull(minecraft.player) { "There is no local player" }

    var isDestroying: Boolean = false
        private set

    fun startDestroy(pos: BlockPos, face: Direction): Boolean {
        val gameMode = minecraft.gameMode ?: return false
        val started = gameMode.startDestroyBlock(pos.toMinecraft(), face.toMinecraft())
        isDestroying = gameMode.isDestroying
        swingAttack()
        return started
    }

    fun continueDestroy(pos: BlockPos, face: Direction): Boolean {
        val gameMode = minecraft.gameMode ?: return false
        val continued = gameMode.continueDestroyBlock(pos.toMinecraft(), face.toMinecraft())
        isDestroying = gameMode.isDestroying
        if (continued) {
            swingAttack()
        }
        return continued
    }

    fun stopDestroy() {
        isDestroying = false
        minecraft.gameMode?.takeIf { it.isDestroying }?.stopDestroyBlock()
    }

    fun useItemOn(hand: InteractionHand, hit: BlockHitResult): Boolean {
        val gameMode = minecraft.gameMode ?: return false
        val player = localPlayer
        val game = hand.toMinecraft()
        val stack = player.getItemInHand(game)
        val count = stack.count
        val result = facing(player, body.sentRotation) { gameMode.useItemOn(player, game, hit.toMinecraft()) }
        if (result !is InteractionResult.Success) {
            return false
        }

        if (result.swingSource() == InteractionResult.SwingSource.PREDICTED) {
            player.swing(game, stack.interactAnimation, false)
            if (!stack.isEmpty && (stack.count != count || player.hasInfiniteMaterials())) {
                player.itemUsed(game)
            }
        }
        return true
    }

    /** @agent claude-opus-5-6 */
    fun useItem(hand: InteractionHand): Boolean {
        val gameMode = minecraft.gameMode ?: return false
        val player = localPlayer
        val game = hand.toMinecraft()
        val stack = player.getItemInHand(game)
        if (stack.isEmpty) {
            return false
        }

        val result = facing(player, view.activeRotation) { gameMode.useItem(player, game) }
        view.holdRotation()
        if (result !is InteractionResult.Success) {
            return false
        }

        if (result.swingSource() == InteractionResult.SwingSource.PREDICTED) {
            player.swing(game, stack.interactAnimation, false)
        }
        player.itemUsed(game)
        keepUsing(body, player.isUsingItem)
        return true
    }

    /**
     * Hits [target], with a weapon the game only stabs with whatever is where the player looks.
     *
     * @agent claude-opus-5-6
     */
    fun attack(target: Entity) {
        val gameMode = minecraft.gameMode ?: return
        if (stab()) return
        gameMode.attack(localPlayer, target.toMinecraft())
        swingAttack()
    }

    /**
     * @agent claude-opus-5-6
     */
    fun stab(): Boolean {
        val stack = localPlayer.mainHandItem
        val weapon = stack.get(DataComponents.PIERCING_WEAPON) ?: return false
        minecraft.gameMode?.piercingAttack(stack.attackAnimation, weapon)
        return true
    }

    fun swing(hand: InteractionHand) {
        val player = localPlayer
        val game = hand.toMinecraft()
        player.swing(game, player.getItemInHand(game).attackAnimation, false)
    }

    fun interact(entity: Entity, hand: InteractionHand): Boolean {
        val gameMode = minecraft.gameMode ?: return false
        val player = localPlayer
        val target = entity.toMinecraft()
        val game = hand.toMinecraft()
        val eye = player.eyePosition
        val box = target.boundingBox.inflate(target.pickRadius.toDouble())
        val reach = body.sentRotation.viewVector.toMinecraft().scale(player.entityInteractionRange())
        val point = box.clip(eye, eye.add(reach)).orElse(box.center)
        val result = gameMode.interact(player, target, EntityHitResult(target, point), game)
        if (result !is InteractionResult.Success) {
            return false
        }
        if (result.swingSource() == InteractionResult.SwingSource.PREDICTED) {
            player.swing(game, player.getItemInHand(game).interactAnimation, false)
        }
        return true
    }

    private fun swingAttack() {
        val player = localPlayer
        player.swing(McInteractionHand.MAIN_HAND, player.mainHandItem.attackAnimation, false)
        player.connection.send(ServerboundPunchPacket.INSTANCE)
    }

    private inline fun <T> facing(player: LocalPlayer, rotation: ViewRotation?, action: () -> T): T {
        if (rotation == null) {
            return action()
        }
        val yRot = player.yRot
        val xRot = player.xRot
        player.yRot = rotation.yRot
        player.xRot = rotation.xRot
        try {
            return action()
        } finally {
            player.yRot = yRot
            player.xRot = xRot
        }
    }
}
