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

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.navigation.Navigator
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.AgentBody
import net.ccbluex.agent.skills.Personality
import net.ccbluex.agent.skills.SkillLevel
import net.ccbluex.agent.skills.Skills
import net.ccbluex.agent.skills.TestInventories
import net.ccbluex.agent.skills.games.FakeAgentBody
import net.ccbluex.agent.skills.games.playerNamed
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.block.BlockState
import net.ccbluex.agent.world.isWall
import net.minecraft.world.effect.MobEffectInstance
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.entity.monster.zombie.Zombie
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import java.util.Random
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * @agent claude-opus-5-6
 */
class ChasersTest {

    private val ahead = Vec3(0.0, 0.0, 1.0)
    private val back = Vec3(0.0, 0.0, -1.0)

    @BeforeTest
    fun bootstrap() = TestInventories.bootstrap()

    /**
     * The [opponents] of a fighter on a floor that reaches [size] blocks to each side, [behind] blocks to its back.
     */
    private fun chasers(vararg opponents: Vec3, size: Int = 30, behind: Int = size): Chasers {
        val level = TestLevel(TestWorld().fill(-size, 63, -behind, size, 63, size))
        val me = level.playerNamed("Me", Vec3(0.5, 64.0, 0.5))
        val others = opponents.mapIndexed { index, at -> level.playerNamed("Other$index", at).toAgent() }
        val fight = BuiltInFight(FakeAgentBody(me), SkillLevel.HARD, Personality.BALANCED, Rules.DEFAULT)
        return Chasers(fight, others)
    }

    @Test
    fun `backing off from two is safer than walking into them`() {
        val chasers = chasers(Vec3(-0.5, 64.0, 4.5), Vec3(1.5, 64.0, 4.5))
        val (into, off) = listOf(ahead, back).map { chasers.danger(it, isSprinting = false) }
        assertTrue(into > off, "into $into, off $off")
    }

    @Test
    fun `a single opponent is no reason to back off`() {
        assertEquals(0.0, chasers(Vec3(0.5, 64.0, 2.5)).danger(ahead, isSprinting = true))
    }

    @Test
    fun `far opponents are no danger yet`() {
        val chasers = chasers(Vec3(-0.5, 64.0, 20.5), Vec3(1.5, 64.0, 20.5))
        assertEquals(0.0, chasers.danger(ahead, isSprinting = true))
    }

    @Test
    fun `hits weigh more with the void behind`() {
        val rivals = arrayOf(Vec3(-0.5, 64.0, 2.5), Vec3(1.5, 64.0, 2.5))
        val open = chasers(*rivals).danger(Vec3.ZERO, isSprinting = false)
        val edge = chasers(*rivals, behind = 3).danger(Vec3.ZERO, isSprinting = false)
        assertTrue(edge > open, "edge $edge, open $open")
    }

    @Test
    fun `nobody backs off where all sides end in the void`() {
        val chasers = chasers(Vec3(-0.5, 64.0, 3.0), Vec3(1.5, 64.0, 3.0), size = 5)
        assertEquals(0.0, chasers.danger(ahead, isSprinting = true))
    }

    @Test
    fun `opponents with a speed effect get there sooner`() {
        val plain = duelOn(Blocks.STONE)
        val fast = duelOn(Blocks.STONE) { level, at ->
            level.playerNamed("Other$at", at).apply { addEffect(MobEffectInstance(MobEffects.SPEED, 200, 1)) }
        }
        assertTrue(fast > plain, "fast $fast, plain $plain")
    }

    @Test
    fun `opponents already running get there sooner`() {
        val standing = duelOn(Blocks.STONE)
        val running = duelOn(Blocks.STONE) { level, at ->
            level.playerNamed("Other$at", at.add(0.0, 0.0, 0.28)).apply { setPos(at.toMinecraft()) }
        }
        assertTrue(running > standing, "running $running, standing $standing")
    }

    @Test
    fun `opponents that teleported start from a standstill`() {
        val standing = duelOn(Blocks.STONE)
        val teleported = duelOn(Blocks.STONE) { level, at ->
            level.playerNamed("Other$at", at.add(0.0, 0.0, 20.0)).apply { setPos(at.toMinecraft()) }
        }
        assertEquals(standing, teleported)
    }

    @Test
    fun `opponents on ice take longer to get going`() {
        val stone = duelOn(Blocks.STONE)
        val ice = duelOn(Blocks.ICE)
        assertTrue(ice < stone, "ice $ice, stone $stone")
    }

    @Test
    fun `mobs run slower than players of the same movement speed`() {
        val players = duelOn(Blocks.STONE)
        val mobs = duelOn(Blocks.STONE) { level, at -> zombie(level, at, speed = 0.1) }
        assertTrue(mobs < players, "mobs $mobs, players $players")
    }

    @Test
    fun `mobs hit from as far as their own box reaches`() {
        fun standing(distance: Double) = duelOn(Blocks.STONE, distance) { level, at -> zombie(level, at, speed = 0.0) }
        assertEquals(0.0, standing(distance = 1.2))
        assertTrue(standing(distance = 0.6) > 0.0)
    }

    @Test
    fun `mobs in the air steer with their own speed`() {
        val knocked = duelOn(Blocks.STONE, distance = 1.2) { level, at ->
            zombie(level, at, speed = 0.0).apply { hurtTime = 10 }
        }
        assertEquals(0.0, knocked)
    }

    private fun zombie(level: TestLevel, at: Vec3, speed: Double) = Zombie(level).apply {
        setPos(at.x, at.y, at.z)
        setOnGround(true)
        assertNotNull(getAttribute(Attributes.MOVEMENT_SPEED)).baseValue = speed
    }

    private fun duelOn(
        floor: Block,
        distance: Double = 5.0,
        opponent: (TestLevel, Vec3) -> LivingEntity = { level, at -> level.playerNamed("Other$at", at) },
    ): Double {
        val level = TestLevel(TestWorld().fill(-30, 63, -30, 30, 63, 30, floor.defaultBlockState()))
        val me = level.playerNamed("Me", Vec3(0.5, 64.0, 0.5))
        val others = listOf(-0.5, 1.5).map { opponent(level, Vec3(it, 64.0, 0.5 + distance)).toAgent() }
        val fight = BuiltInFight(FakeAgentBody(me), SkillLevel.HARD, Personality.BALANCED, Rules.DEFAULT)
        return Chasers(fight, others).danger(Vec3.ZERO, isSprinting = false)
    }

    /** @agent gemini-4-neon */
    @Test
    fun `footwork caches void checks across moves and chasers in one tick`() {
        val level = TestLevel(TestWorld().fill(-12, 63, -12, 12, 63, 12))
        val agentLevel = level.toAgent()
        val me = level.playerNamed("Me", Vec3(8.5, 64.0, 0.5)).apply { yRot = 90f; setOnGround(true) }
        val target = level.playerNamed("Target", Vec3(5.5, 64.0, 0.5))
        level.playerNamed("Flanker1", Vec3(6.5, 64.0, 2.3))
        level.playerNamed("Flanker2", Vec3(6.5, 64.0, -1.3))
        var blockReads = 0
        val countingLevel = object : Level by agentLevel {
            override fun getBlockState(pos: BlockPos): BlockState {
                blockReads++
                return agentLevel.getBlockState(pos)
            }
        }
        var currentLevel: Level = agentLevel
        val base = FakeAgentBody(me).apply { instantLook = true }
        val body = object : AgentBody by base {
            override val level: Level get() = currentLevel
        }
        val rules = Rules.DEFAULT.copy(skills = emptySet(), reaction = 0.0, attacks = false)
        val fight = BuiltInFight(body, SkillLevel.HARD, Personality.BALANCED, rules, Random(1))
        val agent = Agent(body, Navigator(body), Skills.builtIn(body))
        fight.engage(target.toAgent())
        fight.tick(agent)

        currentLevel = countingLevel
        blockReads = 0
        Footwork(fight).move(agent, target.toAgent())

        assertTrue(blockReads < 2000, "Expected cached void checks under 2000 block reads, got $blockReads")
    }

    /** @agent gemini-4-neon */
    @Test
    fun `solid walls stop void rays in EdgeGuard, Moves, and Chasers`() {
        val walled = TestWorld()
            .fill(-5, 63, -5, 5, 63, 5)
            .fill(-5, 64, -5, -5, 67, 5)
            .fill(5, 64, -5, 5, 67, 5)
            .fill(-5, 64, -5, 5, 67, -5)
            .fill(-5, 64, 5, 5, 67, 5)
        val level = TestLevel(walled)
        val agentLevel = level.toAgent()

        assertEquals(
            6.0,
            EdgeGuard.voidEdgeDistance(
                here = Vec3(3.5, 64.0, 0.5),
                direction = Vec3(1.0, 0.0, 0.0),
                maxDistance = 6.0,
                hasGround = { EdgeGuard.hasFloor(agentLevel, it, EdgeGuard.VOID_DEPTH) },
                isWall = { agentLevel.isWall(it) },
            ),
            "Expected solid wall at x=5 to stop voidEdgeDistance ray",
        )

        val me = level.playerNamed("Me", Vec3(0.5, 64.0, 0.5)).apply { setOnGround(true) }
        val r1 = level.playerNamed("R1", Vec3(-0.5, 64.0, 2.5)).toAgent()
        val r2 = level.playerNamed("R2", Vec3(1.5, 64.0, 2.5)).toAgent()
        val fight = BuiltInFight(FakeAgentBody(me), SkillLevel.HARD, Personality.BALANCED, Rules.DEFAULT)
        val walledDanger = Chasers(fight, listOf(r1, r2)).danger(Vec3.ZERO, isSprinting = false)
        val openDanger = chasers(Vec3(-0.5, 64.0, 2.5), Vec3(1.5, 64.0, 2.5)).danger(Vec3.ZERO, isSprinting = false)
        assertEquals(openDanger, walledDanger, 1e-6, "Expected walled room danger to match open floor")

        val nearWall = level.playerNamed("NearWall", Vec3(2.5, 64.0, 0.5)).toAgent()
        val situation = Situation(agentLevel, Rules.DEFAULT, nearWall, emptyList(), 0.6, true, emptyList())
        val move = Maneuver(0, 0, Vec3(4.2, 64.0, 0.5), false, situation, 0.0)
        val byName = Maneuvers.DEFAULT.associate { it.name to it.of(move) }
        assertEquals(0.0, byName["void"], "Expected no void penalty behind solid wall")
        assertEquals(0.0, byName["edge"], "Expected no edge knockback penalty behind solid wall")
        assertEquals(0.0, byName["push"], "Expected no push bonus through solid wall")
    }
}
