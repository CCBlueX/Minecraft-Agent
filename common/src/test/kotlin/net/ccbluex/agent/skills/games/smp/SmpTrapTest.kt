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

package net.ccbluex.agent.skills.games.smp

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.entity.MobEffects
import net.ccbluex.agent.world.item.Items
import net.minecraft.world.item.alchemy.Potions
import net.minecraft.world.level.block.Blocks as McBlocks

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
class SmpTrapTest {

    @Test
    fun `gets out of cobweb, lava and an obsidian box without breaking the tag`() {
        val home = BlockPos(270, 10, 300)
        val trap = BlockPos(310, 10, 300)
        val server = MockSmpServer(warmupDurationTicks = 40, combatTagDurationTicks = 120).livingAt(home)
        boxIn(server, trap)
        equipForEscape(server)
        val attacker = server.spawnOpponent("Trapper", Vec3(315.5, 10.0, 300.5))
        val options = Options(
            teleport = TeleportOptions(warmupTicks = 40, settleTicks = 3),
            restock = RestockOptions.NONE,
        )
        val smp = smpOf(server.senses, options)
        server.runFor(smp, 2)

        server.triggerTotemPop(attacker)
        smp.onActionBar("§cCombat: §f6s")
        server.runFor(smp, 40)

        assertTrue(server.holdsTotem())
        assertTrue(server.agent.body.player.hasEffect(MobEffects.FIRE_RESISTANCE))
        assertFalse(server.world.getBlockState(trap).`is`(Blocks.LAVA))
        assertFalse(server.world.getBlockState(trap.above()).`is`(Blocks.COBWEB))
        assertTrue(server.items.chorusTeleportsCount >= 1)
        assertTrue(server.mcPlayer.blockPosition().distManhattan(trap.toMinecraft()) >= 4)
        assertTrue(smp.count(Stat.TRAPS_ESCAPED) >= 1)
        assertTrue(server.items.buffsConsumedCount >= 2, "took ${server.items.buffsConsumedCount} buffs")
        assertTrue(server.mcPlayer.absorptionAmount > 0f, "ate no golden apple")
        assertEquals(0, server.combatTagViolations)

        attacker.snapTo(420.5, 10.0, 420.5, 0f, 0f)
        server.runFor(smp, 220)
        assertEquals(0, server.combatTagViolations)
        assertTrue(server.isAt(home, 6.0))
    }

    /** @agent claude-opus-5-6 */
    @Test
    fun `pours no water where it evaporates`() {
        val server = MockSmpServer().livingAt(HOME)
        server.dimensionId = "server:resource_nether"
        server.isNetherLike = true
        server.mcPlayer.snapTo(300.5, 10.0, 300.5, 0f, 0f)
        server.place(McBlocks.LAVA, HOME)
        server.giveItem(Items.WATER_BUCKET, 1)
        server.runFor(smpOf(server.senses, Options(restock = RestockOptions.NONE)), 10)
        assertEquals(1, server.carried(Items.WATER_BUCKET), "lost its water")
    }

    private fun boxIn(server: MockSmpServer, feet: BlockPos) {
        server.mcPlayer.snapTo(feet.x + 0.5, feet.y.toDouble(), feet.z + 0.5, 0f, 0f)
        server.mcPlayer.health = 10f
        for (wall in Direction.Plane.HORIZONTAL.map(feet::relative)) {
            server.place(McBlocks.OBSIDIAN, wall, wall.above())
        }
        server.place(McBlocks.OBSIDIAN, feet.above(2))
        server.place(McBlocks.LAVA, feet)
        server.place(McBlocks.COBWEB, feet.above())
    }

    private fun equipForEscape(server: MockSmpServer) {
        server.mcPlayer.inventory.setItem(Inventory.SLOT_OFFHAND, mcStack(Items.TOTEM_OF_UNDYING))
        server.giveItem(Items.TOTEM_OF_UNDYING, 1)
        server.giveItem(Items.WATER_BUCKET, 1)
        server.giveItem(Items.SHEARS, 1)
        server.giveItem(Items.CHORUS_FRUIT, 2)
        server.giveItem(Items.GOLDEN_APPLE, 2)
        server.mcPlayer.inventory.add(MockSmpItems.potion(Potions.FIRE_RESISTANCE))
        server.giveItem(Items.DIAMOND_PICKAXE, 1)
    }

    @Test
    fun `teleports out of a caged portal once the tag is over`() {
        val home = BlockPos(320, 10, 320)
        val server = MockSmpServer(startingBalance = 1_000.0, warmupDurationTicks = 6).livingAt(home)
        server.dimensionId = Level.NETHER
        server.mcPlayer.snapTo(300.5, 10.0, 300.5, 0f, 0f)
        cagePortal(server, HOME)
        server.mcPlayer.inventory.setItem(8, mcStack(Items.TOTEM_OF_UNDYING))
        server.mcPlayer.inventory.add(MockSmpItems.potion(Potions.FIRE_RESISTANCE, splash = true))
        server.combatTagTicks = 20

        val portals = Session(server.agent, server.senses, SmpConfig()).defense.portals
        val trap = assertNotNull(portals.find())
        assertTrue(PortalHazard.OBSIDIAN_CAGE in trap.hazards)
        assertTrue(PortalHazard.LAVA_TRAP in trap.hazards)

        val options = Options(
            teleport = TeleportOptions(warmupTicks = 6, settleTicks = 8),
            farm = FarmOptions(dryKelp = false),
            restock = RestockOptions.NONE,
        )
        val smp = smpOf(server.senses, options, StashState(home = home, dimensionId = Level.NETHER))
        server.runFor(smp, 80)

        assertEquals(0, server.combatTagViolations)
        assertTrue(server.agent.body.player.hasEffect(MobEffects.FIRE_RESISTANCE))
        assertTrue(server.holdsTotem())
        assertNull(portals.find(), "still in the cage")
        assertTrue(smp.count(Stat.PORTAL_TRAPS_ESCAPED) >= 1)
        assertTrue(smp.count(Stat.TELEPORTS) >= 1)
    }

    private fun cagePortal(server: MockSmpServer, feet: BlockPos) {
        server.place(McBlocks.NETHER_PORTAL, feet.south())
        server.place(McBlocks.LAVA, feet.east().below())
        for (dx in -1..1) {
            for (dz in -1..2) {
                val isWall = dx != 0 || dz == -1 || dz == 2
                val cage = (0..2).filter { isWall || it == 2 }.map { feet.offset(dx, it, dz) }
                server.place(McBlocks.OBSIDIAN, *cage.toTypedArray())
                server.protectedRegion += cage
            }
        }
    }
}
