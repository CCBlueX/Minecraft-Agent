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

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.world.entity.Player

/**
 * High-burst modern PvP hazard requiring immediate positional evasion, blast cover or shielding.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public enum class HazardKind {
    END_CRYSTAL,
    RESPAWN_ANCHOR,
    MACE_DROP,
}

/**
 * Combat and disengagement decision for an SMP tick.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public sealed interface CombatDecision {

    /**
     * Engage [target] with the agent's combat ability.
     *
     * @agent gemini-4-neon
     */
    public data class Fight(public val target: Player) : CombatDecision

    /**
     * Swap to a carried axe at [axeSlot] to disable [target]'s raised shield, then swap to [followUpSlot] for the
     * follow-up strike.
     *
     * @agent gemini-4-neon
     */
    public data class BreakShield @JvmOverloads constructor(
        public val target: Player,
        public val axeSlot: Int,
        public val followUpSlot: Int = -1,
    ) : CombatDecision

    /**
     * Evade an immediate burst threat ([hazard]) centered at [origin], optionally raising a shield, elevating feet
     * or placing a foot-level blast-cover block at [coverPos].
     *
     * @agent gemini-4-neon
     */
    public data class EvadeHazard @JvmOverloads constructor(
        public val hazard: HazardKind,
        public val origin: Vec3,
        public val raiseShield: Boolean = false,
        public val elevate: Boolean = false,
        public val coverPos: BlockPos? = null,
    ) : CombatDecision

    /**
     * Disengage from [threat] for [reason], optionally throwing an escape pearl when [usePearl] is true or launching
     * an elytra firework burst when [useElytra] is true.
     *
     * @agent gemini-4-neon
     */
    public data class Flee @JvmOverloads constructor(
        public val threat: Player,
        public val usePearl: Boolean,
        public val reason: String,
        public val useElytra: Boolean = false,
    ) : CombatDecision

    /**
     * Escape an active cobweb, lava or box-in PvP [trap] before resuming movement or combat.
     *
     * @agent gemini-4-neon
     */
    public data class EscapeTrap(public val trap: TrapSituation) : CombatDecision

    /**
     * Consume a pre-combat or mid-combat [buff] from inventory [slot] while maintaining distance from [threat].
     *
     * @agent gemini-4-neon
     */
    public data class ApplyBuff @JvmOverloads constructor(
        public val buff: BuffKind,
        public val slot: Int,
        public val threat: Player? = null,
    ) : CombatDecision

    /**
     * Remain alert without running blocked commands until the remaining [remainingTicks] of combat tag expire.
     *
     * @agent gemini-4-neon
     */
    public data class HoldOutTag(public val remainingTicks: Int) : CombatDecision

    /**
     * No PvP threat or active combat tag.
     *
     * @agent gemini-4-neon
     */
    public data object Clear : CombatDecision
}
