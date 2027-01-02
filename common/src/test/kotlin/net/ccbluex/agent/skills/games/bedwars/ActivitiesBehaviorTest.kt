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

package net.ccbluex.agent.skills.games.bedwars

import kotlinx.coroutines.launch
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.ItemMatch
import net.ccbluex.agent.skills.Skills
import net.ccbluex.agent.skills.TestInventories
import net.ccbluex.agent.skills.games.FakeAgentBody
import net.ccbluex.agent.skills.games.FakeRoundFacts
import net.ccbluex.agent.skills.games.RoundState
import net.ccbluex.agent.skills.games.playerNamed
import net.ccbluex.agent.skills.games.testAgent
import net.ccbluex.agent.navigation.TestBody
import net.ccbluex.agent.skills.shop.Catalogue
import net.ccbluex.agent.skills.shop.Counter
import net.ccbluex.agent.skills.shop.Currency
import net.ccbluex.agent.skills.shop.Offer
import net.ccbluex.agent.skills.shop.Shop
import net.ccbluex.agent.skills.shop.Shopping
import net.ccbluex.agent.skills.shop.Wish
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.ccbluex.agent.world.ContainerMenu
import net.ccbluex.agent.world.Slot
import net.ccbluex.agent.world.entity.Entity
import net.ccbluex.agent.world.entity.Player
import net.ccbluex.agent.world.item.Items
import net.minecraft.world.item.ItemStack as McItemStack
import net.minecraft.world.item.Items as McItems
import net.minecraft.world.item.Item
import net.minecraft.world.level.block.BedBlock
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.properties.BedPart
import org.junit.jupiter.api.Test
import java.util.Random
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import net.ccbluex.agent.world.item.ItemStack as AgentItemStack

/**
 * Verifies Bed Wars marooned bedless guard, zero-wool island rushes, prey filtering, melee edge hysteresis,
 * obsidian bed-digging behavior, shop backoff recording, and vertical bridge-end scanning.
 *
 * @agent gemini-4-neon
 */
internal class ActivitiesBehaviorTest {

    companion object {
        init {
            TestInventories.bootstrap()
        }
    }

    private class FakeTeam(
        override val name: String,
        override val spawn: Vec3,
        override val bed: BlockPos?,
        override var isBedAlive: Boolean,
        override val members: List<Player>,
    ) : BedWarsTeam {
        override val shopkeeper: Vec3? = null
        override val upgrader: Vec3? = null
        override val chest: BlockPos? = null
    }

    private class FakeSenses : FakeRoundFacts(), Senses {
        override var ownTeam: BedWarsTeam? = null
        override var teams: List<BedWarsTeam> = emptyList()
        override var generators: List<Generator> = emptyList()
        override var isRespawning: Boolean = false
        override val isSpectator: Boolean = false
        override val ownSpawn: Vec3?
            get() = ownTeam?.spawn
        val playerPlaced = HashSet<BlockPos>()

        override fun teamOf(player: Player): BedWarsTeam? = teams.firstOrNull { player in it.members }

        override fun isOpponent(entity: Entity): Boolean = entity is Player && teamOf(entity) != ownTeam

        override fun isTeammate(entity: Entity): Boolean = entity is Player && teamOf(entity) == ownTeam

        override fun isBot(player: Player): Boolean = super<FakeRoundFacts>.isBot(player)

        override fun isPlayerPlaced(pos: BlockPos): Boolean = pos in playerPlaced
    }

    private class FakeShop(override var lastPurchase: Boolean? = null) : Shop {
        override val catalogue: Catalogue = object : Catalogue {
            override val items: List<Offer> = emptyList()
            override fun upgrade(name: String): Offer? = null
            override fun upgradeTier(name: String): Int = 0
            override val activeTraps: Int = 0
        }
        override var isBuying: Boolean = false

        override fun buy(wish: Wish): Boolean = false

        override fun tick(agent: Agent) = Unit
    }

    private fun setup(
        world: TestWorld = TestWorld.flat(),
        meFeet: Vec3 = Vec3(0.5, 1.0, 0.5),
        shop: Shop? = null,
    ): Triple<Activities, FakeAgentBody, FakeSenses> {
        val level = TestLevel(world)
        val me = level.playerNamed("Me", meFeet)
        val foe = level.playerNamed("Foe", Vec3(-18.5, 1.0, 0.5))
        val ownTeam = FakeTeam("Red", Vec3(0.5, 1.0, 0.5), BlockPos(0, 1, 1), true, listOf(me.toAgent()))
        val enemyTeam = FakeTeam("Blue", Vec3(-20.5, 1.0, 0.5), BlockPos(-20, 1, 1), true, listOf(foe.toAgent()))
        val senses = FakeSenses().apply {
            state = RoundState.PLAYING
            matchSeconds = 30
            this.ownTeam = ownTeam
            teams = listOf(ownTeam, enemyTeam)
        }
        val body = FakeAgentBody(me)
        val skills = Skills(
            fight = Skills.builtIn(body).fight,
            shop = shop,
        )
        val agent = testAgent(body, skills)
        val match = Match(Random(1))
        val game = BedWars(senses, match)
        val activities = Activities(
            game = game,
            agent = agent,
            senses = senses,
            match = match,
            strategy = Strategy.ADAPTIVE,
            callouts = Callouts.NONE,
            random = Random(1),
        )
        activities.tick()
        return Triple(activities, body, senses)
    }

    @Test
    fun `marooned never lets go without a bed and resets after recovery timeout`() {
        val world = TestWorld()
            .fill(-3, -4, -3, 3, 0, 3)
            .fill(20, -4, -3, 24, 0, 3)
        val (activities, _, senses) = setup(world = world, meFeet = Vec3(22.5, 1.0, 0.5))
        val ownTeam = senses.ownTeam as FakeTeam
        for (step in 1L..(WayHome.LOST_TICKS + Marooned.MAROONED_TICKS + 10L)) {
            activities.tick = step
            activities.wayHome.heading(step, 22.0)
            if (activities.marooned.check(activities)) {
                activities.marooned.letGo(activities)
                break
            }
        }
        assertTrue(activities.agent.isLettingGo)

        val timeoutEnd = activities.tick + Marooned.LET_GO_TIMEOUT
        while (activities.tick <= timeoutEnd) {
            activities.tick++
            activities.marooned.check(activities)
        }
        assertFalse(activities.agent.isLettingGo)

        ownTeam.isBedAlive = false
        assertFalse(activities.marooned.check(activities))
        assertFalse(activities.agent.isLettingGo)
    }

    @Test
    fun `breakBed keeps going with zero wool when enemy bed is reachable on foot`() {
        val world = TestWorld.flat().set(-6, 1, 0, Blocks.BED.blue().defaultBlockState())
        val (activities, _, senses) = setup(world = world, meFeet = Vec3(-1.5, 1.0, 0.5))
        val blue = senses.teams[1] as FakeTeam
        senses.teams = listOf(
            senses.teams[0],
            FakeTeam("Blue", Vec3(-7.5, 1.0, 0.5), BlockPos(-6, 1, 0), true, blue.members),
        )

        activities.scope.launch {
            activities.breakBed(senses.teams[1], BlockPos(-6, 1, 0))
        }
        activities.scope.tick()

        assertTrue(activities.agent.body.player.inventory.getItem(0).isEmpty)
        assertEquals("Rushing Blue", activities.goal)
    }

    @Test
    fun `threats prey filters out ignored players`() {
        val world = TestWorld.flat()
        val level = TestLevel(world)
        val me = level.playerNamed("Me", Vec3(0.5, 1.0, 0.5))
        val ignored = level.playerNamed("Ignored", Vec3(-5.5, 1.0, 0.5))
        val valid = level.playerNamed("Valid", Vec3(-12.5, 1.0, 0.5))
        val ownTeam = FakeTeam("Red", Vec3(0.5, 1.0, 0.5), BlockPos(0, 1, 1), true, listOf(me.toAgent()))
        val blueTeam = FakeTeam(
            "Blue",
            Vec3(-15.5, 1.0, 0.5),
            null,
            false,
            listOf(ignored.toAgent(), valid.toAgent()),
        )
        val senses = FakeSenses().apply {
            this.ownTeam = ownTeam
            teams = listOf(ownTeam, blueTeam)
        }
        val threats = Threats(senses)

        val picked = threats.prey(me.toAgent(), ownTeam) { it.scoreboardName != "Ignored" }
        assertEquals("Valid", picked?.scoreboardName)
        assertNull(threats.prey(me.toAgent(), ownTeam) { false })
    }

    @Test
    fun `threats keeps ongoing melee duel across one-hit knockback near bridge edge`() {
        val world = TestWorld().fill(-2, 60, -2, 2, 64, 2)
        val level = TestLevel(world)
        val me = level.playerNamed("Me", Vec3(0.5, 65.0, 0.5))
        val foe = level.playerNamed("Foe", Vec3(2.8, 65.0, 0.5))
        val ownTeam = FakeTeam("Red", Vec3(0.5, 65.0, 0.5), BlockPos(0, 65, 1), true, listOf(me.toAgent()))
        val blueTeam = FakeTeam("Blue", Vec3(-20.5, 65.0, 0.5), BlockPos(-20, 65, 1), true, listOf(foe.toAgent()))
        val senses = FakeSenses().apply {
            this.ownTeam = ownTeam
            teams = listOf(ownTeam, blueTeam)
        }
        val threats = Threats(senses)
        val terrain = world.terrain()

        val initial = threats.threat(me.toAgent(), ownTeam, guardsBed = true, terrain = terrain, tick = 10L)
        assertEquals(foe.toAgent(), initial)

        foe.snapTo(Vec3(4.5, 65.0, 0.5).toMinecraft(), 0f, 0f)
        val held = threats.threat(me.toAgent(), ownTeam, guardsBed = true, terrain = terrain, tick = 15L)
        assertEquals(foe.toAgent(), held)
    }

    @Test
    fun `bedBreaking never marks obsidian unbreakable so the bed is not dug through it`() {
        val world = TestWorld.flat()
            .set(-3, 2, 0, Blocks.OBSIDIAN.defaultBlockState())
            .set(-4, 2, 0, Blocks.BED.blue().defaultBlockState())
        val (activities, body, senses) = setup(world = world, meFeet = Vec3(0.5, 1.0, 0.5))
        body.instantLook = true
        val obs = BlockPos(-3, 2, 0)
        val bed = BlockPos(-4, 2, 0)
        senses.playerPlaced += obs

        assertEquals(obs, activities.digTarget(bed))
        activities.tick = 10L
        assertTrue(activities.dig(obs))
        activities.tick = 450L
        assertTrue(activities.dig(obs))
        activities.tick = 1300L
        assertFalse(activities.dig(obs))
        assertFalse(obs in activities.unbreakable)
        assertEquals(obs, activities.digTarget(bed))
    }

    /**
     * @agent gemini-4-neon
     */
    @Test
    fun `bedBreaking digs a partially occluded bed cover via seenPoint instead of blind center`() {
        val world = TestWorld.flat()
            .set(-2, 2, 0, Blocks.OAK_FENCE.defaultBlockState())
            .set(-3, 2, 0, Blocks.WOOL.white().defaultBlockState())
        val (activities, body, senses) = setup(world = world, meFeet = Vec3(0.5, 1.0, 0.5))
        body.instantLook = true
        val cover = BlockPos(-3, 2, 0)
        senses.playerPlaced += cover

        activities.tick = 10L
        assertTrue(activities.dig(cover), "Expected dig() to aim around partial occlusion at $cover")
        assertEquals(cover, activities.digging)
    }

    @Test
    fun `shopVisits records failure cooldown when lastPurchase is false`() {
        val shop = FakeShop(lastPurchase = false)
        val (activities, _, _) = setup(shop = shop)
        activities.purchasing = ""
        activities.tick = 100L
        activities.bought()

        assertFalse(activities.shopVisits.mayVisit(101L))
        assertTrue(activities.shopVisits.mayVisit(100L + ShopVisits.AWAY_TICKS))
    }

    @Test
    fun `buying blocks matches wood and end stone separately`() {
        val (activities, _, _) = setup()
        val wood = TestInventories.stack(McItems.OAK_PLANKS)
        val endStone = TestInventories.stack(McItems.END_STONE)

        assertTrue(activities.blocks(Fill.WOOD).matches(wood))
        assertFalse(activities.blocks(Fill.WOOD).matches(endStone))
        assertTrue(activities.blocks(Fill.END_STONE).matches(endStone))
        assertFalse(activities.blocks(Fill.END_STONE).matches(wood))
    }

    @Test
    fun `defending enemyBridgeBlock detects bridge blocks up to y plus four`() {
        val world = TestWorld()
            .fill(-4, 60, -4, 5, 64, 4)
            .set(6, 68, 1, Blocks.WOOL.white().defaultBlockState())
        val (activities, _, senses) = setup(world = world, meFeet = Vec3(0.5, 65.0, 0.5))
        val members = senses.ownTeam?.members.orEmpty()
        val own = FakeTeam("Red", Vec3(0.5, 65.0, 0.5), BlockPos(0, 65, 1), true, members)
        senses.ownTeam = own
        senses.teams = listOf(own, senses.teams[1])
        senses.playerPlaced += BlockPos(6, 68, 1)
        activities.tick()

        val found = assertNotNull(activities.enemyBridgeBlock(Vec3(12.5, 68.0, 1.5)))
        assertEquals(BlockPos(6, 68, 1), found)
    }

    /**
     * @agent gemini-4-neon
     */
    @Test
    fun `bedBreaking targets the exposed bed half when the reported half is behind obsidian`() {
        val bedHead = Blocks.BED.blue().defaultBlockState().setValue(BedBlock.PART, BedPart.HEAD)
        val bedFoot = Blocks.BED.blue().defaultBlockState().setValue(BedBlock.PART, BedPart.FOOT)
        val world = TestWorld.flat()
            .set(-3, 2, 0, Blocks.OBSIDIAN.defaultBlockState())
            .set(-4, 2, 0, bedHead)
            .set(-4, 2, 1, bedFoot)
        val (activities, _, senses) = setup(world = world, meFeet = Vec3(0.5, 1.0, 0.5))
        senses.playerPlaced += BlockPos(-3, 2, 0)

        assertEquals(
            BlockPos(-4, 2, 1),
            activities.digTarget(BlockPos(-4, 2, 0)),
            "Expected digTarget to choose the exposed second half of the bed over obsidian cover",
        )
    }

    /**
     * @agent claude-opus-5-6
     */
    @Test
    fun `bedBreaking digs the cover that breaks first with the tools at hand`() {
        fun target(near: Block, other: Block, vararg tools: Item): BlockPos {
            val bedHead = Blocks.BED.blue().defaultBlockState().setValue(BedBlock.PART, BedPart.HEAD)
            val bedFoot = Blocks.BED.blue().defaultBlockState().setValue(BedBlock.PART, BedPart.FOOT)
            val covers = listOf(BlockPos(-3, 2, 0), BlockPos(-3, 2, 1))
            val world = TestWorld.flat()
                .set(-3, 2, 0, near.defaultBlockState())
                .set(-3, 2, 1, other.defaultBlockState())
                .set(-4, 2, 0, bedHead)
                .set(-4, 2, 1, bedFoot)
            val (activities, body, senses) = setup(world = world, meFeet = Vec3(0.5, 1.0, 0.5))
            tools.forEach { activities.self.toMinecraft().inventory.add(McItemStack(it)) }
            senses.playerPlaced += covers
            return activities.digTarget(BlockPos(-4, 2, 0))
        }

        val near = BlockPos(-3, 2, 0)
        val other = BlockPos(-3, 2, 1)
        assertEquals(other, target(Blocks.WOOL.white(), Blocks.GLASS))
        assertEquals(other, target(Blocks.TERRACOTTA, Blocks.OAK_PLANKS))
        assertEquals(near, target(Blocks.TERRACOTTA, Blocks.OAK_PLANKS, McItems.DIAMOND_PICKAXE))
        assertEquals(near, target(Blocks.OAK_PLANKS, Blocks.END_STONE, McItems.WOODEN_AXE))
        assertEquals(other, target(Blocks.OAK_PLANKS, Blocks.END_STONE, McItems.DIAMOND_PICKAXE))
        assertEquals(near, target(Blocks.DIRT, Blocks.END_STONE, McItems.DIAMOND_SHOVEL, McItems.DIAMOND_PICKAXE))
    }

    /**
     * @agent claude-opus-5-6
     */
    @Test
    fun `bedBreaking digs with the fastest tool it carries`() {
        val cover = BlockPos(-3, 2, 0)
        fun slot(block: Block, vararg tools: Item): Int {
            val world = TestWorld.flat().set(-3, 2, 0, block.defaultBlockState())
            val (activities, _, _) = setup(world = world, meFeet = Vec3(0.5, 1.0, 0.5))
            val inventory = activities.self.toMinecraft().inventory
            inventory.clearContent()
            tools.forEachIndexed { slot, tool -> inventory.setItem(slot, McItemStack(tool)) }
            return activities.tool(cover)
        }

        assertEquals(1, slot(Blocks.END_STONE, McItems.WOODEN_PICKAXE, McItems.IRON_PICKAXE))
        assertEquals(0, slot(Blocks.OAK_PLANKS, McItems.WOODEN_AXE, McItems.IRON_PICKAXE))
        assertEquals(1, slot(Blocks.WOOL.white(), McItems.IRON_PICKAXE, McItems.SHEARS))
        assertEquals(-1, slot(Blocks.WOOL.white(), McItems.IRON_PICKAXE))
    }

    /**
     * @agent gemini-4-neon
     */
    @Test
    fun `marooned steers around a solid wall toward the nearest open void edge`() {
        val world = TestWorld()
            .fill(-2, 60, -2, 2, 64, 2)
            .fill(20, 60, -2, 24, 64, 2)
            .fill(23, 65, -2, 23, 67, 2)
        val level = TestLevel(world)
        val me = level.playerNamed("Me", Vec3(22.5, 65.0, 0.5)).apply { yRot = -90f }
        val backing = TestBody(me)
        val body = FakeAgentBody(backing)
        val ownTeam = FakeTeam("Red", Vec3(0.5, 65.0, 0.5), BlockPos(0, 65, 1), true, listOf(me.toAgent()))
        val senses = FakeSenses().apply {
            state = RoundState.PLAYING
            this.ownTeam = ownTeam
            teams = listOf(ownTeam)
        }
        val agent = testAgent(body)
        val match = Match(Random(1))
        val activities = Activities(
            BedWars(senses, match),
            agent,
            senses,
            match,
            Strategy.ADAPTIVE,
            Callouts.NONE,
            Random(1),
        )
        activities.tick()

        activities.marooned.letGo(activities)
        agent.tick()

        val input = backing.pressed
        assertFalse(
            input.forward && !input.left && !input.right,
            "Expected marooned to avoid walking straight +X into the solid wall at x=23, got $input",
        )
    }

    /**
     * @agent gemini-4-neon
     */
    @Test
    fun `shopping aborts cleanly without cooldown when combat begins`() {
        val world = TestWorld.flat()
        val level = TestLevel(world)
        val me = level.playerNamed("Me", Vec3(0.5, 1.0, 0.5))
        me.inventory.setItem(0, McItemStack(McItems.IRON_INGOT, 16))
        val foe = level.playerNamed("Foe", Vec3(3.5, 1.0, 0.5))
        val swordWish = Wish("sword", ItemMatch.of(Items.STONE_SWORD), ItemMatch.of(Items.STONE_SWORD), amount = 1)
        val offer = Offer(TestInventories.stack(McItems.STONE_SWORD, 1), Currency.IRON, 4, null)
        val catalogue = object : Catalogue {
            override val items: List<Offer> = listOf(offer)
            override fun upgrade(name: String): Offer? = null
            override fun upgradeTier(name: String): Int = 0
            override val activeTraps: Int = 0
        }
        var stepped = 0
        val counter = Counter { _, _ ->
            stepped++
            true
        }
        val body = FakeAgentBody(me).apply {
            containerMenu = object : ContainerMenu {
                override val slots: List<Slot> = emptyList()
                override val carried: AgentItemStack = AgentItemStack.EMPTY
            }
        }
        val shop = Shopping(body, catalogue, counter)
        val fight = Skills.builtIn(body).fight
        val agent = testAgent(body, Skills(fight = fight, shop = shop))

        assertTrue(shop.buy(swordWish))
        fight?.engage(foe.toAgent())
        fight?.tick(agent)
        shop.tick(agent)

        assertFalse(shop.isBuying, "Expected shopping to abort once fighter has a target")
        assertNull(body.containerMenu, "Expected open shop container to be closed on combat abort")
        assertEquals(0, stepped, "Expected counter not to step while fighting")
        fight?.disengage()
        assertTrue(shop.buy(swordWish), "Expected combat abort not to impose a failure retry cooldown")
    }

    /**
     * @agent gemini-4-neon
     */
    @Test
    fun `defend stays at the bed instead of shopping when covering blocks are missing`() {
        val world = TestWorld()
            .fill(-4, 0, -4, 4, 0, 4)
            .fill(-22, 0, -2, -16, 0, 2)
            .set(0, 1, 1, Blocks.BED.red().defaultBlockState())
        val level = TestLevel(world)
        val me = level.playerNamed("Me", Vec3(0.5, 1.0, 0.5))
        me.inventory.setItem(0, McItemStack(McItems.IRON_INGOT, 16))
        val foe = level.playerNamed("Foe", Vec3(-18.5, 1.0, 0.5))
        var shopCalls = 0
        val woolOffer = Offer(TestInventories.stack(Blocks.WOOL.white().asItem(), 16), Currency.IRON, 4, null)
        val shop = object : Shop {
            override val catalogue: Catalogue = object : Catalogue {
                override val items: List<Offer> = listOf(woolOffer)
                override fun upgrade(name: String): Offer? = null
                override fun upgradeTier(name: String): Int = 0
                override val activeTraps: Int = 0
            }
            override val isBuying: Boolean = false
            override val lastPurchase: Boolean? = null
            override fun buy(wish: Wish): Boolean {
                shopCalls++
                return true
            }
            override fun tick(agent: Agent) = Unit
        }
        val ownTeam = FakeTeam("Red", Vec3(0.5, 1.0, 0.5), BlockPos(0, 1, 1), true, listOf(me.toAgent()))
        val enemyTeam = FakeTeam("Blue", Vec3(-20.5, 1.0, 0.5), BlockPos(-20, 1, 1), true, listOf(foe.toAgent()))
        val senses = FakeSenses().apply {
            state = RoundState.PLAYING
            matchSeconds = 30
            this.ownTeam = ownTeam
            teams = listOf(ownTeam, enemyTeam)
        }
        val body = FakeAgentBody(me)
        val agent = testAgent(body, Skills(fight = Skills.builtIn(body).fight, shop = shop))
        val match = Match(Random(1))
        val activities = Activities(
            BedWars(senses, match),
            agent,
            senses,
            match,
            Strategy.ADAPTIVE,
            Callouts.NONE,
            Random(1),
        )
        activities.tick()
        activities.intruder = foe.toAgent()

        activities.scope.launch {
            activities.defend()
        }
        repeat(5) {
            activities.tick++
            activities.scope.tick()
        }

        assertEquals(0, shopCalls, "Expected defend not to leave the bed to shop during an incoming rush")
        assertEquals(
            "Waiting for Foe",
            activities.goal,
            "Expected defend to guard the landing edge instead of leaving to shop",
        )
    }
}
