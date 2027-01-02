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
import net.ccbluex.agent.math.Mth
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
import net.ccbluex.agent.skills.fight.arena.Actor
import net.ccbluex.agent.skills.games.FakeAgentBody
import net.ccbluex.agent.skills.games.playerNamed
import net.ccbluex.agent.skills.games.testAgent
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.ccbluex.agent.world.BlockHitResult
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.Mechanics
import net.ccbluex.agent.world.block.BlockState
import net.ccbluex.agent.world.entity.Entity
import net.ccbluex.agent.world.isWall
import net.minecraft.core.component.DataComponents
import net.minecraft.core.registries.Registries
import net.minecraft.resources.ResourceKey
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.entity.boss.enderdragon.EndCrystal
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.alchemy.PotionContents
import net.minecraft.world.item.alchemy.Potions
import net.minecraft.world.item.component.Consumable
import net.minecraft.world.item.enchantment.Enchantments
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.dimension.BuiltinDimensionTypes
import net.minecraft.world.level.dimension.DimensionType
import java.util.Random
import java.util.UUID
import kotlin.math.abs
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Regression tests for advanced duel kits (Pot/Nodebuff, Gapple, Crystal, MaceSmash) and outnumbered face-hold /
 * lethal kill-focus behavior.
 *
 * @agent gemini-4-neon
 */
internal class DuelKitsTest {

    @BeforeTest
    fun bootstrap() = TestInventories.bootstrap()

    @Test
    fun `pot heal aims down-forward away from opponent and pot buff holds outside splash range`() {
        val world = TestWorld.flat()
        val level = TestLevel(world)
        val me = level.playerNamed("Me", Vec3(0.5, 1.0, 0.5)).apply {
            yRot = 0f
            health = 10f
            setOnGround(true)
            inventory.setItem(0, ItemStack(Items.DIAMOND_SWORD))
            inventory.setItem(1, PotionContents.createItemStack(Items.SPLASH_POTION, Potions.STRONG_HEALING))
            inventory.setItem(2, PotionContents.createItemStack(Items.SPLASH_POTION, Potions.STRONG_HEALING))
            inventory.setItem(3, PotionContents.createItemStack(Items.SPLASH_POTION, Potions.STRONG_HEALING))
            inventory.setItem(4, PotionContents.createItemStack(Items.SPLASH_POTION, Potions.STRONG_SWIFTNESS))
        }
        val rival = level.playerNamed("Rival", Vec3(0.5, 1.0, 3.5)).apply { setOnGround(true) }
        var usedSlot = -1
        var usedXRot = 0f
        val base = FakeAgentBody(me).apply {
            instantLook = true
            isCombat1_8 = true
        }
        val body = object : AgentBody by base {
            override fun useItem(hand: InteractionHand): Boolean {
                usedSlot = me.inventory.selectedSlot
                usedXRot = base.sentRotation.xRot
                return true
            }
        }
        val fight = BuiltInFight(
            body = body,
            skillLevel = SkillLevel.HARD,
            personality = Personality.BALANCED,
            rules = Kits.POT.rules.copy(reaction = 0.0),
            random = Random(1),
        )
        val agent = Agent(body, Navigator(body), Skills.builtIn(body))
        fight.engage(rival.toAgent())

        // At 10 HP with 3 healing pots stocked, PotHeal sprints away and splashes down-forward (~83 deg)
        repeat(4) { fight.tick(agent) }
        assertEquals(1, usedSlot, "Expected PotHeal to throw splash healing potion")
        assertTrue(usedXRot in 78f..86f, "Expected down-forward splash angle ~83 deg, got $usedXRot")

        // At full HP within 3.0 blocks, PotBuff must not splash swiftness onto the rival
        me.health = 20f
        usedSlot = -1
        repeat(4) { fight.tick(agent) }
        assertNotEquals(4, usedSlot, "Expected PotBuff not to splash speed inside 4.5b of rival")
    }

    @Test
    fun `gapple refuses to eat at full health with totems when opponent is close`() {
        val world = TestWorld.flat()
        val level = TestLevel(world)
        val me = level.playerNamed("Me", Vec3(0.5, 1.0, 0.5)).apply {
            yRot = 0f
            health = 20f
            absorptionAmount = 0f
            setOnGround(true)
            inventory.setItem(0, ItemStack(Items.NETHERITE_SWORD))
            inventory.setItem(1, ItemStack(Items.GOLDEN_APPLE, 4))
            inventory.setItem(40, ItemStack(Items.TOTEM_OF_UNDYING, 1))
        }
        val rival = level.playerNamed("Rival", Vec3(0.5, 1.0, 6.5)).apply { setOnGround(true) }
        var startedUse = false
        val base = FakeAgentBody(me).apply {
            instantLook = true
            attackStrength = 1f
        }
        val body = object : AgentBody by base {
            override fun startUsingItem(hand: InteractionHand): Boolean {
                startedUse = true
                return true
            }
        }
        val fight = BuiltInFight(
            body = body,
            skillLevel = SkillLevel.HARD,
            personality = Personality.BALANCED,
            rules = Kits.CRYSTAL.rules.copy(reaction = 0.0),
            random = Random(1),
        )
        fight.engage(rival.toAgent())
        fight.tick(Agent(body, Navigator(body), Skills.builtIn(body)))

        assertFalse(startedUse, "Expected Gapple not to eat at full HP when rival is only 6 blocks away")
    }

    /** @agent claude-opus-5-6 */
    @Test
    fun `gapple finishes an apple that is nearly eaten when the opponent comes close`() {
        fun isEatingWhenRushed(health: Float, eatTicks: Int, unconfirmedTicks: Int = 0): Boolean {
            val level = TestLevel(TestWorld.flat())
            val apple = ItemStack(Items.GOLDEN_APPLE)
            apple.set(DataComponents.CONSUMABLE, Consumable.builder().consumeSeconds(eatTicks / 20f).build())
            val me = Actor(level, "Me", UUID.randomUUID(), oldCombat = false).apply {
                snapTo(0.5, 1.0, 0.5)
                setOnGround(true)
                this.health = health
                inventory.setItem(0, ItemStack(Items.IRON_SWORD))
                inventory.setItem(1, apple)
            }
            level.add(me)
            val rival = level.playerNamed("Rival", Vec3(0.5, 1.0, 8.5))
            val base = FakeAgentBody(me).apply { instantLook = true }
            val body = object : AgentBody by base {
                override val isUsingItem: Boolean get() = me.isUsingItem
                override fun startUsingItem(hand: InteractionHand): Boolean {
                    me.use(hand.toMinecraft())
                    return true
                }
                override fun releaseUsingItem() = me.stopUsingItem()
            }
            val rules = Rules.DEFAULT.copy(skills = setOf(Skill.GAPPLE), reaction = 0.0)
            val fight = BuiltInFight(body, SkillLevel.HARD, Personality.BALANCED, rules, Random(1))
            val agent = Agent(body, Navigator(body), Skills.builtIn(body))
            fight.engage(rival.toAgent())
            fight.tick(agent)
            assertTrue(me.isUsingItem, "Expected Gapple to start eating")

            repeat(unconfirmedTicks) { me.pass() }
            rival.setPos(0.5, 1.0, 3.3)
            fight.tick(agent)
            return me.isUsingItem
        }
        assertFalse(isEatingWhenRushed(health = 6f, eatTicks = 32))
        assertFalse(isEatingWhenRushed(health = 6f, eatTicks = 18))
        assertTrue(isEatingWhenRushed(health = 6f, eatTicks = 10))
        assertFalse(isEatingWhenRushed(health = 3f, eatTicks = 32))
        assertTrue(isEatingWhenRushed(health = 3f, eatTicks = 18))
        assertTrue(isEatingWhenRushed(health = 6f, eatTicks = 2, unconfirmedTicks = 2))
        assertTrue(isEatingWhenRushed(health = 6f, eatTicks = 2, unconfirmedTicks = 5))
    }

    @Test
    fun `crystal skips self-damaging close detonation and skips placing against sword-lethal target`() {
        val world = TestWorld.flat()
        val level = TestLevel(world)
        val me = level.playerNamed("Me", Vec3(0.5, 1.0, 0.5)).apply {
            yRot = 0f
            health = 16f
            setOnGround(true)
            inventory.setItem(0, ItemStack(Items.NETHERITE_SWORD))
            inventory.setItem(1, ItemStack(Items.OBSIDIAN, 16))
            inventory.setItem(2, ItemStack(Items.END_CRYSTAL, 16))
            inventory.setItem(40, ItemStack(Items.TOTEM_OF_UNDYING, 1))
        }
        val rival = level.playerNamed("Rival", Vec3(0.5, 1.0, 3.3)).apply {
            health = 6f
            setOnGround(true)
        }
        // Unsafe crystal closer to us (1.5b) than to rival (2.0b) at our foot level
        val unsafe = EndCrystal(level, 0.5, 1.0, 2.0)
        level.add(unsafe)
        val attacked = ArrayList<Int>()
        val base = FakeAgentBody(me).apply {
            instantLook = true
            attackStrength = 1f
        }
        val body = object : AgentBody by base {
            override fun attack(target: Entity) {
                attacked += target.id
            }
        }
        val rules = Kits.CRYSTAL.rules.copy(skills = setOf(Skill.CRYSTAL), reaction = 0.0)
        val fight = BuiltInFight(
            body = body,
            skillLevel = SkillLevel.HARD,
            personality = Personality.BALANCED,
            rules = rules,
            random = Random(1),
        )
        fight.engage(rival.toAgent())
        fight.tick(Agent(body, Navigator(body), Skills.builtIn(body)))

        assertFalse(unsafe.id in attacked, "Expected Crystal not to detonate crystal closer to self than rival")
        assertNotEquals(
            Skill.CRYSTAL,
            fight.runner.active?.kind,
            "Expected sword-lethal target not to trigger crystal placement",
        )
    }

    /** @agent claude-opus-5-6 */
    @Test
    fun `crystal goes on against a nearly dead target that holds a totem`() {
        fun skillAgainst(hand: EquipmentSlot, held: ItemStack): Skill? {
            val level = TestLevel(TestWorld.flat())
            val me = level.playerNamed("Me", Vec3(0.5, 1.0, 0.5)).apply {
                inventory.setItem(0, ItemStack(Items.NETHERITE_SWORD))
                inventory.setItem(1, ItemStack(Items.OBSIDIAN, 16))
                inventory.setItem(2, ItemStack(Items.END_CRYSTAL, 16))
            }
            val rival = level.playerNamed("Rival", Vec3(0.5, 1.0, 5.5)).apply {
                health = 6f
                setItemSlot(hand, held)
            }
            val body = FakeAgentBody(me).apply { instantLook = true }
            val rules = Kits.CRYSTAL.rules.copy(skills = setOf(Skill.CRYSTAL), reaction = 0.0)
            val fight = BuiltInFight(body, SkillLevel.HARD, Personality.BALANCED, rules, Random(1))
            fight.engage(rival.toAgent())
            fight.tick(testAgent(body))
            return fight.runner.active?.kind
        }
        for (hand in listOf(EquipmentSlot.MAINHAND, EquipmentSlot.OFFHAND)) {
            assertEquals(Skill.CRYSTAL, skillAgainst(hand, ItemStack(Items.TOTEM_OF_UNDYING)))
            assertNull(skillAgainst(hand, ItemStack.EMPTY))
        }
    }

    @Test
    fun `mace smash skips launch when fighter is low hp or target is sword-finishable`() {
        val world = TestWorld.flat()
        val level = TestLevel(world)
        val me = level.playerNamed("Me", Vec3(0.5, 1.0, 0.5)).apply {
            yRot = 0f
            health = 7f
            setOnGround(true)
            inventory.setItem(0, ItemStack(Items.NETHERITE_SWORD))
            inventory.setItem(1, ItemStack(Items.MACE))
            inventory.setItem(2, ItemStack(Items.WIND_CHARGE, 8))
        }
        val rival = level.playerNamed("Rival", Vec3(0.5, 1.0, 3.8)).apply {
            health = 20f
            setOnGround(true)
        }
        val body = FakeAgentBody(me).apply {
            instantLook = true
            attackStrength = 1f
        }
        val rules = Kits.MACE.rules.copy(skills = setOf(Skill.MACE_SMASH), reaction = 0.0)
        val fight = BuiltInFight(
            body = body,
            skillLevel = SkillLevel.HARD,
            personality = Personality.BALANCED,
            rules = rules,
            random = Random(1),
        )
        fight.engage(rival.toAgent())

        // Low HP fighter (7/20 = 0.35 < 0.45) must not wind-charge launch
        fight.tick(testAgent(body))
        assertNotEquals(Skill.MACE_SMASH, fight.runner.active?.kind, "Expected MaceSmash to skip launch at low HP")

        // Full HP fighter must also skip launch against a 6 HP target in close melee range
        me.health = 20f
        rival.health = 6f
        fight.tick(testAgent(body))
        assertNotEquals(
            Skill.MACE_SMASH,
            fight.runner.active?.kind,
            "Expected MaceSmash to skip launch on sword-lethal target",
        )

        rival.health = 11f
        fun skillAgainst(hand: EquipmentSlot, held: ItemStack): Skill? {
            rival.setItemSlot(hand, held)
            val totemFight = BuiltInFight(body, SkillLevel.HARD, Personality.BALANCED, rules, Random(1))
            totemFight.engage(rival.toAgent())
            totemFight.tick(testAgent(body))
            return totemFight.runner.active?.kind
        }
        for (hand in listOf(EquipmentSlot.MAINHAND, EquipmentSlot.OFFHAND)) {
            assertNull(skillAgainst(hand, ItemStack(Items.TOTEM_OF_UNDYING)), "totem in $hand")
            assertEquals(Skill.MACE_SMASH, skillAgainst(hand, ItemStack.EMPTY))
        }

        rival.health = 6f
        me.inventory.setItem(0, ItemStack.EMPTY)
        assertEquals(Skill.MACE_SMASH, skillAgainst(EquipmentSlot.MAINHAND, ItemStack.EMPTY), "no blade to finish with")
    }

    @Test
    fun `outnumbered kiting holds facing while recharging inside close combat instead of turning 180`() {
        val world = TestWorld().fill(-14, 63, -14, 14, 63, 14)
        val level = TestLevel(world)
        val me = level.playerNamed("Me", Vec3(0.5, 64.0, 0.5)).apply {
            yRot = 0f
            setOnGround(true)
            inventory.setItem(0, ItemStack(Items.IRON_SWORD))
        }
        val near = level.playerNamed("Near", Vec3(0.5, 64.0, 4.3)).apply { yRot = 180f; setOnGround(true) }
        val other = level.playerNamed("Other", Vec3(2.0, 64.0, 6.2)).apply { yRot = 180f; setOnGround(true) }
        val body = FakeAgentBody(me).apply {
            instantLook = true
            attackStrength = 0.35f
        }
        val fight = BuiltInFight(
            body = body,
            skillLevel = SkillLevel.HARD,
            personality = Personality.BALANCED,
            rules = Rules.DEFAULT.copy(reaction = 0.0),
            random = Random(1),
        )
        val agent = testAgent(body)
        fight.engage(near.toAgent())
        fight.damaged(agent, other.toAgent())

        fight.tick(agent)

        assertTrue(
            abs(Mth.wrapDegrees(me.yRot - 0f)) < 25f,
            "Expected kiter to keep facing close opponent while back-pedaling, got yRot=${me.yRot}",
        )
        assertTrue(
            fight.forward <= 0f,
            "Expected kiter to back-pedal rather than sprint into close opponent while recharging",
        )
    }

    @Test
    fun `anchor skips lethal-melee placement and avoids self-damaging spots`() {
        val level = TestLevel(TestWorld.flat())
        val me = level.playerNamed("Me", Vec3(0.5, 1.0, 0.5)).apply {
            yRot = 0f; health = 16f; setOnGround(true)
            inventory.setItem(0, ItemStack(Items.NETHERITE_SWORD))
            inventory.setItem(1, ItemStack(Items.RESPAWN_ANCHOR, 8))
            inventory.setItem(2, ItemStack(Items.GLOWSTONE, 16))
        }
        val rival = level.playerNamed("Rival", Vec3(0.5, 1.0, 4.5)).apply { health = 6f; setOnGround(true) }
        val body = FakeAgentBody(me).apply { instantLook = true; attackStrength = 1f }
        val rules = Kits.CRYSTAL.rules.copy(skills = setOf(Skill.ANCHOR), reaction = 0.0)
        val fight = BuiltInFight(body, SkillLevel.HARD, Personality.BALANCED, rules, Random(1))
        fight.engage(rival.toAgent())
        fight.tick(testAgent(body))
        assertNotEquals(Skill.ANCHOR, fight.runner.active?.kind, "Expected Anchor to skip lethal-melee target")

        val spotWorld = TestWorld().fill(0, 0, 0, 0, 0, 0).fill(0, 0, 2, 0, 0, 3)
        val spotLevel = TestLevel(spotWorld)
        val spotMe = spotLevel.playerNamed("Me", Vec3(0.5, 1.0, 0.5)).apply {
            yRot = 0f; health = 16f; setOnGround(true)
            inventory.setItem(0, ItemStack(Items.NETHERITE_SWORD))
            inventory.setItem(1, ItemStack(Items.RESPAWN_ANCHOR, 8))
            inventory.setItem(2, ItemStack(Items.GLOWSTONE, 16))
        }
        val healthyRival = spotLevel.playerNamed("Rival", Vec3(0.5, 1.0, 3.5)).apply { health = 20f; setOnGround(true) }
        val spotBody = FakeAgentBody(spotMe).apply { instantLook = true; attackStrength = 0.2f }
        val spotRules = rules.copy(guardsEdges = false)
        val unsafeFight = BuiltInFight(spotBody, SkillLevel.HARD, Personality.BALANCED, spotRules, Random(1))
        unsafeFight.engage(healthyRival.toAgent())
        unsafeFight.tick(testAgent(spotBody))
        assertNotEquals(Skill.ANCHOR, unsafeFight.runner.active?.kind, "Expected Anchor to reject self-damaging spot")

        spotWorld.fill(0, 0, 4, 0, 0, 4)
        val safeFight = BuiltInFight(spotBody, SkillLevel.HARD, Personality.BALANCED, spotRules, Random(1))
        safeFight.engage(healthyRival.toAgent())
        safeFight.tick(testAgent(spotBody))
        assertEquals(Skill.ANCHOR, safeFight.runner.active?.kind, "Expected Anchor to activate on safe spot")
    }

    /** @agent claude-opus-5-6 */
    @Test
    fun `anchor goes only where it explodes and no further than the block interaction range`() {
        fun skill(
            range: Double = 4.5,
            dimensionType: ResourceKey<DimensionType> = BuiltinDimensionTypes.OVERWORLD,
        ): Skill? {
            val level = TestLevel(TestWorld.flat(), dimensionType)
            val me = level.playerNamed("Me", Vec3(0.5, 1.0, 0.5)).apply {
                inventory.setItem(1, ItemStack(Items.RESPAWN_ANCHOR, 8))
                inventory.setItem(2, ItemStack(Items.GLOWSTONE, 16))
                getAttribute(Attributes.BLOCK_INTERACTION_RANGE)?.baseValue = range
            }
            val rival = level.playerNamed("Rival", Vec3(0.5, 1.0, 4.5))
            val body = FakeAgentBody(me).apply { attackStrength = 0.2f }
            val rules = Kits.CRYSTAL.rules.copy(skills = setOf(Skill.ANCHOR), reaction = 0.0)
            val fight = BuiltInFight(body, SkillLevel.HARD, Personality.BALANCED, rules, Random(1))
            fight.engage(rival.toAgent())
            fight.tick(testAgent(body))
            return fight.runner.active?.kind
        }
        assertEquals(Skill.ANCHOR, skill())
        assertNull(skill(dimensionType = BuiltinDimensionTypes.NETHER))
        assertNull(skill(range = 2.0))
    }

    /** @agent claude-opus-5-6 */
    @Test
    fun `cart bomb goes no further than the block interaction range`() {
        val level = TestLevel(TestWorld.flat())
        val flame = level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.FLAME)
        val me = level.playerNamed("Me", Vec3(0.5, 1.0, 0.5)).apply {
            setOnGround(true)
            inventory.setItem(0, ItemStack(Items.BOW).apply { enchant(flame, 1) })
            inventory.setItem(1, ItemStack(Items.ARROW, 16))
            inventory.setItem(2, ItemStack(Items.RAIL, 16))
            inventory.setItem(3, ItemStack(Items.TNT_MINECART))
        }
        val rival = level.playerNamed("Rival", Vec3(0.5, 1.0, 4.5))
        val body = FakeAgentBody(me)
        val rules = Kits.CRYSTAL.rules.copy(skills = setOf(Skill.CART_BOMB), reaction = 0.0)
        fun skill(): Skill? {
            val fight = BuiltInFight(body, SkillLevel.HARD, Personality.BALANCED, rules, Random(1))
            fight.engage(rival.toAgent())
            fight.tick(testAgent(body))
            return fight.runner.active?.kind
        }
        assertEquals(Skill.CART_BOMB, skill())

        me.getAttribute(Attributes.BLOCK_INTERACTION_RANGE)?.baseValue = 2.0
        assertNull(skill())
    }

    /** @agent gemini-4-neon */
    @Test
    fun `narrow bridge fight walks straight forward without side-strafe freeze and avoids rival crystal`() {
        val bridge = TestWorld().fill(-6, 63, 0, 6, 63, 0)
        val level = TestLevel(bridge)
        val me = level.playerNamed("Me", Vec3(-2.5, 64.0, 0.5)).apply {
            yRot = -90f
            setOnGround(true)
            inventory.setItem(0, ItemStack(Items.IRON_SWORD))
        }
        val rival = level.playerNamed("Rival", Vec3(2.5, 64.0, 0.5)).apply { setOnGround(true) }
        val body = FakeAgentBody(me).apply {
            instantLook = true
            attackStrength = 1f
        }
        val fight = BuiltInFight(
            body = body,
            skillLevel = SkillLevel.HARD,
            personality = Personality.BALANCED,
            rules = Rules.DEFAULT.copy(guardsEdges = true, reaction = 0.0),
            random = Random(1),
        )
        fight.engage(rival.toAgent())
        fight.tick(testAgent(body))

        assertTrue(fight.forward > 0f, "Expected fighter to advance straight along 1-wide bridge")
        assertEquals(0f, fight.strafe, "Expected fighter not to strafe sideways off 1-wide bridge")

        val crystalLevel = TestLevel(TestWorld.flat())
        val crystalMe = crystalLevel.playerNamed("Me", Vec3(0.5, 1.0, 0.5)).apply {
            yRot = 0f
            setOnGround(true)
            inventory.setItem(0, ItemStack(Items.IRON_SWORD))
        }
        val crystalRival = crystalLevel.playerNamed("Rival", Vec3(0.5, 1.0, 5.0)).apply { setOnGround(true) }
        crystalLevel.add(EndCrystal(crystalLevel, 2.0, 1.0, 0.5))
        val crystalBody = FakeAgentBody(crystalMe).apply { instantLook = true; attackStrength = 1f }
        for (seed in 1L..5L) {
            val crystalFight = BuiltInFight(
                body = crystalBody,
                skillLevel = SkillLevel.HARD,
                personality = Personality.BALANCED,
                rules = Rules.DEFAULT.copy(skills = emptySet(), reaction = 0.0),
                random = Random(seed),
            )
            crystalFight.engage(crystalRival.toAgent())
            crystalFight.tick(testAgent(crystalBody))
            assertTrue(
                crystalFight.strafe < 0f,
                "Seed $seed: expected fighter to strafe away (-X) from rival crystal at +X, got ${crystalFight.strafe}",
            )
        }
    }

    /** @agent gemini-4-neon */
    @Test
    fun `enclosed solid walls stop knock-off and void distance rays`() {
        val enclosed = TestWorld()
            .fill(-5, 63, -5, 5, 63, 5)
            .fill(-5, 64, -5, -5, 67, 5)
            .fill(5, 64, -5, 5, 67, 5)
            .fill(-5, 64, -5, 5, 67, -5)
            .fill(-5, 64, 5, 5, 67, 5)
        val wallLevel = TestLevel(enclosed).toAgent()
        assertFalse(
            EdgeGuard.canKnockOff(
                attacker = Vec3(-1.5, 64.0, 0.5),
                here = Vec3(-3.5, 64.0, 0.5),
                carry = 6.0,
                hasGround = { EdgeGuard.hasFloor(wallLevel, it, EdgeGuard.VOID_DEPTH) },
                isWall = { wallLevel.isWall(it) },
            ),
            "Expected solid enclosed wall to block void knock-off detection",
        )
        assertEquals(
            8.0,
            EdgeGuard.nearestVoidDistance(wallLevel, Vec3(-3.5, 64.0, 0.5), 8.0),
            "Expected enclosed four-wall arena to report no reachable void edge",
        )
    }

    /** @agent gemini-4-neon */
    @Test
    fun `anchor checks cover at the chosen spot instead of origin or previous spot`() {
        val highWorld = TestWorld().fill(-6, 63, -6, 6, 63, 6)
        val highLevel = TestLevel(highWorld)
        val highMe = highLevel.playerNamed("Me", Vec3(0.5, 64.0, 0.5)).apply {
            yRot = 0f
            health = 8f
            setOnGround(true)
            inventory.setItem(0, ItemStack(Items.NETHERITE_SWORD))
            inventory.setItem(1, ItemStack(Items.RESPAWN_ANCHOR, 4))
            inventory.setItem(2, ItemStack(Items.GLOWSTONE, 4))
        }
        val highRival = highLevel.playerNamed("Rival", Vec3(0.5, 64.0, 4.5)).apply {
            health = 20f
            setOnGround(true)
        }
        val highBody = FakeAgentBody(highMe).apply { instantLook = true; attackStrength = 1f }
        val highFight = BuiltInFight(
            highBody, SkillLevel.HARD, Personality.BALANCED,
            Kits.CRYSTAL.rules.copy(skills = setOf(Skill.ANCHOR), reaction = 0.0), Random(1),
        )
        highFight.engage(highRival.toAgent())
        highFight.tick(testAgent(highBody))
        assertEquals(
            Skill.ANCHOR,
            highFight.runner.active?.kind,
            "Expected Anchor to see cover at y=64 even though (0,0,0) has no floor",
        )

        val gapWorld = TestWorld()
            .fill(-2, -1, -2, 2, -1, 2)
            .fill(-2, 63, -2, 2, 63, 1)
            .fill(0, 63, 4, 1, 63, 4)
            .set(0, 64, 4, Blocks.RESPAWN_ANCHOR.defaultBlockState())
        val gapLevel = TestLevel(gapWorld)
        val gapMe = gapLevel.playerNamed("Me", Vec3(0.5, 64.0, 0.5)).apply {
            yRot = 0f
            health = 8f
            setOnGround(true)
            inventory.setItem(0, ItemStack(Items.NETHERITE_SWORD))
            inventory.setItem(1, ItemStack(Items.GLOWSTONE, 4))
        }
        val gapRival = gapLevel.playerNamed("Rival", Vec3(1.5, 64.0, 4.5)).apply {
            health = 20f
            setOnGround(true)
        }
        val gapBody = FakeAgentBody(gapMe).apply { instantLook = true; attackStrength = 1f }
        val gapFight = BuiltInFight(
            gapBody, SkillLevel.HARD, Personality.BALANCED,
            Kits.CRYSTAL.rules.copy(skills = setOf(Skill.ANCHOR), guardsEdges = false, reaction = 0.0), Random(1),
        )
        gapFight.engage(gapRival.toAgent())
        gapFight.tick(testAgent(gapBody))
        assertNotEquals(
            Skill.ANCHOR,
            gapFight.runner.active?.kind,
            "Expected Anchor not to trust floor at origin when chosen spot has no cover floor",
        )
    }

    /** @agent gemini-4-neon */
    @Test
    fun `low health anchor always places cover before detonating`() {
        for (seed in 1L..10L) {
            val world = TestWorld().fill(-6, 63, -6, 6, 63, 6)
                .set(0, 64, 4, Blocks.RESPAWN_ANCHOR.defaultBlockState())
            val level = TestLevel(world)
            val me = level.playerNamed("Me", Vec3(0.5, 64.0, 0.5)).apply {
                yRot = 0f
                health = 8f
                setOnGround(true)
                inventory.setItem(0, ItemStack(Items.NETHERITE_SWORD))
                inventory.setItem(1, ItemStack(Items.GLOWSTONE, 4))
                inventory.setItem(2, ItemStack(Items.OBSIDIAN, 4))
            }
            val rival = level.playerNamed("Rival", Vec3(1.5, 64.0, 4.5)).apply { health = 20f; setOnGround(true) }
            val anchorPos = BlockPos(0, 64, 4)
            val coverPos = BlockPos(0, 64, 3)
            var charged = false
            var covered = false
            var detonatedUncovered = false
            val base = FakeAgentBody(me).apply { instantLook = true; attackStrength = 1f }
            val body = object : AgentBody by base {
                override fun useItemOn(hand: InteractionHand, hit: BlockHitResult): Boolean {
                    val held = me.inventory.getItem(me.inventory.selectedSlot)
                    if (hit.blockPos == anchorPos) {
                        if (held.`is`(Items.GLOWSTONE)) {
                            charged = true
                        } else if (charged && !covered) {
                            detonatedUncovered = true
                        }
                        return true
                    }
                    if (hit.blockPos.relative(hit.direction) == coverPos) {
                        world.set(coverPos.x, coverPos.y, coverPos.z, Blocks.OBSIDIAN.defaultBlockState())
                        covered = true
                        return true
                    }
                    return false
                }
            }
            val rules = Kits.CRYSTAL.rules.copy(skills = setOf(Skill.ANCHOR), reaction = 0.0)
            val levelSkill = SkillLevel.NORMAL.copy(noise = 0.0, blast = SkillLevel.HARD.blast)
            val fight = BuiltInFight(body, levelSkill, Personality.BALANCED, rules, Random(seed))
            val agent = Agent(body, Navigator(body), Skills.builtIn(body))
            fight.engage(rival.toAgent())
            repeat(30) { fight.tick(agent) }
            assertTrue(charged, "Seed $seed: Expected Anchor to charge")
            assertFalse(detonatedUncovered, "Seed $seed: Anchor detonated at low HP without placing cover")
            assertTrue(covered, "Seed $seed: Expected low HP Anchor to place cover")
        }
    }

    /** @agent gemini-4-neon */
    @Test
    fun `anchor nearbyThreat ignores anchors that set a spawn and skips scanning on 1_8`() {
        val world = TestWorld.flat().set(0, 1, 2, Blocks.RESPAWN_ANCHOR.defaultBlockState())
        val level = TestLevel(world)
        val me = level.playerNamed("Me", Vec3(0.5, 1.0, 0.5)).apply { setOnGround(true) }
        val rival = level.playerNamed("Rival", Vec3(0.5, 1.0, 4.5)).apply { setOnGround(true) }
        val base = FakeAgentBody(me)

        val overworldFight = BuiltInFight(base, SkillLevel.HARD, Personality.BALANCED, Rules.DEFAULT, Random(1))
        assertNotNull(
            Anchor.nearbyThreat(overworldFight, me.toAgent().position(), rival.toAgent()),
            "Expected Overworld anchor closer to fighter than rival to count as a threat",
        )

        val netherLevel = object : Level by base.level {
            override fun respawnAnchorWorks(pos: BlockPos): Boolean = true
        }
        val netherBody = object : AgentBody by base {
            override val level: Level = netherLevel
        }
        val netherFight = BuiltInFight(netherBody, SkillLevel.HARD, Personality.BALANCED, Rules.DEFAULT, Random(1))
        assertNull(
            Anchor.nearbyThreat(netherFight, me.toAgent().position(), rival.toAgent()),
            "Expected anchors in the Nether not to count as an explosion threat",
        )

        var v18Reads = 0
        val v18Level = object : Level by base.level {
            override val mechanics: Mechanics = Mechanics.V1_8
            override fun getBlockState(pos: BlockPos): BlockState {
                v18Reads++
                return base.level.getBlockState(pos)
            }
        }
        val v18Body = object : AgentBody by base {
            override val level: Level = v18Level
            override val isCombat1_8: Boolean = true
        }
        val v18Fight = BuiltInFight(v18Body, SkillLevel.HARD, Personality.BALANCED, Rules.DEFAULT, Random(1))
        assertNull(
            Anchor.nearbyThreat(v18Fight, me.toAgent().position(), rival.toAgent()),
            "Expected 1.8.8 fight not to scan for respawn anchor threats",
        )
        assertEquals(0, v18Reads, "Expected 1.8.8 anchor threat check to skip block scan")
    }
}
