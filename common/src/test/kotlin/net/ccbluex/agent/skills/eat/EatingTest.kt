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

package net.ccbluex.agent.skills.eat

import net.ccbluex.agent.navigation.Navigator
import net.ccbluex.agent.navigation.TestBody
import net.ccbluex.agent.navigation.bestFoodSlot
import net.ccbluex.agent.navigation.isPlainFood
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.AgentBody
import net.ccbluex.agent.skills.AgentListener
import net.ccbluex.agent.skills.Personality
import net.ccbluex.agent.skills.SkillLevel
import net.ccbluex.agent.skills.Skills
import net.ccbluex.agent.skills.TestInventories
import net.ccbluex.agent.skills.TestInventories.stack
import net.ccbluex.agent.skills.fight.Fight
import net.ccbluex.agent.skills.fight.Rules
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.entity.LivingEntity
import net.ccbluex.agent.world.entity.Player
import net.minecraft.core.component.DataComponents
import net.minecraft.world.effect.MobEffectInstance
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.component.Consumable
import java.lang.reflect.Proxy
import java.util.Random
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import net.ccbluex.agent.world.item.ItemStack as AgentItemStack
import net.minecraft.world.entity.ai.attributes.Attributes as McAttributes
import net.minecraft.world.entity.player.Player as McPlayer

/**
 * Tests food selection, heal gating, soup instant-vs-hold rules and interrupted eating completion checks.
 *
 * @agent gemini-4-neon
 */
class EatingTest {

    @BeforeTest
    fun bootstrap() = TestInventories.bootstrap()

    @Test
    fun `Eat isFood and isPlainFood accept cooked food and reject golden apples or harmful items`() {
        assertTrue(Eat.isFood(stack(Items.COOKED_BEEF)))
        assertTrue(isPlainFood(stack(Items.BREAD)))
        assertFalse(Eat.isFood(stack(Items.GOLDEN_APPLE)))
        assertFalse(Eat.isFood(stack(Items.ENCHANTED_GOLDEN_APPLE)))
        assertFalse(Eat.isFood(stack(Items.ROTTEN_FLESH)))
        assertFalse(Eat.isFood(stack(Items.SPIDER_EYE)))
        assertFalse(Eat.isFood(stack(Items.PUFFERFISH)))
        assertFalse(Eat.isFood(stack(Items.POISONOUS_POTATO)))
        assertFalse(Eat.isFood(stack(Items.STONE)))
    }

    @Test
    fun `bestFoodSlot picks the highest nutrition plain food`() {
        val inventory = TestInventories.of(
            stack(Items.ROTTEN_FLESH),
            stack(Items.GOLDEN_APPLE),
            stack(Items.BREAD),
            stack(Items.COOKED_BEEF),
        )
        assertEquals(3, inventory.bestFoodSlot())
        assertEquals(-1, TestInventories.of(stack(Items.GOLDEN_APPLE), stack(Items.STONE)).bestFoodSlot())
    }

    @Test
    fun `mayHeal and fightAllowsHeal respect regeneration absorption and target distance`() {
        val level = TestLevel(TestWorld.flat())
        val mcPlayer = level.player(TestWorld.feet(0, 1, 0))
        val foe = level.player(TestWorld.feet(4, 1, 0)).toAgent()
        var currentTarget: LivingEntity? = null
        val fight = Proxy.newProxyInstance(
            Fight::class.java.classLoader,
            arrayOf(Fight::class.java),
        ) { _, method, _ ->
            when (method.name) {
                "getTarget" -> currentTarget
                else -> false
            }
        } as Fight
        val body = eatingBody(mcPlayer, level).first
        val agent = Agent(body, Navigator(body), Skills(fight = fight, eat = Eat.builtIn()))

        assertTrue(fightAllowsHeal(agent))
        assertTrue(Eat.mayHeal(agent))

        currentTarget = foe
        assertFalse(fightAllowsHeal(agent))
        assertFalse(Eat.mayHeal(agent))

        currentTarget = level.player(TestWorld.feet(10, 1, 0)).toAgent()
        assertTrue(fightAllowsHeal(agent))
        assertTrue(Eat.mayHeal(agent))

        mcPlayer.getAttribute(McAttributes.MAX_ABSORPTION)?.baseValue = 4.0
        mcPlayer.absorptionAmount = 4f
        assertFalse(Eat.mayHeal(agent))
        mcPlayer.absorptionAmount = 0f
        mcPlayer.addEffect(MobEffectInstance(MobEffects.REGENERATION, 40))
        assertFalse(Eat.mayHeal(agent))
    }

    /** @agent claude-opus-5-6 */
    @Test
    fun `golden apples and soup wait for a share of the health`() {
        fun eats(food: ItemStack, health: Float, maxHealth: Double): Boolean {
            val level = TestLevel(TestWorld.flat())
            val player = level.player(TestWorld.feet(0, 1, 0))
            checkNotNull(player.getAttribute(McAttributes.MAX_HEALTH)).baseValue = maxHealth
            player.health = health
            player.inventory.setItem(0, food)
            val body = eatingBody(player, level).first
            val agent = Agent(body, Navigator(body), Skills(eat = Eat.builtIn()), Personality.BALANCED)
            agent.tick()
            return checkNotNull(agent.skills.eat).wantsToEat
        }
        val limits = listOf(
            Triple(Items.GOLDEN_APPLE, 20.0, 9.5f),
            Triple(Items.GOLDEN_APPLE, 40.0, 19.5f),
            Triple(Items.MUSHROOM_STEW, 20.0, 12f),
            Triple(Items.MUSHROOM_STEW, 40.0, 24f),
        )
        for ((food, maxHealth, health) in limits) {
            assertTrue(eats(ItemStack(food), health, maxHealth), "$food at $health of $maxHealth")
            assertFalse(eats(ItemStack(food), health + 0.5f, maxHealth), "$food at ${health + 0.5f} of $maxHealth")
        }
    }

    @Test
    fun `interrupted hold meal is not marked eaten when food health and stack count stay the same`() {
        val level = TestLevel(TestWorld.flat())
        val mcPlayer = level.player(TestWorld.feet(0, 1, 0))
        mcPlayer.foodData.foodLevel = Eat.HUNGRY
        mcPlayer.inventory.setItem(0, ItemStack(Items.COOKED_BEEF, 4))
        var ateCount = 0
        val listener = object : AgentListener {
            override fun ate(item: AgentItemStack) {
                ateCount++
            }
        }
        val (body, state) = eatingBody(mcPlayer, level)
        val agent = Agent(
            body,
            Navigator(body),
            Skills(eat = Eat.builtIn()),
            Personality.BALANCED,
            SkillLevel.NORMAL,
            listener,
        )

        agent.tick()
        agent.tick()
        assertTrue(state.using)
        agent.tick()

        state.using = false
        agent.tick()
        assertEquals(0, ateCount)

        mcPlayer.foodData.foodLevel = Eat.HUNGRY
        repeat(45) { agent.tick() }
        assertTrue(state.using)
        mcPlayer.foodData.foodLevel = Eat.FED
        state.using = false
        agent.tick()
        assertEquals(1, ateCount)
    }

    /**
     * @agent claude-opus-5-6
     */
    @Test
    fun `food without a time to eat is eaten by the click`() {
        val level = TestLevel(TestWorld.flat())
        val player = level.player(TestWorld.feet(0, 1, 0))
        player.foodData.foodLevel = Eat.HUNGRY
        val bread = ItemStack(Items.BREAD, 4)
        bread.set(DataComponents.CONSUMABLE, Consumable.builder().consumeSeconds(0f).build())
        player.inventory.setItem(0, bread)
        val eaten = ArrayList<AgentItemStack>()
        val listener = object : AgentListener {
            override fun ate(item: AgentItemStack) {
                eaten += item
            }
        }
        val (body, state) = eatingBody(player, level)
        val eating = Skills(eat = Eat.builtIn())
        val agent = Agent(body, Navigator(body), eating, Personality.BALANCED, SkillLevel.NORMAL, listener)
        repeat(3) { agent.tick() }
        assertEquals(listOf(1, 1), listOf(state.uses, eaten.size))
        assertFalse(state.using)
    }

    @Test
    fun `soup clicks only when instantSoup rule is enabled`() {
        val level = TestLevel(TestWorld.flat())
        val mcPlayer = level.player(TestWorld.feet(0, 1, 0))
        mcPlayer.health = 8f
        mcPlayer.inventory.setItem(0, ItemStack(Items.MUSHROOM_STEW))

        val (bodyVanilla, vanillaState) = eatingBody(mcPlayer, level)
        val vanillaFight = Fight.builtIn(
            bodyVanilla,
            SkillLevel.NORMAL,
            Personality.roll(Random(1)),
            rules = Rules(instantSoup = false),
        )
        val vanillaAgent = Agent(bodyVanilla, Navigator(bodyVanilla), Skills(fight = vanillaFight, eat = Eat.builtIn()))
        vanillaAgent.tick()
        vanillaAgent.tick()
        assertEquals(0, vanillaState.uses)
        assertTrue(vanillaState.using)

        val (bodyInstant, instantState) = eatingBody(mcPlayer, level)
        val instantFight = Fight.builtIn(
            bodyInstant,
            SkillLevel.NORMAL,
            Personality.roll(Random(1)),
            rules = Rules(instantSoup = true),
        )
        val instantAgent = Agent(bodyInstant, Navigator(bodyInstant), Skills(fight = instantFight, eat = Eat.builtIn()))
        instantAgent.tick()
        instantAgent.tick()
        assertEquals(1, instantState.uses)
    }

    private class BodyState(var using: Boolean = false, var uses: Int = 0)

    private fun eatingBody(
        mcPlayer: McPlayer,
        level: TestLevel,
    ): Pair<AgentBody, BodyState> {
        val base = TestBody(mcPlayer)
        val state = BodyState()
        val body = Proxy.newProxyInstance(
            AgentBody::class.java.classLoader,
            arrayOf(AgentBody::class.java),
        ) { _, method, args ->
            when {
                method.name == "getLevel" -> level.toAgent()
                method.name == "getPlayer" -> mcPlayer.toAgent()
                method.name == "getPlayers" -> listOf<Player>(mcPlayer.toAgent())
                method.name == "isUsingItem" -> state.using
                method.name == "startUsingItem" -> {
                    state.using = true
                    true
                }
                method.name == "useItem" -> {
                    if (args?.firstOrNull() == InteractionHand.MAIN_HAND) state.uses++
                    true
                }
                method.name == "releaseUsingItem" || method.name == "releaseHotbarSlot" -> {
                    state.using = false
                    Unit
                }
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
        return body to state
    }
}
