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
package net.ccbluex.agent.skills.fight;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * @agent claude-opus-5-6
 */
final class TacticsFromJavaTest {

    @Test
    void scoresAreAddedRemovedAndWeighed() {
        List<Factor<Maneuver>> moves = new ArrayList<>(Tactics.DEFAULT.getMoves());
        moves.removeIf(score -> score.getName().equals("weave"));
        moves.replaceAll(score -> score.getName().equals("void") ? score.withWeight(4.0) : score);
        moves.addFirst(new Factor<>("west", 0.5, move -> -move.getPosition().x));

        Tactics tactics = Tactics.DEFAULT.withMoves(moves);

        assertEquals("west", tactics.getMoves().getFirst().getName());
        assertEquals(Tactics.DEFAULT.getMoves().size(), tactics.getMoves().size());
        assertSame(Tactics.DEFAULT.getTargets(), tactics.getTargets());
    }
}
