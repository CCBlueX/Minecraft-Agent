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

package net.ccbluex.agent.skills.games.speedrun;

import net.ccbluex.agent.math.BlockPos;
import net.ccbluex.agent.pathfinder.MinecraftBootstrap;
import net.ccbluex.agent.pathfinder.TestWorld;
import net.ccbluex.agent.skills.SkillCalls;
import net.ccbluex.agent.skills.portal.PortalResult;
import net.ccbluex.agent.tick.TickScope;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The speedrun and its skills as Java calls them.
 *
 * @agent claude-opus-5-6
 */
final class SpeedrunFromJavaTest {

    private final SpeedrunHarness harness =
        new SpeedrunHarness(TestWorld.Companion.flat((x, z) -> true), new BlockPos(0, 1, 0));

    @BeforeAll
    static void bootstrap() {
        MinecraftBootstrap.INSTANCE.ensureInitialized();
    }

    @Test
    void aSkillCallsBackWithItsResult() {
        TickScope scope = new TickScope();
        List<PortalResult> results = new ArrayList<>();
        SkillCalls.castNetherPortal(harness.getAgent(), scope, 8, results::add);
        for (int i = 0; i < 40 && results.isEmpty(); i++) {
            scope.tick();
        }
        assertInstanceOf(PortalResult.Failed.class, results.getFirst());
    }

    @Test
    void aHostPlansAndPlaysItsOwnGoal() {
        List<String> heard = new ArrayList<>();
        SpeedrunStep water = new SpeedrunStep(SpeedrunSplit.OVERWORLD_GEAR, SpeedrunGoal.FillWater.INSTANCE);
        SpeedrunOptions options = new SpeedrunOptions(200)
            .withPlanner(state -> List.of(water))
            .withStructures(StructureLocator.fromSeed(9))
            .withTickedSkill(SpeedrunSplit.OVERWORLD_GEAR, (agent, goal) -> new GoalResult.Failed("dry"));
        Speedrun run = new Speedrun(options, new SpeedrunListener() {
            @Override
            public void goalDropped(@NotNull SpeedrunGoal goal, @NotNull String reason) {
                heard.add(reason);
            }
        });
        harness.getAgent().setGame(run);
        for (int i = 0; i < 50 && !run.isOver(); i++) {
            harness.getAgent().tick();
        }
        assertTrue(run.isOver());
        assertEquals(List.of("dry"), heard);
    }

    @Test
    void aSeedTellsWhereTheFortressesAre() {
        StructureLocator seeded = StructureLocator.fromSeed(9);
        BlockPos entry = new BlockPos(900, 64, -700);
        assertEquals(new BlockPos(1208, 64, -632), seeded.locate(StructureKind.FORTRESS, entry).getFirst());
        assertEquals(new BlockPos(552, 64, -776), seeded.locate(StructureKind.BASTION, entry).getFirst());
        assertEquals(List.of(), seeded.locate(StructureKind.VILLAGE, entry));
    }
}
