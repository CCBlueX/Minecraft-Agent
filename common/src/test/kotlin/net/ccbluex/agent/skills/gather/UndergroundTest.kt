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

package net.ccbluex.agent.skills.gather

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.navigation.Ending
import net.ccbluex.agent.navigation.PlaceableBlocks
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.skills.craft.placeNearby
import net.ccbluex.agent.skills.danger.digHeadFree
import net.ccbluex.agent.skills.danger.escapeLava
import net.ccbluex.agent.skills.danger.isBuried
import net.ccbluex.agent.skills.danger.isInLava
import net.ccbluex.agent.skills.danger.recover
import net.ccbluex.agent.skills.games.speedrun.SpeedrunHarness
import net.ccbluex.agent.skills.gear.Gear
import net.ccbluex.agent.skills.dig
import net.ccbluex.agent.skills.goTo
import net.ccbluex.agent.skills.night.sealingBlockSlot
import net.ccbluex.agent.tick.waitTicks
import net.minecraft.world.item.ItemStack
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.monster.zombie.Zombie
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Blocks
import org.junit.jupiter.api.Test
import net.ccbluex.agent.world.block.Blocks as AgentBlocks
import net.ccbluex.agent.world.item.Items as AgentItems
import kotlin.concurrent.thread
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Shafts, the way back up, and what a player meets down there.
 *
 * @agent claude-opus-5-6
 */
class UndergroundTest {

    private fun rock(): TestWorld = TestWorld().fill(-24, -40, -24, 24, 0, 24, Blocks.STONE.defaultBlockState())

    private fun miner(world: TestWorld): SpeedrunHarness = SpeedrunHarness(world, BlockPos(0, 1, 0)).apply {
        give(Items.STONE_PICKAXE)
        give(Items.COBBLESTONE, 48)
    }

    @Test
    fun `a walk through deepslate digs with a pickaxe out of the backpack`() {
        val world = TestWorld().fill(-8, -30, -8, 8, 0, 8, Blocks.DEEPSLATE.defaultBlockState())
            .fill(0, -21, 0, 0, -20, 0, Blocks.AIR.defaultBlockState())
        val harness = SpeedrunHarness(world, BlockPos(0, -21, 0))
        harness.mcPlayer.inventory.setItem(20, ItemStack(Items.STONE_PICKAXE))
        assertEquals(Ending.ARRIVED, harness.run { goTo(Vec3.atBottomCenterOf(BlockPos(-4, -21, 0)), 0.4) })
    }

    @Test
    fun `has dug a block that water fills at once`() {
        val world = TestWorld().fill(-4, 0, -4, 4, 0, 4, Blocks.STONE.defaultBlockState())
            .set(2, 0, 0, Blocks.WATER.defaultBlockState())
        val harness = SpeedrunHarness(world, BlockPos(0, 1, 0)).apply { give(Items.STONE_PICKAXE) }
        assertTrue(harness.run { dig(BlockPos(1, 0, 0)) })
    }

    @Test
    fun `digs to ore far below and off from the surface beside a cave`() {
        val world = TestWorld().fill(-40, -60, -40, 40, 0, 40, Blocks.STONE.defaultBlockState())
            .fill(20, -16, -4, 32, -12, 8, Blocks.AIR.defaultBlockState())
            .fill(28, -40, 0, 30, -38, 2, Blocks.AIR.defaultBlockState())
        val harness = miner(world)
        val ore = BlockPos(28, -41, 1)
        val isNear = harness.run(maxTicks = 9_000) { digTowards(ore) { it.closerThan(ore, 6.0) } }
        assertTrue(isNear, "ended at ${harness.mcPlayer.position()}")
        assertTrue(harness.run { isWayClosed(body.level, BlockPos(32, 1, 5), BlockPos(28, -10, 1)) })
        assertFalse(harness.run { isWayClosed(body.level, BlockPos(24, 1, 1), ore) })
    }

    @Test
    fun `crosses a cave that closes it in to where it can dig on`() {
        val world = TestWorld().fill(-40, -60, -40, 40, 0, 40, Blocks.STONE.defaultBlockState())
            .fill(-30, -12, -30, 30, -8, 30, Blocks.AIR.defaultBlockState())
            .fill(-30, -16, -30, 8, -14, 30, Blocks.WATER.defaultBlockState())
            .fill(-1, -12, -1, 1, -8, 1, Blocks.STONE.defaultBlockState())
            .fill(0, -12, 0, 0, -11, 0, Blocks.AIR.defaultBlockState())
        val harness = SpeedrunHarness(world, BlockPos(0, -12, 0)).apply { give(Items.STONE_PICKAXE, 2) }
        val ore = BlockPos(34, -40, 4)
        assertTrue(harness.run(maxTicks = 9_000) { digTowards(ore) { it.closerThan(ore, 6.0) } })
        assertEquals(1, harness.steps.count { it.startsWith("crossing a cave") })
    }

    @Test
    fun `goes back up its shaft and round a cave where monsters are`() {
        val world = TestWorld().fill(-60, -60, -60, 60, 0, 60, Blocks.STONE.defaultBlockState())
            .fill(-8, -34, -8, 8, -26, 8, Blocks.AIR.defaultBlockState())
            .fill(-1, -29, -1, 1, -26, 1, Blocks.STONE.defaultBlockState())
            .fill(0, -28, 0, 0, -27, 0, Blocks.AIR.defaultBlockState())
        val harness = SpeedrunHarness(world, BlockPos(0, -28, 0))
        harness.give(Items.STONE_PICKAXE, 3)
        harness.give(Items.COBBLESTONE, 48)
        harness.mcLevel.add(Zombie(EntityTypes.ZOMBIE, harness.mcLevel).apply { setPos(6.5, -34.0, 0.5) })
        val ore = BlockPos(0, -50, 30)
        assertTrue(harness.run(maxTicks = 9_000) { digTowards(ore) { it.closerThan(ore, 6.0) } })
        assertEquals(0, harness.steps.count { it.startsWith("crossing a cave") })
    }

    @Test
    fun `may break a table it placed itself, but none it found`() {
        val harness = miner(rock().set(4, 1, 0, Blocks.CRAFTING_TABLE.defaultBlockState()))
        harness.give(Items.CRAFTING_TABLE)
        val own = assertNotNull(harness.run { placeNearby(AgentItems.CRAFTING_TABLE) })
        assertTrue(harness.run { mayBreak(own) })
        assertFalse(harness.run { mayBreak(BlockPos(4, 1, 0)) })
    }

    @Test
    fun `a shaft goes down and the climb comes back up`() {
        val harness = miner(rock())
        assertEquals(20, harness.run { digShaft(20) { true } })
        assertEquals(-19, harness.mcPlayer.blockY)
        assertTrue(harness.run { climbToSurface() })
        assertEquals(1, harness.mcPlayer.blockY)
        assertEquals(0f, harness.fallDamageTaken)
    }

    @Test
    fun `takes as many ticks on a busy machine`() {
        fun ticks(): Int {
            val harness = miner(rock().fill(-5, -14, -5, 5, -8, 5, Blocks.AIR.defaultBlockState()))
            harness.run(maxTicks = 4_000) {
                digShaft(20) { true }
                climbToSurface()
            }
            return harness.totalTicks
        }
        val calm = ticks()
        val load = List(Runtime.getRuntime().availableProcessors() * 2) {
            thread(isDaemon = true) { while (!Thread.currentThread().isInterrupted) Thread.onSpinWait() }
        }
        try {
            assertEquals(calm, ticks())
        } finally {
            load.forEach(Thread::interrupt)
        }
    }

    @Test
    fun `a shaft goes round a cave`() {
        val world = rock().fill(-5, -14, -5, 5, -8, 5, Blocks.AIR.defaultBlockState())
        val harness = miner(world)
        harness.run(maxTicks = 4_000) { digShaft(20) { true } }
        assertEquals(-19, harness.mcPlayer.blockY)
        assertEquals(0f, harness.fallDamageTaken)
    }

    @Test
    fun `leaves a shaft it cannot dig`() {
        val world = rock().fill(-24, 0, -24, 24, 0, 24, Blocks.BEDROCK.defaultBlockState())
        val harness = miner(world)
        assertEquals(0, harness.run(maxTicks = 600) { digShaft(8) { true } })
        assertTrue(harness.totalTicks < 600)
    }

    @Test
    fun `puts a table into the wall of a shaft`() {
        val harness = miner(rock())
        harness.give(Items.CRAFTING_TABLE)
        harness.run(maxTicks = 2_000) { digShaft(8) { true } }
        val table = assertNotNull(harness.run { placeNearby(AgentItems.CRAFTING_TABLE) })
        assertEquals(AgentBlocks.CRAFTING_TABLE, harness.run { body.level.getBlockState(table).block })
    }

    @Test
    fun `climbs past water overhead`() {
        val world = rock().fill(0, -10, 0, 0, -9, 0, Blocks.AIR.defaultBlockState())
            .set(0, -6, 0, Blocks.WATER.defaultBlockState())
        val harness = SpeedrunHarness(world, BlockPos(0, -10, 0))
        harness.give(Items.STONE_PICKAXE)
        harness.give(Items.COBBLESTONE, 48)
        assertTrue(harness.run { climbToSurface() })
        assertEquals(1, harness.mcPlayer.blockY)
    }

    @Test
    fun `climbs out from under a lake`() {
        val world = rock().fill(0, -10, 0, 0, -9, 0, Blocks.AIR.defaultBlockState())
            .fill(-6, -6, -6, 6, -6, 6, Blocks.WATER.defaultBlockState())
        val harness = SpeedrunHarness(world, BlockPos(0, -10, 0))
        harness.give(Items.STONE_PICKAXE)
        harness.give(Items.COBBLESTONE, 48)
        assertTrue(harness.run(maxTicks = 4_000) { climbToSurface() })
        assertEquals(1, harness.mcPlayer.blockY)
    }

    @Test
    fun `climbs out from under gravel`() {
        val world = rock().fill(0, -10, 0, 0, -9, 0, Blocks.AIR.defaultBlockState())
            .fill(-4, -8, -4, 4, -7, 4, Blocks.GRAVEL.defaultBlockState())
        val harness = SpeedrunHarness(world, BlockPos(0, -10, 0))
        harness.give(Items.STONE_PICKAXE)
        harness.give(Items.COBBLESTONE, 48)
        assertTrue(harness.run(maxTicks = 4_000) { climbToSurface() })
        assertEquals(1, harness.mcPlayer.blockY)
    }

    @Test
    fun `passes no cave on the way to an ore`() {
        val world = rock().fill(5, -14, -5, 15, -8, 5, Blocks.AIR.defaultBlockState())
        val harness = miner(world)
        val feet = BlockPos(0, -11, 0)
        assertTrue(harness.run { passesCave(body.level, feet, BlockPos(20, -11, 0)) })
        assertFalse(harness.run { passesCave(body.level, feet, BlockPos(-20, -11, 0)) })
    }

    @Test
    fun `closes a hole with dirt and keeps the logs`() {
        val harness = SpeedrunHarness(rock(), BlockPos(0, 1, 0))
        harness.give(Items.OAK_LOG, 8)
        harness.give(Items.DIRT, 8)
        harness.agent.navigator.options =
            harness.agent.navigator.options.copy(placeableBlocks = PlaceableBlocks.WITHOUT_WOOD)
        val slot = harness.run { sealingBlockSlot() }
        assertTrue(harness.mcPlayer.inventory.getItem(slot).`is`(Items.DIRT))
    }

    @Test
    fun `shuts itself in and digs away from what waits outside`() {
        val world = rock().fill(-4, -12, -4, 4, -10, 4, Blocks.AIR.defaultBlockState())
        val harness = SpeedrunHarness(world, BlockPos(0, -12, 0))
        harness.give(Items.STONE_PICKAXE)
        harness.give(Items.COBBLESTONE, 16)
        assertTrue(harness.run(maxTicks = 2_000) { recover() })
        assertTrue(harness.mcPlayer.blockY <= -16)
        assertFalse(harness.run { body.level.getBlockState(BlockPos(0, -13, 0)).isAir })
    }

    @Test
    fun `closes both ends of a tunnel to heal`() {
        val world = rock().fill(-8, -12, 0, 8, -11, 0, Blocks.AIR.defaultBlockState())
        val harness = SpeedrunHarness(world, BlockPos(0, -12, 0))
        harness.give(Items.STONE_PICKAXE)
        harness.give(Items.COBBLESTONE, 16)
        assertTrue(harness.run(maxTicks = 600) { recover(health = 30f, maxTicks = 1) })
        for (x in listOf(-1, 1)) {
            assertFalse(harness.run { body.level.getBlockState(BlockPos(x, -12, 0)).isAir })
            assertFalse(harness.run { body.level.getBlockState(BlockPos(x, -11, 0)).isAir })
        }
    }

    @Test
    fun `digs into the wall to heal where a ledge has no ground to dig into`() {
        val world = rock().fill(-8, -30, -8, 8, -10, 8, Blocks.AIR.defaultBlockState())
            .fill(7, -13, 0, 8, -13, 0, Blocks.STONE.defaultBlockState())
        val harness = SpeedrunHarness(world, BlockPos(8, -12, 0))
        harness.give(Items.STONE_PICKAXE)
        harness.give(Items.COBBLESTONE, 16)
        assertTrue(harness.run(maxTicks = 1_200) { recover(health = 30f, maxTicks = 1) })
        assertTrue(harness.mcPlayer.blockX == 9, "ended at ${harness.mcPlayer.position()}")
    }

    @Test
    fun `goes on below at night while wounded and comes up otherwise`() {
        for ((isNight, health) in listOf(true to 10f, true to 20f, false to 10f)) {
            val world = TestWorld().fill(-60, -24, -60, 60, 0, 60, Blocks.STONE.defaultBlockState())
                .fill(0, -16, 0, 0, -15, 0, Blocks.AIR.defaultBlockState())
            val harness = SpeedrunHarness(world, BlockPos(0, -16, 0))
            harness.give(Items.STONE_PICKAXE, 2)
            harness.give(Items.COBBLESTONE, 64)
            harness.mcLevel.isNight = isNight
            harness.mcPlayer.health = health
            assertTrue(harness.run(maxTicks = 4_000) { explore() })
            val isBelow = harness.mcPlayer.blockY < 0
            assertEquals(isNight && health < 15f, isBelow, "ended at ${harness.mcPlayer.position()}")
        }
    }

    @Test
    fun `takes stone from under its feet, not out of a cave`() {
        val world = rock().fill(-2, -14, -2, 7, -7, 2, Blocks.DIRT.defaultBlockState())
            .fill(0, -10, 0, 7, -9, 0, Blocks.AIR.defaultBlockState())
            .fill(8, -12, -8, 20, -6, 8, Blocks.AIR.defaultBlockState())
        val harness = SpeedrunHarness(world, BlockPos(3, -10, 0)).apply { give(Items.STONE_PICKAXE) }
        var farthest = 0.0
        val isGathered = harness.run(maxTicks = 4_000) {
            (1..3).any { gather(Resource.STONE, 4).also { farthest = maxOf(farthest, body.player.x) } && it == 3 }
        }
        assertTrue(isGathered)
        assertTrue(farthest < 8.0, "went to $farthest")
    }

    @Test
    fun `tunnels on the same way all night`() {
        val world = TestWorld().fill(-80, -24, -80, 80, 0, 80, Blocks.STONE.defaultBlockState())
            .fill(0, -16, 0, 0, -15, 0, Blocks.AIR.defaultBlockState())
        val harness = SpeedrunHarness(world, BlockPos(0, -16, 0))
        harness.give(Items.STONE_PICKAXE, 3)
        harness.mcLevel.isNight = true
        harness.mcPlayer.health = 10f
        harness.run(maxTicks = 6_000) {
            repeat(3) {
                explore()
                body.look(ViewRotation(body.player.yRot + 180f, 0f), LookPurpose.STEER)
                waitTicks(2)
            }
        }
        assertEquals(72, harness.mcPlayer.blockPosition().distManhattan(net.minecraft.core.BlockPos(0, -16, 0)))
    }

    @Test
    fun `digs to water behind the rock and closes it again`() {
        val world = rock().fill(0, -30, 0, 0, -29, 0, Blocks.AIR.defaultBlockState())
            .fill(8, -33, 2, 9, -32, 3, Blocks.WATER.defaultBlockState())
        val harness = SpeedrunHarness(world, BlockPos(0, -30, 0))
        harness.give(Items.STONE_PICKAXE)
        harness.give(Items.COBBLESTONE, 16)
        harness.give(Items.BUCKET)
        harness.run(maxTicks = 2_000) {
            repeat(2) { fillWater() }
        }
        assertEquals(1, harness.mcPlayer.inventory.countItem(Items.WATER_BUCKET))
    }

    @Test
    fun `gives up a way that takes far longer than it should`() {
        val world = rock().fill(1, -20, -8, 20, -4, 8, Blocks.DEEPSLATE_DIAMOND_ORE.defaultBlockState())
            .fill(0, -10, 0, 0, -9, 0, Blocks.AIR.defaultBlockState())
        val harness = SpeedrunHarness(world, BlockPos(0, -10, 0))
        harness.give(Items.WOODEN_PICKAXE)
        val target = BlockPos(12, -10, 0)
        assertFalse(harness.run(maxTicks = 2_400) { digTowards(target) { it.closerThan(target, 2.0) } })
        assertTrue(harness.mcPlayer.x > 1.5)
    }

    @Test
    fun `gets out of lava`() {
        val world = rock().fill(0, 0, 0, 2, 0, 2, Blocks.LAVA.defaultBlockState())
        val harness = SpeedrunHarness(world, BlockPos(1, 0, 1))
        harness.give(Items.WATER_BUCKET)
        assertTrue(harness.run { isInLava(body.player) })
        assertTrue(harness.run(maxTicks = 200) { escapeLava() })
        assertFalse(harness.run { isInLava(body.player) })
    }

    @Test
    fun `digs its head out of gravel that fell on it`() {
        val world = rock().fill(0, -4, 0, 0, -3, 0, Blocks.AIR.defaultBlockState())
        val harness = SpeedrunHarness(world, BlockPos(0, -4, 0))
        harness.give(Items.STONE_PICKAXE)
        world.set(0, -3, 0, Blocks.GRAVEL.defaultBlockState())
        assertTrue(harness.run { isBuried(body.player) })
        assertTrue(harness.run(maxTicks = 200) { digHeadFree() })
    }

    @Test
    fun `carries a shield in the off hand`() {
        val harness = miner(rock())
        harness.give(Items.SHIELD)
        val gear = Gear.builtIn()
        harness.run {
            repeat(3) { gear.tick(this) }
        }
        assertTrue(harness.mcPlayer.offhandItem.`is`(Items.SHIELD))
    }
}
