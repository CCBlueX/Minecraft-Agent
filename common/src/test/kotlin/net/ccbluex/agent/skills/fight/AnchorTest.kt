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

package net.ccbluex.agent.skills.fight

import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.skills.Personality
import net.ccbluex.agent.skills.SkillLevel
import net.ccbluex.agent.skills.TestInventories
import net.ccbluex.agent.skills.games.FakeAgentBody
import net.ccbluex.agent.skills.games.playerNamed
import net.ccbluex.agent.v26_4_1.toAgent
import net.minecraft.resources.ResourceKey
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.dimension.BuiltinDimensionTypes
import net.minecraft.world.level.dimension.DimensionType
import java.util.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Where a fighter keeps away from a respawn anchor.
 *
 * @agent claude-opus-5-6
 */
class AnchorTest {

    init {
        TestInventories.bootstrap()
    }

    private fun threat(dimension: ResourceKey<DimensionType>): Vec3? {
        val world = TestWorld.flat().set(2, 1, 0, Blocks.RESPAWN_ANCHOR.defaultBlockState())
        val level = TestLevel(world, dimension = dimension)
        val player = level.playerNamed("Me", Vec3(0.5, 1.0, 0.5))
        val rival = level.playerNamed("Rival", Vec3(6.5, 1.0, 0.5))
        val rules = Rules(skills = setOf(Skill.ANCHOR))
        val fight = BuiltInFight(FakeAgentBody(player), SkillLevel.HARD, Personality.BALANCED, rules, Random(1))
        return Anchor.nearbyThreat(fight, Vec3(0.5, 1.0, 0.5), rival.toAgent())
    }

    @Test
    fun `an anchor is a threat only where it explodes`() {
        assertEquals(Vec3(2.5, 1.5, 0.5), threat(BuiltinDimensionTypes.OVERWORLD))
        assertNull(threat(BuiltinDimensionTypes.NETHER))
    }
}
