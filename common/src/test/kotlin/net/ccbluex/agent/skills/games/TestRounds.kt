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

package net.ccbluex.agent.skills.games

import com.mojang.authlib.GameProfile
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.navigation.Body
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.navigation.Navigator
import net.ccbluex.agent.navigation.TestBody
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.AgentBody
import net.ccbluex.agent.skills.AgentListener
import net.ccbluex.agent.skills.Personality
import net.ccbluex.agent.skills.SkillLevel
import net.ccbluex.agent.skills.Skills
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.ccbluex.agent.world.BlockHitResult
import net.ccbluex.agent.world.ContainerInput
import net.ccbluex.agent.world.ContainerMenu
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.entity.Player
import net.ccbluex.agent.world.item.Recipes
import net.minecraft.world.level.GameType
import java.util.UUID
import net.minecraft.world.entity.player.Player as McPlayer

/**
 * Round facts a test sets by hand: playing, the agent called Me, nobody a friend or a bot.
 *
 * @agent claude-sonnet-5-5
 */
internal open class FakeRoundFacts : RoundFacts {
    override var state = RoundState.PLAYING
    override var countdownSeconds: Int? = null
    override var matchSeconds = 0
    override var ownName: String? = "Me"
    val friends = HashSet<String>()
    val bots = HashSet<String>()

    override fun isFriend(player: Player): Boolean = player.scoreboardName in friends

    override fun isBot(player: Player): Boolean = player.scoreboardName in bots
}

/**
 * Test [AgentBody] wrapping [TestBody] without mocking libraries, recording hotbar and container actions.
 *
 * @agent gemini-4-neon
 */
internal class FakeAgentBody(
    private val backing: TestBody,
) : AgentBody, Body by backing {

    constructor(handle: McPlayer) : this(TestBody(handle))

    var selectedHotbar: Int = -1
        private set
    var releaseHotbarCalls: Int = 0
        private set
    var closeContainerCalls: Int = 0
        private set
    var destroyStarts: Int = 0
        private set
    var destroyStops: Int = 0
        private set
    val placedHits: ArrayList<BlockHitResult>
        get() = backing.used

    override var maxAttackReach: Double = 3.0
    override var minAttackReach: Double = 0.0
    override var attackStrength: Float = 1.0f
    override var isUsingItem: Boolean = false
    override var isCombat1_8: Boolean = false
    override var containerMenu: ContainerMenu? = null
    override var recipes: Recipes = Recipes.EMPTY
    var levelOverride: Level? = null
    var instantLook: Boolean = false

    override val level: Level
        get() = levelOverride ?: backing.level

    override val sentRotation: ViewRotation
        get() = if (instantLook) backing.looked ?: backing.sentRotation else backing.sentRotation

    override fun look(rotation: ViewRotation, purpose: LookPurpose) {
        backing.look(rotation, purpose)
    }

    override fun selectHotbarSlot(slot: Int) {
        selectedHotbar = slot
        backing.handle.inventory.selectedSlot = slot
    }

    override fun releaseHotbarSlot() {
        releaseHotbarCalls++
        selectedHotbar = -1
    }

    override fun startDestroy(pos: BlockPos, face: Direction): Boolean {
        destroyStarts++
        return true
    }

    override fun stopDestroy() {
        destroyStops++
    }

    override fun swapWithHotbar(inventorySlot: Int, hotbarSlot: Int) {
        val prev = backing.handle.inventory.getItem(hotbarSlot)
        backing.handle.inventory.setItem(hotbarSlot, backing.handle.inventory.getItem(inventorySlot))
        backing.handle.inventory.setItem(inventorySlot, prev)
    }

    override fun swing(hand: InteractionHand) = Unit
    override fun stab() = Unit
    override fun startUsingItem(hand: InteractionHand): Boolean = false
    override fun releaseUsingItem() {
        isUsingItem = false
    }
    override fun swapWithOffhand(inventorySlot: Int) = Unit
    override fun drop(inventorySlot: Int, wholeStack: Boolean) = Unit
    override fun takeFromContainer(containerSlot: Int) = Unit
    override fun clickContainer(containerSlot: Int, button: Int, type: ContainerInput) = Unit
    override fun clickInventory(menuSlot: Int, button: Int, type: ContainerInput) = Unit

    override fun closeContainer() {
        closeContainerCalls++
        containerMenu = null
    }
}

/**
 * Builds a deterministic test [Agent] around [body].
 *
 * @agent gemini-4-neon
 */
internal fun testAgent(
    body: FakeAgentBody,
    skills: Skills = Skills.builtIn(body),
    personality: Personality = Personality.BALANCED,
    skillLevel: SkillLevel = SkillLevel.NORMAL,
    listener: AgentListener = AgentListener.NONE,
): Agent = Agent(
    body = body,
    navigator = Navigator(body),
    skills = skills,
    personality = personality,
    skillLevel = skillLevel,
    listener = listener,
)

/**
 * A player called [name] standing at [feet], added to this level; [TestLevel.player] always names its players Tester.
 *
 * @agent claude-sonnet-5-5
 */
internal fun TestLevel.playerNamed(name: String, feet: Vec3, mode: GameType = GameType.SURVIVAL): McPlayer {
    val player = object : McPlayer(this, GameProfile(UUID.randomUUID(), name)) {
        override fun gameMode(): GameType = mode
    }
    player.snapTo(feet.toMinecraft(), 0f, 0f)
    player.yHeadRot = 0f
    player.setOnGround(true)
    add(player)
    return player
}

/**
 * Finds blocks by looking at every position from y = 0 to 4 within 40 blocks of the origin, as a [TestLevel] has no
 * chunks to walk.
 *
 * @agent claude-sonnet-5-5
 */
internal val BLOCKS_AROUND_ORIGIN = LoadedBlocks { level, _, test ->
    BlockPos.betweenClosed(BlockPos(-40, 0, -40), BlockPos(40, 4, 40)).mapNotNull { pos ->
        if (test.test(level.getBlockState(pos))) pos.immutable() else null
    }
}

/**
 * Calls [LevelRoundSenses.tick] often enough for one more read of the level.
 *
 * @agent claude-sonnet-5-5
 */
internal fun LevelRoundSenses.scanNow() {
    repeat(21) { tick() }
}
