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

package net.ccbluex.agent.skills.games.skywars

import kotlinx.coroutines.launch
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.Skills
import net.ccbluex.agent.skills.TestInventories
import net.ccbluex.agent.skills.TestInventory
import net.ccbluex.agent.skills.games.FakeAgentBody
import net.ccbluex.agent.skills.games.RoundState
import net.ccbluex.agent.skills.games.playerNamed
import net.ccbluex.agent.skills.games.testAgent
import net.ccbluex.agent.skills.loot.Chests
import net.ccbluex.agent.skills.loot.Loot
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.ccbluex.agent.world.ContainerMenu
import net.ccbluex.agent.world.Slot
import net.ccbluex.agent.world.block.BlockEntityType
import net.ccbluex.agent.world.block.BlockState
import net.ccbluex.agent.world.entity.Attribute
import net.ccbluex.agent.world.entity.Entity
import net.ccbluex.agent.world.entity.EquipmentSlot
import net.ccbluex.agent.world.entity.MobEffectInstance
import net.ccbluex.agent.world.item.Enchantment
import net.ccbluex.agent.world.item.Enchantments
import net.ccbluex.agent.world.item.FoodProperties
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.UseEffects
import net.minecraft.world.entity.Pose
import net.minecraft.world.item.ItemStack as McItemStack
import net.minecraft.world.item.Items as McItems
import net.minecraft.world.level.block.Blocks
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import net.ccbluex.agent.world.Level as AgentLevel
import net.ccbluex.agent.world.entity.Player as AgentPlayer
import net.ccbluex.agent.world.item.ItemStack as AgentItemStack

/**
 * Verifies Sky Wars island recognition, bridge detection, raid leftover exit, threat reachability and staleness,
 * combat priority against attackers, and chest looting state updates.
 *
 * @agent gemini-4-neon
 */
internal class RoundBehaviorTest {

    companion object {
        init {
            TestInventories.bootstrap()
        }
    }

    private class FakeSenses : Senses {
        override var state: RoundState = RoundState.PLAYING
        override var countdownSeconds: Int? = null
        override var matchSeconds: Int = 0
        override var isSpectator: Boolean = false
        override var ownSpawn: Vec3? = null
        override var cages: List<Vec3> = emptyList()
        override var middle: Vec3? = null
        override var chests: Collection<BlockPos> = emptyList()
        override var refills: Int = 0
        override var secondsToRefill: Int? = null
        override var isDoom: Boolean = false

        override fun isOpponent(entity: Entity): Boolean = true

        override fun isTeammate(entity: Entity): Boolean = false
    }

    private class EnchantedBow(
        private val inner: AgentItemStack,
        private val enchantment: Enchantment,
        private val level: Int,
    ) : AgentItemStack() {
        override val item: Item get() = inner.item
        override val count: Int get() = inner.count
        override val maxStackSize: Int get() = inner.maxStackSize
        override val damageValue: Int get() = inner.damageValue
        override val maxDamage: Int get() = inner.maxDamage
        override val isDamageableItem: Boolean get() = inner.isDamageableItem
        override fun copy(): AgentItemStack = this
        override fun getDestroySpeed(state: BlockState): Float = inner.getDestroySpeed(state)
        override fun isCorrectToolForDrops(state: BlockState): Boolean = inner.isCorrectToolForDrops(state)
        override fun getEnchantmentLevel(enchantment: Enchantment): Int =
            if (enchantment == this.enchantment) level else inner.getEnchantmentLevel(enchantment)
        override val enchantments: Map<Enchantment, Int> get() = mapOf(enchantment to level)
        override val food: FoodProperties? get() = inner.food
        override val potionEffects: List<MobEffectInstance>? get() = inner.potionEffects
        override fun computeAttribute(attribute: Attribute, base: Double, slot: EquipmentSlot): Double =
            inner.computeAttribute(attribute, base, slot)
        override val equipmentSlot: EquipmentSlot? get() = inner.equipmentSlot
        override val useEffects: UseEffects get() = inner.useEffects
        override val fireworkFlightDuration: Int? get() = inner.fireworkFlightDuration
        override fun canGlideUsing(slot: EquipmentSlot): Boolean = inner.canGlideUsing(slot)
        override fun sameData(other: AgentItemStack): Boolean = other === this
    }

    private class FakeLoot(override val chests: Chests = Chests()) : Loot {
        var looting: Boolean = false
        var openedPos: BlockPos? = null

        override val isLooting: Boolean
            get() = looting

        override fun open(chest: BlockPos): Boolean {
            openedPos = chest
            return looting
        }

        override fun tick(agent: Agent) = Unit
    }

    @Test
    fun `onIsland recognizes chest and 3x3 island ground when cages are empty and excludes narrow bridges`() {
        val world = TestWorld()
            .fill(18, 60, -2, 22, 64, 2)
            .fill(23, 64, 0, 35, 64, 0)
            .fill(40, 60, -1, 40, 64, 1)
        val level = TestLevel(world)
        val me = level.playerNamed("Me", Vec3(20.5, 65.0, 0.5))
        val body = FakeAgentBody(me)
        val senses = FakeSenses().apply {
            chests = listOf(BlockPos(40, 65, 0))
        }
        val round = Round(testAgent(body), senses, Options())

        assertTrue(round.onIsland(Vec3(20.5, 65.0, 0.5)))
        assertTrue(round.onIsland(Vec3(40.5, 65.0, 0.5)))
        assertFalse(round.onIsland(Vec3(30.5, 65.0, 0.5)))
    }

    @Test
    fun `isBridging distinguishes island standing from narrow bridges and crouching`() {
        val world = TestWorld()
            .fill(-2, 60, -2, 2, 64, 2)
            .fill(3, 64, 0, 20, 64, 0)
        val level = TestLevel(world)
        val me = level.playerNamed("Me", Vec3(0.5, 65.0, 0.5))
        val body = FakeAgentBody(me)
        val senses = FakeSenses().apply { ownSpawn = Vec3(0.5, 65.0, 0.5) }
        val round = Round(testAgent(body), senses, Options())
        round.tick()

        assertFalse(round.isBridging())
        me.pose = Pose.CROUCHING
        assertTrue(round.isBridging())
        me.pose = Pose.STANDING

        me.snapTo(Vec3(15.5, 65.0, 0.5).toMinecraft(), 0f, 0f)
        me.setOnGround(true)
        assertTrue(round.isBridging())
    }

    @Test
    fun `acts raid exits cleanly and avoids island point instead of spinning zero ticks`() {
        val world = TestWorld().fill(18, 60, -2, 22, 64, 2)
        val level = TestLevel(world)
        val me = level.playerNamed("Me", Vec3(20.5, 65.0, 0.5))
        val body = FakeAgentBody(me)
        val chest = BlockPos(21, 65, 0)
        val loot = FakeLoot().apply {
            chests.add(chest)
            chests.opened(chest)
        }
        val senses = FakeSenses().apply {
            matchSeconds = Plans.RAID_LEFTOVERS
            chests = listOf(chest)
        }
        val round = Round(testAgent(body, Skills(loot = loot)), senses, Options())
        var avoid: Any? = null
        round.scope.launch {
            avoid = round.act(Plan(Activity.RAID, 50.0, point = Vec3(20.5, 65.0, 0.5), chests = listOf(chest)))
        }
        round.scope.tick()

        assertEquals(BlockPos.containing(Vec3(20.5, 65.0, 0.5)), avoid)
    }

    @Test
    fun `threats isReachable bypasses straight-line void inside melee attack reach`() {
        val world = TestWorld()
            .fill(0, 60, -2, 1, 64, 2)
            .fill(3, 60, -2, 6, 64, 2)
        val level = TestLevel(world)
        val me = level.playerNamed("Me", Vec3(1.5, 65.0, 0.5))
        val foe = level.playerNamed("Foe", Vec3(3.8, 65.0, 0.5))
        val body = FakeAgentBody(me).apply { maxAttackReach = 3.0 }
        val round = Round(testAgent(body), FakeSenses(), Options())

        assertTrue(round.threats.isReachable(foe.toAgent()))
    }

    @Test
    fun `threats isStale tracks absorptionAmount and never marks active melee trader stale`() {
        val world = TestWorld().fill(-4, 60, -4, 4, 64, 4)
        val level = TestLevel(world)
        val me = level.playerNamed("Me", Vec3(0.5, 65.0, 0.5))
        val foe = level.playerNamed("Foe", Vec3(10.5, 65.0, 0.5))
        val body = FakeAgentBody(me)
        val round = Round(testAgent(body), FakeSenses(), Options())

        foe.absorptionAmount = 4.0f
        assertFalse(round.threats.isStale(foe.toAgent(), 0L))
        foe.absorptionAmount = 0.0f
        assertFalse(round.threats.isStale(foe.toAgent(), 190L))
        assertTrue(round.threats.isStale(foe.toAgent(), 190L + Threats.STALE_TICKS + 5))

        val meleeFoe = level.playerNamed("Brawler", Vec3(2.5, 65.0, 0.5))
        round.damaged(meleeFoe.toAgent())
        round.targets.tick(round.agent)
        assertFalse(round.threats.isStale(meleeFoe.toAgent(), 1000L))
        assertFalse(round.threats.isStale(meleeFoe.toAgent(), 1000L + Threats.STALE_TICKS + 10))
    }

    @Test
    fun `threats canShoot accepts new projectile items and infinity bows without arrows`() {
        val level = TestLevel(TestWorld.flat())
        val me = level.playerNamed("Me", TestWorld.feet(0, 1, 0))
        val agentMe = me.toAgent()

        assertFalse(Threats.canShoot(agentMe))
        for (item in listOf(McItems.BLUE_EGG, McItems.BROWN_EGG, McItems.WIND_CHARGE)) {
            me.inventory.setItem(0, McItemStack(item, 1))
            assertTrue(Threats.canShoot(agentMe), "$item should allow shooting")
        }
        me.inventory.clearContent()

        val testInventory = TestInventory().apply {
            setItem(0, EnchantedBow(TestInventories.stack(McItems.BOW), Enchantments.INFINITY, 1))
        }
        val bowPlayer = object : AgentPlayer by agentMe {
            override val inventory get() = testInventory
        }
        assertTrue(Threats.canShoot(bowPlayer))
    }

    @Test
    fun `combat keeps fighting melee attacker instead of switching to distant bridge rusher`() {
        val world = TestWorld()
            .fill(-4, 60, -4, 4, 64, 4)
            .fill(5, 64, 0, 18, 64, 0)
        val level = TestLevel(world)
        val me = level.playerNamed("Me", Vec3(0.5, 65.0, 0.5))
        val attacker = level.playerNamed("Attacker", Vec3(2.5, 65.0, 0.5))
        val rusher = level.playerNamed("Rusher", Vec3(12.5, 65.0, 0.5))
        val body = FakeAgentBody(me)
        val loot = FakeLoot().apply { looting = true }
        val senses = FakeSenses().apply {
            state = RoundState.PLAYING
            ownSpawn = Vec3(0.5, 65.0, 0.5)
        }
        val round = Round(testAgent(body, Skills(fight = Skills.builtIn(body).fight, loot = loot)), senses, Options())
        round.tick()
        round.approaches.sample(mapOf(rusher.id to 12.0))
        round.approaches.sample(mapOf(rusher.id to 10.0))
        assertNull(round.rusher(), "unarmed looting island keeps looting instead of chasing distant rusher")

        me.inventory.setItem(0, McItemStack(McItems.IRON_SWORD))
        me.inventory.setItem(38, McItemStack(McItems.IRON_CHESTPLATE))
        assertNotNull(round.rusher())
        round.damaged(attacker.toAgent())
        round.tick()

        assertEquals("Fighting", round.phase)
        assertEquals(attacker.toAgent(), round.engaged)
    }

    @Test
    fun `looting sets openedAny only when container menu opens and clears chest when finished`() {
        val world = TestWorld().fill(-2, 60, -2, 2, 64, 2).set(1, 65, 0, Blocks.CHEST.defaultBlockState())
        val level = TestLevel(world)
        val me = level.playerNamed("Me", Vec3(0.5, 65.0, 0.5))
        val chestPos = BlockPos(1, 65, 0)
        val body = FakeAgentBody(me).apply {
            levelOverride = object : AgentLevel by level.toAgent() {
                override fun getBlockEntity(pos: BlockPos): BlockEntityType? =
                    if (pos == chestPos) BlockEntityType.CHEST else null
            }
        }
        val loot = FakeLoot().apply {
            chests.add(chestPos)
            looting = true
        }
        val senses = FakeSenses().apply { chests = listOf(chestPos) }
        val round = Round(testAgent(body, Skills(loot = loot)), senses, Options())

        round.scope.launch { round.loot({ listOf(chestPos) }, "chest", leftovers = true) }
        round.scope.tick()
        assertEquals(chestPos, round.chest)
        assertFalse(round.openedAny)

        body.containerMenu = object : ContainerMenu {
            override val slots: List<Slot> = emptyList()
            override val carried: AgentItemStack = AgentItemStack.EMPTY
        }
        round.scope.tick()
        assertTrue(round.openedAny)

        loot.looting = false
        round.scope.tick()
        assertNull(round.chest)
    }

    /**
     * @agent gemini-4-neon
     */
    @Test
    fun `lootable accepts barrels as well as chests`() {
        val world = TestWorld().fill(-2, 60, -2, 2, 64, 2).set(1, 65, 0, Blocks.BARREL.defaultBlockState())
        val level = TestLevel(world)
        val me = level.playerNamed("Me", Vec3(0.5, 65.0, 0.5))
        val barrelPos = BlockPos(1, 65, 0)
        val body = FakeAgentBody(me).apply {
            levelOverride = object : AgentLevel by level.toAgent() {
                override fun getBlockEntity(pos: BlockPos): BlockEntityType? =
                    if (pos == barrelPos) BlockEntityType.CONTAINER else null
            }
        }
        val loot = FakeLoot()
        val senses = FakeSenses().apply { chests = listOf(barrelPos) }
        val round = Round(testAgent(body, Skills(loot = loot)), senses, Options())

        assertEquals(
            listOf(barrelPos),
            round.lootable(listOf(barrelPos), leftovers = true),
            "Expected Sky Wars lootable() to include BlockEntityType.CONTAINER barrels",
        )
    }

    /**
     * @agent gemini-4-neon
     */
    @Test
    fun `retreating when outnumbered closes an open chest menu`() {
        val world = TestWorld().fill(-12, 60, -12, 12, 64, 12)
        val level = TestLevel(world)
        val me = level.playerNamed("Me", Vec3(0.5, 65.0, 0.5)).apply { health = 8f }
        level.playerNamed("Foe1", Vec3(3.5, 65.0, 0.5))
        level.playerNamed("Foe2", Vec3(3.5, 65.0, 2.5))
        val body = FakeAgentBody(me).apply {
            containerMenu = object : ContainerMenu {
                override val slots: List<Slot> = emptyList()
                override val carried: AgentItemStack = AgentItemStack.EMPTY
            }
        }
        val senses = FakeSenses()
        val round = Round(testAgent(body, Skills(fight = Skills.builtIn(body).fight)), senses, Options())

        repeat(25) { round.tick() }

        assertEquals("Retreating", round.phase)
        assertNull(body.containerMenu, "Expected outnumbered retreat to close open chest menu")
    }
}
