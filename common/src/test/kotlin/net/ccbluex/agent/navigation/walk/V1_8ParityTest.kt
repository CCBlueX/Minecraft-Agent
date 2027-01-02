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

package net.ccbluex.agent.navigation.walk

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.navigation.Body
import net.ccbluex.agent.navigation.BodyTraits
import net.ccbluex.agent.navigation.Bridging
import net.ccbluex.agent.navigation.Listener
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.navigation.MovementKeys
import net.ccbluex.agent.navigation.NavigationContext
import net.ccbluex.agent.navigation.Navigator
import net.ccbluex.agent.navigation.Options
import net.ccbluex.agent.navigation.RouteReport
import net.ccbluex.agent.navigation.TestBody
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.pathfinder.walk.Move
import net.ccbluex.agent.pathfinder.walk.Step
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.AgentBody
import net.ccbluex.agent.skills.Personality
import net.ccbluex.agent.skills.SkillLevel
import net.ccbluex.agent.skills.Skills
import net.ccbluex.agent.skills.TestInventories
import net.ccbluex.agent.skills.fight.BuiltInFight
import net.ccbluex.agent.skills.fight.Kits
import net.ccbluex.agent.skills.fight.Rules
import net.ccbluex.agent.skills.fight.Skill
import net.ccbluex.agent.skills.games.FakeAgentBody
import net.ccbluex.agent.skills.games.playerNamed
import net.ccbluex.agent.skills.voidrescue.VoidSafety
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.world.BlockHitResult
import net.ccbluex.agent.world.Input
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.Mechanics
import net.ccbluex.agent.world.entity.Entity
import net.minecraft.world.entity.projectile.FishingHook
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.LadderBlock
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import java.util.Random
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import net.minecraft.core.Direction as McDirection

/**
 * Cross-version parity and latency-stress tests under [Mechanics.V1_8]: parkour, risky bridging with delayed server
 * confirmations, ladder climbing without jump-climbing, and 1.8 CPS combat.
 *
 * @agent gemini-4-neon
 */
internal class V1_8ParityTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
            TestInventories.bootstrap()
        }
    }

    @Test
    fun `parkour courses pass under Mechanics V1_8 with zero and 150ms latency`() {
        val straight = TestWorld().apply {
            for (x in listOf(0, 2, 5, 9, 12)) set(x, 24, 0, TestWorld.STONE)
        }
        val down = TestWorld().apply {
            for ((x, y) in listOf(0 to 24, 4 to 23, 8 to 22, 12 to 21, 14 to 20)) set(x, y, 0, TestWorld.STONE)
        }
        val diagonal = TestWorld().apply {
            for ((x, z) in listOf(0 to 0, 2 to 1, 4 to 3, 7 to 4, 9 to 6, 12 to 8)) set(x, 24, z, TestWorld.STONE)
        }
        val opts = Options(canParkour = true, riskyJumps = true)
        val failures = ArrayList<String>()
        for (latency in listOf(0, 150)) {
            V1_8TestBody.runWalk(
                world = straight, start = Vec3(0.5, 25.0, 0.5), goal = Vec3(12.5, 25.0, 0.5),
                lowest = 24.0, options = opts, latencyMillis = latency,
            )?.let { failures += "straight@${latency}ms: $it" }
            V1_8TestBody.runWalk(
                world = down, start = Vec3(0.5, 25.0, 0.5), goal = Vec3(14.5, 21.0, 0.5),
                lowest = 20.0, options = opts, latencyMillis = latency,
            )?.let { failures += "down@${latency}ms: $it" }
            V1_8TestBody.runWalk(
                world = down, start = Vec3(0.5, 25.0, 0.5), goal = Vec3(14.5, 21.0, 0.5),
                lowest = 20.0, options = opts, latencyMillis = latency, speedMultiplier = 1.4,
            )?.let { failures += "speed2-down@${latency}ms: $it" }
            V1_8TestBody.runWalk(
                world = diagonal, start = Vec3(0.5, 25.0, 0.5), goal = Vec3(12.5, 25.0, 8.5),
                lowest = 24.0, options = opts, latencyMillis = latency,
            )?.let { failures += "diagonal@${latency}ms: $it" }
        }
        assertEquals(emptyList(), failures, "V1_8 parkour failures: $failures")
    }

    @Test
    fun `bridging methods cross void gaps under Mechanics V1_8 at zero and 3-tick confirmation delay`() {
        val methods = listOf(Bridging.NINJA, Bridging.BREEZILY, Bridging.MOONWALK, Bridging.GODBRIDGE, Bridging.TELLY)
        val failures = ArrayList<String>()
        for (method in methods) {
            for (delay in listOf(0, 3)) {
                val world = TestWorld().fill(-3, 63, -2, 0, 63, 2).fill(11, 63, -2, 14, 63, 2)
                val opts = Options(canPlace = true, riskyBridges = true, bridging = method)
                V1_8TestBody.runWalk(
                    world = world,
                    start = Vec3(-1.5, 64.0, 0.5),
                    goal = Vec3(12.5, 64.0, 0.5),
                    lowest = 62.5,
                    options = opts,
                    latencyMillis = delay * 50,
                    confirmDelayTicks = delay,
                    blocks = 64,
                )?.let { failures += "$method@${delay}t: $it" }
            }
        }
        assertEquals(emptyList(), failures, "V1_8 bridging failures: $failures")
    }

    @Test
    fun `one-stack rising bridge succeeds under Mechanics V1_8 with delayed confirmations`() {
        val failures = ArrayList<String>()
        for (delay in listOf(0, 3)) {
            val world = TestWorld().fill(-3, 63, -2, 0, 63, 2).fill(7, 68, -2, 10, 68, 2)
            val opts = Options(canPlace = true, riskyBridges = true, bridging = Bridging.ONE_STACK)
            V1_8TestBody.runWalk(
                world = world,
                start = Vec3(-1.5, 64.0, 0.5),
                goal = Vec3(8.5, 69.0, 0.5),
                lowest = 62.5,
                options = opts,
                latencyMillis = delay * 50,
                confirmDelayTicks = delay,
                blocks = 64,
            )?.let { failures += "one-stack@${delay}t: $it" }
        }
        assertEquals(emptyList(), failures, "V1_8 rising bridge failures: $failures")
    }

    @Test
    fun `ladder climb pushes into backing wall for V1_8 horizontal collision climbing`() {
        val world = TestWorld().apply {
            mechanics = Mechanics.V1_8
            fill(-1, 63, -1, 2, 63, 1)
            fill(1, 64, 0, 1, 68, 0)
            val ladder = Blocks.LADDER.defaultBlockState().setValue(LadderBlock.FACING, McDirection.WEST)
            for (y in 64..68) set(0, y, 0, ladder)
        }
        val player = TestLevel(world).player(Vec3(0.5, 64.0, 0.5), -90f)
        val base = TestBody(player)
        val body = object : Body by base {
            override val traits = BodyTraits(jumpClimbsLadders = false, exactSimulation = false)
        }
        val context = NavigationContext(
            body = body,
            route = RouteReport(Listener.NONE),
            options = { Options() },
            listener = Listener.NONE,
            logger = LoggerFactory.getLogger("V1_8ParityTest"),
        )
        val upStep = Step(
            from = BlockPos(0, 64, 0), to = BlockPos(0, 65, 0), move = Move.CLIMB_UP,
            feet = Vec3(0.5, 65.0, 0.5), breaks = emptyList(), places = emptyList(),
            opens = emptyList(), cost = 1.0,
        )
        val upKeys = MovementKeys()
        val upMove = context.climbUp(upKeys, -90f, upStep)

        assertTrue(upMove.target != null && upMove.target.x > 1.0, "Expected V1_8 ladder climb to press into +X wall")
        assertTrue(upKeys.directionalInput.forward, "Expected forward press toward +X backing wall")
        assertFalse(upKeys.sneak, "Expected sneak off while climbing up ladder")

        val downStep = Step(
            from = BlockPos(0, 65, 0), to = BlockPos(0, 64, 0), move = Move.CLIMB_DOWN,
            feet = Vec3(0.5, 64.0, 0.5), breaks = emptyList(), places = emptyList(),
            opens = emptyList(), cost = 1.0,
        )
        val downKeys = MovementKeys()
        context.climbDown(downKeys, -90f, downStep)
        assertFalse(downKeys.sneak, "Expected sneak off while descending ladder so rungs do not stall descent")
    }

    @Test
    fun `V1_8 combat swings on CPS cadence regardless of low attack charge and latency`() {
        val world = TestWorld.flat().apply { mechanics = Mechanics.V1_8 }
        val level = TestLevel(world)
        val me = level.playerNamed("Me", Vec3(0.5, 1.0, 0.5)).apply {
            yRot = 0f
            setOnGround(true)
            inventory.setItem(0, ItemStack(Items.IRON_SWORD))
        }
        val rival = level.playerNamed("Rival", Vec3(0.5, 1.0, 2.8)).apply { setOnGround(true) }
        var attacks = 0
        val base = FakeAgentBody(me).apply {
            instantLook = true
            isCombat1_8 = true
            attackStrength = 0.1f
        }
        val body = object : AgentBody by base {
            override val latencyMillis: Int = 150
            override fun attack(target: Entity) {
                attacks++
            }
        }
        val fight = BuiltInFight(
            body = body,
            skillLevel = SkillLevel.HARD,
            personality = Personality.BALANCED,
            rules = Rules.DEFAULT.copy(reaction = 0.0),
            random = Random(1),
        )
        val agent = Agent(body, Navigator(body), Skills.builtIn(body))
        fight.engage(rival.toAgent())

        repeat(20) { fight.tick(agent) }

        assertTrue(attacks >= 5, "Expected 1.8 CPS combat to land repeated hits at low attackStrength, got $attacks")
    }

    @Test
    fun `V1_8 sword block-hits after landing a strike and releases automatically`() {
        val world = TestWorld.flat().apply { mechanics = Mechanics.V1_8 }
        val level = TestLevel(world)
        val me = level.playerNamed("Me", Vec3(0.5, 1.0, 0.5)).apply {
            yRot = 0f
            setOnGround(true)
            inventory.setItem(0, ItemStack(Items.IRON_SWORD))
        }
        val rival = level.playerNamed("Rival", Vec3(0.5, 1.0, 2.8)).apply { setOnGround(true) }
        var blockStarts = 0
        var blockReleases = 0
        val base = FakeAgentBody(me).apply {
            instantLook = true
            isCombat1_8 = true
        }
        val body = object : AgentBody by base {
            override var isUsingItem = false
                private set

            override fun startUsingItem(hand: InteractionHand): Boolean {
                if (hand == InteractionHand.MAIN_HAND) blockStarts++
                isUsingItem = true
                return true
            }

            override fun releaseUsingItem() {
                isUsingItem = false
                blockReleases++
            }
        }
        val fight = BuiltInFight(
            body = body,
            skillLevel = SkillLevel.HARD,
            personality = Personality.BALANCED,
            rules = Rules.DEFAULT.copy(oldCombat = true, reaction = 0.0),
            random = Random(3),
        )
        val agent = Agent(body, Navigator(body), Skills.builtIn(body))
        fight.engage(rival.toAgent())

        repeat(40) { fight.tick(agent) }

        assertTrue(blockStarts > 0, "Expected 1.8 sword combat to block-hit after strikes")
        assertTrue(blockReleases > 0, "Expected 1.8 sword block-hit to release cleanly after its short window")
    }

    @Test
    fun `V1_8 rod hook switches straight back to sword and holds combo window`() {
        val world = TestWorld.flat().apply { mechanics = Mechanics.V1_8 }
        val level = TestLevel(world)
        val me = level.playerNamed("Me", Vec3(0.5, 1.0, 0.5)).apply {
            yRot = 0f
            setOnGround(true)
            inventory.setItem(0, ItemStack(Items.IRON_SWORD))
            inventory.setItem(1, ItemStack(Items.FISHING_ROD))
        }
        val rival = level.playerNamed("Rival", Vec3(0.5, 1.0, 6.2)).apply { setOnGround(true) }
        var rodCasts = 0
        val base = FakeAgentBody(me).apply {
            instantLook = true
            isCombat1_8 = true
        }
        val body = object : AgentBody by base {
            override fun useItem(hand: InteractionHand): Boolean {
                if (me.inventory.selectedSlot == 1) {
                    rodCasts++
                    val hook = FishingHook(me, level, 0, 0).apply { setPos(0.5, 1.6, 6.1) }
                    me.fishing = hook
                    rival.hurtTime = 10
                    return true
                }
                return false
            }
        }
        val rules = Kits.CLASSIC.rules.copy(skills = setOf(Skill.ROD), oldCombat = true, reaction = 0.0)
        val fight = BuiltInFight(
            body = body,
            skillLevel = SkillLevel.HARD,
            personality = Personality.BALANCED,
            rules = rules,
            random = Random(1),
        )
        val agent = Agent(body, Navigator(body), Skills.builtIn(body))
        fight.engage(rival.toAgent())

        repeat(6) { fight.tick(agent) }
        assertEquals(1, rodCasts, "Expected initial 1.8 rod cast at mid range")
        assertEquals(0, me.inventory.selectedSlot, "Expected immediate swap back to sword after rod hook")

        // Next 20 ticks inside comboUntil window should keep sword held instead of re-casting rod
        rival.hurtTime = 0
        me.fishing = null
        repeat(20) { fight.tick(agent) }
        assertEquals(1, rodCasts, "Expected rod combo window to commit to melee instead of re-rodding")
    }

    @Test
    fun `V1_8 void clutch catches lateral knockback off 1-thick bridge under 3-tick latency`() {
        val world = TestWorld().apply {
            mechanics = Mechanics.V1_8
            fill(-4, 63, 0, 4, 63, 0)
        }
        val level = TestLevel(world)
        val bridge = Vec3(0.5, 64.0, 0.5)
        val player = level.playerNamed("Me", bridge).apply {
            yRot = 180f
            xRot = 25f
            setOnGround(true)
            inventory.setItem(0, ItemStack(Items.COBBLESTONE, 32))
        }
        val base = V1_8TestBody(world = world, mcPlayer = player, latencyMillis = 150, confirmDelayTicks = 3)
        var placed = 0
        val fake = FakeAgentBody(player).apply { isCombat1_8 = true }
        val agentBody = object : AgentBody by fake {
            override val level = base.level
            override val traits = base.traits
            override val latencyMillis = 150
            override val sentRotation get() = base.sentRotation
            override val movementYRot get() = base.movementYRot
            override var safeWalk: Boolean
                get() = base.safeWalk
                set(value) {
                    base.safeWalk = value
                }
            override fun look(rotation: ViewRotation, purpose: LookPurpose) = base.look(rotation, purpose)
            override fun press(input: Input, exact: Boolean) = base.press(input, exact)
            override fun selectHotbarSlot(slot: Int) = base.selectHotbarSlot(slot)
            override fun useItemOn(hand: InteractionHand, hit: BlockHitResult): Boolean {
                val ok = base.useItemOn(hand, hit)
                if (ok) placed++
                return ok
            }
        }
        val rescue = VoidSafety()
        val navigator = Navigator(agentBody)
        val agent = Agent(agentBody, navigator, Skills(voidRescue = rescue))
        // Stand one tick on the bridge so VoidSafety records safeGround before melee knockback
        agent.tick()
        base.step()

        val start = Vec3(0.5, 64.0, 0.9)
        val knockback = Vec3(0.0, 0.35, 0.32)
        base.motion.reset(start, knockback, onGround = false)
        player.setPos(start.x, start.y, start.z)
        player.setDeltaMovement(knockback.x, knockback.y, knockback.z)
        player.setOnGround(false)

        repeat(25) {
            agent.tick()
            base.step()
        }

        assertTrue(placed > 0, "Expected V1_8 void clutch to attach catch block(s) under 3t latency")
        assertTrue(player.y >= 63.5, "Expected clutch block to save player on bridge level, got y=${player.y}")
    }
}
