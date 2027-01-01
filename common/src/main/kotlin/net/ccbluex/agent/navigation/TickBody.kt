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

package net.ccbluex.agent.navigation

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.world.BlockHitResult
import net.ccbluex.agent.world.Input
import net.ccbluex.agent.world.InteractionHand

/**
 * [host] with [press] held back until [takePressed], and the one way to the host's clicks on blocks: a click goes out
 * only when the rotation the server has hits that face of that block first ([pick]), unless
 * [Options.canClickThroughBlocks]; else it is refused with false. A dig starts no sooner after the last block broke
 * than the game's own delay between two breaks, which anticheats time.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
internal class TickBody(
    val host: Body,
    private val nanoTime: () -> Long = System::nanoTime,
    private val options: () -> Options,
) : Body by host {

    val ownBlocks = OwnBlocks(host)

    private var pressed: Input? = null

    /**
     * Whether the keys held back are exact, see [Body.press].
     *
     * @agent claude-opus-5-5
     */
    var pressedExact: Boolean = false
        private set

    private var hasBroke = false
    private var brokeAt = 0L
    private var isDigging = false
    private var digFrom = 0L
    private var digTicks = 0

    override fun press(input: Input, exact: Boolean) {
        pressed = input
        pressedExact = exact
    }

    override fun useItemOn(hand: InteractionHand, hit: BlockHitResult): Boolean {
        val seen = if (options().canClickThroughBlocks) hit else pick(hit.blockPos, hit.direction) ?: return false
        ownBlocks.clicked(hand, seen)
        return host.useItemOn(hand, seen)
    }

    /**
     * @agent claude-opus-5-5
     * @agent gemini-4-neon
     */
    override fun startDestroy(pos: BlockPos, face: Direction): Boolean {
        val now = nanoTime()
        if ((hasBroke && now - brokeAt < BREAK_DELAY_NANOS) || !canClick(pos, face)) {
            return false
        }
        val started = host.startDestroy(pos, face)
        if (started) {
            isDigging = true
            digFrom = now
            digTicks = 0
            noteBreak(pos, now)
        }
        return started
    }

    /**
     * @agent claude-opus-5-5
     * @agent gemini-4-neon
     */
    override fun continueDestroy(pos: BlockPos, face: Direction): Boolean {
        if (!canClick(pos, face)) {
            stopDestroy()
            return false
        }
        val now = nanoTime()
        if (!isDigging) {
            isDigging = true
            digFrom = now
            digTicks = 0
        }
        if (digTicks > 0 && digTicks * TICK_NANOS > now - digFrom) {
            return true
        }
        digTicks++
        val continued = host.continueDestroy(pos, face)
        noteBreak(pos, now)
        return continued
    }

    /**
     * @agent gemini-4-neon
     */
    override fun stopDestroy() {
        isDigging = false
        digTicks = 0
        host.stopDestroy()
    }

    /**
     * @agent claude-opus-5-5
     * @agent gemini-4-neon
     */
    private fun noteBreak(pos: BlockPos, now: Long) {
        if (level.getBlockState(pos).getCollisionShape(level, pos).isEmpty) {
            hasBroke = true
            brokeAt = now
            isDigging = false
            digTicks = 0
        }
    }

    fun canClick(pos: BlockPos, face: Direction): Boolean =
        options().canClickThroughBlocks || pick(pos, face) != null

    fun takePressed(): Input? = pressed.also { pressed = null }

    private companion object {
        const val BREAK_DELAY_NANOS = 300_000_000L
        const val TICK_NANOS = 50_000_000L
    }
}
