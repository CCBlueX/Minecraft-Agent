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

import com.mojang.authlib.GameProfile
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.navigation.Navigator
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.simulation.Shot
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.AgentBody
import net.ccbluex.agent.skills.Personality
import net.ccbluex.agent.skills.SkillLevel
import net.ccbluex.agent.skills.Skills
import net.ccbluex.agent.skills.TestInventories
import net.ccbluex.agent.skills.games.FakeAgentBody
import net.ccbluex.agent.skills.games.playerNamed
import net.ccbluex.agent.skills.games.testAgent
import net.ccbluex.agent.skills.shoot.Launch
import net.ccbluex.agent.skills.shoot.launch
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.Mechanics
import net.ccbluex.agent.world.entity.Entity
import net.minecraft.world.entity.projectile.FishingHook
import net.minecraft.world.entity.projectile.arrow.Arrow
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.GameType
import java.util.Random
import java.util.UUID
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import net.minecraft.world.entity.player.Player as McPlayer

/**
 * Regression tests for axe shield break hold-through, long-range incoming arrow shielding, melee recharge guarding,
 * rod/throwable close-range abort guards, Sumo forward momentum, and drag-compensated ballistic lead.
 *
 * @agent gemini-4-neon
 */
internal class RangedAndShieldTest {

    @BeforeTest
    fun bootstrap() = TestInventories.bootstrap()

    private fun blockingPlayer(level: TestLevel, name: String, feet: Vec3, blocking: () -> Boolean): McPlayer {
        val player = object : McPlayer(level, GameProfile(UUID.randomUUID(), name)) {
            override fun gameMode(): GameType = GameType.SURVIVAL
            override fun isBlocking(): Boolean = blocking()
        }
        player.snapTo(feet.toMinecraft(), 180f, 0f)
        player.setOnGround(true)
        level.add(player)
        return player
    }

    private fun usableBody(base: FakeAgentBody): AgentBody = object : AgentBody by base {
        override fun startUsingItem(hand: InteractionHand): Boolean {
            base.isUsingItem = true
            return true
        }
    }

    @Test
    fun `shield break keeps axe selected on strike tick and records stun once block drops`() {
        val world = TestWorld.flat()
        val level = TestLevel(world)
        val me = level.playerNamed("Me", Vec3(0.5, 1.0, 0.5)).apply {
            yRot = 0f
            setOnGround(true)
            inventory.setItem(0, ItemStack(Items.IRON_SWORD))
            inventory.setItem(1, ItemStack(Items.DIAMOND_AXE))
        }
        var targetBlocking = true
        val rival = blockingPlayer(level, "Rival", Vec3(0.5, 1.0, 2.8)) { targetBlocking }
        val base = FakeAgentBody(me).apply {
            instantLook = true
            attackStrength = 1f
        }
        var heldSlotOnAttack = -1
        val body = object : AgentBody by base {
            override fun attack(target: Entity) {
                heldSlotOnAttack = me.inventory.selectedSlot
                targetBlocking = false
            }
        }
        val fight = BuiltInFight(
            body, SkillLevel.HARD, Personality.BALANCED, Kits.AXE.rules.copy(reaction = 0.0), Random(1),
        )
        val agent = Agent(body, Navigator(body), Skills.builtIn(body))
        fight.engage(rival.toAgent())

        fight.tick(agent)
        assertEquals(1, heldSlotOnAttack, "Expected axe slot 1 to be selected when ShieldBreak strikes")
        assertEquals(1, me.inventory.selectedSlot, "Expected axe to remain held through strike tick")

        fight.tick(agent)
        assertTrue(fight.stunUntil > fight.tick, "Expected stunUntil to be recorded after shield broke")
        assertEquals(0, me.inventory.selectedSlot, "Expected primary sword slot 0 to be restored after ShieldBreak")
    }

    /** @agent gemini-4-neon */
    @Test
    fun `shield stun window resets when switching to another target`() {
        val world = TestWorld.flat()
        val level = TestLevel(world)
        val me = level.playerNamed("Me", Vec3(0.5, 1.0, 0.5)).apply {
            yRot = 0f
            setOnGround(true)
            inventory.setItem(0, ItemStack(Items.IRON_SWORD))
            inventory.setItem(1, ItemStack(Items.DIAMOND_AXE))
            inventory.setItem(40, ItemStack(Items.SHIELD))
        }
        var rivalABlocking = true
        val rivalA = blockingPlayer(level, "RivalA", Vec3(0.5, 1.0, 2.8)) { rivalABlocking }
        val rivalB = level.playerNamed("RivalB", Vec3(0.5, 1.0, 3.2)).apply {
            yRot = 180f
            yHeadRot = 180f
            setOnGround(true)
        }
        val base = FakeAgentBody(me).apply {
            instantLook = true
            attackStrength = 1f
        }
        val body = object : AgentBody by base {
            override fun attack(target: Entity) {
                if (target.id == rivalA.id) rivalABlocking = false
            }

            override fun startUsingItem(hand: InteractionHand): Boolean {
                base.isUsingItem = true
                return true
            }
        }
        val rules = Kits.AXE.rules.copy(alwaysGuard = true, reaction = 0.0)
        val fight = BuiltInFight(body, SkillLevel.HARD, Personality.BALANCED, rules, Random(1))
        val agent = Agent(body, Navigator(body), Skills.builtIn(body))
        fight.engage(rivalA.toAgent())

        fight.tick(agent)
        fight.tick(agent)
        assertTrue(fight.stunUntil > fight.tick, "Expected stunUntil to be active after breaking RivalA's shield")

        fight.engage(rivalB.toAgent())
        fight.tick(agent)
        assertEquals(0L, fight.stunUntil, "Expected stunUntil to reset when switching to RivalB")
        assertTrue(base.isUsingItem, "Expected alwaysGuard to raise shield against RivalB after target switch")
    }

    @Test
    fun `guard raises shield for incoming arrow beyond 20 blocks`() {
        val world = TestWorld.flat()
        val level = TestLevel(world)
        val me = level.playerNamed("Me", Vec3(0.5, 1.0, 0.5)).apply {
            yRot = 0f
            setOnGround(true)
            inventory.setItem(0, ItemStack(Items.IRON_SWORD))
            inventory.setItem(40, ItemStack(Items.SHIELD))
        }
        val archer = level.playerNamed("Archer", Vec3(0.5, 1.0, 28.0)).apply {
            yRot = 180f
            yHeadRot = 180f
            setOnGround(true)
        }
        val arrow = Arrow(level, archer, ItemStack(Items.ARROW), ItemStack(Items.BOW)).apply {
            setPos(0.5, 2.2, 24.5)
            setDeltaMovement(0.0, 0.0, -3.0)
            setOnGround(false)
        }
        level.add(arrow)

        val base = FakeAgentBody(me).apply {
            instantLook = true
            attackStrength = 1f
        }
        val body = usableBody(base)
        val fight = BuiltInFight(
            body, SkillLevel.HARD, Personality.BALANCED, Kits.UHC.rules.copy(reaction = 0.0), Random(1),
        )
        val agent = Agent(body, Navigator(body), Skills.builtIn(body))
        fight.engage(archer.toAgent())

        fight.tick(agent)
        assertTrue(base.isUsingItem, "Expected Guard to raise shield for arrow incoming from 24 blocks away")
    }

    @Test
    fun `guard raises shield while modern melee attack recharges and drops for axe or ready strike`() {
        val world = TestWorld.flat()
        val level = TestLevel(world)
        val me = level.playerNamed("Me", Vec3(0.5, 1.0, 0.5)).apply {
            yRot = 0f
            setOnGround(true)
            inventory.setItem(0, ItemStack(Items.IRON_SWORD))
            inventory.setItem(40, ItemStack(Items.SHIELD))
        }
        val rival = level.playerNamed("Rival", Vec3(0.5, 1.0, 3.0)).apply {
            yRot = 180f
            yHeadRot = 180f
            setOnGround(true)
            inventory.setItem(0, ItemStack(Items.IRON_SWORD))
        }
        val base = FakeAgentBody(me).apply {
            instantLook = true
            attackStrength = 0.25f
        }
        val body = usableBody(base)
        val fight = BuiltInFight(
            body, SkillLevel.HARD, Personality.BALANCED, Kits.AXE.rules.copy(reaction = 0.0), Random(1),
        )
        val agent = Agent(body, Navigator(body), Skills.builtIn(body))
        fight.engage(rival.toAgent())

        fight.tick(agent)
        assertTrue(base.isUsingItem, "Expected Guard to raise shield while sword attackStrength is 0.25")

        rival.inventory.setItem(0, ItemStack(Items.DIAMOND_AXE))
        fight.tick(agent)
        assertFalse(base.isUsingItem, "Expected HARD Guard to drop shield against axe wielder")

        rival.inventory.setItem(0, ItemStack(Items.IRON_SWORD))
        base.attackStrength = 0.25f
        repeat(3) { fight.tick(agent) }
        assertTrue(base.isUsingItem, "Expected Guard to raise shield again against sword during recharge")

        base.attackStrength = 0.95f
        fight.tick(agent)
        assertFalse(base.isUsingItem, "Expected Guard to lower shield once sword is ready to strike in reach")
    }

    @Test
    fun `guard skips melee recharge blocking when shield is only in main hotbar or warmup would miss`() {
        val world = TestWorld.flat()
        val level = TestLevel(world)
        val me = level.playerNamed("Me", Vec3(0.5, 1.0, 0.5)).apply {
            yRot = 0f
            setOnGround(true)
            inventory.setItem(0, ItemStack(Items.IRON_SWORD))
            inventory.setItem(1, ItemStack(Items.SHIELD))
        }
        val rival = level.playerNamed("Rival", Vec3(0.5, 1.0, 3.0)).apply {
            yRot = 180f
            yHeadRot = 180f
            setOnGround(true)
            inventory.setItem(0, ItemStack(Items.IRON_SWORD))
        }
        val base = FakeAgentBody(me).apply {
            instantLook = true
            attackStrength = 0.25f
        }
        val body = usableBody(base)
        val fight = BuiltInFight(
            body, SkillLevel.HARD, Personality.BALANCED, Kits.AXE.rules.copy(reaction = 0.0), Random(1),
        )
        val agent = Agent(body, Navigator(body), Skills.builtIn(body))
        fight.engage(rival.toAgent())

        // Hotbar-only shield must not swap away from sword during melee recharge
        fight.tick(agent)
        assertFalse(base.isUsingItem, "Expected hotbar-only shield not to swap away from sword during melee recharge")

        // Moving shield to offhand still skips starting guard when attack is nearly charged (>= 0.72)
        me.inventory.setItem(1, ItemStack.EMPTY)
        me.inventory.setItem(40, ItemStack(Items.SHIELD))
        base.attackStrength = 0.78f
        fight.tick(agent)
        assertFalse(base.isUsingItem, "Expected Guard not to start 5-tick warmup at 0.78 attackStrength")
    }

    @Test
    fun `rod aborts immediately when opponent closes into melee reach`() {
        val world = TestWorld.flat()
        val level = TestLevel(world)
        val me = level.playerNamed("Me", Vec3(0.5, 1.0, 0.5)).apply {
            yRot = 0f
            setOnGround(true)
            inventory.setItem(0, ItemStack(Items.IRON_SWORD))
            inventory.setItem(1, ItemStack(Items.FISHING_ROD))
        }
        val rival = level.playerNamed("Rival", Vec3(0.5, 1.0, 6.0)).apply {
            yRot = 180f
            setOnGround(true)
        }
        val base = FakeAgentBody(me).apply {
            instantLook = true
            isCombat1_8 = true
        }
        val body = object : AgentBody by base {
            override fun useItem(hand: InteractionHand): Boolean = true
        }
        val rules = Kits.CLASSIC.rules.copy(oldCombat = true, reaction = 0.0)
        val fight = BuiltInFight(body, SkillLevel.HARD, Personality.BALANCED, rules, Random(1))
        val agent = Agent(body, Navigator(body), Skills.builtIn(body))
        fight.engage(rival.toAgent())

        fight.tick(agent)
        assertEquals(1, me.inventory.selectedSlot, "Expected Rod to equip fishing rod at 5.5 blocks")

        rival.setPos(0.5, 1.0, 3.4)
        fight.tick(agent)
        assertEquals(0, me.inventory.selectedSlot, "Expected Rod to abort and restore sword at 2.9 blocks")
    }

    /** @agent claude-opus-5-6 */
    @Test
    fun `rod aims for the hook of the game version`() {
        fun castXRot(isOldServer: Boolean): Float {
            val level = TestLevel(TestWorld.flat())
            val me = level.playerNamed("Me", Vec3(0.5, 1.0, 0.5)).apply {
                xRot = 40f
                setOnGround(true)
                inventory.setItem(0, ItemStack(Items.IRON_SWORD))
                inventory.setItem(1, ItemStack(Items.FISHING_ROD))
            }
            val rival = level.playerNamed("Rival", Vec3(0.5, 1.0, 7.5)).apply { setOnGround(true) }
            val base = FakeAgentBody(me).apply {
                instantLook = true
                isCombat1_8 = isOldServer
            }
            var xRot: Float? = null
            val body = object : AgentBody by base {
                override fun useItem(hand: InteractionHand): Boolean {
                    xRot = xRot ?: base.sentRotation.xRot
                    return true
                }
            }
            val rules = Kits.CLASSIC.rules.copy(oldCombat = true, reaction = 0.0)
            val fight = BuiltInFight(body, SkillLevel.HARD, Personality.BALANCED, rules, Random(1))
            fight.engage(rival.toAgent())
            val agent = Agent(body, Navigator(body), Skills.builtIn(body))
            while (xRot == null && fight.tick < 20) fight.tick(agent)
            return assertNotNull(xRot)
        }

        fun aim(mechanics: Mechanics): Float =
            assertNotNull(launch(shot = Shot.hook(mechanics)).flightTo(Vec3(0.5, 2.0, 7.5))).rotation.xRot
        assertEquals(aim(Mechanics.V1_8), castXRot(isOldServer = true), 1.5f)
        assertEquals(aim(Mechanics.MODERN), castXRot(isOldServer = false), 1.5f)
    }

    /** @agent claude-opus-5-6 */
    @Test
    fun `a throw allows for the movement of the thrower, which 1_8 does not add`() {
        val level = TestLevel(TestWorld.flat())
        val me = level.playerNamed("Me", Vec3(0.5, 1.0, 0.5)).apply {
            setDeltaMovement(0.25, 0.0, 0.0)
            setOnGround(true)
        }
        val point = Vec3(0.5, 2.0, 12.5)
        for ((mechanics, added) in mapOf(Mechanics.MODERN to 0.25, Mechanics.V1_8 to 0.0)) {
            val body = FakeAgentBody(me).apply { isCombat1_8 = mechanics == Mechanics.V1_8 }
            val fight = BuiltInFight(body, SkillLevel.HARD, Personality.BALANCED, Kits.CLASSIC.rules, Random(1))
            val shot = Shot.pearl(mechanics)
            var movement = shot.start(fight.throwAt(point, shot).viewVector.scale(shot.speed).add(added, 0.0, 0.0))
            var pos = Launch.sourceOf(body.player.eyePosition, Vec3(0.0, 0.0, 1.0), mechanics)
            while (pos.z + movement.z < point.z) {
                pos = pos.add(movement)
                movement = shot.slow(movement)
            }
            val at = pos.add(movement.scale((point.z - pos.z) / movement.z))
            assertEquals(0.0, at.distanceTo(point), 0.1, "$mechanics")
        }
    }

    /** @agent claude-opus-5-6 */
    @Test
    fun `a cast hook goes through a body that runs`() {
        for (mechanics in Mechanics.entries) {
            for (range in listOf(5.0, 5.5, 6.0)) {
                for (degrees in 0..180 step 30) {
                    val angle = Math.toRadians(degrees.toDouble())
                    val motion = Vec3(0.28 * sin(angle), 0.0, 0.28 * cos(angle))
                    assertTrue(hooks(mechanics, range, motion), "$mechanics missed $motion at $range")
                }
            }
        }
    }

    private fun hooks(mechanics: Mechanics, range: Double, motion: Vec3): Boolean {
        val level = TestLevel(TestWorld.flat())
        val me = level.playerNamed("Me", Vec3(0.0, 1.0, 0.0)).apply { setOnGround(true) }
        val rival = level.playerNamed("Rival", Vec3(0.0, 1.0, range).subtract(motion.scale(2.0)))
        val body = FakeAgentBody(me).apply { isCombat1_8 = mechanics == Mechanics.V1_8 }
        val fight = BuiltInFight(body, SkillLevel.HARD, Personality.BALANCED, Kits.CLASSIC.rules, Random(1))
        fight.engage(rival.toAgent())
        repeat(3) { tick ->
            rival.setPos(Vec3(0.0, 1.0, range).add(motion.scale(tick - 2.0)).toMinecraft())
            fight.tick(testAgent(body))
        }
        val target = rival.toAgent()
        val shot = Shot.hook(mechanics)
        val way = fight.throwAt(target.position().add(0.0, 1.0, 0.0), shot, Vec3.ZERO).viewVector
        var hook = Launch.sourceOf(body.player.eyePosition, way, mechanics)
        var movement = way.scale(shot.speed)
        return (1..15).any { tick ->
            if (mechanics == Mechanics.MODERN) movement = movement.add(0.0, -0.03, 0.0)
            val from = hook
            hook = hook.add(movement)
            if (mechanics == Mechanics.V1_8) movement = movement.add(0.0, -0.04, 0.0)
            movement = movement.scale(0.92)
            val step = motion.scale(tick.toDouble())
            val box = target.boundingBox.inflate(0.3).move(step.x, step.y, step.z)
            box.contains(from) || box.clip(from, hook) != null
        }
    }

    /** @agent claude-opus-5-6 */
    @Test
    fun `rod leaves the hook out long enough to cross its range`() {
        assertReeledIn(isOldServer = false, after = 15)
        assertReeledIn(isOldServer = true, after = 8)
    }

    private fun assertReeledIn(isOldServer: Boolean, after: Int) {
        val level = TestLevel(TestWorld.flat())
        val me = level.playerNamed("Me", Vec3(0.5, 1.0, 0.5)).apply {
            inventory.setItem(0, ItemStack(Items.IRON_SWORD))
            inventory.setItem(1, ItemStack(Items.FISHING_ROD))
        }
        val rival = level.playerNamed("Rival", Vec3(0.5, 1.0, 7.5))
        val base = FakeAgentBody(me).apply {
            instantLook = true
            isCombat1_8 = isOldServer
        }
        var uses = 0
        val body = object : AgentBody by base {
            override fun useItem(hand: InteractionHand): Boolean {
                uses++
                me.fishing = FishingHook(me, level, 0, 0).apply { setPos(0.5, 2.6, 4.0) }
                return true
            }
        }
        val rules = Kits.CLASSIC.rules.copy(oldCombat = true, reaction = 0.0)
        val fight = BuiltInFight(body, SkillLevel.HARD, Personality.BALANCED, rules, Random(1))
        val agent = Agent(body, Navigator(body), Skills.builtIn(body))
        fight.engage(rival.toAgent())
        while (uses == 0 && fight.tick < 20) fight.tick(agent)
        assertEquals(1, uses, "Expected Rod to cast")

        repeat(after - 1) { fight.tick(agent) }
        assertEquals(1, uses, "Expected the hook to stay out while it flies")
        fight.tick(agent)
        assertEquals(2, uses, "Expected Rod to reel in a hook that hit nobody")
    }

    @Test
    fun `modern throw skips snowballs at close melee range without void knockoff but uses them near void`() {
        val flatWorld = TestWorld.flat()
        val flatLevel = TestLevel(flatWorld)
        val meFlat = flatLevel.playerNamed("Me", Vec3(0.5, 1.0, 0.5)).apply {
            yRot = 0f
            setOnGround(true)
            inventory.setItem(0, ItemStack(Items.IRON_SWORD))
            inventory.setItem(1, ItemStack(Items.SNOWBALL, 16))
        }
        val closeFlat = flatLevel.playerNamed("Rival", Vec3(0.5, 1.0, 5.5)).apply { setOnGround(true) }
        val flatBody = FakeAgentBody(meFlat).apply { instantLook = true; attackStrength = 1f }
        val flatFight = BuiltInFight(
            flatBody, SkillLevel.HARD, Personality.BALANCED, Rules.DEFAULT.copy(reaction = 0.0), Random(1),
        )
        flatFight.engage(closeFlat.toAgent())
        flatFight.tick(testAgent(flatBody))
        assertEquals(0, meFlat.inventory.selectedSlot, "Expected modern sword fighter not to throw snowball at 5.0b")

        val voidWorld = TestWorld().fill(-6, 63, -6, 6, 63, 6)
        val voidLevel = TestLevel(voidWorld)
        val meVoid = voidLevel.playerNamed("Me", Vec3(0.5, 64.0, 0.5)).apply {
            yRot = 0f
            xRot = 40f
            setOnGround(true)
            inventory.setItem(0, ItemStack(Items.IRON_SWORD))
            inventory.setItem(1, ItemStack(Items.SNOWBALL, 16))
        }
        val edgeRival = voidLevel.playerNamed("EdgeRival", Vec3(0.5, 64.0, 5.8)).apply { setOnGround(true) }
        val voidBody = FakeAgentBody(meVoid).apply { instantLook = true; attackStrength = 1f }
        val voidFight = BuiltInFight(
            voidBody, SkillLevel.HARD, Personality.BALANCED, Rules.DEFAULT.copy(reaction = 0.0), Random(1),
        )
        voidFight.engage(edgeRival.toAgent())
        voidFight.tick(testAgent(voidBody))
        assertEquals(1, meVoid.inventory.selectedSlot, "Expected snowball throw when rival can be knocked off void")
    }

    @Test
    fun `sumo fighter keeps pressing forward during rival hurtTime instead of pausing`() {
        val world = TestWorld().fill(-6, 63, -6, 6, 63, 6)
        val level = TestLevel(world)
        val me = level.playerNamed("Me", Vec3(0.5, 64.0, 0.5)).apply { yRot = -90f; setOnGround(true) }
        val rival = level.playerNamed("Rival", Vec3(3.6, 64.0, 0.5)).apply {
            yRot = 90f
            hurtTime = 6
            setOnGround(true)
        }
        val body = FakeAgentBody(me).apply { instantLook = true; attackStrength = 1f }
        val rules = Kits.SUMO.rules.copy(ringCentre = Vec3(0.5, 64.0, 0.5), reaction = 0.0)
        val fight = BuiltInFight(body, SkillLevel.HARD, Personality.BALANCED, rules, Random(1))

        fight.engage(rival.toAgent())
        fight.tick(testAgent(body))

        assertTrue(
            fight.forward > 0f && fight.sprint,
            "Expected Sumo fighter to keep sprinting forward during hurtTime",
        )
    }
}
