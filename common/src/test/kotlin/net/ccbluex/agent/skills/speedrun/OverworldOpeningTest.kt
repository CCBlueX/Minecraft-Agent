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

package net.ccbluex.agent.skills.speedrun

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.item.Items as AgentItems
import net.minecraft.core.Direction
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.animal.golem.IronGolem
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.BedBlock
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.properties.BedPart
import org.slf4j.LoggerFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Benchmarks and tests for fast Overworld speedrun openings: village hay/bed/chest looting, safe 3-block pillar
 * iron-golem kill, shipwreck/buried-treasure chest priority, and planner shortcut routing.
 *
 * @agent gemini-4-neon
 */
class OverworldOpeningTest {

    private val logger = LoggerFactory.getLogger("OverworldOpeningTest")

    init {
        MinecraftBootstrap.ensureInitialized()
    }

    @Test
    fun `lootVillage harvests hay bales, beds, chest, and kills iron golem from 3-block pillar unhurt`() {
        val world = TestWorld().fill(-16, 0, -16, 16, 0, 16, Blocks.GRASS_BLOCK.defaultBlockState())
        // Hay bales for instant bread stack
        world.set(3, 1, 0, Blocks.HAY_BLOCK.defaultBlockState())
        world.set(4, 1, 0, Blocks.HAY_BLOCK.defaultBlockState())
        // Two village beds for End one-cycle
        placeBed(world, 3, 1, 3, Direction.EAST)
        placeBed(world, 3, 1, 5, Direction.EAST)

        val harness = SpeedrunHarness(world, BlockPos(0, 1, 0))
        harness.registerChest(
            BlockPos(-3, 1, 0),
            listOf(
                ItemStack(Items.FLINT, 2),
                ItemStack(Items.GOLD_INGOT, 4),
                ItemStack(Items.BREAD, 5),
                ItemStack(Items.EMERALD, 3),
                ItemStack(Items.ROTTEN_FLESH, 8),
            ),
        )
        val golem = IronGolem(EntityTypes.IRON_GOLEM, harness.mcLevel).apply { setPos(7.5, 1.0, 0.5) }
        harness.registerIronGolem(golem, ironDrops = 4)
        harness.give(Items.STONE_AXE, 1)
        harness.give(Items.COBBLESTONE, 12)

        val result = harness.run(maxTicks = 1200) { lootVillage(radius = 24, targetBeds = 2, targetHay = 2) }
        assertEquals(2, result.hayHarvested, "should harvest 2 hay bales")
        assertEquals(2, result.bedsCollected, "should collect 2 village beds")
        assertEquals(4, result.chestItemsTaken, "should loot all 4 speedrun items and skip rotten flesh")
        assertEquals(1, result.ironGolemsKilled, "should kill the village iron golem from a 3-block pillar")
        assertEquals(0, harness.golemHitsTaken, "3-block pillar kill must take 0 hits from iron golem")
        assertTrue(harness.mcPlayer.inventory.countItem(Items.IRON_INGOT) >= 4, "should pick up 4 iron ingots")
        assertTrue(harness.mcPlayer.inventory.countItem(Items.HAY_BLOCK) >= 2)
        assertTrue(harness.mcPlayer.inventory.countItem(Items.GOLD_INGOT) >= 4)
        logger.info(
            "BENCHMARK village fast-loot + 3-pillar iron golem kill (0 hits): {} ticks",
            harness.totalTicks,
        )
    }

    @Test
    fun `lootSpeedrunChest prioritizes iron, gold, flint, bucket, food, and emeralds over junk`() {
        val world = TestWorld().fill(-8, 0, -8, 8, 0, 8, Blocks.SAND.defaultBlockState())
        val harness = SpeedrunHarness(world, BlockPos(0, 1, 0))
        harness.registerChest(
            BlockPos(2, 1, 0),
            listOf(
                ItemStack(Items.STICK, 12),
                ItemStack(Items.IRON_INGOT, 5),
                ItemStack(Items.BUCKET, 1),
                ItemStack(Items.EMERALD, 4),
                ItemStack(Items.FLINT_AND_STEEL, 1),
                ItemStack(Items.POISONOUS_POTATO, 3),
            ),
        )

        val taken = harness.run(maxTicks = 300) { lootSpeedrunChest(BlockPos(2, 1, 0)) }
        assertEquals(4, taken)
        assertEquals(5, harness.mcPlayer.inventory.countItem(Items.IRON_INGOT))
        assertEquals(1, harness.mcPlayer.inventory.countItem(Items.BUCKET))
        assertEquals(1, harness.mcPlayer.inventory.countItem(Items.FLINT_AND_STEEL))
        assertEquals(4, harness.mcPlayer.inventory.countItem(Items.EMERALD))
        assertEquals(0, harness.mcPlayer.inventory.countItem(Items.STICK))
        logger.info("BENCHMARK shipwreck/treasure chest fast-loot (4 stacks): {} ticks", harness.totalTicks)
    }

    @Test
    fun `excavateBuriedTreasure digs chunk (9, 9) sand column and loots iron, TNT, and food`() {
        val world = TestWorld()
            .fill(0, 0, 0, 15, 5, 15, Blocks.SAND.defaultBlockState())
            .fill(0, 0, 0, 15, 1, 15, Blocks.SANDSTONE.defaultBlockState())
        val (tx, tz) = BuriedTreasure.treasureColumn(0, 0)
        assertEquals(9 to 9, tx to tz)
        assertTrue(BuriedTreasure.isTreasureColumn(BlockPos(tx, 2, tz)))

        val harness = SpeedrunHarness(world, BlockPos(6, 6, 9))
        harness.give(Items.STONE_SHOVEL, 1)
        harness.registerChest(
            BlockPos(tx, 2, tz),
            listOf(
                ItemStack(Items.IRON_INGOT, 6),
                ItemStack(Items.TNT, 2),
                ItemStack(Items.DIAMOND, 1),
                ItemStack(Items.BREAD, 4),
                ItemStack(Items.ROTTEN_FLESH, 5),
            ),
        )

        val taken = harness.run(maxTicks = 400) { excavateBuriedTreasure(chunkX = 0, chunkZ = 0) }
        assertEquals(4, taken, "should excavate 3 sand layers at (9, 9) and loot iron, TNT, diamond, and bread")
        assertEquals(6, harness.mcPlayer.inventory.countItem(Items.IRON_INGOT))
        assertEquals(2, harness.mcPlayer.inventory.countItem(Items.TNT))
        assertEquals(1, harness.mcPlayer.inventory.countItem(Items.DIAMOND))
        logger.info("BENCHMARK buried-treasure chunk (9, 9) excavation + loot: {} ticks", harness.totalTicks)
    }

    @Test
    fun `SpeedrunPlanner picks village, chest, ruined portal, fortress, bastion, and blind travel shortcuts`() {
        val village = SpeedrunPlanner.plan(SpeedrunState(villageNear = true))
        assertEquals(SpeedrunGoal.LootVillage, village.goal)

        val chest = SpeedrunPlanner.plan(SpeedrunState(lootChestNear = true))
        assertEquals(SpeedrunGoal.LootChest, chest.goal)

        val treasure = SpeedrunPlanner.plan(SpeedrunState(buriedTreasureNear = true))
        assertEquals(SpeedrunGoal.ExcavateBuriedTreasure, treasure.goal)

        val magmaRavine = SpeedrunPlanner.plan(
            SpeedrunState(
                items = mapOf(
                    AgentItems.STONE_AXE to 1,
                    AgentItems.BUCKET to 1,
                    AgentItems.FLINT_AND_STEEL to 1,
                    AgentItems.COBBLESTONE to 16,
                ),
                magmaRavineNear = true,
            ),
        )
        assertEquals(SpeedrunGoal.CastAndLightNetherPortal, magmaRavine.goal)

        val ruined = SpeedrunPlanner.plan(
            SpeedrunState(
                items = mapOf(AgentItems.STONE_AXE to 1, AgentItems.FLINT_AND_STEEL to 1),
                ruinedPortalNear = true,
            ),
        )
        assertEquals(SpeedrunGoal.CastAndLightNetherPortal, ruined.goal)

        val searchFortress = SpeedrunPlanner.plan(
            SpeedrunState(dimension = Level.NETHER, fortressNear = false),
        )
        assertEquals(SpeedrunGoal.SearchNetherFortress, searchFortress.goal)

        val searchBastion = SpeedrunPlanner.plan(
            SpeedrunState(
                dimension = Level.NETHER,
                items = mapOf(AgentItems.BLAZE_ROD to 7),
                bastionNear = false,
            ),
        )
        assertEquals(SpeedrunGoal.SearchBastion, searchBastion.goal)

        val blindTravel = SpeedrunPlanner.plan(
            SpeedrunState(
                dimension = Level.NETHER,
                items = mapOf(
                    AgentItems.BLAZE_ROD to 7,
                    AgentItems.ENDER_PEARL to 12,
                    AgentItems.OBSIDIAN to 10,
                    AgentItems.FLINT_AND_STEEL to 1,
                ),
                netherBlindTarget = 192 to -64,
            ),
        )
        assertIs<SpeedrunGoal.BlindTravelToStronghold>(blindTravel.goal)
        assertEquals(SpeedrunGoal.BlindTravelToStronghold(192, -64), blindTravel.goal)
    }

    private fun placeBed(world: TestWorld, x: Int, y: Int, z: Int, facing: Direction) {
        val foot = Blocks.BED.white().defaultBlockState()
            .setValue(BedBlock.FACING, facing)
            .setValue(BedBlock.PART, BedPart.FOOT)
        val head = Blocks.BED.white().defaultBlockState()
            .setValue(BedBlock.FACING, facing)
            .setValue(BedBlock.PART, BedPart.HEAD)
        world.set(x, y, z, foot)
        world.set(x + facing.stepX, y, z + facing.stepZ, head)
    }
}
