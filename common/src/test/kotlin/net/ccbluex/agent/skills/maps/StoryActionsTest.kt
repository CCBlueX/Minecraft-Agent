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

package net.ccbluex.agent.skills.maps

import kotlinx.coroutines.launch
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.navigation.Navigator
import net.ccbluex.agent.navigation.Options
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.AgentBody
import net.ccbluex.agent.skills.Skills
import net.ccbluex.agent.skills.TestInventories
import net.ccbluex.agent.skills.games.FakeAgentBody
import net.ccbluex.agent.tick.TickScope
import net.ccbluex.agent.world.BlockHitResult
import net.ccbluex.agent.world.InteractionHand
import net.minecraft.core.Direction
import net.ccbluex.agent.math.Direction as AgentDirection
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.ButtonBlock
import net.minecraft.world.level.block.state.properties.AttachFace
import java.io.File
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.slf4j.LoggerFactory
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Verifies [actOnLead] aims with a real visible face when interacting with wall switches under sight checks.
 *
 * @agent gemini-4-neon
 */
internal class StoryActionsTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
            TestInventories.bootstrap()
        }
    }

    @Test
    fun `useLeadBlock clicks a wall button with its visible horizontal face instead of hardcoded UP`(
        @TempDir dir: File,
    ) {
        val buttonPos = BlockPos(2, 2, 0)
        val wallButton = Blocks.STONE_BUTTON.defaultBlockState()
            .setValue(ButtonBlock.FACE, AttachFace.WALL)
            .setValue(ButtonBlock.FACING, Direction.WEST)
        val world = TestWorld.flat()
            .set(3, 1, 0, TestWorld.STONE)
            .set(3, 2, 0, TestWorld.STONE)
            .set(3, 3, 0, TestWorld.STONE)
            .set(2, 3, 0, TestWorld.STONE)
            .set(2, 2, 0, wallButton)
        val level = TestLevel(world)
        val player = level.player(Vec3(1.2, 1.0, 0.5), 180f)
        val base = FakeAgentBody(player).apply { instantLook = true }
        val body = object : AgentBody by base {
            override fun useItemOn(hand: InteractionHand, hit: BlockHitResult): Boolean {
                base.useItemOn(hand, hit)
                return hit.blockPos == buttonPos
            }
        }
        val agent = Agent(body, Navigator(body), Skills.builtIn(body))
        agent.navigator.options = Options(canClickThroughBlocks = false)

        val texts = object : MapTexts {
            override val shownTitle: String? = null
            override val shownSubtitle: String? = null
            override val shownActionbar: String? = null
            override fun chat(): List<String> = emptyList()
        }
        val mapPlay = MapPlay(KnownMaps(dir), texts, {}, { "test" })
        val lead = Leads.Lead(
            kind = Leads.Lead.Kind.USE_BLOCK,
            key = "button",
            position = Vec3.atCenterOf(buttonPos),
            entity = null,
            block = buttonPos,
            isNew = false,
        )
        val scope = TickScope(LoggerFactory.getLogger("StoryActionsTest"))
        var result: Boolean? = null
        scope.launch {
            result = mapPlay.actOnLead(agent, agent.body.player, lead)
        }
        repeat(60) {
            if (result != null) return@repeat
            scope.tick()
            agent.navigator.tick()
        }

        assertEquals(true, result)
        assertTrue(
            base.placedHits.any { it.blockPos == buttonPos && it.direction != AgentDirection.UP },
            "Expected visible horizontal face click on $buttonPos, got ${base.placedHits}",
        )
    }
}
