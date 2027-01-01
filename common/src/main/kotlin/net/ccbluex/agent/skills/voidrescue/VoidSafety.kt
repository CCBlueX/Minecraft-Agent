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

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.getDirectionalInputTowards
import net.ccbluex.agent.math.horizontalDistanceTo
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.AgentBody
import net.ccbluex.agent.skills.ItemMatch
import net.ccbluex.agent.skills.Throws
import net.ccbluex.agent.skills.hold
import net.ccbluex.agent.skills.slotOf
import net.ccbluex.agent.world.Input
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.item.Items

/**
 * The built-in [VoidRescue]. On the ground it holds back moves that would drop the agent into the void, as little as
 * keeps it up ([EdgeHold]), except while the navigator bridges on purpose. That includes ticks without keys: a
 * player let go of at an edge, such as when a plan changes, slides on with its momentum. Once a fall into the void is
 * under way, knocked off or stepped off, it puts blocks under the fall ([Clutch]), else steers back towards the last
 * safe ground in the air and throws an ender pearl back to it or its spawn.
 *
 * From LiquidBounce: [VoidSafety.kt](https://github.com/CCBlueX/LiquidBounce/blob/e603d93ac11c603588968fa504b27a5393341104/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/player/gamebot/VoidSafety.kt#L67-L73)
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal class VoidSafety : VoidRescue {

    private var safeGround: Vec3? = null
    private var falling = false
    private var pearlAt = 0L
    private val freeFall = FreeFall()

    override val isRescuing: Boolean
        get() = falling

    /** @agent gemini-4-neon */
    override fun tick(agent: Agent) {
        val body = agent.body
        val player = body.player
        freeFall.tick(player.y)
        if (isFlying(agent)) {
            endFall(agent)
            return
        }
        val position = player.position()
        if (player.onGround()) {
            val slipping = safeGround != null &&
                player.deltaMovement.horizontalDistanceSqr() >= AT_REST &&
                EdgeHold.fallsIntoVoid(body, Input.EMPTY, safeWalk = false)
            if (!EdgeHold.isOverVoid(player, position) && !slipping) safeGround = position
            endFall(agent)
            return
        }
        if (!falling && EdgeHold.fallsIntoVoid(body, Input.EMPTY, untilLanding = true)) {
            val ground = safeGround
            val recoverable = ground != null &&
                position.y >= ground.y - AIR_RECOVER_DROP &&
                !EdgeHold.fallsIntoVoid(body, steering(position, ground, body.inputYRot), untilLanding = true)
            if (!recoverable) {
                falling = true
                agent.logger.debug("Falling into the void at {}", position)
            }
        }
        if (!falling) return

        agent.takeMovement()
        safeGround?.let { agent.press(steering(player.position(), it, body.inputYRot), exact = true) }
        if (!Clutch.tick(agent)) throwPearlBack(agent)
    }

    /** @agent gemini-4-neon */
    override fun letGo(agent: Agent) {
        endFall(agent)
    }

    /** @agent gemini-4-neon */
    override fun guard(agent: Agent, input: Input): Input {
        val body = agent.body
        val player = body.player
        if (falling || isFlying(agent) || agent.navigator.isBuilding) return input
        if (!player.onGround()) return guardAir(body, player.position(), input)
        if (input == Input.EMPTY && player.deltaMovement.horizontalDistanceSqr() < AT_REST) return input
        val hold = EdgeHold.of(body, input)
        if (hold == EdgeHold.NONE) return input
        val driftingOff = player.deltaMovement.horizontalDistanceSqr() >= AT_REST &&
            EdgeHold.fallsIntoVoid(body, Input.EMPTY, safeWalk = false)
        if (hold == EdgeHold.STOP || driftingOff) {
            inwardRecovery(body, player.position())?.let { return it }
        }
        body.safeWalk = true
        agent.logger.debug("Held at a void edge: {}", hold)
        return when (hold) {
            EdgeHold.NONE, EdgeHold.SAFE_WALK -> input
            EdgeHold.NO_JUMP -> with(EdgeHold) { input.withoutJump() }
            EdgeHold.STOP -> Input(false, false, false, false, false, input.shift || input == Input.EMPTY, false)
        }
    }

    private fun inwardRecovery(body: AgentBody, position: Vec3): Input? {
        val vel = body.player.deltaMovement
        val target = safeGround?.takeIf { it.horizontalDistanceTo(position) > RECOVERY_MIN_DIST }
            ?: vel.takeIf { it.horizontalDistanceSqr() >= AT_REST }
                ?.let { position.subtract(it.x * RECOVERY_BRAKE_SCALE, 0.0, it.z * RECOVERY_BRAKE_SCALE) }
            ?: return null
        val rescue = steering(position, target, body.inputYRot)
        if (!EdgeHold.fallsIntoVoid(body, rescue, safeWalk = false)) return rescue
        if (!EdgeHold.fallsIntoVoid(body, rescue, safeWalk = true)) {
            body.safeWalk = true
            return rescue
        }
        return null
    }

    private fun guardAir(body: AgentBody, position: Vec3, input: Input): Input {
        val ground = safeGround ?: return input
        if (position.y < ground.y - AIR_RECOVER_DROP) return input
        return if (EdgeHold.fallsIntoVoid(body, input, untilLanding = true)) {
            steering(position, ground, body.inputYRot)
        } else {
            input
        }
    }

    /**
     * Aims a pearl back towards the last safe ground or the spawn, whichever is nearer, onto whatever ground a throw
     * that way comes down on; throws once the sent rotation lands one.
     *
     * @agent gemini-4-neon
     */
    private fun throwPearlBack(agent: Agent) {
        val body = agent.body
        val player = body.player
        val ground = safeGround ?: return
        val slot = if (agent.ticks >= pearlAt && player.y <= ground.y - PEARL_DROP) {
            player.inventory.slotOf(PEARL)
        } else {
            -1
        }
        if (slot < 0) return

        val at = player.position()
        val place = listOfNotNull(ground, agent.senses?.ownSpawn)
            .filter { it.horizontalDistanceTo(at) <= PEARL_RANGE }
            .minByOrNull { it.horizontalDistanceTo(at) }
            ?: return
        val players = body.players()
        val aim = Throws.pearlToGround(body.level, player, place, players) ?: return
        body.hold(slot)
        body.look(aim, LookPurpose.STEER)
        val lands = Throws.pearlLands(body.level, player, body.sentRotation, players)
        if (lands && body.useItem(InteractionHand.MAIN_HAND)) {
            pearlAt = agent.ticks + PEARL_TICKS
            agent.decide("Pearl back", 1.0, "towards ${BlockPos.containing(place)}")
        }
    }

    private fun endFall(agent: Agent) {
        if (!falling) return
        falling = false
        agent.body.releaseHotbarSlot()
    }

    companion object {
        /**
         * Blocks below a player searched for something to land on.
         */
        const val VOID_DEPTH = 40.0

        /**
         * Squared blocks a tick below which a player on the ground counts as standing still.
         */
        private const val AT_REST = 1.0E-6

        private const val PEARL_RANGE = 36.0
        private const val PEARL_TICKS = 40L

        /**
         * How far below the last safe ground a pearl is thrown, once a block below the feet no longer goes in.
         */
        private const val PEARL_DROP = 1.0
        private const val AIR_RECOVER_DROP = 0.1
        private const val RECOVERY_MIN_DIST = 0.4
        private const val RECOVERY_BRAKE_SCALE = 8.0
        private val PEARL = ItemMatch.of(Items.ENDER_PEARL)

        /**
         * The keys a player falling at [here] holds for air control towards [ground], moving along [yRot].
         *
         * @agent claude-opus-5-5
         * @agent gemini-4-neon
         */
        fun steering(here: Vec3, ground: Vec3, yRot: Float): Input {
            val keys = getDirectionalInputTowards(ground.subtract(here), yRot)
            return Input(
                keys.forward,
                keys.backward,
                keys.left,
                keys.right,
                keys.jump,
                keys.shift,
                keys.forward && !keys.shift,
            )
        }
    }

    /**
     * Creative flight, an elytra glide, or the host's flight such as a fly module while it holds the player up: one
     * that is on while the player falls freely does not count, so the fall is caught as any other.
     */
    private fun isFlying(agent: Agent): Boolean {
        val player = agent.body.player
        val hostFlies = agent.body.isFlying && !freeFall.isFalling
        return player.abilities.flying || player.isFallFlying || hostFlies
    }
}
