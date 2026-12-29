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
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.ItemMatch
import net.ccbluex.agent.skills.diggingSlot
import net.ccbluex.agent.skills.market.Economy
import net.ccbluex.agent.skills.slotOf
import net.ccbluex.agent.tick.waitTicks
import net.ccbluex.agent.world.Input
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.block.Fluid
import net.ccbluex.agent.world.entity.MobEffects
import net.ccbluex.agent.world.item.Items
import java.util.function.BooleanSupplier
import kotlin.math.sqrt

/**
 * Multi-dimension SMP portal-trap detection, safe escape routines and dimension-aware `/rtp` and resource-loop hooks:
 * detects obsidian cages, lava/cobweb exit traps, end-crystal/anchor ambushes and portal campers; pre-buffs fire
 * resistance and offhand totem, breaks out via chorus fruit, water or pickaxe, or runs guarded emergency `/home` or
 * `/rtp` once clear of combat tag; and locates Nether quartz/gold/blaze and End chorus targets.
 *
 * @agent gemini-4-neon
 */
@ExperimentalAgentApi
public object PortalSafety {

    private const val FAST_BREAK_HARDNESS = 10f

    /**
     * Finds the nearest Nether or End portal block within [radius] blocks of [center]; null when none is nearby.
     */
    @JvmStatic
    @JvmOverloads
    public fun findNearbyPortal(level: Level, center: BlockPos, radius: Int = 4): BlockPos? =
        DimensionLoops.findNearbyPortal(level, center, radius)

    /**
     * Inspects the area around a nearby Nether or End portal for obsidian cages, lava, cobwebs, crystal/anchor
     * ambushes or camping opponents; returns null when not near a portal or the exit is safe.
     */
    @JvmStatic
    @JvmOverloads
    public fun detectPortalTrap(
        agent: Agent,
        senses: Senses,
        portalRadius: Int = 4,
        ambushRadius: Double = 10.0,
    ): PortalTrap? {
        val level = agent.body.level
        val feet = agent.body.player.blockPosition()
        val portal = DimensionLoops.findNearbyPortal(level, feet, portalRadius) ?: return null
        val hazards = LinkedHashSet<PortalHazardKind>()
        if (DimensionLoops.hasNearbyLava(level, feet, portal)) hazards += PortalHazardKind.LAVA_TRAP
        if (DimensionLoops.hasNearbyCobweb(level, feet, portal)) hazards += PortalHazardKind.COBWEB_TRAP
        val breakTarget = DimensionLoops.detectCageBreakTarget(level, feet, portal)?.also {
            hazards += PortalHazardKind.OBSIDIAN_CAGE
        }
        if (DimensionLoops.hasCrystalOrAnchorAmbush(level, portal)) hazards += PortalHazardKind.CRYSTAL_AMBUSH
        val camper = DimensionLoops.findPortalCamper(agent, senses, portal, ambushRadius)
        if (camper != null) hazards += PortalHazardKind.PLAYER_AMBUSH
        if (hazards.isEmpty()) return null
        val dimension = level.dimension()
        val hasEscapeTeleport = senses.commands.teleport.home != null || dimensionRtpPlan(senses, dimension) != null
        val severe = PortalHazardKind.OBSIDIAN_CAGE in hazards ||
            PortalHazardKind.CRYSTAL_AMBUSH in hazards ||
            PortalHazardKind.PLAYER_AMBUSH in hazards
        return PortalTrap(
            portalPos = portal,
            dimensionId = dimension,
            hazards = hazards,
            breakTarget = breakTarget,
            camper = camper,
            shouldEmergencyTeleport = !senses.isCombatTagged && severe && hasEscapeTeleport,
        )
    }

    /**
     * Determines the next escape action for [trap] without executing side effects, letting callers branch between
     * reactive tick defense and suspend warmup teleports.
     */
    @JvmStatic
    public fun planStep(agent: Agent, senses: Senses, trap: PortalTrap): PortalEscapeAction {
        val player = agent.body.player
        val level = agent.body.level
        val needsFireRes = PortalHazardKind.LAVA_TRAP in trap.hazards &&
            !player.hasEffect(MobEffects.FIRE_RESISTANCE) &&
            CombatBuffs.findFireResistanceSlot(player) != null
        val canWater = level.dimension() != Level.NETHER &&
            player.inventory.slotOf(ItemMatch.of(Items.WATER_BUCKET)) >= 0 &&
            (PortalHazardKind.LAVA_TRAP in trap.hazards || PortalHazardKind.COBWEB_TRAP in trap.hazards)
        return when {
            needsFireRes -> PortalEscapeAction.PRE_BUFF_FIRE_RESISTANCE
            PortalHazardKind.CRYSTAL_AMBUSH in trap.hazards -> PortalEscapeAction.EVADE_AMBUSH
            canWater -> PortalEscapeAction.WATER_CLEAR
            PortalHazardKind.COBWEB_TRAP in trap.hazards -> PortalEscapeAction.BREAK_CAGE
            PortalHazardKind.OBSIDIAN_CAGE in trap.hazards -> planCageEscape(agent, senses, trap)
            PortalHazardKind.PLAYER_AMBUSH in trap.hazards -> planAmbushEscape(senses, trap)
            PortalHazardKind.LAVA_TRAP in trap.hazards -> PortalEscapeAction.EVADE_AMBUSH
            else -> PortalEscapeAction.NONE
        }
    }

    /**
     * Executes one reactive tick to defend against and escape [trap]: equips offhand totem, pre-buffs fire resistance,
     * clears lava/cobwebs, eats chorus fruit, breaks out of cages or evades portal campers. Never sends teleport
     * commands directly so combat-tag discipline stays strictly enforced.
     */
    @JvmStatic
    public fun escapeStep(agent: Agent, senses: Senses, trap: PortalTrap): PortalEscapeAction {
        agent.skills.fight?.disengage()
        Combat.ensureOffhandTotem(agent)
        val action = planStep(agent, senses, trap)
        when (action) {
            PortalEscapeAction.PRE_BUFF_FIRE_RESISTANCE -> applyFireResBuff(agent)
            PortalEscapeAction.WATER_CLEAR -> applyWaterClear(agent, senses, trap)
            PortalEscapeAction.CHORUS_ESCAPE -> applyChorusEscape(agent, senses, trap)
            PortalEscapeAction.BREAK_CAGE -> applyBreakEscape(agent, senses, trap)
            PortalEscapeAction.EVADE_AMBUSH -> applyAmbushEvasion(agent, senses, trap)
            PortalEscapeAction.EQUIP_TOTEM,
            PortalEscapeAction.EMERGENCY_TELEPORT,
            PortalEscapeAction.NONE,
            -> Unit
        }
        return action
    }

    /**
     * Runs multi-tick trapped-portal defense until free of [detectPortalTrap], [abort] fires, or [maxTicks] elapse:
     * combines reactive pre-buffing, chorus/water/pickaxe breakout and guarded emergency `/home` or dimension-aware
     * `/rtp` once clear of combat tag. Returns true when escaped safely.
     */
    @JvmStatic
    @JvmOverloads
    public suspend fun escape(
        agent: Agent,
        senses: Senses,
        options: Options = Options(),
        maxTicks: Int = 140,
        abort: BooleanSupplier = BooleanSupplier { false },
    ): Boolean {
        for (tick in 0 until maxTicks) {
            if (abort.asBoolean || !agent.body.player.isAlive) return false
            val trap = detectPortalTrap(agent, senses)
            if (trap == null) {
                agent.body.stopDestroy()
                agent.body.releaseHotbarSlot()
                return true
            }
            val action = escapeStep(agent, senses, trap)
            if (action == PortalEscapeAction.EMERGENCY_TELEPORT && !senses.isCombatTagged) {
                if (runEmergencyTeleport(agent, senses, options, abort)) return true
            }
            waitTicks(1)
        }
        agent.body.stopDestroy()
        agent.body.releaseHotbarSlot()
        return detectPortalTrap(agent, senses) == null
    }

    /**
     * Builds a dimension-aware `/rtp` command and menu plan for [dimensionId], preferring explicit entries in
     * [TeleportCommands.dimensionRandomTeleport] and falling back to dimension-matched menu selection.
     */
    @JvmStatic
    @JvmOverloads
    public fun dimensionRtpPlan(senses: Senses, dimensionId: String = Level.OVERWORLD): DimensionRtpPlan? =
        DimensionLoops.rtpPlan(senses, dimensionId)

    /**
     * Locates dimension-native resource nodes around [center] within [range]: Nether quartz/gold ores and blazes in
     * [Level.NETHER], chorus flowers/plants in [Level.END], and ripe stalk crops in [Level.OVERWORLD].
     */
    @JvmStatic
    @JvmOverloads
    public fun findDimensionResources(
        level: Level,
        center: BlockPos,
        range: Double = 16.0,
    ): List<DimensionResourceTarget> = DimensionLoops.findResources(level, center, range)

    /**
     * Picks the highest-value resource loop for [dimensionId] using [economy] quotes/orders when supplied.
     */
    @JvmStatic
    @JvmOverloads
    public fun recommendedResourceKind(
        dimensionId: String,
        economy: Economy? = null,
    ): DimensionResourceKind = DimensionLoops.recommendedKind(dimensionId, economy)

    private fun planAmbushEscape(senses: Senses, trap: PortalTrap): PortalEscapeAction =
        if (trap.shouldEmergencyTeleport && !senses.isCombatTagged) {
            PortalEscapeAction.EMERGENCY_TELEPORT
        } else {
            PortalEscapeAction.EVADE_AMBUSH
        }

    private fun planCageEscape(agent: Agent, senses: Senses, trap: PortalTrap): PortalEscapeAction {
        val player = agent.body.player
        val hasChorus = player.inventory.slotOf(ItemMatch.of(Items.CHORUS_FRUIT)) >= 0 &&
            !player.cooldowns.isOnCooldown(Items.CHORUS_FRUIT)
        if (hasChorus) return PortalEscapeAction.CHORUS_ESCAPE
        if (trap.shouldEmergencyTeleport && !senses.isCombatTagged && !canBreakOutQuickly(agent, trap)) {
            return PortalEscapeAction.EMERGENCY_TELEPORT
        }
        return if (trap.breakTarget != null) PortalEscapeAction.BREAK_CAGE else PortalEscapeAction.NONE
    }

    private fun canBreakOutQuickly(agent: Agent, trap: PortalTrap): Boolean {
        val target = trap.breakTarget ?: return false
        val level = agent.body.level
        val state = level.getBlockState(target)
        val hardness = state.getDestroySpeed(level, target)
        if (hardness < 0f) return false
        if (hardness < FAST_BREAK_HARDNESS) return true
        val digSlot = agent.diggingSlot(state)
        return digSlot >= 0 && agent.body.player.inventory.getItem(digSlot).isCorrectToolForDrops(state) &&
            trap.camper == null
    }

    private suspend fun runEmergencyTeleport(
        agent: Agent,
        senses: Senses,
        options: Options,
        abort: BooleanSupplier,
    ): Boolean {
        val homeCmd = senses.commands.teleport.home
        if (homeCmd != null) {
            val outcome = Teleports.teleport(
                agent = agent,
                senses = senses,
                command = homeCmd,
                options = options.teleport,
                cancelled = abort,
            )
            if (outcome is TeleportOutcome.Arrived) return true
        }
        val rtp = dimensionRtpPlan(senses, agent.body.level.dimension()) ?: return false
        val outcome = Teleports.teleport(
            agent = agent,
            senses = senses,
            command = rtp.command,
            menuSteps = rtp.menuSteps,
            options = options.teleport,
            cancelled = abort,
        )
        return outcome is TeleportOutcome.Arrived
    }

    private fun applyFireResBuff(agent: Agent) {
        val fireRes = CombatBuffs.findFireResistanceSlot(agent.body.player) ?: return
        CombatBuffs.applyBuffStep(agent, fireRes.first, fireRes.second)
    }

    private fun applyWaterClear(agent: Agent, senses: Senses, trap: PortalTrap) {
        val kind = if (PortalHazardKind.LAVA_TRAP in trap.hazards) TrapKind.LAVA else TrapKind.COBWEB
        TrapEscape.escapeStep(agent, senses, TrapSituation(kind, agent.body.player.blockPosition()))
    }

    private fun applyChorusEscape(agent: Agent, senses: Senses, trap: PortalTrap) {
        val target = trap.breakTarget ?: agent.body.player.blockPosition().north()
        TrapEscape.escapeStep(agent, senses, TrapSituation(TrapKind.BOXED_IN, target))
    }

    private fun applyBreakEscape(agent: Agent, senses: Senses, trap: PortalTrap) {
        if (PortalHazardKind.COBWEB_TRAP in trap.hazards) {
            val web = DimensionLoops.findCobwebPos(agent.body.level, agent.body.player.blockPosition())
                ?: agent.body.player.blockPosition()
            TrapEscape.escapeStep(agent, senses, TrapSituation(TrapKind.COBWEB, web))
            return
        }
        val target = trap.breakTarget ?: return
        TrapEscape.escapeStep(agent, senses, TrapSituation(TrapKind.BOXED_IN, target))
    }

    private fun applyAmbushEvasion(agent: Agent, senses: Senses, trap: PortalTrap) {
        if (PortalHazardKind.CRYSTAL_AMBUSH in trap.hazards) {
            PvpHazards.detect(agent, senses, trap.camper)?.let {
                Combat.evadeStep(agent, it)
                return
            }
        }
        val camper = trap.camper
        if (camper != null) {
            val player = agent.body.player
            val canPearl = player.inventory.countItem(Items.ENDER_PEARL) > 0 &&
                !player.cooldowns.isOnCooldown(Items.ENDER_PEARL)
            Combat.fleeStep(agent, camper, usePearl = canPearl, useElytra = CombatCounterplay.canElytraEscape(agent))
            return
        }
        if (PortalHazardKind.LAVA_TRAP in trap.hazards) {
            val feet = agent.body.player.blockPosition()
            val level = agent.body.level
            val standingInLava = level.getFluidState(feet).type == Fluid.LAVA ||
                level.getBlockState(feet).`is`(Blocks.LAVA)
            if (standingInLava) {
                TrapEscape.escapeStep(agent, senses, TrapSituation(TrapKind.LAVA, feet))
            } else {
                stepAwayFromPortal(agent, trap.portalPos)
            }
        }
    }

    private fun stepAwayFromPortal(agent: Agent, portalPos: BlockPos) {
        val pos = agent.body.player.position()
        val dx = pos.x - (portalPos.x + 0.5)
        val dz = pos.z - (portalPos.z + 0.5)
        val len = sqrt(dx * dx + dz * dz)
        val dirX = if (len > 0.1) dx / len else 1.0
        val dirZ = if (len > 0.1) dz / len else 0.0
        val away = Vec3(pos.x + dirX * 6.0, pos.y, pos.z + dirZ * 6.0)
        agent.walkTo(away, 1.0)
        agent.body.press(
            Input(
                forward = true,
                backward = false,
                left = false,
                right = false,
                jump = false,
                shift = false,
                sprint = true,
            ),
            exact = false,
        )
    }
}
