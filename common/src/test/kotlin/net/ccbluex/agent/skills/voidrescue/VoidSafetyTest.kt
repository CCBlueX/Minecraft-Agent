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

import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.navigation.Navigator
import net.ccbluex.agent.navigation.TestBody
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.simulation.PlayerMotion
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.AgentBody
import net.ccbluex.agent.skills.Skills
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.world.Input
import net.ccbluex.agent.world.entity.Player as AgentPlayer
import net.minecraft.world.entity.player.Player as McPlayer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.lang.reflect.Proxy
import kotlin.test.assertFalse
import kotlin.test.assertTrue as kotlinAssertTrue

/**
 * A hit knocked a fighter without blocks from 1.1 blocks inside the edge of a 25-block island over the void. The void
 * rescue took the keys mid-air and held none, so it came down on the rim and slid off.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
class VoidSafetyTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }

        private const val Y_ROT = 167.1f
    }

    private val terrain = TestWorld().fill(-12, 99, -12, 12, 99, 12).terrain()

    /**
     * Where the fighter stood when the hit landed.
     */
    private val safeGround = Vec3(11.873, 100.0, 5.940)

    /**
     * The feet 40 ticks after the knockback, with the void rescue's keys in the air and none once on the ground.
     */
    private fun landing(steers: Boolean): Vec3 {
        val motion = PlayerMotion(terrain)
        motion.reset(Vec3(12.191, 100.4, 6.578), Vec3(0.174, 0.314, 0.348), onGround = false)
        repeat(40) {
            val keys = if (motion.onGround || !steers) {
                Input.EMPTY
            } else {
                VoidSafety.steering(motion.position, safeGround, Y_ROT)
            }
            motion.tick(Y_ROT, axis(keys.forward, keys.backward), axis(keys.left, keys.right), false, false)
        }
        return motion.position
    }

    private fun axis(positive: Boolean, negative: Boolean) = if (positive == negative) 0 else if (positive) 1 else -1

    @Test
    fun withoutKeysTheKnockbackCarriesItOff() {
        assertTrue(landing(steers = false).y < 99.0)
    }

    @Test
    fun steeringBackInTheAirLandsItOnTheIsland() {
        assertEquals(100.0, landing(steers = true).y, 1.0E-6)
    }

    /**
     * Air steering enables sprint when moving forward so knockback braking gets full air acceleration.
     *
     * @agent gemini-4-neon
     */
    @Test
    fun `air steering sprints when pushing forward toward safe ground`() {
        val keys = VoidSafety.steering(Vec3(-4.0, 64.4, 0.5), Vec3(-0.5, 64.0, 0.5), -90f)
        kotlinAssertTrue(keys.forward, "Expected forward key toward inland safe ground, got $keys")
        kotlinAssertTrue(keys.sprint, "Expected sprint enabled for maximum air braking, got $keys")
    }

    /**
     * When sprint air-braking alone lands back on the platform above safe ground, void rescue guards the air keys
     * without entering full falling rescue and disengaging combat.
     *
     * @agent gemini-4-neon
     */
    @Test
    fun `recoverable knockback above platform guards air keys without entering full rescue`() {
        val level = TestLevel(TestWorld().fill(-6, 63, -6, 6, 63, 6))
        val mcPlayer = level.player(Vec3(-0.9, 64.0, 0.5), -90f)
        val safety = VoidSafety()
        val body = proxyBody(mcPlayer, level)
        val agent = Agent(body, Navigator(body), Skills(voidRescue = safety))

        mcPlayer.setOnGround(true)
        safety.tick(agent)

        // Knockback that drifts off -6.0 without air control, yet lands safely when sprint-braking forward (+X)
        mcPlayer.setOnGround(false)
        mcPlayer.setPos(-1.7, 64.4, 0.5)
        mcPlayer.setDeltaMovement(-0.74, 0.31, 0.0)
        safety.tick(agent)

        assertFalse(safety.isRescuing, "Expected recoverable knockback above platform not to disengage combat")
        val guarded = safety.guard(agent, Input.EMPTY)
        kotlinAssertTrue(guarded.forward && guarded.sprint, "Expected air guard to sprint back inland, got $guarded")
    }

    /**
     * When landing on the very rim with outward velocity, guard actively steers back inland rather than zeroing
     * movement keys and letting residual momentum slide off the platform.
     *
     * @agent gemini-4-neon
     */
    @Test
    fun `rim landing with outward velocity steers inland instead of sliding off on stop`() {
        val level = TestLevel(TestWorld().fill(-6, 63, -6, 6, 63, 6))
        val mcPlayer = level.player(Vec3(-1.0, 64.0, 0.5), -90f)
        val safety = VoidSafety()
        val body = proxyBody(mcPlayer, level)
        val agent = Agent(body, Navigator(body), Skills(voidRescue = safety))

        mcPlayer.setOnGround(true)
        safety.tick(agent)

        // Landed at the west rim (-6.28) with residual outward velocity (-0.16) facing east (-90)
        mcPlayer.setPos(-6.28, 64.0, 0.5)
        mcPlayer.setDeltaMovement(-0.16, 0.0, 0.0)
        mcPlayer.setOnGround(true)
        safety.tick(agent)

        val guarded = safety.guard(agent, Input(false, true, false, false, false, false, false))
        kotlinAssertTrue(guarded.forward, "Expected rim guard to counter-steer inward, got $guarded")
    }

    @Test
    fun `small hop near an edge does not start void rescue`() {
        val level = TestLevel(TestWorld().fill(-2, 99, -2, 2, 99, 2))
        val mcPlayer = level.player(Vec3(2.3, 100.0, 0.5), -90f)
        val safety = VoidSafety()
        val body = proxyBody(mcPlayer, level)
        val agent = Agent(body, Navigator(body), Skills(voidRescue = safety))

        mcPlayer.isSprinting = true
        mcPlayer.setOnGround(false)
        mcPlayer.setPos(2.3, 100.3, 0.5)
        mcPlayer.setDeltaMovement(0.0, 0.25, 0.0)
        safety.tick(agent)

        assertFalse(safety.isRescuing)
    }

    @Test
    fun `letGo ends active void rescue and releases hotbar slot`() {
        val level = TestLevel(TestWorld().fill(-2, 99, -2, 2, 99, 2))
        val mcPlayer = level.player(Vec3(2.9, 100.0, 0.5), -90f)
        val safety = VoidSafety()
        var released = 0
        val body = proxyBody(mcPlayer, level) { released++ }
        val agent = Agent(body, Navigator(body), Skills(voidRescue = safety))

        mcPlayer.setOnGround(false)
        mcPlayer.setPos(2.9, 100.4, 0.5)
        mcPlayer.setDeltaMovement(0.35, 0.2, 0.0)
        safety.tick(agent)
        kotlinAssertTrue(safety.isRescuing)

        safety.letGo(agent)
        assertFalse(safety.isRescuing)
        kotlinAssertTrue(released > 0)
    }

    private fun proxyBody(
        mcPlayer: McPlayer,
        level: TestLevel,
        onReleaseSlot: () -> Unit = {},
    ): AgentBody {
        val base = TestBody(mcPlayer)
        return Proxy.newProxyInstance(
            AgentBody::class.java.classLoader,
            arrayOf(AgentBody::class.java),
        ) { _, method, args ->
            when {
                method.name == "releaseHotbarSlot" -> {
                    onReleaseSlot()
                    Unit
                }
                method.name == "getLevel" -> level.toAgent()
                method.name == "getPlayer" -> mcPlayer.toAgent()
                method.name == "getPlayers" -> listOf<AgentPlayer>(mcPlayer.toAgent())
                method.declaringClass.isAssignableFrom(TestBody::class.java) ->
                    method.invoke(base, *(args ?: emptyArray()))
                else -> when (method.returnType) {
                    java.lang.Boolean.TYPE -> false
                    Integer.TYPE -> 0
                    java.lang.Float.TYPE -> 0f
                    java.lang.Double.TYPE -> 0.0
                    else -> null
                }
            }
        } as AgentBody
    }
}
