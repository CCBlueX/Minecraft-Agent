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

package net.ccbluex.agent.v26_4_1.fabric

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.navigation.BodyTraits
import net.ccbluex.agent.navigation.LedgeSneak
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.navigation.Teleporter
import net.ccbluex.agent.navigation.Turning
import net.ccbluex.agent.simulation.PlayerSimulation
import net.ccbluex.agent.simulation.SimulatedInput
import net.ccbluex.agent.simulation.SimulatedPlayer
import net.ccbluex.agent.skills.AgentBody
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.ccbluex.agent.world.BlockHitResult
import net.ccbluex.agent.world.ContainerInput
import net.ccbluex.agent.world.ContainerMenu
import net.ccbluex.agent.world.Input
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.entity.Entity
import net.ccbluex.agent.world.entity.Player
import net.ccbluex.agent.world.item.Recipes
import net.minecraft.client.Minecraft
import net.minecraft.client.player.ClientInput
import net.minecraft.client.player.LocalPlayer
import net.minecraft.world.entity.player.Inventory
import net.minecraft.world.inventory.InventoryMenu
import net.minecraft.world.inventory.ContainerInput as McContainerInput

/**
 * The local player as an [AgentBody], moved with vanilla means only: the movement keys of the tick, the player's own
 * rotation, the hotbar, and [net.minecraft.client.multiplayer.MultiPlayerGameMode] for digging, using items,
 * attacking and clicking in menus.
 *
 * The rotation the walk faces ([LookPurpose.MOVEMENT]), aims with ([LookPurpose.AIM]) or flicks to
 * ([LookPurpose.STEER]) is turned to as [turning] paces it, never faster than a person turns
 * ([Turning.humanPaced]), in whole mouse steps; STEER while gliding is taken at once. The keys pressed for the old
 * view are turned onto the new rotation. The camera looks there too: the way the
 * walk goes, or at the block it places or breaks.
 *
 * While the user turns the mouse, or something outside the navigation owns the rotation
 * ([isRotationOverridden]), the camera is theirs: the player moves and the movement packet goes out with the
 * rotation, and once the packet is out the player looks through the camera again. Look-ahead
 * ([LookPurpose.VIEW]) turns the camera only while the rotation is owned elsewhere, so it looks where it goes rather
 * than where that rotation points.
 *
 * [ClientNavigation] drives it. A client with its own rotation and input handling overrides [look], [press] and the
 * rotation members, turns through [pace] and calls the navigator from its own input hook instead. When its rotation
 * system paces the turns, it sets [Turning.instant], so they are not paced twice.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
public open class ClientBody @JvmOverloads constructor(turning: Turning = Turning.eased()) : AgentBody {

    private val view = ClientView(turning)
    private val actions = ClientActions(this, view)
    private val recipeBook = ClientRecipes()

    /**
     * How movement, aim and steering rotations are turned to; the default eases in as a hand does, and
     * [Turning.instant] leaves the pace to the host's own rotation system.
     */
    final override var turning: Turning = turning
        set(value) {
            field = value
            view.updateTurning(value)
        }

    private val minecraft: Minecraft
        get() = Minecraft.getInstance()

    private var lastPlayer: Pair<LocalPlayer, Player>? = null

    /**
     * @agent claude-opus-5-6
     */
    override val player: Player
        get() {
            val player = localPlayer
            lastPlayer?.let { (last, view) -> if (last === player) return view }
            return player.toAgent().also { lastPlayer = player to it }
        }

    private val localPlayer: LocalPlayer
        get() = checkNotNull(minecraft.player) { "There is no local player" }

    /**
     * Held at ledges by a sneak in the keys of [press] ([stayOnGroundSurface]).
     *
     * @agent claude-opus-5-5
     * @agent gemini-4-neon
     */
    override var safeWalk: Boolean = false
        set(value) {
            field = value
            if (!value) ledge.reset()
        }

    private val ledge = LedgeSneak()

    /**
     * Simulations of the local player are kept from touching the level by this module's mixins.
     */
    override val traits: BodyTraits = BodyTraits(jumpClimbsLadders = true, exactSimulation = true)

    /**
     * None by default: a client teleport also needs the host to rewrite its own movement packets while
     * [net.ccbluex.agent.navigation.teleport.Teleports.rewritesMovement] holds and to report setbacks, so a host that
     * does both overrides this with a [Teleporter] sending its position packets.
     */
    override val teleporter: Teleporter?
        get() = null

    override val latencyMillis: Int
        get() {
            val player = localPlayer
            return player.connection.getPlayerInfo(player.uuid)?.latency ?: 0
        }

    override val millisPerTick: Float
        get() {
            val manager = localPlayer.level().tickRateManager()
            return if (manager.runsNormally()) maxOf(50f, manager.millisecondsPerTick()) else 50f
        }

    override val sentRotation: ViewRotation
        get() = lastSentRotation ?: player.let { ViewRotation(it.yRot, it.xRot) }

    /**
     * Whether something outside the navigation owns the rotation this tick, such as a client's own aiming feature; the
     * camera then looks the way the navigation goes instead of following it.
     */
    public open val isRotationOverridden: Boolean
        get() = false

    /**
     * The user turned the mouse lately, or the camera follows the navigation's own rotation, so look-ahead keeps out.
     */
    override val isViewTakenOver: Boolean
        get() = isMouseTurning() || !isRotationOverridden

    /**
     * One mouse count at the current sensitivity, as `MouseHandler.turnPlayer` and `Entity.turn` turn.
     */
    override val viewStep: Float
        get() = view.viewStep(minecraft)

    private var ownSlot = NO_SLOT

    override val movementYRot: Float
        get() = view.movementYRot(player.yRot)

    /**
     * Whether a dig runs that vanilla's own attack handling must not cancel.
     */
    internal val isDestroying: Boolean
        get() = actions.isDestroying

    /**
     * @agent claude-opus-5-5
     * @agent gemini-4-neon
     */
    override fun press(input: Input, exact: Boolean) {
        view.press(input, exact, inputYRot)
    }

    /**
     * [input] with a sneak at a ledge while [safeWalk] holds the player there; a client with its own [press] puts
     * its keys through this.
     */
    protected fun stayOnGroundSurface(input: Input): Input {
        if (!safeWalk) {
            ledge.reset()
            return input
        }
        return ledge.keys(this, input)
    }

    override fun look(rotation: ViewRotation, purpose: LookPurpose) {
        view.look(localPlayer, rotation, purpose, minecraft)
    }

    override fun selectHotbarSlot(slot: Int) {
        val inventory = localPlayer.inventory
        if (ownSlot == NO_SLOT) {
            ownSlot = inventory.selectedSlot
        }
        inventory.selectedSlot = slot
    }

    override fun releaseHotbarSlot() {
        if (ownSlot == NO_SLOT) {
            return
        }
        minecraft.player?.inventory?.selectedSlot = ownSlot
        ownSlot = NO_SLOT
    }

    /**
     * Like a click on the block in `Minecraft.startAttack`: starts digging, swings and punches.
     */
    override fun startDestroy(pos: BlockPos, face: Direction): Boolean = actions.startDestroy(pos, face)

    /**
     * Like holding the attack key in `Minecraft.continueAttack`.
     *
     * @agent claude-opus-5-5
     * @agent gemini-4-neon
     */
    override fun continueDestroy(pos: BlockPos, face: Direction): Boolean = actions.continueDestroy(pos, face)

    override fun stopDestroy() {
        actions.stopDestroy()
    }

    /**
     * The block branch of `Minecraft.startUseItem`; true if the use went through.
     */
    override fun useItemOn(hand: InteractionHand, hit: BlockHitResult): Boolean = actions.useItemOn(hand, hit)

    /**
     * The item branch of `Minecraft.startUseItem`; true if the use went through.
     */
    override fun useItem(hand: InteractionHand): Boolean = actions.useItem(hand)

    override fun attack(target: Entity) {
        actions.attack(target)
    }

    override fun stab() {
        actions.stab()
    }

    override fun swing(hand: InteractionHand) {
        actions.swing(hand)
    }

    override fun startUsingItem(hand: InteractionHand): Boolean = useItem(hand)

    override fun releaseUsingItem() {
        keepUsing(this, false)
        minecraft.gameMode?.releaseUsingItem(localPlayer)
    }

    override val isUsingItem: Boolean
        get() = localPlayer.isUsingItem

    /**
     * Asked in the player's own tick, when it has not moved from its old position yet.
     */
    override fun eyePositionInTicks(ticks: Int): Vec3 =
        player.eyePosition.add(player.knownMovement.scale(ticks.toDouble()))

    override val attackStrength: Float
        get() = localPlayer.getAttackStrengthScale(0.5f)

    override val isCombat1_8: Boolean
        get() = false

    override fun swapWithHotbar(inventorySlot: Int, hotbarSlot: Int) {
        click(menuSlot(inventorySlot), hotbarSlot, McContainerInput.SWAP)
    }

    override fun swapWithOffhand(inventorySlot: Int) {
        click(menuSlot(inventorySlot), Inventory.SLOT_OFFHAND, McContainerInput.SWAP)
    }

    override fun drop(inventorySlot: Int, wholeStack: Boolean) {
        click(menuSlot(inventorySlot), if (wholeStack) 1 else 0, McContainerInput.THROW)
    }

    override val containerMenu: ContainerMenu?
        get() = localPlayer.containerMenu.takeIf { it !is InventoryMenu }?.toAgent()

    override fun takeFromContainer(containerSlot: Int) {
        clickContainer(containerSlot, 0, ContainerInput.QUICK_MOVE)
    }

    override fun clickContainer(containerSlot: Int, button: Int, type: ContainerInput) {
        val player = localPlayer
        val menu = player.containerMenu.takeIf { it !is InventoryMenu } ?: return
        minecraft.gameMode?.handleContainerInput(menu.containerId, containerSlot, button, type.toMinecraft(), player)
    }

    override val inventoryMenu: ContainerMenu
        get() = localPlayer.inventoryMenu.toAgent()

    override fun clickInventory(menuSlot: Int, button: Int, type: ContainerInput) {
        click(menuSlot, button, type.toMinecraft())
    }

    private fun click(menuSlot: Int, button: Int, type: McContainerInput) {
        val player = localPlayer
        minecraft.gameMode?.handleContainerInput(player.inventoryMenu.containerId, menuSlot, button, type, player)
    }

    override fun closeContainer() {
        localPlayer.closeContainer()
    }

    override val recipes: Recipes get() = recipeBook.of(localPlayer)

    /**
     * The [InventoryMenu] slot of [inventorySlot]: hotbar 36 to 44, armor 8 (feet) to 5 (head), offhand 45.
     *
     * @agent claude-opus-5-5
     * @agent gemini-4-neon
     */
    private fun menuSlot(inventorySlot: Int): Int = when (inventorySlot) {
        in 0 until Inventory.SELECTION_SIZE -> InventoryMenu.USE_ROW_SLOT_START + inventorySlot
        in InventoryMenu.INV_SLOT_START until Inventory.INVENTORY_SIZE -> inventorySlot
        in Inventory.INVENTORY_SIZE until Inventory.INVENTORY_SIZE + InventoryMenu.ARMOR_SLOT_COUNT ->
            InventoryMenu.ARMOR_SLOT_END - 1 - (inventorySlot - Inventory.INVENTORY_SIZE)
        else -> InventoryMenu.SHIELD_SLOT
    }

    /**
     * The entity branch of `Minecraft.startUseItem`, at the point of [entity] the rotation the server has meets.
     *
     * @agent claude-opus-5-5
     * @agent gemini-4-neon
     */
    override fun interact(entity: Entity, hand: InteractionHand): Boolean = actions.interact(entity, hand)

    /**
     * After the navigator ran in the player's tick, before the player moves: puts the player on the rotation of the
     * tick, or turns it back towards the camera, and puts the keys into [input], turned onto that rotation. The camera
     * keeps that rotation unless it is the user's or owned elsewhere.
     *
     * @agent claude-opus-5-5
     * @agent gemini-4-neon
     */
    internal fun applyTick(player: LocalPlayer, input: ClientInput) {
        view.applyTick(player, input, isRotationOverridden, ::stayOnGroundSurface)
    }

    override fun simulate(input: SimulatedInput, yRot: Float): PlayerSimulation.Steered =
        SimulatedPlayer.fromPlayer(localPlayer, input, traits.navigatesInMovementTick, simulationHooks)
            .also { it.yRot = yRot }

    /**
     * The server set the rotation along with the position; the next turn starts from there.
     */
    internal fun positionCorrected() {
        view.positionCorrected()
    }

    /**
     * Once the movement packet of the tick is out: the player looks through the camera again.
     */
    internal fun restoreCamera() {
        view.restoreCamera(minecraft)
    }

    /**
     * Lets go of everything held, for when navigation stops.
     *
     * @agent claude-opus-5-5
     * @agent gemini-4-neon
     */
    internal fun release() {
        view.release(minecraft)
        safeWalk = false
        ledge.reset()
        if (isDestroying) {
            stopDestroy()
        }
        releaseHotbarSlot()
        keepUsing(this, false)
    }

    /**
     * [from] turned towards [to] as [turning] paces it, never faster than a person turns, in whole [viewStep]s.
     */
    protected fun pace(from: ViewRotation, to: ViewRotation, purpose: LookPurpose): ViewRotation =
        view.pace(from, to, purpose, minecraft)

    private companion object {
        const val NO_SLOT = -1
    }

}
