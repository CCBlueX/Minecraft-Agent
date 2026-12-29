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

package net.ccbluex.agent.v26_3.paper;

import net.ccbluex.agent.bukkit.SmpHost;
import net.ccbluex.agent.math.BlockPos;
import net.ccbluex.agent.skills.games.smp.ArmorMaintenance;
import net.ccbluex.agent.skills.games.smp.ChestMode;
import net.ccbluex.agent.skills.games.smp.Commands;
import net.ccbluex.agent.skills.games.smp.DimensionResourceKind;
import net.ccbluex.agent.skills.games.smp.FarmRanker;
import net.ccbluex.agent.skills.games.smp.FarmSourceKind;
import net.ccbluex.agent.skills.games.smp.LevelSenses;
import net.ccbluex.agent.skills.games.smp.MarketSnapshot;
import net.ccbluex.agent.skills.games.smp.PartyOptions;
import net.ccbluex.agent.skills.games.smp.PartySnapshot;
import net.ccbluex.agent.skills.games.smp.PortalSafety;
import net.ccbluex.agent.skills.games.smp.Role;
import net.ccbluex.agent.skills.games.smp.SmpSnapshot;
import net.ccbluex.agent.skills.games.smp.SmpSnapshotCodec;
import net.ccbluex.agent.skills.games.smp.SmpSnapshotStore;
import net.ccbluex.agent.skills.games.smp.SnapshotCheckpointOptions;
import net.ccbluex.agent.skills.games.smp.StashSnapshot;
import net.ccbluex.agent.skills.games.smp.StashState;
import net.ccbluex.agent.skills.games.smp.VoidRecoveryAction;
import net.ccbluex.agent.skills.market.AuctionBookSnapshot;
import net.ccbluex.agent.skills.market.ExposureLimits;
import net.ccbluex.agent.skills.market.FairValueOptions;
import net.ccbluex.agent.skills.market.FairValueTracker;
import net.ccbluex.agent.skills.market.MarketExposure;
import net.ccbluex.agent.skills.market.PartyMarketLedger;
import net.ccbluex.agent.world.Level;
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
}
