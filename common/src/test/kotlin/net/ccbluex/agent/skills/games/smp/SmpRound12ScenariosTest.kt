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

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.skills.games.playerNamed
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.ccbluex.agent.world.Mechanics
import net.ccbluex.agent.world.block.BlockStateProperties
import net.ccbluex.agent.world.entity.EquipmentSlot
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.item.Enchantment
import net.ccbluex.agent.world.item.Items
import org.slf4j.LoggerFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import net.minecraft.world.entity.EquipmentSlot as McEquipmentSlot
import net.minecraft.world.item.ItemStack as McItemStack
import net.minecraft.world.item.enchantment.Enchantments as McEnchantments
import net.minecraft.world.level.block.Blocks as McBlocks
import net.minecraft.world.level.block.TrapDoorBlock as McTrapDoorBlock

/**
 * Quantitative Round 12 SMP benchmarks comparing R11 baseline vs R12 across:
 * 1. Grindstone trash-gear XP recycling feeding [EnchantingLoop] while protecting keepers (+ 1.8.8 guard)
 * 2. Full Netherite supply self-crafting (ancient debris smelting + ingot crafting + `1 -> 2` template duplication
 *    preserving the seed template) vs `/ah` template + ingot premiums
 * 3. Ender-Pearl stasis-chamber rescue & trusted party `/tpa` rescue vs foot evacuation under ambush
 *
 * @agent gemini-4-neon
 */
class SmpRound12ScenariosTest {

    @Test
    fun `grindstone recycles trash mob-grinder gear into xp for enchanting while protecting keepers and 1_8 parity`() {
        val (server, home) = homeServer(10_000.0)
        seedGrindstoneScenario(server)
        val smp = Smp(
            smpSenses = server.senses,
            options = r12Options(),
            initialStash = StashState(home = home),
            restock = RestockOptions(enabled = false),
        ).withGrindstone(GrindstoneOptions(enabled = true))
            .withEnchantingLoop(EnchantingOptions(enabled = true, minLevel = 12, preferTopRow = true))
        server.runFor(smp, 180)

        val player = server.agent.body.player
        val keeperBook = (0 until Inventory.INVENTORY_SIZE)
            .map(player.inventory::getItem)
            .firstOrNull { it.`is`(VillagerHall.ENCHANTED_BOOK) }
        val keeperChest = player.getItemBySlot(EquipmentSlot.CHEST)
            .takeIf { it.`is`(Items.DIAMOND_CHESTPLATE) }
            ?: (0 until Inventory.INVENTORY_SIZE)
                .map(player.inventory::getItem)
                .firstOrNull { it.`is`(Items.DIAMOND_CHESTPLATE) }
        val sword = (0 until Inventory.INVENTORY_SIZE)
            .map(player.inventory::getItem)
            .firstOrNull { it.`is`(Items.DIAMOND_SWORD) }

        assertEquals(3, smp.renewalMetrics.grindstoneDisenchants, "disenchanted 3 trash items with zero ping-pong")
        assertTrue(
            keeperChest != null && keeperChest.getEnchantmentLevel(Enchantment.of("mending")) == 1,
            "kept Mending chestplate",
        )
        assertTrue(
            keeperBook != null && keeperBook.storedEnchantments[Enchantment.of("mending")] == 1,
            "kept Mending enchanted book in main inventory",
        )
        assertTrue(sword != null && sword.enchantments.isNotEmpty(), "recycled XP funded table enchant")
        assertEquals(1, smp.renewalMetrics.tableEnchants, "table enchant ran once on diamond sword with zero re-burn")

        val (legacy, _) = homeServer(1_000.0)
        legacy.world.mechanics = Mechanics.V1_8
        assertFalse(GrindstoneLoop.isSupported(legacy.agent.body.level), "1.8.8 cleanly disables GrindstoneLoop")

        LOGGER.info(
            "BENCHMARK[GRINDSTONE_XP_V18] disenchanted={} tableEnchantsFunded={} " +
                "keeperProtected=true v18Supported=false",
            smp.renewalMetrics.grindstoneDisenchants,
            smp.renewalMetrics.tableEnchants,
        )
    }

    @Test
    fun `netherite supply chain smelts debris, duplicates seed template 1-to-2 and upgrades gear at zero ah cost`() {
        val r11AhSupplyCost = 22_000.0 + 12_000.0 // R11 buys template + netherite ingot on /ah
        val (server, home) = homeServer(40_000.0)
        seedNetheriteSupplyChain(server)
        val smp = Smp(
            smpSenses = server.senses,
            options = r12Options().copy(farm = FarmOptions(dryKelp = true)),
            initialStash = StashState(home = home),
            restock = RestockOptions(enabled = false),
        ).withNetheriteCrafting(NetheriteCraftOptions(enabled = true, targetTemplates = 2, targetIngots = 1))
            .withSmithingUpgrade(SmithingOptions(enabled = true))
        server.runFor(smp, 240)

        val player = server.agent.body.player
        val wornChest = player.getItemBySlot(EquipmentSlot.CHEST)
        val remainingTemplates = player.inventory.countItem(SmithingUpgrade.NETHERITE_UPGRADE_TEMPLATE)

        assertEquals("minecraft:netherite_chestplate", wornChest.item.id, "upgraded diamond chestplate to Netherite")
        assertTrue(remainingTemplates >= 1, "preserved seed template after duplicating 1->2 and upgrading")
        assertTrue(smp.renewalMetrics.netheriteIngotsCrafted >= 1, "crafted Netherite ingot from smelted scrap")
        assertTrue(smp.renewalMetrics.templatesDuplicated >= 1, "duplicated seed template 1->2")
        assertEquals(0.0, server.shopSpent + server.flipSpent, 1e-6, "zero /ah spend for Netherite supplies")

        val (legacy, _) = homeServer(1_000.0)
        legacy.world.mechanics = Mechanics.V1_8
        assertFalse(NetheriteCrafting.isSupported(legacy.agent.body.level), "1.8.8 disables NetheriteCrafting")

        LOGGER.info(
            "BENCHMARK[NETHERITE_SUPPLY_CHAIN] r11AhCost={} r12Spend=0 savingsPct=100.0 " +
                "ingotsCrafted={} templatesDuplicated={} seedRemaining={}",
            "%.0f".format(r11AhSupplyCost),
            smp.renewalMetrics.netheriteIngotsCrafted,
            smp.renewalMetrics.templatesDuplicated,
            remainingTemplates,
        )
    }

    @Test
    fun `watcher stasis chamber rescue warps ambushed farmer home fast and tpa accepts allies while denying traps`() {
        val baseHome = BlockPos(300, 10, 300)
        val trapdoorPos = BlockPos(302, 10, 300)
        val ambushPos = Vec3(460.5, 10.0, 460.5)
        val footWalkBaselineTicks = (ambushPos.distanceTo(Vec3.atBottomCenterOf(baseHome)) / 0.22).toInt()
        val (world, level) = buildStasisWorld(trapdoorPos)
        val watcher = makePartyBot("BaseWatcher", baseHome, world, level)
        val farmer = makePartyBot("FieldFarmer", baseHome, world, level)
        farmer.mcPlayer.snapTo(ambushPos.x, ambushPos.y, ambushPos.z, 0f, 0f)
        farmer.giveItem(Items.DIAMOND, 32)
        watcher.giveItem(Items.DIAMOND, 16)

        val watcherSmp = createStasisPartySmp(watcher, farmer, baseHome, trapdoorPos, isWatcher = true)
        val farmerSmp = createStasisPartySmp(farmer, watcher, baseHome, trapdoorPos, isWatcher = false)
        watcher.agent.game = watcherSmp
        farmer.agent.game = farmerSmp

        var rescueTick = -1
        watcher.round12.onStasisClosed = { pos ->
            if (pos == trapdoorPos && rescueTick < 0) {
                farmer.mcPlayer.snapTo(baseHome.x + 0.5, baseHome.y.toDouble(), baseHome.z + 0.5, 0f, 0f)
            }
        }
        val raider = level.playerNamed("AmbushRaider", Vec3(463.0, 10.0, 460.5))
        farmer.opponents += "AmbushRaider"
        farmer.triggerPvpHit(raider, damage = 14f)
        rescueTick = stepStasisRescueLoop(farmer, watcher, baseHome)
        raider.discard()

        assertTrue(rescueTick in 1..40, "stasis rescue warped farmer home rapidly (tick=$rescueTick)")
        assertEquals(1, watcherSmp.partyMetrics.stasisRescues, "watcher recorded 1 stasis rescue")
        assertEquals(false, world.getBlockState(trapdoorPos).getOptionalValue(BlockStateProperties.OPEN))
        verifyPartyTpaRescueAndTrapDeny(watcher, watcherSmp)

        LOGGER.info(
            "BENCHMARK[STASIS_TPA_RESCUE] rescueTicks={} footBaselineTicks={} speedupX={} " +
                "stasisRescues={} allyTpaAccepted={} trapDenied={}",
            rescueTick,
            footWalkBaselineTicks,
            "%.1f".format(footWalkBaselineTicks.toDouble() / rescueTick.coerceAtLeast(1)),
            watcherSmp.partyMetrics.stasisRescues,
            watcherSmp.partyMetrics.tpaAccepted,
            watcherSmp.partyMetrics.tpaDenied,
        )
    }

    private fun buildStasisWorld(trapdoorPos: BlockPos): Pair<TestWorld, TestLevel> {
        val world = TestWorld()
            .fill(290, 4, 290, 315, 9, 315, McBlocks.STONE.defaultBlockState())
            .fill(295, 10, 295, 310, 13, 310, McBlocks.AIR.defaultBlockState())
            .fill(450, 4, 450, 470, 9, 470, McBlocks.STONE.defaultBlockState())
            .fill(450, 10, 450, 470, 13, 470, McBlocks.AIR.defaultBlockState())
        world.set(
            trapdoorPos.x,
            trapdoorPos.y,
            trapdoorPos.z,
            McBlocks.OAK_TRAPDOOR.defaultBlockState().setValue(McTrapDoorBlock.OPEN, true),
        )
        return world to TestLevel(world)
    }

    private fun createStasisPartySmp(
        self: MockSmpServer,
        ally: MockSmpServer,
        baseHome: BlockPos,
        trapdoorPos: BlockPos,
        isWatcher: Boolean,
    ): Smp {
        val role = if (isWatcher) Role.WATCHER else Role.FARMER
        val chambers = if (isWatcher) listOf(StasisChamber(ally.playerName, trapdoorPos)) else emptyList()
        return Smp(
            self.senses,
            r12Options(Mode.COOP),
            StashState(home = baseHome),
            restock = RestockOptions(enabled = false),
            party = PartyOptions(role = role, trustedTeammates = setOf(ally.playerName)),
        ).withStasisRescue(StasisOptions(enabled = true, chambers = chambers))
    }

    private fun stepStasisRescueLoop(farmer: MockSmpServer, watcher: MockSmpServer, baseHome: BlockPos): Int {
        val forwarded = HashSet<Int>()
        var rescueTick = -1
        for (t in 1..80) {
            farmer.tick()
            farmer.commandLog.forEachIndexed { idx, cmd ->
                if (idx !in forwarded && cmd.startsWith("/tc ")) {
                    forwarded += idx
                    watcher.round3.emitChat(farmer.playerName, cmd.removePrefix("/tc "))
                }
            }
            watcher.tick()
            if (rescueTick < 0 && baseHome.closerToCenterThan(farmer.mcPlayer.position().toAgent(), 4.0)) {
                rescueTick = t
            }
        }
        return rescueTick
    }

    private fun verifyPartyTpaRescueAndTrapDeny(watcher: MockSmpServer, watcherSmp: Smp) {
        watcher.round3.emitMessage("FieldFarmer has requested to teleport to you.")
        watcher.round3.emitMessage("RandomTrapper sent a tpahere request.")
        repeat(6) { watcher.tick() }
        assertTrue(watcherSmp.partyMetrics.tpaAccepted >= 1, "accepted trusted ally /tpa while holding loot")
        assertTrue(watcherSmp.partyMetrics.tpaDenied >= 1, "strictly denied untrusted /tpahere trap")
    }

    private fun seedGrindstoneScenario(server: MockSmpServer) {
        server.world.set(301, 10, 300, McBlocks.GRINDSTONE.defaultBlockState())
        server.world.set(302, 10, 300, McBlocks.ENCHANTING_TABLE.defaultBlockState())
        server.mcPlayer.experienceLevel = 0
        server.round12.xpLevelsPerItem = 6
        server.round11.enchantTopRowCost = 16
        server.giveItem(Items.DIAMOND_SWORD, 1)
        server.giveItem(EnchantingLoop.LAPIS_LAZULI, 12)
        // Keeper Mending diamond chestplate + Mending book MUST stay untouched
        server.mcPlayer.setItemSlot(
            McEquipmentSlot.CHEST,
            MockSmpRound10.enchantedGear(
                server.level,
                Items.DIAMOND_CHESTPLATE,
                enchants = arrayOf(McEnchantments.MENDING to 1),
            ),
        )
        server.mcPlayer.inventory.add(
            MockSmpRound10.enchantedBook(server.level, McEnchantments.MENDING to 1),
        )
        // Trash mob-grinder drops + low-tier junk book -> recycled for 18 XP levels
        server.mcPlayer.inventory.add(
            MockSmpRound10.enchantedGear(
                server.level,
                Items.IRON_SWORD,
                enchants = arrayOf(McEnchantments.SMITE to 1),
            ),
        )
        server.mcPlayer.inventory.add(
            MockSmpRound10.enchantedGear(
                server.level,
                Items.BOW,
                enchants = arrayOf(McEnchantments.PUNCH to 1),
            ),
        )
        server.mcPlayer.inventory.add(
            MockSmpRound10.enchantedBook(server.level, McEnchantments.BANE_OF_ARTHROPODS to 1),
        )
    }

    private fun seedNetheriteSupplyChain(server: MockSmpServer) {
        server.world.set(301, 10, 300, McBlocks.BLAST_FURNACE.defaultBlockState())
        server.world.set(301, 10, 301, McBlocks.CRAFTING_TABLE.defaultBlockState())
        server.world.set(302, 10, 300, McBlocks.SMITHING_TABLE.defaultBlockState())
        server.menus.furnaceState().stationPos = BlockPos(301, 10, 300)
        server.menus.furnaceState().setSlot(0, McItemStack(NetheriteCrafting.ANCIENT_DEBRIS.toMinecraft(), 4))
        server.menus.furnaceState().setSlot(1, McItemStack(Items.COAL.toMinecraft(), 8))
        server.mcPlayer.setItemSlot(McEquipmentSlot.CHEST, McItemStack(Items.DIAMOND_CHESTPLATE.toMinecraft(), 1))
        server.giveItem(Items.GOLD_INGOT, 4)
        server.giveItem(SmithingUpgrade.NETHERITE_UPGRADE_TEMPLATE, 1)
        server.giveItem(Items.DIAMOND, 7)
        server.giveItem(NetheriteCrafting.NETHERRACK, 1)
        server.giveItem(Items.COAL, 4)
    }

    private fun makePartyBot(name: String, home: BlockPos, world: TestWorld, level: TestLevel): MockSmpServer =
        MockSmpServer(
            mode = Mode.COOP,
            startingBalance = 2_000.0,
            sharedEnv = SharedWorldEnv(world, level, HashMap(), name),
        ).apply {
            serverHome = home
            mcPlayer.snapTo(home.x + 0.5, home.y.toDouble(), home.z + 0.5, 0f, 0f)
            mcPlayer.setOnGround(true)
        }

    private fun homeServer(balance: Double): Pair<MockSmpServer, BlockPos> {
        val home = BlockPos(300, 10, 300)
        val server = MockSmpServer(mode = Mode.ECONOMY, startingBalance = balance).apply {
            serverHome = home
            mcPlayer.snapTo(home.x + 0.5, home.y.toDouble(), home.z + 0.5, 0f, 0f)
            mcPlayer.setOnGround(true)
        }
        return server to home
    }

    private fun r12Options(mode: Mode = Mode.ECONOMY): Options = Options(
        mode = mode,
        stash = StashOptions(minStashItems = 999),
        economy = EconomyOptions(
            reserveBalance = 500.0,
            live = LiveMarketOptions(scanIntervalTicks = 9_999),
        ),
        farm = FarmOptions(dryKelp = false),
    )

    private companion object {
        val LOGGER = LoggerFactory.getLogger(SmpRound12ScenariosTest::class.java)
    }
}
