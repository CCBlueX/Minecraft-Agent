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

package net.ccbluex.agent.skills.voidrescue

import net.ccbluex.agent.natives.BlockRegistry
import net.ccbluex.agent.natives.LedgeStop
import net.ccbluex.agent.natives.LiveBlocks
import net.ccbluex.agent.natives.NativeException
import net.ccbluex.agent.natives.NativeLibrary
import net.ccbluex.agent.natives.PlayerActions
import net.ccbluex.agent.natives.PlayerInput
import net.ccbluex.agent.natives.PlayerSenses
import net.ccbluex.agent.natives.RescueControl
import net.ccbluex.agent.natives.SharedLevel
import net.ccbluex.agent.natives.SharedPlayer
import net.ccbluex.agent.natives.UseItemResult
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.simulation.SimulationHooks
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.world.BlockHitResult
import net.ccbluex.agent.world.Input
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.entity.Inventory

/**
 * A void rescue the library decides, on the blocks it copied for walking or fighting. [kotlin] watches the player
 * until there are any, and under a changed movement.
 *
 * @agent claude-opus-5-6
 */
internal class NativeVoidRescue(private val kotlin: VoidSafety) : VoidRescue, PlayerActions {
    private var registry: BlockRegistry? = null
    private var rescuer: RescueControl? = null
    private var isWatching = false
    private var isFalling = false
    private var hasFailed = false
    private val freeFall = FreeFall()

    /**
     * The agent of the running tick.
     */
    private var agent: Agent? = null

    override val isRescuing: Boolean get() = isFalling || kotlin.isRescuing

    override fun tick(agent: Agent) {
        val player = agent.body.player
        freeFall.tick(player.y)
        val blocks = blocks(agent)
        if (blocks == null || !isWatching && (!player.onGround() || kotlin.isRescuing)) return leaveToKotlin(agent)
        isWatching = true
        if (freeFall.isFlying(agent.body)) return endFall(agent)
        this.agent = agent
        try {
            watch(agent, blocks)
        } catch (e: NativeException) {
            agent.logger.warn("The native library stopped watching for the void", e)
            hasFailed = true
            leaveToKotlin(agent)
        } finally {
            this.agent = null
        }
    }

    private fun leaveToKotlin(agent: Agent) {
        isWatching = false
        isFalling = false
        kotlin.tick(agent)
    }

    private fun blocks(agent: Agent): LiveBlocks? {
        val body = agent.body
        val canWatch = !hasFailed && NativeLibrary.isAvailable && body.player is SharedPlayer &&
            body.simulationHooks === SimulationHooks.VANILLA
        return if (canWatch) (body.level as? SharedLevel)?.liveBlocks else null
    }

    private fun rescuer(registry: BlockRegistry): RescueControl {
        rescuer?.takeIf { this.registry === registry }?.let { return it }
        this.registry = registry
        return RescueControl(PlayerSenses(registry), this).also { rescuer = it }
    }

    private fun watch(agent: Agent, blocks: LiveBlocks) {
        val body = agent.body
        val player = body.player
        val traits = player.motionTraits()
        val terrain = blocks.terrainAt(player.blockPosition(), traits) ?: return leaveToKotlin(agent)
        val rescuer = rescuer(blocks.registry)
        if (!player.onGround()) {
            val near = body.players().filter { it !== player && it.distanceToSqr(player) < NEAR * NEAR }
            rescuer.senses.show(player, near)
        }
        (player as SharedPlayer).copyTo(rescuer.body.player)
        traits.write(rescuer.body.traits)
        rescuer.body.setView(body.sentRotation, body.inputYRot, player.blockInteractionRange())
        if (!rescuer.tick(terrain, body.isUsingItem, agent.senses?.ownSpawn)) {
            return endFall(agent)
        }
        if (!isFalling) agent.logger.debug("Falling into the void at {}", player.position())
        isFalling = true
        agent.press(rescuer.body.input(body.inputYRot), exact = true)
        rescuer.body.look?.let { body.look(it, LookPurpose.STEER) }
    }

    override fun letGo(agent: Agent) {
        kotlin.letGo(agent)
        endFall(agent)
    }

    private fun endFall(agent: Agent) {
        if (!isFalling) return
        isFalling = false
        agent.body.releaseHotbarSlot()
    }

    override fun guard(agent: Agent, input: Input): Input {
        val body = agent.body
        val blocks = if (isWatching) blocks(agent) else null
        val rescuer = rescuer
        if (blocks == null || rescuer == null) return kotlin.guard(agent, input)
        val player = body.player
        val isAtRest = player.onGround() && input == Input.EMPTY && VoidSafety.isAtRest(player.deltaMovement)
        if (isAtRest || isFalling || freeFall.isFlying(body) || agent.navigator.isBuilding) return input
        val isSprinting = input != Input.EMPTY && (player.isSprinting || !input.shift && input.forward)
        val sprinting = with(input) { Input(forward, backward, left, right, jump, shift, isSprinting) }
        val keys = PlayerInput(sprinting, body.inputYRot, body.sentRotation.xRot)
        val held = try {
            val terrain = blocks.terrainAt(player.blockPosition(), player.motionTraits())
                ?: return kotlin.guard(agent, input)
            rescuer.guard(terrain, keys)
        } catch (e: NativeException) {
            agent.logger.warn("The native library stopped watching for the void", e)
            hasFailed = true
            return input
        }
        if (held === keys) return input
        if (held.ledgeStop == LedgeStop.ALWAYS) body.safeWalk = true
        agent.logger.debug("Held at a void edge: {}", held.keys)
        return if (held.keys == keys.keys) input else held.keys
    }

    override fun select(slot: Int) {
        agent?.body?.selectHotbarSlot(slot)
    }

    override fun swap(slot: Int, hotbar: Int) {
        val body = agent?.body ?: return
        if (hotbar == Inventory.SLOT_OFFHAND) body.swapWithOffhand(slot) else body.swapWithHotbar(slot, hotbar)
    }

    override fun useItem(hand: InteractionHand): UseItemResult {
        val agent = agent ?: return UseItemResult.REFUSED
        if (!agent.body.useItem(hand)) return UseItemResult.REFUSED
        agent.decide("Pearl back", 1.0, "falling at ${agent.body.player.blockPosition()}")
        return UseItemResult.DONE
    }

    override fun useItemOn(hit: BlockHitResult): Boolean {
        val agent = agent ?: return false
        val isPlaced = agent.navigator.useItemOn(InteractionHand.MAIN_HAND, hit)
        if (isPlaced) agent.decide("Clutch block", 1.0, "falling at ${hit.blockPos.relative(hit.direction).y}")
        return isPlaced
    }

    override fun releaseItem() {
        agent?.body?.releaseUsingItem()
    }

    private companion object {
        const val NEAR = 40.0
    }
}
