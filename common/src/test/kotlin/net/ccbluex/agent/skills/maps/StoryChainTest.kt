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
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.ccbluex.agent.world.BlockHitResult
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.block.BlockKind
import net.ccbluex.agent.world.entity.Entity
import net.ccbluex.agent.world.entity.Player
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.Interaction
import net.minecraft.world.entity.player.Player as McPlayer
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.DoorBlock
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.slf4j.LoggerFactory
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Verifies multi-stage map trigger chains: a lever opening an iron door unlocks a previously unreachable switch
 * behind the door, and [Story] retains both the lever and the unlocked switch in [KnownMap.steps].
 *
 * @agent gemini-4-neon
 */
internal class StoryChainTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
            TestInventories.bootstrap()
        }

        private val SWITCHES = Switches { level, center, action ->
            val min = center.offset(-8, -1, -8)
            val max = center.offset(8, 1, 8)
            for (pos in BlockPos.betweenClosed(min, max)) {
                val state = level.getBlockState(pos)
                if (state.`is`(BlockKind.LEVER)) action(pos.immutable(), state.block)
            }
        }
    }

    private fun ironDoor(half: DoubleBlockHalf, open: Boolean) = Blocks.IRON_DOOR.defaultBlockState()
        .setValue(DoorBlock.HALF, half)
        .setValue(DoorBlock.OPEN, open)

    private fun emptyTexts() = object : MapTexts {
        override val shownTitle: String? = null
        override val shownSubtitle: String? = null
        override val shownActionbar: String? = null
        override fun chat(): List<String> = emptyList()
    }

    private fun safePlayer(player: McPlayer): Player {
        val raw = player.toAgent()
        val level = object : Level by raw.level() {
            override fun signs(chunkX: Int, chunkZ: Int): Map<BlockPos, List<String>> = emptyMap()
        }
        return object : Player by raw {
            override fun level(): Level = level
        }
    }

    private fun chainBody(
        world: TestWorld,
        player: McPlayer,
        portalTrigger: Interaction,
        changes: Changes,
        onDoorOpened: () -> Unit,
    ): AgentBody {
        val leverPos = BlockPos(1, 1, 1)
        val doorPos = BlockPos(3, 1, 0)
        var opened = false
        val base = FakeAgentBody(player).apply { instantLook = true }
        return object : AgentBody by base {
            override fun useItemOn(hand: InteractionHand, hit: BlockHitResult): Boolean {
                base.useItemOn(hand, hit)
                if (hit.blockPos != leverPos || opened) return false
                opened = true
                val openLower = ironDoor(DoubleBlockHalf.LOWER, open = true)
                val openUpper = ironDoor(DoubleBlockHalf.UPPER, open = true)
                world.set(3, 1, 0, openLower).set(3, 2, 0, openUpper)
                changes.blockChanged(doorPos, openLower.toAgent(), player.toAgent().position())
                changes.blockChanged(doorPos.above(), openUpper.toAgent(), player.toAgent().position())
                onDoorOpened()
                return true
            }

            override fun interact(entity: Entity, hand: InteractionHand): Boolean {
                if (entity.id != portalTrigger.id) return false
                player.snapTo(Vec3(40.5, 1.0, 0.5).toMinecraft(), 0f, 0f)
                return true
            }
        }
    }

    @Test
    fun `story retains lever and unlocked room switch across an iron-door chain`(@TempDir dir: File) {
        val world = TestWorld.flat()
            .fill(3, 1, -2, 3, 3, 2)
            .set(3, 1, 0, ironDoor(DoubleBlockHalf.LOWER, open = false))
            .set(3, 2, 0, ironDoor(DoubleBlockHalf.UPPER, open = false))
            .set(1, 1, 1, Blocks.LEVER.defaultBlockState())
        val level = TestLevel(world)
        val player = level.player(Vec3(0.5, 1.0, 0.5), 0f).apply { setOnGround(true) }
        val portalTrigger = Interaction(EntityTypes.INTERACTION, level).apply {
            setPos(5.5, 1.0, 0.5)
            level.add(this)
        }
        val changes = Changes()
        val leads = Leads(SWITCHES)
        var doorOpened = false
        val body = chainBody(world, player, portalTrigger, changes) { doorOpened = true }
        val agent = Agent(body, Navigator(body), Skills.builtIn(body)).apply {
            navigator.options = Options(canClickThroughBlocks = false)
        }
        val knownMaps = KnownMaps(dir)
        val map = knownMaps.create("chain-map")
        val story = Story(
            play = MapPlay(knownMaps, emptyTexts(), {}, { "chain-map" }),
            maps = knownMaps,
            changes = changes,
            report = {},
            leads = leads,
        ).also { it.map = map }

        val safePlayer = safePlayer(player)
        changes.tick(safePlayer)
        val blockedLead = Leads.Lead(
            kind = Leads.Lead.Kind.USE_ENTITY,
            key = portalTrigger.uuid,
            position = portalTrigger.toAgent().position(),
            entity = portalTrigger.toAgent(),
            block = null,
            isNew = false,
        )
        leads.tried(blockedLead, now = changes.ticks, worked = false, unreachable = true)

        val scope = TickScope(LoggerFactory.getLogger("StoryChainTest"))
        scope.launch {
            story.advance(agent, safePlayer)
            player.snapTo(Vec3(4.8, 1.0, 0.5).toMinecraft(), 0f, 0f)
            player.setOnGround(true)
            story.advance(agent, safePlayer)
            story.advance(agent, safePlayer)
        }
        repeat(260) {
            changes.tick(safePlayer)
            story.observe(safePlayer)
            scope.tick()
            agent.navigator.tick()
            if (map.steps.size >= 2) return@repeat
        }

        assertTrue(doorOpened, "Expected story to pull the lever and open the iron door")
        assertTrue(map.steps.any { it.action == Leads.Lead.Kind.USE_BLOCK.label }, "Missing lever in ${map.steps}")
        assertEquals(2, map.steps.size, "Expected both lever and unlocked switch in chain, got ${map.steps}")
    }
}
