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

import net.ccbluex.agent.math.BlockPos;
import net.ccbluex.agent.skills.games.smp.Commands;
import net.ccbluex.agent.skills.games.smp.DimensionResourceKind;
import net.ccbluex.agent.skills.games.smp.LevelSenses;
import net.ccbluex.agent.skills.games.smp.MarketSnapshot;
import net.ccbluex.agent.skills.games.smp.PartyOptions;
import net.ccbluex.agent.skills.games.smp.PartySnapshot;
import net.ccbluex.agent.skills.games.smp.PortalSafety;
import net.ccbluex.agent.skills.games.smp.Role;
import net.ccbluex.agent.skills.games.smp.SmpSnapshot;
import net.ccbluex.agent.skills.games.smp.SmpSnapshotCodec;
import net.ccbluex.agent.skills.games.smp.StashSnapshot;
import net.ccbluex.agent.skills.games.smp.StashState;
import net.ccbluex.agent.skills.market.AuctionBookSnapshot;
import net.ccbluex.agent.skills.market.FairValueOptions;
import net.ccbluex.agent.skills.market.FairValueTracker;
import net.ccbluex.agent.world.Level;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.util.Collections;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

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
}
