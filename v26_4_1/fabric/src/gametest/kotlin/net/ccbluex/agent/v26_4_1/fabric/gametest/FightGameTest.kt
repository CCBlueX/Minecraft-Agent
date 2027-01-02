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
import net.ccbluex.gametest.harness.ServerGameTest
import net.ccbluex.gametest.harness.action.awaitServer
import net.ccbluex.gametest.harness.action.summon
import net.minecraft.client.Minecraft
import net.minecraft.core.BlockPos
import net.minecraft.world.entity.monster.Monster
import net.minecraft.world.phys.Vec3

private val KIT = listOf(
    "hotbar.0 with minecraft:iron_sword",
    "weapon.offhand with minecraft:shield",
    "armor.head with minecraft:iron_helmet",
    "armor.chest with minecraft:iron_chestplate",
    "armor.legs with minecraft:iron_leggings",
    "armor.feet with minecraft:iron_boots",
)

/**
 * An agent with a sword and a shield defeats three husks one after the other.
 *
 * @agent claude-opus-5-6
 */
internal val fighting: GameTestScope.() -> Unit = {
    run("difficulty normal")
    KIT.forEach { run("item replace entity $playerName $it") }
    moveTo(Vec3(0.5, -60.0, 0.5))
    lateinit var agent: TestAgent
    context.onClient {
        agent = TestAgent(Options()) { Skills.builtIn(it, SkillLevel.HARD, Personality.BALANCED, Rules.DEFAULT) }
    }
    try {
        for (x in listOf(7, -7, 7)) {
            summon("minecraft:husk", BlockPos(x, -60, 3), "{PersistenceRequired:1b}")
            awaitServer("entity @e[type=minecraft:husk]")
            awaitClient("husk") { monsters().isNotEmpty() }
            val ticks = agent.play(context, Duel, 600, "Did not defeat the husk") { monsters().isEmpty() }
            logger.info("FIGHT husk in {} ticks, health {}", ticks, health())
        }
    } finally {
        run("kill @e[type=minecraft:husk]")
        run("difficulty peaceful")
    }
}

private fun monsters(): List<Monster> {
    val minecraft = Minecraft.getInstance()
    val around = checkNotNull(minecraft.player).boundingBox.inflate(30.0)
    return checkNotNull(minecraft.level).getEntitiesOfClass(Monster::class.java, around) { it.isAlive }
}

/**
 * @agent claude-opus-5-6
 */
private object Duel : GameMode {

    override val name: String = "Duel"

    override val phase: String = "Fighting"

    override val goal: String? = null

    override fun tick(agent: Agent) {
        val player = agent.body.player
        val foe = agent.body.level.getEntitiesOfClass(LivingEntity::class.java, player.boundingBox.inflate(20.0))
            .filter { it !== player && it.isAlive }
            .minByOrNull { it.position().distanceToSqr(player.position()) }
        if (foe != null) agent.skills.fight?.engage(foe) else agent.skills.fight?.disengage()
    }
}

/**
 * @agent claude-opus-5-6
 */
public class FightGameTest : ServerGameTest(fighting)
