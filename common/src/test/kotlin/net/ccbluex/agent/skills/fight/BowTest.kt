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

package net.ccbluex.agent.skills.fight

import net.ccbluex.agent.math.Mth
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.navigation.Navigator
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.simulation.Shot
import net.ccbluex.agent.simulation.SimulatedArrow
import net.ccbluex.agent.simulation.SimulatedInput
import net.ccbluex.agent.simulation.SimulatedPlayer
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.AgentBody
import net.ccbluex.agent.skills.Personality
import net.ccbluex.agent.skills.SkillLevel
import net.ccbluex.agent.skills.Skills
import net.ccbluex.agent.skills.TestAgentBody
import net.ccbluex.agent.skills.shoot.Launch
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.world.Input
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.Mechanics
import net.ccbluex.agent.world.entity.LivingEntity
import net.ccbluex.agent.world.entity.Player
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.test.assertNotNull
import java.util.Random
import kotlin.math.atan2
import net.minecraft.world.entity.LivingEntity as McLivingEntity

/**
 * A bot at (0, 1, 0) that has nothing but a [Bow], hard and against someone about 20 blocks away unless told otherwise,
 * the arrows flown by [SimulatedArrow] with the spread of the game.
 */
class BowTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }

        private const val SPREAD = 0.0172275
    }

    private class Duel(
        seed: Long,
        personality: Personality = Personality.BALANCED,
        skillLevel: SkillLevel = SkillLevel.HARD,
        asHosted: (AgentBody) -> AgentBody = { it },
    ) {
        val level = TestLevel(TestWorld().fill(-60, 0, -60, 60, 0, 60))
        val random = Random(seed)
        val shooter = level.player(TestWorld.feet(0, 1, 0)).apply {
            inventory.setItem(0, ItemStack(Items.BOW))
            inventory.setItem(1, ItemStack(Items.ARROW, 64))
        }
        val body = TestAgentBody(shooter, skillLevel.turning())
        val fight = BuiltInFight(
            body = asHosted(body),
            skillLevel = skillLevel,
            personality = personality,
            rules = Rules(skills = setOf(Skill.BOW)),
            random = random,
        )
        val agent = Agent(body, Navigator(body), Skills(), personality, skillLevel)
        val arrows = ArrayList<SimulatedArrow>()
        val draws = ArrayList<Int>()
        val views = ArrayList<Float>()
        var hits = 0
        var drawnFor = 0
            private set

        fun tick(target: LivingEntity) {
            val box = target.boundingBox.inflate(Launch.marginAfter(8.0, Mechanics.MODERN))
            arrows.removeIf { arrow ->
                val from = arrow.pos
                val isOver = arrow.tick() != null || arrow.pos.y < 0.0
                val isHit = box.clip(from, arrow.pos) != null
                if (isHit) hits++
                isHit || isOver
            }
            body.turn()
            if (body.isUsingItem) drawnFor++ else drawnFor = 0
            fight.tick(agent)
            if (drawnFor > 0 && !body.isUsingItem) shoot()
        }

        private fun shoot() {
            draws += drawnFor
            views += Mth.wrapDegrees(shooter.yRot)
            val speed = Shot.bow(drawnFor)?.speed ?: return
            val spread = List(3) { SPREAD * (random.nextDouble() - random.nextDouble()) }
            val way = Vec3.directionFromRotation(shooter.xRot, shooter.yRot).add(spread[0], spread[1], spread[2])
            val start = body.player.eyePosition.subtract(0.0, 0.1, 0.0)
            arrows += SimulatedArrow(level.toAgent(), start, way.scale(speed), collideEntities = false)
        }
    }

    /**
     * On a server that takes whoever is fought out of its list of players, as it may do with players of its own.
     */
    private class UnlistingBody(body: AgentBody) : AgentBody by body {
        override fun players(): List<Player> = emptyList()
    }

    /**
     * @agent gemini-4-neon
     */
    private class WrappingBody(body: AgentBody) : AgentBody by body {
        override fun players(): List<Player> = super.players().map { object : Player by it {} }
    }

    /**
     * Cannot draw the bow, as while a plugin has put it on a cooldown.
     */
    private class RefusingBody(body: AgentBody) : AgentBody by body {
        var draws = 0
            private set

        override fun startUsingItem(hand: InteractionHand): Boolean {
            draws++
            return false
        }
    }

    /**
     * Runs and jumps around the bot, the other way round every two seconds or so.
     */
    private fun duelWithJumper(
        seed: Long,
        distance: Int = 20,
        personality: Personality = Personality.BALANCED,
        asHosted: (AgentBody) -> AgentBody = { it },
        beforeTick: (Duel) -> Unit = {},
    ): Duel {
        val duel = Duel(seed, personality, asHosted = asHosted)
        val runner = duel.level.player(TestWorld.feet(distance, 1, 0))
        val target = runner.toAgent()
        val keys = SimulatedInput(Input(true, false, false, false, true, false, true))
        val simulation = SimulatedPlayer.fromPlayer(runner, keys, continuesTick = false)
        duel.fight.engage(target)
        var side = 90f
        repeat(500) {
            if (duel.random.nextInt(40) == 0) side = -side
            simulation.yRot = Math.toDegrees(atan2(simulation.z, simulation.x)).toFloat() + 90f + side
            simulation.tick()
            runner.setOldPosAndRot()
            runner.setPos(simulation.position())
            runner.yRot = simulation.yRot
            runner.setOnGround(simulation.onGround())
            runner.isSprinting = simulation.isSprinting
            beforeTick(duel)
            duel.tick(target)
        }
        return duel
    }

    /**
     * Shoots at [target], who stands still, for five seconds.
     */
    private fun Duel.shootAt(target: LivingEntity) = apply {
        fight.engage(target)
        repeat(100) { tick(target) }
    }

    private fun Duel.armorStand(feet: Vec3): LivingEntity {
        val stand: McLivingEntity = ArmorStand(level, feet.x, feet.y, feet.z)
        level.add(stand)
        return stand.toAgent()
    }

    /**
     * Which way the first arrow goes when the fight turns to [newTarget] in the tick the bow is drawn.
     */
    private fun shotAtNewTarget(seed: Long, patience: Double, newTarget: Duel.() -> LivingEntity): Float {
        var isTurned = false
        val duel = duelWithJumper(seed, personality = Personality.BALANCED.copy(patience = patience)) {
            if (!isTurned && it.drawnFor == 19) {
                isTurned = true
                it.fight.engage(it.newTarget())
            }
        }
        return duel.views.first()
    }

    @Test
    fun `who runs and jumps around is hit about every other time`() {
        val duels = (1L..8L).map { duelWithJumper(it) }
        val hits = duels.sumOf { it.hits }
        val shots = duels.sumOf { it.draws.size }
        assertTrue(hits > 0.45 * shots, "$hits of $shots")
    }

    @Test
    fun `a drawn bow waits for a steady aim, but not forever`() {
        val duels = (1L..8L).map { duelWithJumper(it) }
        val draws = duels.flatMap { it.draws }
        assertTrue(draws.any { it > 21 }, "$draws")
        assertTrue(draws.average() < 29, "$draws")
        assertTrue(draws.all { it in 20..41 }, "$draws")
        assertTrue(duels.all { it.drawnFor <= 41 })
    }

    @Test
    fun `a drawn bow does not wait for a likely hit`() {
        val draws = (1L..8L).flatMap { duelWithJumper(it, distance = 34).draws }
        assertTrue(draws.average() < 26, "$draws")
    }

    @Test
    fun `a drawn bow turns to a new target before it shoots, however impatient`() {
        val west = TestWorld.feet(-20, 1, 0)
        val newTargets = mapOf<String, Duel.() -> LivingEntity>(
            "someone standing" to { level.player(west).toAgent() },
            "someone gliding" to { level.player(west).apply { startFallFlying() }.toAgent() },
            "an armour stand" to { armorStand(west) },
        )
        for ((name, newTarget) in newTargets) {
            for (patience in listOf(0.0, 0.5)) {
                val views = (1L..20L).map { shotAtNewTarget(it, patience, newTarget) }
                assertTrue(views.all { it in 85f..95f }, "$name, with a patience of $patience: $views")
            }
        }
    }

    /**
     * @agent claude-opus-5-6
     */
    @Test
    fun `a half drawn bow shoots before it is put away`() {
        for ((drawTicks, shots) in mapOf(5 to 0, 14 to 1)) {
            val duel = Duel(1)
            duel.shooter.inventory.setItem(2, ItemStack(Items.IRON_SWORD))
            val target = duel.level.player(TestWorld.feet(20, 1, 0)).toAgent()
            duel.fight.engage(target)
            while (duel.drawnFor < drawTicks) duel.tick(target)
            duel.fight.damaged(duel.agent, duel.level.player(TestWorld.feet(0, 1, 4)).toAgent())
            duel.tick(target)
            assertEquals(shots, duel.arrows.size, "after $drawTicks ticks")
        }
    }

    @Test
    fun `a shaky hand does not hold the bow up`() {
        for ((skillLevel, draw) in mapOf(SkillLevel.NORMAL to 26, SkillLevel.EASY to 32)) {
            val draws = (1L..8L).flatMap {
                val duel = Duel(it, skillLevel = skillLevel)
                duel.shootAt(duel.level.player(TestWorld.feet(20, 1, 0)).toAgent()).draws
            }
            assertTrue(draws.isNotEmpty() && draws.all { it in draw..draw + 2 }, "$draw: $draws")
        }
    }

    @Test
    fun `who is missing from the list of players is led as well`() {
        val duels = (1L..8L).map { duelWithJumper(it, asHosted = ::UnlistingBody) }
        val draws = duels.flatMap { it.draws }
        assertTrue(duels.sumOf { it.hits } > 0.45 * draws.size, "${duels.map { it.hits }} of ${draws.size}")
        assertTrue(draws.average() < 29, "$draws")
    }

    @Test
    fun `an impatient fighter does not wait for an aim that is not there`() {
        val duel = Duel(1, Personality.BALANCED.copy(patience = 0.0))
        duel.shootAt(duel.level.player(TestWorld.feet(20, 71, 0)).toAgent())
        assertEquals(setOf(20), duel.draws.toSet())
    }

    @Test
    fun `a bow that cannot be drawn is not held`() {
        val bodies = ArrayList<RefusingBody>()
        repeat(8) { seed -> duelWithJumper(seed.toLong(), asHosted = { RefusingBody(it).also(bodies::add) }) }
        assertEquals(setOf(24), bodies.map { it.draws }.toSet(), "one every 21 ticks")
    }

    @Test
    fun `whatever is no player is shot at as soon as the bow is drawn`() {
        val duel = Duel(1)
        duel.shootAt(duel.armorStand(TestWorld.feet(0, 1, 20)))
        assertTrue(duel.hits > 0)
        assertEquals(setOf(20), duel.draws.toSet())
    }

    /**
     * @agent gemini-4-neon
     */
    @Test
    fun `a wrapped target in the player list is recorded once a tick`() {
        val duel = Duel(1, asHosted = ::WrappingBody)
        val target = duel.level.player(TestWorld.feet(20, 1, 0)).toAgent()
        val aimControl = assertNotNull(duel.fight.aimControl)
        duel.fight.engage(target)
        duel.tick(target)
        assertNull(aimControl.positionInTicks(target, 5.0))
        duel.tick(target)
        assertNotNull(aimControl.positionInTicks(target, 5.0))
    }
}
