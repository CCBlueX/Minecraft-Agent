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

import kotlin.coroutines.Continuation;
import kotlin.coroutines.CoroutineContext;
import kotlin.coroutines.EmptyCoroutineContext;
import net.ccbluex.agent.bukkit.Bot;
import net.ccbluex.agent.bukkit.SmpBotStatus;
import net.ccbluex.agent.bukkit.SmpHost;
import net.ccbluex.agent.math.BlockPos;
import net.ccbluex.agent.skills.SnapshotFile;
import net.ccbluex.agent.skills.games.smp.BasesSnapshot;
import net.ccbluex.agent.skills.games.smp.Commands;
import net.ccbluex.agent.skills.games.smp.FarmSource;
import net.ccbluex.agent.skills.games.smp.FarmYield;
import net.ccbluex.agent.skills.games.smp.MarketSnapshot;
import net.ccbluex.agent.skills.games.smp.PartyOptions;
import net.ccbluex.agent.skills.games.smp.Role;
import net.ccbluex.agent.skills.games.smp.ServerEvent;
import net.ccbluex.agent.skills.games.smp.Session;
import net.ccbluex.agent.skills.games.smp.ShulkerCatalog;
import net.ccbluex.agent.skills.games.smp.ShulkerEntry;
import net.ccbluex.agent.skills.games.smp.ShulkerKind;
import net.ccbluex.agent.skills.games.smp.ShulkerLocation;
import net.ccbluex.agent.skills.games.smp.Smp;
import net.ccbluex.agent.skills.games.smp.SmpConfig;
import net.ccbluex.agent.skills.games.smp.SmpSnapshot;
import net.ccbluex.agent.skills.games.smp.StashState;
import net.ccbluex.agent.skills.games.smp.Stat;
import net.ccbluex.agent.skills.games.smp.StatusKind;
import net.ccbluex.agent.skills.games.smp.StatusRules;
import net.ccbluex.agent.skills.games.smp.Task;
import net.ccbluex.agent.skills.games.smp.TeleportCommands;
import net.ccbluex.agent.skills.market.AuctionBook;
import net.ccbluex.agent.skills.market.ExposureLimits;
import net.ccbluex.agent.skills.market.FairValueTracker;
import net.ccbluex.agent.skills.market.Listing;
import net.ccbluex.agent.skills.market.ListingSource;
import net.ccbluex.agent.skills.market.PartyMarketLedger;
import net.ccbluex.agent.skills.stations.Anvil;
import net.ccbluex.agent.skills.stations.Brewing;
import net.ccbluex.agent.skills.stations.Enchanting;
import net.ccbluex.agent.skills.stations.Grindstone;
import net.ccbluex.agent.skills.stations.NetheriteCrafting;
import net.ccbluex.agent.skills.stations.Smithing;
import net.ccbluex.agent.skills.stations.Stasis;
import net.ccbluex.agent.skills.stations.StasisChamber;
import net.ccbluex.agent.skills.stations.Station;
import net.ccbluex.agent.skills.stations.VillagerTrades;
import net.ccbluex.agent.world.Level;
import net.ccbluex.agent.world.item.ItemStack;
import net.ccbluex.agent.world.item.Items;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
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
 * Runs SMP bots from a plugin written in Java.
 *
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
class SmpPaperJavaInteropTest {
    private static final StashState OVERWORLD_BASE = new StashState(
        new BlockPos(120, 12, 120), new BlockPos(121, 12, 120), true, 10, new BlockPos(120, 14, 120), Level.OVERWORLD
    );

    @Test
    void attachesABotWithItsOwnTaskStationAndRules(@TempDir File dir) {
        Task greeting = Task.ticking(
            "Greeting",
            session -> session.done("Greeting") == 0,
            session -> {
                session.getSenses().sendCommand("/say hello");
                session.record(Stat.TEAM_ALERTS);
                return true;
            }
        );
        SmpConfig config = new SmpConfig()
            .withCommands(new Commands(new TeleportCommands("/rtp")))
            .withRules(new StatusRules().with(StatusKind.BALANCE, "balance:\\s*(?<value>.+)"))
            .withParty(new PartyOptions(Role.TRADER, Set.of("JavaPartner")))
            .withStash(OVERWORLD_BASE)
            .withTask(greeting, "RenewingKit")
            .withStations(Station.ticking(
                "Composting", (agent, center) -> center.equals(OVERWORLD_BASE.getHome()), (agent, center) -> true
            ))
            .withoutTasks("Patrolling", "Sheltering");

        StubServer server = new StubServer();
        SmpHost host = new SmpHost(dir, config).bind(server.getBots());
        List<String> commands = new ArrayList<>();
        Bot bot = server.spawn("JavaPaperBot");
        Smp smp = host.attach(bot, config, commands::add);
        assertEquals(
            List.of(new ServerEvent.BalanceUpdated(1_500.0)),
            smp.onServerMessage("§eBalance: §a$1.5K")
        );
        Session session = server.begin(bot).getSession();
        assertNotNull(session);
        assertEquals(1_500.0, smp.snapshot().getMarket().getBalance());
        assertEquals(OVERWORLD_BASE, session.getStash());

        List<String> names = smp.getConfig().getTasks().stream().map(Task::getName).toList();
        assertEquals(names.indexOf("RenewingKit") - 1, names.indexOf("Greeting"));
        assertEquals(names.indexOf("RenewingKit") + 1, names.indexOf("Composting"));
        assertFalse(names.contains("Patrolling"));

        assertTrue(greeting.canUse(session));
        Object greeted = greeting.run(session, new DirectContinuation());
        assertEquals(1, greeted);
        assertEquals(List.of("/say hello"), commands);
        assertEquals(1, session.count(Stat.TEAM_ALERTS));
        Task composting = smp.getConfig().getTasks().get(names.indexOf("Composting"));
        assertTrue(composting.canUse(session));
        assertEquals(1, composting.run(session, new DirectContinuation()));

        SmpBotStatus status = host.statusOf("JavaPaperBot");
        assertNotNull(status);
        assertEquals(Role.TRADER, status.getRole());
        assertTrue(status.toString().startsWith("JavaPaperBot [trader]"));
        assertNull(host.statusOf("Missing"));
        assertTrue(host.detach("JavaPaperBot"));
        assertTrue(host.statusAll().isEmpty());
        host.close();
        assertEquals(1, dir.listFiles((folder, name) -> name.equals("JavaPaperBot-smp.json")).length);
    }

    @Test
    void addsEveryBuiltInStation() {
        Stasis stasis = new Stasis(List.of(new StasisChamber("JavaAlly", new BlockPos(10, 64, 10))));
        Station[] stations = {
            new Brewing(), new VillagerTrades(), new Anvil(), new Smithing(6.0, true), new Enchanting(),
            new Grindstone(), new NetheriteCrafting(), stasis,
        };
        List<String> names = new SmpConfig().withStations(stations).getTasks().stream().map(Task::getName).toList();
        for (Station station : stations) {
            assertEquals(1, Collections.frequency(names, station.getName()), station.getName());
        }
        assertEquals(names.indexOf("Evacuating") + 1, names.indexOf("Stasis"));
    }

    @Test
    void readsASnapshotBackAndFallsBackToTheSaveBefore(@TempDir File dir) throws IOException {
        StashState nether = new StashState(
            new BlockPos(15, 64, 15), new BlockPos(16, 64, 15), false, 4, null, Level.NETHER
        );
        ShulkerCatalog catalog = new ShulkerCatalog();
        catalog.record(new ShulkerEntry(
            "pvp-kit-1", ShulkerKind.PVP_KIT, ShulkerLocation.ENDER_CHEST, Level.OVERWORLD, null, 12, 50L
        ));
        BasesSnapshot bases = new BasesSnapshot(
            Map.of(Level.OVERWORLD, OVERWORLD_BASE, Level.NETHER, nether), OVERWORLD_BASE.getHome(), null, true
        );
        Map<FarmSource, FarmYield> yields = Map.of(FarmSource.SPAWNER, new FarmYield(1_200.0, 200L));
        SmpSnapshot first = new SmpSnapshot(
            bases, new AuctionBook.Snapshot(), new MarketSnapshot(), yields, catalog.snapshot(), 120L
        );
        SmpSnapshot second = new SmpSnapshot(
            bases, first.getAuctions(), first.getMarket(), yields, first.getShulkers(), 240L
        );

        SnapshotFile<SmpSnapshot> file = new SnapshotFile<>(SmpSnapshot.class, new File(dir, "java-snapshot.json"));
        file.save(first);
        file.flush();
        file.save(second);
        file.flush();
        assertEquals(second, file.load().join());
        assertEquals(7_200.0, second.getFarmYields().get(FarmSource.SPAWNER).getPerMinute(), 1e-6);

        Files.writeString(file.getFile().toPath(), "{corrupt-truncated");
        assertEquals(first, file.load().join());
        Files.writeString(file.getBackup().toPath(), "corrupt");
        assertNull(file.load().join());
    }

    @Test
    void sharesALedgerThatSurvivesARestart(@TempDir File dir) {
        PartyMarketLedger ledger = new PartyMarketLedger();
        SmpHost host = new SmpHost(dir, new SmpConfig().withLedger(ledger));
        ledger.register("JavaTraderA");
        Listing listing = new Listing("ah-1", ItemStack.EMPTY, 250.0, ListingSource.AUCTION);
        assertTrue(ledger.claim(listing, "JavaTraderA", 10L));
        assertFalse(ledger.claim(listing, "JavaTraderB", 20L));
        assertEquals(1, ledger.getCollisionsPrevented());
        host.close();

        PartyMarketLedger restored = new PartyMarketLedger(new FairValueTracker());
        new SmpHost(dir, new SmpConfig().withLedger(restored)).close();
        assertTrue(restored.isMember("JavaTraderA"));
        assertEquals(0, restored.getFairValue().getTrackedItems());
        double budget = new ExposureLimits(0.35, 0.75, 0.15)
            .budgetFor(Items.DIAMOND, 2_000.0, 200.0, Collections.emptyMap());
        assertEquals(700.0, budget, 1e-6);
    }

    /**
     * For a task that is done in the first tick, so nothing ever resumes it.
     *
     * @agent claude-opus-5-6
     */
    private static final class DirectContinuation implements Continuation<Integer> {
        @Override
        public CoroutineContext getContext() {
            return EmptyCoroutineContext.INSTANCE;
        }

        @Override
        public void resumeWith(Object result) {
            throw new AssertionError("Nothing should wait here");
        }
    }
}
