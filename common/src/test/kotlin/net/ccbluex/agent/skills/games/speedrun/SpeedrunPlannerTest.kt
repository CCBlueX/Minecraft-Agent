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
package net.ccbluex.agent.skills.games.speedrun

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.skills.craft.Step
import net.ccbluex.agent.skills.gather.Prey
import net.ccbluex.agent.skills.gather.Resource
import net.ccbluex.agent.skills.nether.NetherStructure
import net.ccbluex.agent.skills.stronghold.StrongholdEstimate
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.Items
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertIsNot
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * @agent claude-opus-5-6
 */
class SpeedrunPlannerTest {

    init {
        MinecraftBootstrap.ensureInitialized()
    }

    private val place = BlockPos(20, 64, -7)
    private val castGear = mapOf(
        Items.STONE_PICKAXE to 2, Items.STONE_SWORD to 1, Items.SHIELD to 1, Items.WATER_BUCKET to 1,
        Items.FLINT_AND_STEEL to 1, Items.COBBLESTONE to 16,
    )

    private fun goals(state: SpeedrunState) = SpeedrunPlanner.ANY_PERCENT.plan(state).map { it.goal }

    private fun first(state: SpeedrunState) = SpeedrunPlanner.ANY_PERCENT.plan(state).first()

    private fun carrying(vararg items: Pair<Item, Int>) = SpeedrunState(items = mapOf(*items))

    @Test
    fun `starts with logs and ends every Overworld list by exploring`() {
        assertEquals(
            listOf(SpeedrunGoal.Obtain(Step.Gather(Resource.LOGS, 12)), SpeedrunGoal.Explore),
            goals(SpeedrunState()),
        )
    }

    @Test
    fun `gears up for the portal one item after the other`() {
        val needFlint = carrying(
            Items.STONE_PICKAXE to 1, Items.STONE_SWORD to 1, Items.SHIELD to 1,
            Items.BUCKET to 1, Items.IRON_INGOT to 1,
        )
        assertEquals(SpeedrunGoal.Obtain(Step.Gather(Resource.GRAVEL, 3)), first(needFlint).goal)

        val needWater = SpeedrunState(items = castGear - Items.WATER_BUCKET + (Items.BUCKET to 1))
        assertEquals(SpeedrunGoal.FillWater, first(needWater).goal)

        val ready = SpeedrunState(items = castGear)
        assertEquals(SpeedrunStep(SpeedrunSplit.NETHER_PORTAL, SpeedrunGoal.FindLava), first(ready))
        assertEquals(SpeedrunGoal.CastNetherPortal, first(ready.copy(portalSiteNear = true)).goal)
    }

    @Test
    fun `takes structures before digging for gear, while they have something to give`() {
        val state = SpeedrunState(village = place, lootChest = place)
        assertEquals(
            listOf(
                SpeedrunGoal.LootVillage(place),
                SpeedrunGoal.LootChest(place),
            ),
            goals(state).take(2),
        )
        val geared = state.copy(items = castGear + (Items.BEDS.first() to 5), food = 4)
        assertFalse(goals(geared).any { it is SpeedrunGoal.Place })
    }

    @Test
    fun `hunts when hungry, but not at night`() {
        val hunt = SpeedrunGoal.Obtain(Step.Hunt(Prey.FOOD))
        val hungry = SpeedrunState(items = castGear, foodLevel = 8)
        assertEquals(hunt, first(hungry).goal)
        assertFalse(hunt in goals(hungry.copy(isNight = true)))
        assertFalse(hunt in goals(hungry.copy(foodLevel = 16)))
        assertEquals(hunt, first(hungry.copy(foodLevel = 16, isBadlyHurt = true)).goal)
    }

    @Test
    fun `takes the gravel it comes by before the iron`() {
        val armed = carrying(Items.STONE_PICKAXE to 2, Items.STONE_SWORD to 1).copy(gravelNear = true)
        val gravel = Step.Gather(Resource.GRAVEL, 3)
        assertEquals(SpeedrunGoal.Obtain(gravel), first(armed).goal)
        for (enough in listOf(Items.FLINT, Items.FLINT_AND_STEEL)) {
            val state = armed.copy(items = armed.items + (enough to 1))
            assertFalse(goals(state).any { it is SpeedrunGoal.Obtain && it.step is Step.Gather && it.step == gravel })
        }
    }

    @Test
    fun `smelts the iron it needs, not all it mined`() {
        val mined = carrying(
            Items.STONE_PICKAXE to 2, Items.STONE_SWORD to 1, Items.COBBLESTONE to 24, Items.RAW_IRON to 12,
            Items.COAL to 4, Items.IRON_INGOT to 1,
        ).copy(furnaceNear = true)
        assertEquals(4, assertIs<Step.Smelt>(assertIs<SpeedrunGoal.Obtain>(first(mined).goal).step).count)
    }

    @Test
    fun `makes a spare pickaxe while it has the wood, and a third for the way down`() {
        val carried = carrying(
            Items.STONE_PICKAXE to 1, Items.STONE_SWORD to 1, Items.COBBLESTONE to 16, Items.STICK to 4,
        ).copy(tableNear = true)
        assertIs<Step.Craft>(assertIs<SpeedrunGoal.Obtain>(first(carried).goal).step)
        val withoutWood = carried.copy(items = carried.items - Items.STICK)
        assertIsNot<Step.Craft>(assertIs<SpeedrunGoal.Obtain>(first(withoutWood).goal).step)
        val two = carried.copy(items = carried.items + (Items.STONE_PICKAXE to 2))
        assertIsNot<Step.Craft>(assertIs<SpeedrunGoal.Obtain>(first(two).goal).step)
        val readyForLava = two.copy(items = two.items + (Items.FLINT_AND_STEEL to 1))
        assertIs<Step.Craft>(assertIs<SpeedrunGoal.Obtain>(first(readyForLava).goal).step)
    }

    @Test
    fun `fetches wood for a spare pickaxe before it goes for the lava on its last one`() {
        val onLastPickaxe = SpeedrunState(items = castGear + (Items.STONE_PICKAXE to 1))
        assertEquals(SpeedrunGoal.Obtain(Step.Gather(Resource.LOGS, 3)), first(onLastPickaxe).goal)
        assertEquals(SpeedrunGoal.CastNetherPortal, first(onLastPickaxe.copy(portalSiteNear = true)).goal)
    }

    @Test
    fun `hunts for a few meals while it is armed, and once it is hungry`() {
        val hunt = SpeedrunGoal.Obtain(Step.Hunt(Prey.FOOD))
        assertEquals(hunt, first(SpeedrunState(foodLevel = 8)).goal)
        assertFalse(hunt in goals(SpeedrunState(foodLevel = 8, food = 2)))
        val armed = carrying(Items.STONE_SWORD to 1).copy(preyNear = true)
        assertEquals(hunt, first(armed).goal)
        assertFalse(hunt in goals(armed.copy(food = 4)))
    }

    @Test
    fun `looks for what the Nether has to give in order`() {
        val nether = SpeedrunState(dimension = Level.NETHER)
        assertIs<SpeedrunGoal.HuntBlazes>(first(nether).goal)
        assertEquals(
            SpeedrunGoal.SearchNether(NetherStructure.FORTRESS), first(nether.copy(fortressNear = false)).goal,
        )
        val rods = nether.copy(items = mapOf(Items.BLAZE_ROD to 7))
        assertIs<SpeedrunGoal.BarterPiglins>(first(rods).goal)
        assertEquals(SpeedrunGoal.SearchNether(NetherStructure.BASTION), first(rods.copy(bastionNear = false)).goal)
        val both = nether.copy(items = mapOf(Items.BLAZE_ROD to 7, Items.ENDER_PEARL to 12))
        assertEquals(SpeedrunGoal.ReturnToOverworld, first(both).goal)
        val withPortal = both.copy(
            items = both.items + mapOf(Items.OBSIDIAN to 10, Items.FLINT_AND_STEEL to 1),
            netherBlindTarget = 192 to -64,
        )
        assertEquals(SpeedrunGoal.BlindTravel(192, -64), first(withPortal).goal)
    }

    @Test
    fun `goes from eyes to the stronghold to the dragon`() {
        val rods = first(carrying(Items.BLAZE_ROD to 7, Items.ENDER_PEARL to 12))
        assertEquals(SpeedrunSplit.CRAFT_EYES, rods.split)
        assertIs<Step.Craft>(assertIs<SpeedrunGoal.Obtain>(rods.goal).step)

        val eyes = carrying(Items.ENDER_EYE to 12)
        val estimate = StrongholdEstimate(836.0, -492.0, 52, -31, 4.0, 12.0, 2)
        val travel = eyes.copy(strongholdEstimate = estimate)
        assertEquals(SpeedrunGoal.LocateStronghold, first(eyes).goal)
        assertEquals(SpeedrunGoal.TravelToStronghold(estimate), first(travel).goal)
        assertEquals(SpeedrunGoal.DescendToStronghold(estimate), first(travel.copy(aboveStronghold = true)).goal)
        assertEquals(SpeedrunGoal.SearchPortalRoom, first(travel.copy(inStronghold = true)).goal)
        assertEquals(SpeedrunGoal.EnterEndPortal, first(travel.copy(endPortalFound = true)).goal)

        val end = SpeedrunState(dimension = Level.END)
        assertEquals(SpeedrunGoal.FightDragon, first(end).goal)
        assertEquals(SpeedrunGoal.EnterReturnPortal, first(end.copy(dragonAlive = false)).goal)
        assertEquals(SpeedrunGoal.Done, first(SpeedrunState(dragonBeaten = true)).goal)
    }

    @Test
    fun `visits a structure the host knows of`() {
        val known = SpeedrunState(knownStructures = listOf(KnownStructure(StructureKind.VILLAGE, place)))
        assertEquals(SpeedrunGoal.VisitStructure(StructureKind.VILLAGE, place), first(known).goal)
        assertTrue(SpeedrunGoal.Explore in goals(known))
    }
}
