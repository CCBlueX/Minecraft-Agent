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

@file:OptIn(ExperimentalAgentApi::class)

package net.ccbluex.agent.v26_4_1.fabric.gametest

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.navigation.Options
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.Personality
import net.ccbluex.agent.skills.SkillLevel
import net.ccbluex.agent.skills.Skills
import net.ccbluex.agent.skills.fight.Rules
import net.ccbluex.agent.skills.games.GameMode
import net.ccbluex.agent.world.entity.LivingEntity
import net.ccbluex.gametest.harness.GameTestScope
import net.ccbluex.gametest.harness.action.awaitServer
import net.ccbluex.gametest.harness.action.fill
import net.ccbluex.gametest.harness.action.give
import net.ccbluex.gametest.harness.action.summon
import net.minecraft.client.Minecraft
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.BlockPos
import net.minecraft.world.entity.monster.Monster
import net.minecraft.world.item.Items
import net.minecraft.world.phys.AABB

private const val BRIDGE_Y = 63
private const val CLUTCH_TICKS = 160
private const val COMBAT_TICKS = 600

/**
 * In a void world, a survival agent knocked laterally off a one-thick stone bridge catches itself by placing
 * cobblestone before falling, then defeats three hostile husks inside a walled arena surrounded by void without
 * triggering false void cornering against the walls.
 *
 * @agent gemini-4-neon
 */
internal val voidClutchCombat: GameTestScope.() -> Unit = {
    run("clear $playerName")
    run("kill @e[type=minecraft:husk]")
    run("kill @e[type=minecraft:item]")
    run("difficulty easy")
    run("gamerule minecraft:natural_health_regeneration false")
    fun player(): LocalPlayer = checkNotNull(Minecraft.getInstance().player)
    lateinit var agent: TestAgent
    context.onClient {
        agent = TestAgent(Options(canPlace = true)) { body ->
            Skills.builtIn(body, SkillLevel.HARD, Personality.BALANCED, Rules.DEFAULT)
        }
    }
    try {
        runVoidClutchStage(agent, ::player)
        runEnclosedCombatStage(agent, ::player)
    } finally {
        run("kill @e[type=minecraft:husk]")
        run("kill @e[type=minecraft:item]")
        fill(BlockPos(-8, BRIDGE_Y - 6, -8), BlockPos(8, BRIDGE_Y + 6, 8), "minecraft:air")
        run("item replace entity $playerName armor.chest with minecraft:air")
        run("item replace entity $playerName armor.legs with minecraft:air")
        run("gamerule minecraft:natural_health_regeneration true")
        run("difficulty peaceful")
    }
}

private fun GameTestScope.runVoidClutchStage(agent: TestAgent, player: () -> LocalPlayer) {
    fill(BlockPos(-8, BRIDGE_Y - 6, -8), BlockPos(8, BRIDGE_Y + 6, 8), "minecraft:air")
    fill(BlockPos(-4, BRIDGE_Y, 0), BlockPos(4, BRIDGE_Y, 0), "minecraft:stone")
    awaitServer("block 0 $BRIDGE_Y 0 minecraft:stone")
    give("minecraft:cobblestone", 64)
    awaitClient("cobblestone") { checkNotNull(it.player).inventory.countItem(Items.COBBLESTONE) >= 64 }
    travel(BlockPos(0, BRIDGE_Y + 1, 0), yaw = 180f)
    awaitPlayer(context, 40, "Did not settle on bridge") { it.onGround() }

    val beforeBlocks = carried(Items.COBBLESTONE)
    var launched = false
    var launchTick = 0
    val mode = object : GameMode {
        override val name: String = "VoidClutch"
        override val phase: String = "Clutching"
        override val goal: String? = null
        override fun tick(agent: Agent) {
            launchTick++
            if (!launched && launchTick == 4) {
                launched = true
                val mc = player()
                mc.setPos(0.5, (BRIDGE_Y + 1).toDouble(), 0.96)
                mc.setDeltaMovement(0.0, 0.35, 0.34)
                mc.setOnGround(false)
            }
        }
    }
    agent.play(context, mode, CLUTCH_TICKS, "Did not catch the lateral bridge fall") {
        val mc = player()
        check(mc.y > BRIDGE_Y - 9.0) { "Fell into void at y=${mc.y}" }
        launched && launchTick > 10 && mc.onGround() && mc.inventory.countItem(Items.COBBLESTONE) < beforeBlocks
    }
    val placed = beforeBlocks - carried(Items.COBBLESTONE)
    check(placed > 0) { "Expected live void clutch to place cobblestone" }
    logger.info("VOID_CLUTCH placed={} landedAt={}", placed, context.playerPosition())
}

private fun GameTestScope.runEnclosedCombatStage(agent: TestAgent, player: () -> LocalPlayer) {
    run("clear $playerName")
    fill(BlockPos(-8, BRIDGE_Y - 6, -8), BlockPos(8, BRIDGE_Y + 6, 8), "minecraft:air")
    fill(BlockPos(-6, BRIDGE_Y, -6), BlockPos(6, BRIDGE_Y, 6), "minecraft:stone")
    fill(BlockPos(-6, BRIDGE_Y + 1, -6), BlockPos(6, BRIDGE_Y + 3, -6), "minecraft:stone")
    fill(BlockPos(-6, BRIDGE_Y + 1, 6), BlockPos(6, BRIDGE_Y + 3, 6), "minecraft:stone")
    fill(BlockPos(-6, BRIDGE_Y + 1, -6), BlockPos(-6, BRIDGE_Y + 3, 6), "minecraft:stone")
    fill(BlockPos(6, BRIDGE_Y + 1, -6), BlockPos(6, BRIDGE_Y + 3, 6), "minecraft:stone")
    awaitServer("block 6 ${BRIDGE_Y + 2} 6 minecraft:stone")
    give("minecraft:iron_sword")
    awaitClient("iron sword") { checkNotNull(it.player).inventory.countItem(Items.IRON_SWORD) > 0 }
    run("item replace entity $playerName armor.chest with minecraft:iron_chestplate")
    run("item replace entity $playerName armor.legs with minecraft:iron_leggings")
    run("effect give $playerName minecraft:instant_health 1 4 true")
    travel(BlockPos(0, BRIDGE_Y + 1, 0), yaw = 0f)

    summon("minecraft:husk", BlockPos(4, BRIDGE_Y + 1, 0), "{PersistenceRequired:1b}")
    summon("minecraft:husk", BlockPos(-4, BRIDGE_Y + 1, 3), "{PersistenceRequired:1b}")
    summon("minecraft:husk", BlockPos(0, BRIDGE_Y + 1, -4), "{PersistenceRequired:1b}")
    awaitServer("entity @e[type=minecraft:husk,x=4,y=${BRIDGE_Y + 1},z=0,distance=..3]")

    val arenaBox = AABB(-7.0, BRIDGE_Y.toDouble(), -7.0, 7.0, (BRIDGE_Y + 6).toDouble(), 7.0)
    fun liveMobs(): List<Monster> =
        checkNotNull(Minecraft.getInstance().level).getEntitiesOfClass(Monster::class.java, arenaBox) { it.isAlive }

    val combat = object : GameMode {
        override val name: String = "EnclosedCombat"
        override val phase: String = "Fighting"
        override val goal: String? = null
        override fun tick(agent: Agent) {
            val here = agent.body.player.position()
            val nearest = agent.body.level.getEntitiesOfClass(
                LivingEntity::class.java,
                agent.body.player.boundingBox.inflate(14.0),
            ).filter { it !== agent.body.player && it.isAlive }
                .minByOrNull { it.position().distanceToSqr(here) }
            if (nearest != null) agent.skills.fight?.engage(nearest) else agent.skills.fight?.disengage()
        }
    }
    val ticks = agent.play(context, combat, COMBAT_TICKS, "Did not defeat all enclosed mobs") {
        val mc = player()
        check(mc.isAlive && mc.y >= BRIDGE_Y.toDouble()) { "Player died or fell at ${mc.position()}" }
        liveMobs().isEmpty()
    }
    logger.info("ENCLOSED_COMBAT cleared 3 husks in {} ticks, hp={}", ticks, health())
}
