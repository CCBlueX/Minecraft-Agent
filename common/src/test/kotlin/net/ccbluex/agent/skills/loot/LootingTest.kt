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

package net.ccbluex.agent.skills.loot

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.navigation.Navigator
import net.ccbluex.agent.navigation.TestBody
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.AgentBody
import net.ccbluex.agent.skills.ItemMatch
import net.ccbluex.agent.skills.Skills
import net.ccbluex.agent.skills.TestInventories
import net.ccbluex.agent.skills.fight.Fight
import net.ccbluex.agent.skills.shop.Catalogue
import net.ccbluex.agent.skills.shop.Counter
import net.ccbluex.agent.skills.shop.Currency
import net.ccbluex.agent.skills.shop.Offer
import net.ccbluex.agent.skills.shop.Shopping
import net.ccbluex.agent.skills.shop.Wish
import net.ccbluex.agent.skills.voidrescue.VoidRescue
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.world.ContainerMenu
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.Slot
import net.ccbluex.agent.world.block.BlockEntityType
import net.ccbluex.agent.world.block.BlockKind
import net.ccbluex.agent.world.entity.LivingEntity
import net.ccbluex.agent.world.entity.Player
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Blocks
import java.lang.reflect.Proxy
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import net.minecraft.world.entity.player.Player as McPlayer

/**
 * A chest is looted only while the game mode asks for it. A Blitz agent evaded and retreated while the navigator's
 * goal stayed on the chest at (-2437.5, 43.5, 757.5) until it died: the loot ability walked to the chest it was given
 * last, after the game mode's walk away, and its walk wins.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
class LootingTest {

    @BeforeTest
    fun bootstrap() = TestInventories.bootstrap()

    private val chest = BlockPos(-2438, 43, 757)

    @Test
    fun `a chest asked for this tick is looted on`() {
        val looting = Looting(Chests(), Wanted.DEFAULT)
        assertTrue(looting.open(chest))
        assertTrue(looting.stillWanted())
        assertTrue(looting.open(chest))
        assertTrue(looting.stillWanted())
        assertTrue(looting.isLooting)
    }

    @Test
    fun `a tick without asking lets go of the chest`() {
        val looting = Looting(Chests(), Wanted.DEFAULT)
        looting.open(chest)
        looting.stillWanted()
        assertFalse(looting.stillWanted())
        assertFalse(looting.isLooting)
        assertTrue(looting.open(chest), "it can be asked for again")
    }

    @Test
    fun `full inventory closes the open chest container and marks it opened`() {
        val world = TestWorld.flat().set(1, 1, 0, Blocks.CHEST.defaultBlockState())
        val level = TestLevel(world)
        val mcPlayer = level.player(TestWorld.feet(0, 1, 0), -90f)
        for (slot in 0 until mcPlayer.inventory.containerSize) {
            mcPlayer.inventory.setItem(slot, ItemStack(Items.COBBLESTONE, 64))
        }
        val pearl = TestInventories.stack(Items.ENDER_PEARL, 1)
        val menu = object : ContainerMenu {
            override val slots: List<Slot> = listOf(
                object : Slot {
                    override val index: Int = 0
                    override val item = pearl
                    override val isPlayerInventory: Boolean = false
                    override val containerSlot: Int = 0
                },
            )
            override val carried get() = net.ccbluex.agent.world.item.ItemStack.EMPTY
        }
        var activeMenu: ContainerMenu? = null
        var closed = 0
        val chests = Chests()
        val looting = Looting(chests, Wanted.DEFAULT)
        val body = lootingBody(mcPlayer, level, onGetMenu = { activeMenu }, onUseChest = { activeMenu = menu }) {
            activeMenu = null
            closed++
        }
        val agent = Agent(body, Navigator(body), Skills(loot = looting))
        val targetChest = BlockPos(1, 1, 0)

        repeat(260) {
            looting.open(targetChest)
            agent.tick()
            if (!looting.isLooting) return@repeat
        }

        assertFalse(looting.isLooting)
        assertTrue(closed > 0)
        assertTrue(chests.isOpened(targetChest))
    }

    /**
     * @agent gemini-4-neon
     */
    @Test
    fun `looting closes open container and releases chest when combat starts`() {
        val world = TestWorld.flat().set(1, 1, 0, Blocks.CHEST.defaultBlockState())
        val level = TestLevel(world)
        val mcPlayer = level.player(TestWorld.feet(0, 1, 0), -90f)
        val foe = level.player(TestWorld.feet(3, 1, 0), 90f)
        val menu = object : ContainerMenu {
            override val slots: List<Slot> = emptyList()
            override val carried get() = net.ccbluex.agent.world.item.ItemStack.EMPTY
        }
        var activeMenu: ContainerMenu? = menu
        var closed = 0
        val chests = Chests()
        val looting = Looting(chests, Wanted.DEFAULT)
        val body = lootingBody(mcPlayer, level, onGetMenu = { activeMenu }, onUseChest = { activeMenu = menu }) {
            activeMenu = null
            closed++
        }
        val fight = object : Fight {
            override var target: LivingEntity? = foe.toAgent()
            override val isHealing: Boolean = false
            override fun engage(target: LivingEntity) {
                this.target = target
            }
            override fun disengage() {
                target = null
            }
            override fun tick(agent: Agent) = Unit
        }
        val agent = Agent(body, Navigator(body), Skills(fight = fight, loot = looting))
        val targetChest = BlockPos(1, 1, 0)

        looting.open(targetChest)
        looting.tick(agent)

        assertFalse(looting.isLooting, "Expected looting to yield when fighter has an active target")
        assertTrue(closed > 0, "Expected open container to be closed when combat interrupts looting")
        assertFalse(chests.isOpened(targetChest), "Expected interrupted chest not to be marked fully opened")
    }

    /** @agent gemini-4-neon */
    @Test
    fun `void rescue closes an open chest and aborts an open shop`() {
        val world = TestWorld.flat().set(1, 1, 0, Blocks.CHEST.defaultBlockState())
        val level = TestLevel(world)
        val mcPlayer = level.player(TestWorld.feet(0, 1, 0), -90f)
        mcPlayer.inventory.setItem(0, ItemStack(Items.IRON_INGOT, 16))
        val menu = emptyMenu()
        var activeMenu: ContainerMenu? = menu
        var closed = 0
        val body = lootingBody(mcPlayer, level, onGetMenu = { activeMenu }, onUseChest = { activeMenu = menu }) {
            activeMenu = null
            closed++
        }
        val rescue = object : VoidRescue {
            override var isRescuing: Boolean = true
            override fun tick(agent: Agent) = Unit
        }
        val looting = Looting(Chests(), Wanted.DEFAULT)
        val offer = Offer(TestInventories.stack(Items.STONE_SWORD, 1), Currency.IRON, 4)
        val shopping = Shopping(body, singleCatalogue(offer), Counter { _, _ -> true })
        val agent = Agent(body, Navigator(body), Skills(loot = looting, shop = shopping, voidRescue = rescue))

        looting.open(BlockPos(1, 1, 0))
        assertTrue(shopping.buy(Wish("sword", ItemMatch.of(offer.stack.item), ItemMatch.of(offer.stack.item))))
        agent.tick()

        assertFalse(looting.isLooting, "Expected void rescue to cancel looting")
        assertFalse(shopping.isBuying, "Expected void rescue to abort shopping")
        assertNull(activeMenu, "Expected open container menu to close during void rescue")
        assertTrue(closed > 0)
    }

    /** @agent gemini-4-neon */
    @Test
    fun `on the tick a fight starts neither looting nor shopping acts`() {
        val world = TestWorld.flat().set(1, 1, 0, Blocks.CHEST.defaultBlockState())
        val level = TestLevel(world)
        val mcPlayer = level.player(TestWorld.feet(0, 1, 0), -90f)
        mcPlayer.inventory.setItem(0, ItemStack(Items.IRON_INGOT, 16))
        val foe = level.player(TestWorld.feet(3, 1, 0), 90f).toAgent()
        val menu = pearlMenu()
        var activeMenu: ContainerMenu? = null
        var closed = 0
        var takes = 0
        var counterSteps = 0
        val body = lootingBody(
            mcPlayer,
            level,
            onGetMenu = { activeMenu },
            onUseChest = { activeMenu = menu },
            onTake = { takes++ },
        ) {
            activeMenu = null
            closed++
        }
        var shouldEngage = false
        val fight = object : Fight {
            override var target: LivingEntity? = null
            override val isHealing: Boolean = false
            override fun engage(target: LivingEntity) {
                this.target = target
            }
            override fun disengage() {
                target = null
            }
            override fun tick(agent: Agent) {
                if (shouldEngage) target = foe
            }
        }
        val looting = Looting(Chests(), Wanted.DEFAULT)
        val offer = Offer(TestInventories.stack(Items.STONE_SWORD, 1), Currency.IRON, 4)
        val shopping = Shopping(body, singleCatalogue(offer), Counter { _, _ -> counterSteps++; true })
        val agent = Agent(body, Navigator(body), Skills(fight = fight, loot = looting, shop = shopping))

        val targetChest = BlockPos(1, 1, 0)
        repeat(5) {
            looting.open(targetChest)
            agent.tick()
        }
        assertTrue(activeMenu != null && looting.isLooting)
        assertTrue(shopping.buy(Wish("sword", ItemMatch.of(offer.stack.item), ItemMatch.of(offer.stack.item))))
        looting.open(targetChest)
        agent.tick()
        assertEquals(0, counterSteps)

        takes = 0
        closed = 0
        shouldEngage = true
        looting.open(targetChest)
        agent.tick()

        assertEquals(0, takes, "Expected looting not to take an item on the tick a fight starts")
        assertEquals(0, counterSteps, "Expected shopping not to step counter on the tick a fight starts")
        assertFalse(looting.isLooting)
        assertFalse(shopping.isBuying)
        assertNull(activeMenu)
        assertTrue(closed > 0)
    }

    private fun emptyMenu(): ContainerMenu = object : ContainerMenu {
        override val slots: List<Slot> = emptyList()
        override val carried get() = net.ccbluex.agent.world.item.ItemStack.EMPTY
    }

    private fun pearlMenu(): ContainerMenu = object : ContainerMenu {
        val pearl = TestInventories.stack(Items.ENDER_PEARL, 1)
        override val slots: List<Slot> = listOf(
            object : Slot {
                override val index: Int = 0
                override val item = pearl
                override val isPlayerInventory: Boolean = false
                override val containerSlot: Int = 0
            },
        )
        override val carried get() = net.ccbluex.agent.world.item.ItemStack.EMPTY
    }

    private fun singleCatalogue(offer: Offer): Catalogue = object : Catalogue {
        override val items: List<Offer> = listOf(offer)
        override fun upgrade(name: String): Offer? = null
        override fun upgradeTier(name: String): Int = 0
        override val activeTraps: Int = 0
    }

    private fun lootingBody(
        mcPlayer: McPlayer,
        level: TestLevel,
        onGetMenu: () -> ContainerMenu?,
        onUseChest: () -> Unit,
        onTake: () -> Unit = {},
        onClose: () -> Unit,
    ): AgentBody {
        val base = TestBody(mcPlayer)
        val wrappedLevel = object : Level by level.toAgent() {
            override fun getBlockEntity(pos: BlockPos): BlockEntityType? =
                if (getBlockState(pos).`is`(BlockKind.CHEST)) {
                    BlockEntityType.CHEST
                } else {
                    level.toAgent().getBlockEntity(pos)
                }
        }
        return Proxy.newProxyInstance(
            AgentBody::class.java.classLoader,
            arrayOf(AgentBody::class.java),
        ) { _, method, args ->
            when {
                method.name == "getLevel" -> wrappedLevel
                method.name == "getPlayer" -> mcPlayer.toAgent()
                method.name == "getPlayers" -> listOf<Player>(mcPlayer.toAgent())
                method.name == "getContainerMenu" -> onGetMenu()
                method.name == "closeContainer" -> {
                    onClose()
                    Unit
                }
                method.name == "takeFromContainer" -> {
                    onTake()
                    Unit
                }
                method.name == "useItemOn" -> {
                    onUseChest()
                    true
                }
                method.name == "look" -> {
                    val rotation = args?.firstOrNull() as ViewRotation
                    mcPlayer.yRot = rotation.yRot
                    mcPlayer.xRot = rotation.xRot
                    method.invoke(base, *args)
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
    }
}
