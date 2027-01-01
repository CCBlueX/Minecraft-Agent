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

package net.ccbluex.agent.v26_4_1.paper;

import net.ccbluex.agent.bukkit.SmpBotStatus;
import net.ccbluex.agent.bukkit.SmpHost;
import net.ccbluex.agent.bukkit.SmpHostConfig;
import net.ccbluex.agent.math.BlockPos;
import net.ccbluex.agent.skills.games.smp.AnvilOptions;
import net.ccbluex.agent.skills.games.smp.AnvilUpgrade;
import net.ccbluex.agent.skills.games.smp.ArmorMaintenance;
import net.ccbluex.agent.skills.games.smp.BrewOptions;
import net.ccbluex.agent.skills.games.smp.BrewSupply;
import net.ccbluex.agent.skills.games.smp.BrewTarget;
import net.ccbluex.agent.skills.games.smp.ChestMode;
import net.ccbluex.agent.skills.games.smp.Commands;
import net.ccbluex.agent.skills.games.smp.DimensionResourceKind;
import net.ccbluex.agent.skills.games.smp.EnchantingLoop;
import net.ccbluex.agent.skills.games.smp.EnchantingOptions;
import net.ccbluex.agent.skills.games.smp.FarmRanker;
import net.ccbluex.agent.skills.games.smp.FarmSourceKind;
import net.ccbluex.agent.skills.games.smp.FarmYieldReport;
import net.ccbluex.agent.skills.games.smp.GrindstoneLoop;
import net.ccbluex.agent.skills.games.smp.GrindstoneOptions;
import net.ccbluex.agent.skills.games.smp.KitCrafting;
import net.ccbluex.agent.skills.games.smp.LevelSenses;
import net.ccbluex.agent.skills.games.smp.MarketSnapshot;
import net.ccbluex.agent.skills.games.smp.NetheriteCraftOptions;
import net.ccbluex.agent.skills.games.smp.NetheriteCrafting;
import net.ccbluex.agent.skills.games.smp.PartyOptions;
import net.ccbluex.agent.skills.games.smp.PartySnapshot;
import net.ccbluex.agent.skills.games.smp.PortalSafety;
import net.ccbluex.agent.skills.games.smp.RestockOptions;
import net.ccbluex.agent.skills.games.smp.Role;
import net.ccbluex.agent.skills.games.smp.ShulkerCatalog;
import net.ccbluex.agent.skills.games.smp.ShulkerEntry;
import net.ccbluex.agent.skills.games.smp.ShulkerKind;
import net.ccbluex.agent.skills.games.smp.ShulkerLocation;
import net.ccbluex.agent.skills.games.smp.SmithingOptions;
import net.ccbluex.agent.skills.games.smp.SmithingUpgrade;
import net.ccbluex.agent.skills.games.smp.SmpBrewing;
import net.ccbluex.agent.skills.games.smp.SmpSnapshot;
import net.ccbluex.agent.skills.games.smp.SmpSnapshotCodec;
import net.ccbluex.agent.skills.games.smp.SmpSnapshotStore;
import net.ccbluex.agent.skills.games.smp.SnapshotCheckpointOptions;
import net.ccbluex.agent.skills.games.smp.StasisChamber;
import net.ccbluex.agent.skills.games.smp.StasisOptions;
import net.ccbluex.agent.skills.games.smp.StasisRescue;
import net.ccbluex.agent.skills.games.smp.StashSnapshot;
import net.ccbluex.agent.skills.games.smp.StashState;
import net.ccbluex.agent.skills.games.smp.VillagerHall;
import net.ccbluex.agent.skills.games.smp.VillagerOptions;
import net.ccbluex.agent.skills.games.smp.VillagerRestockTracker;
import net.ccbluex.agent.skills.games.smp.VoidRecoveryAction;
import net.ccbluex.agent.skills.market.AuctionBookSnapshot;
import net.ccbluex.agent.skills.market.ExposureLimits;
import net.ccbluex.agent.skills.market.FairValueOptions;
import net.ccbluex.agent.skills.market.FairValueTracker;
import net.ccbluex.agent.skills.market.MarketExposure;
import net.ccbluex.agent.skills.market.PartyMarketLedger;
import net.ccbluex.agent.skills.market.PartyMarketLedgerSnapshot;
import net.ccbluex.agent.skills.market.PartyMarketLedgerStore;
import net.ccbluex.agent.world.Level;
import net.ccbluex.agent.world.MerchantOffer;
import net.ccbluex.agent.world.item.ItemStack;
import net.ccbluex.agent.world.item.Items;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies Java interoperability of [SmpSnapshotCodec], [LevelSenses.Profile], [FairValueTracker] and [PortalSafety]
 * on the Paper module.
 *
 * @agent gemini-4-neon
 */
class SmpPaperJavaInteropTest {

    @Test
    void javaCallersEncodeSaveLoadSnapshotAndInvokeSmpHelpers(@TempDir File dir) {
        StashState ow = new StashState(
            new BlockPos(120, 12, 120),
            new BlockPos(121, 12, 120),
            true,
            10,
            new BlockPos(120, 14, 120),
            Level.OVERWORLD
        );
        StashState nether = new StashState(
            new BlockPos(15, 64, 15),
            new BlockPos(16, 64, 15),
            false,
            4,
            null,
            Level.NETHER
        );
        StashSnapshot stashSnap = new StashSnapshot(
            ow,
            ow.getHome(),
            null,
            true,
            Collections.emptySet(),
            Level.OVERWORLD,
            Map.of(Level.OVERWORLD, ow, Level.NETHER, nether)
        );
        SmpSnapshot snapshot = new SmpSnapshot(
            stashSnap,
            new AuctionBookSnapshot(),
            new MarketSnapshot(),
            new PartySnapshot(Role.GENERAL, Set.of("JavaAlly")),
            250L
        );

        File file = new File(dir, "java-snapshot.json");
        SmpSnapshotCodec.save(file, snapshot);
        SmpSnapshot loaded = SmpSnapshotCodec.load(file);

        assertNotNull(loaded);
        assertEquals(ow, loaded.getStash().stashFor(Level.OVERWORLD));
        assertEquals(nether, loaded.getStash().stashFor(Level.NETHER));
        assertNull(SmpSnapshotCodec.decode("corrupt"));

        FairValueTracker tracker = new FairValueTracker(new FairValueOptions());
        tracker.advanceTo(1_200L);
        assertEquals(0, tracker.getTrackedItemCount());

        LevelSenses.Profile profile = new LevelSenses.Profile(
            "JavaPaperBot",
            Commands.NONE
        );
        assertEquals("JavaPaperBot", profile.getOwnName());
        assertEquals(PartyOptions.class, profile.getParty().getClass());
        assertEquals(DimensionResourceKind.END_CHORUS, PortalSafety.recommendedResourceKind(Level.END));
    }

    @Test
    void javaCallersUseSnapshotStoreBakRecoveryAndExposureLimits(@TempDir File dir) throws IOException {
        File file = new File(dir, "java-store.json");
        SmpSnapshotStore store = new SmpSnapshotStore(file);
        SmpSnapshot v1 = new SmpSnapshot(
            new StashSnapshot(new StashState(new BlockPos(50, 12, 50), new BlockPos(51, 12, 50))),
            new AuctionBookSnapshot(),
            new MarketSnapshot(),
            new PartySnapshot(Role.TRADER, Set.of("JavaMate")),
            120L
        );
        SmpSnapshot v2 = new SmpSnapshot(
            v1.getStash(),
            v1.getAuctions(),
            v1.getMarket(),
            v1.getParty(),
            240L
        );
        assertTrue(store.save(v1));
        assertTrue(store.save(v2));
        assertEquals(2, store.getSaveCount());

        Files.writeString(file.toPath(), "{corrupt-truncated");
        SmpSnapshot recovered = store.load();
        assertNotNull(recovered);
        assertEquals(1, store.getBackupRecoveries());
        assertEquals(120L, recovered.getSavedAtTicks());
        assertNotNull(SmpSnapshotCodec.load(file));

        ExposureLimits limits = new ExposureLimits(0.35, 0.75, 0.15);
        double budget = MarketExposure.availableBudgetFor(
            Items.DIAMOND,
            2_000.0,
            200.0,
            Collections.emptyMap(),
            limits
        );
        assertEquals(700.0, budget, 1e-6);
        assertEquals(600, new SnapshotCheckpointOptions().getIntervalTicks());
        assertEquals(VoidRecoveryAction.PEARL_BACK, VoidRecoveryAction.valueOf("PEARL_BACK"));
    }

    @Test
    void javaCallersUseSmpHostPartyLedgerFarmRankerAndArmorMaintenance(@TempDir File dir) {
        PartyMarketLedger ledger = new PartyMarketLedger();
        ledger.registerMember("JavaTraderA");
        assertTrue(ledger.tryClaimListing("ah-1", "JavaTraderA", 10L));
        assertFalse(ledger.tryClaimListing("ah-1", "JavaTraderB", 20L));
        assertEquals(1, ledger.getDuplicateBidsPrevented());
        assertTrue(ledger.isPartySeller("JavaTraderA"));

        SmpHost host = new SmpHost(dir, new SnapshotCheckpointOptions(), ledger);
        assertEquals("JavaTraderA-smp.json", host.snapshotFileFor("JavaTraderA").getName());
        assertEquals(0, host.saveAll());
        host.close();

        FarmRanker ranker = new FarmRanker();
        ranker.record(FarmSourceKind.CROP_FARM, 200.0, 200L);
        ranker.record(FarmSourceKind.SPAWNER_GRINDER, 900.0, 200L);
        assertEquals(
            FarmSourceKind.SPAWNER_GRINDER,
            ranker.bestAvailable(List.of(FarmSourceKind.CROP_FARM, FarmSourceKind.SPAWNER_GRINDER))
        );
        assertEquals(ChestMode.ELYTRA, ChestMode.valueOf("ELYTRA"));
        assertEquals("minecraft:experience_bottle", ArmorMaintenance.EXPERIENCE_BOTTLE.getId());
    }

    @Test
    void javaCallersUseLedgerStoreV3YieldsBrewOptionsAndKitCrafting(@TempDir File dir) throws IOException {
        File ledgerFile = new File(dir, "java-ledger.json");
        PartyMarketLedgerStore ledgerStore = new PartyMarketLedgerStore(ledgerFile);
        PartyMarketLedger ledger = new PartyMarketLedger();
        ledger.registerMember("JavaTrader1");
        ledger.tryClaimListing("j-1", "JavaTrader1", 10L);
        ledger.tryClaimListing("j-1", "JavaTrader2", 15L);
        assertTrue(ledgerStore.saveFrom(ledger, 100L));
        assertTrue(ledgerStore.saveFrom(ledger, 200L));
        Files.writeString(ledgerFile.toPath(), "{corrupt-java");

        PartyMarketLedger restored = new PartyMarketLedger();
        assertTrue(ledgerStore.restoreInto(restored));
        assertEquals(1, ledgerStore.getBackupRecoveries());
        assertEquals(1, restored.getDuplicateBidsPrevented());
        assertTrue(restored.isPartySeller("JavaTrader1"));

        PartyMarketLedgerSnapshot snap = restored.snapshot(250L);
        assertEquals(1, snap.getVersion());

        SmpSnapshot v3 = new SmpSnapshot(
            new StashSnapshot(),
            new AuctionBookSnapshot(),
            new MarketSnapshot(),
            new PartySnapshot(),
            300L,
            3,
            List.of(new FarmYieldReport(FarmSourceKind.SPAWNER_GRINDER, 1200.0, 200L, 7200.0))
        );
        SmpSnapshot decoded = SmpSnapshotCodec.decode(SmpSnapshotCodec.encode(v3));
        assertNotNull(decoded);
        assertEquals(3, decoded.getVersion());
        assertEquals(1, decoded.getFarmYields().size());

        BrewOptions brew = new BrewOptions(true);
        assertTrue(brew.getEnabled());
        assertEquals(BrewTarget.FIRE_RESISTANCE, brew.getTargets().get(0));
        assertEquals("minecraft:brewing_stand", SmpBrewing.BREWING_STAND_BLOCK.getId());
        assertEquals("minecraft:blaze_powder", KitCrafting.BLAZE_POWDER.getId());
    }

    @Test
    void javaCallersConfigureFluentSmpHostAndUseRound10Models(@TempDir File dir) {
        SmpHostConfig config = SmpHostConfig.builder()
            .withRestock(new RestockOptions(false))
            .withFairValue(new FairValueOptions())
            .withBrewing(new BrewOptions(true))
            .withVillagerHall(new VillagerOptions(true))
            .withAnvilUpgrade(new AnvilOptions(true))
            .withParty(new PartyOptions(Role.TRADER, Set.of("JavaPartner")))
            .withInitialStash(new StashState(new BlockPos(20, 64, 20), new BlockPos(21, 64, 20)));

        assertTrue(config.getBrewing().getEnabled());
        assertTrue(config.getVillagerHall().getEnabled());
        assertTrue(config.getAnvilUpgrade().getEnabled());
        assertNotNull(config.getParty());
        assertEquals(Role.TRADER, config.getParty().getRole());

        SmpHost host = new SmpHost(dir, new SnapshotCheckpointOptions(), new PartyMarketLedger())
            .withFairValue(new FairValueOptions())
            .withBrewing(new BrewOptions(true))
            .withVillagerHall(new VillagerOptions(true))
            .withAnvilUpgrade(new AnvilOptions(true))
            .withParty(new PartyOptions(Role.FARMER));
        assertEquals(0, host.saveAll());
        host.close();

        assertEquals("minecraft:glass_bottle", BrewSupply.GLASS_BOTTLE.getId());
        assertEquals("minecraft:enchanted_book", VillagerHall.ENCHANTED_BOOK.getId());
        assertEquals("minecraft:anvil", AnvilUpgrade.ANVIL_ITEM.getId());
        MerchantOffer offer = new MerchantOffer(ItemStack.EMPTY, ItemStack.EMPTY, ItemStack.EMPTY, 0, 12);
        assertFalse(offer.isOutOfStock());
    }

    @Test
    void javaCallersUseRound11SmithingEnchantingV4CatalogAndRoleParsing(@TempDir File dir) {
        SmpHostConfig config = SmpHostConfig.builder()
            .withSmithingUpgrade(new SmithingOptions(true))
            .withEnchantingLoop(new EnchantingOptions(true))
            .withParty(new PartyOptions(SmpHostConfig.parseRole("trader")));
        assertTrue(config.getSmithingUpgrade().getEnabled());
        assertTrue(config.getEnchantingLoop().getEnabled());
        assertEquals(Role.FARMER, SmpHostConfig.parseRole("farmer"));
        assertNull(SmpHostConfig.parseRole("invalid"));

        SmpHost host = new SmpHost(dir)
            .withSmithingUpgrade(new SmithingOptions(true))
            .withEnchantingLoop(new EnchantingOptions(true));
        assertTrue(host.getDefaultConfig().getSmithingUpgrade().getEnabled());
        host.close();

        ShulkerCatalog catalog = new ShulkerCatalog();
        catalog.record(new ShulkerEntry("pvp-kit-1", ShulkerKind.PVP_KIT, ShulkerLocation.ENDER_CHEST, Level.OVERWORLD, null, 12, 50L));
        SmpSnapshot v4 = new SmpSnapshot(
            new StashSnapshot(),
            new AuctionBookSnapshot(),
            new MarketSnapshot(),
            new PartySnapshot(),
            400L,
            SmpSnapshot.CURRENT_VERSION,
            Collections.emptyList(),
            catalog.snapshot()
        );
        SmpSnapshot decoded = SmpSnapshotCodec.decode(SmpSnapshotCodec.encode(v4));
        assertNotNull(decoded);
        assertEquals(4, decoded.getVersion());
        assertEquals(1, decoded.getShulkerCatalog().size());

        VillagerRestockTracker restock = new VillagerRestockTracker();
        restock.markDepleted(7, 100L, 600L);
        assertTrue(restock.isDepleted(7, 200L));
        assertFalse(restock.isDepleted(7, 700L));
        assertEquals("minecraft:netherite_ingot", SmithingUpgrade.NETHERITE_INGOT.getId());
        assertEquals("minecraft:lapis_lazuli", EnchantingLoop.LAPIS_LAZULI.getId());
    }

    @Test
    void javaCallersUseRound12GrindstoneNetheriteStasisAndStatusTelemetry(@TempDir File dir) {
        StasisChamber chamber = new StasisChamber("JavaAlly", new BlockPos(10, 64, 10));
        SmpHostConfig config = SmpHostConfig.builder()
            .withGrindstone(new GrindstoneOptions(true))
            .withNetheriteCrafting(new NetheriteCraftOptions(true))
            .withStasisRescue(new StasisOptions(true, List.of(chamber)));
        assertTrue(config.getGrindstone().getEnabled());
        assertTrue(config.getNetheriteCrafting().getEnabled());
        assertTrue(config.getStasisRescue().getEnabled());
        assertEquals(
            "JavaAlly",
            StasisRescue.parseSosTeammate("SOS RESCUE: JavaAlly ambushed - pull stasis", Set.of("JavaAlly"))
        );
        assertEquals("minecraft:grindstone", GrindstoneLoop.GRINDSTONE_ITEM.getId());
        assertEquals("minecraft:netherite_scrap", NetheriteCrafting.NETHERITE_SCRAP.getId());

        SmpHost host = new SmpHost(dir)
            .withGrindstone(new GrindstoneOptions(true))
            .withNetheriteCrafting(new NetheriteCraftOptions(true))
            .withStasisRescue(new StasisOptions(true));
        assertTrue(host.statusAll().isEmpty());
        assertNull(host.statusOf("Missing"));
        SmpBotStatus sample = new SmpBotStatus("OpsBot", Role.TRADER, "Trading", Level.OVERWORLD, 5000.0, 1200.0);
        assertTrue(sample.formatLine().contains("OpsBot [trader]"));
        host.close();
    }
}
