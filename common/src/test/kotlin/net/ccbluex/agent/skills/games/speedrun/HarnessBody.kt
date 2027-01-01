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

package net.ccbluex.agent.skills.games.speedrun

import net.ccbluex.agent.ExperimentalAgentApi
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.navigation.BodyTraits
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.navigation.rank
import net.ccbluex.agent.navigation.Teleporter
import net.ccbluex.agent.simulation.PlayerSimulation
import net.ccbluex.agent.simulation.SimulatedInput
import net.ccbluex.agent.simulation.SimulatedPlayer
import net.ccbluex.agent.skills.AgentBody
import net.ccbluex.agent.skills.craft.GridRecipes
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.ccbluex.agent.world.BlockHitResult
import net.ccbluex.agent.world.ClipContext
import net.ccbluex.agent.world.ContainerInput
import net.ccbluex.agent.world.ContainerMenu
import net.ccbluex.agent.world.CraftingMenu
import net.ccbluex.agent.world.HitResult
import net.ccbluex.agent.world.Input
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.Slot
import net.ccbluex.agent.world.block.BlockKind as AgentBlockKind
import net.ccbluex.agent.world.block.BlockStateProperties as AgentBlockStateProperties
import net.ccbluex.agent.world.block.Blocks as AgentBlocks
import net.ccbluex.agent.world.block.Fluid as AgentFluid
import net.ccbluex.agent.world.entity.Entity
import net.ccbluex.agent.world.entity.Player
import net.ccbluex.agent.world.item.ItemStack as AgentItemStack
import net.minecraft.world.entity.player.Inventory.SLOT_OFFHAND
import net.minecraft.world.item.BlockItem
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.BedBlock
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.DoorBlock
import net.minecraft.world.level.block.EndPortalFrameBlock
import net.minecraft.world.level.block.state.properties.BedPart
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf

/**
 * Simulated [AgentBody] driving player interactions, buckets, containers, and combat inside [SpeedrunHarness].
 *
 * @agent gemini-4-neon
 */
internal class HarnessBody(private val harness: SpeedrunHarness) : AgentBody {
    override val level: Level get() = harness.levelView
    override val player: Player = harness.mcPlayer.toAgent()
    override val sentRotation: ViewRotation get() = ViewRotation(harness.mcPlayer.yRot, harness.mcPlayer.xRot)
    override var safeWalk: Boolean = false
    override val latencyMillis: Int = 0
    override val traits: BodyTraits = BodyTraits(exactSimulation = false)
    override val isFlying: Boolean = false
    override val teleporter: Teleporter? = null
    override var isUsingItem: Boolean = false
        private set
    override val attackStrength: Float = 1.0f
    override val minAttackReach: Double = 0.0
    override val maxAttackReach: Double = 3.5
    override val isCombat1_8: Boolean = false
    private var requested: Pair<ViewRotation, LookPurpose>? = null
    private val playerCrafting = FakeInventoryCraftingMenu(harness)
    override val inventoryMenu: ContainerMenu get() = playerCrafting
    override val containerMenu: ContainerMenu?
        get() = harness.openChestPos?.let { pos -> harness.chests[pos]?.let(::FakeChestMenu) }
    var lastInput: Input = Input.EMPTY

    override fun press(input: Input, exact: Boolean) {
        lastInput = input
    }

    override fun look(rotation: ViewRotation, purpose: LookPurpose) {
        if (requested.let { it != null && it.second.rank() > purpose.rank() }) return
        requested = rotation to purpose
    }

    /**
     * Sends the strongest look of the tick.
     *
     * @agent claude-opus-5-6
     */
    fun turn() {
        val (rotation, _) = requested ?: return
        requested = null
        harness.mcPlayer.yRot = rotation.yRot
        harness.mcPlayer.xRot = rotation.xRot
    }

    override fun selectHotbarSlot(slot: Int) {
        if (slot in 0..8) harness.mcPlayer.inventory.selectedSlot = slot
    }

    override fun releaseHotbarSlot() = Unit

    override fun startDestroy(pos: BlockPos, face: Direction): Boolean {
        harness.beginOrContinueDig(pos)
        return true
    }

    override fun continueDestroy(pos: BlockPos, face: Direction): Boolean {
        harness.beginOrContinueDig(pos)
        return true
    }

    override fun stopDestroy() {
        harness.stopDig()
    }

    override fun useItemOn(hand: InteractionHand, hit: BlockHitResult): Boolean {
        if (hit.blockPos in harness.chests) {
            harness.entities.onBastionRiskAction()
            harness.openChestPos = hit.blockPos.immutable()
            return true
        }
        val clicked = harness.world.getBlockState(hit.blockPos)
        if (clicked.`is`(AgentBlockKind.DOOR)) {
            toggleDoor(hit.blockPos)
            return true
        }
        if (clicked.`is`(AgentBlockKind.BED) && harness.currentDimension != Level.OVERWORLD) {
            harness.entities.handleBedExplosion(hit.blockPos)
            return true
        }
        val stack = harness.mcPlayer.mainHandItem
        if (stack.isEmpty) return false
        return when {
            stack.`is`(Items.FLINT_AND_STEEL) || stack.`is`(Items.FIRE_CHARGE) -> {
                val lit = tryIgniteHarnessPortal(harness.world, hit.blockPos)
                if (lit && stack.`is`(Items.FIRE_CHARGE)) stack.shrink(1)
                lit
            }
            stack.`is`(Items.ENDER_EYE) && clicked.`is`(AgentBlocks.END_PORTAL_FRAME) -> {
                placeEyeInFrame(stack, hit.blockPos, clicked.getOptionalValue(AgentBlockStateProperties.EYE) == true)
            }
            stack.item is BlockItem -> placeBlockItem(stack, hit.blockPos.relative(hit.direction))
            else -> false
        }
    }

    private fun placeEyeInFrame(stack: ItemStack, pos: BlockPos, hasEye: Boolean): Boolean {
        if (hasEye) return false
        val updated = harness.world.getBlockState(pos).toMinecraft().setValue(EndPortalFrameBlock.HAS_EYE, true)
        harness.world.set(pos.x, pos.y, pos.z, updated)
        stack.shrink(1)
        tryActivateHarnessEndPortal(harness.world, pos)
        return true
    }

    private fun toggleDoor(pos: BlockPos) {
        val state = harness.world.getBlockState(pos).toMinecraft()
        if (state.block !is DoorBlock) return
        val open = !state.getValue(DoorBlock.OPEN)
        val other = if (state.getValue(DoorBlock.HALF) == DoubleBlockHalf.LOWER) pos.above() else pos.below()
        harness.world.set(pos.x, pos.y, pos.z, state.setValue(DoorBlock.OPEN, open))
        val otherState = harness.world.getBlockState(other).toMinecraft()
        if (otherState.block is DoorBlock) {
            harness.world.set(other.x, other.y, other.z, otherState.setValue(DoorBlock.OPEN, open))
        }
    }

    private fun placeBlockItem(stack: ItemStack, target: BlockPos): Boolean {
        if (!harness.world.getBlockState(target).canBeReplaced()) return false
        val block = (stack.item as BlockItem).block
        if (block is BedBlock) {
            val facing = Direction.fromYRot(harness.mcPlayer.yRot.toDouble())
            val head = target.relative(facing)
            val footState = block.defaultBlockState()
                .setValue(BedBlock.FACING, facing.toMinecraft())
                .setValue(BedBlock.PART, BedPart.FOOT)
            val headState = block.defaultBlockState()
                .setValue(BedBlock.FACING, facing.toMinecraft())
                .setValue(BedBlock.PART, BedPart.HEAD)
            harness.world.set(target.x, target.y, target.z, footState)
            harness.world.set(head.x, head.y, head.z, headState)
            stack.shrink(1)
            return true
        }
        if (block is DoorBlock) {
            val facing = Direction.fromYRot(harness.mcPlayer.yRot.toDouble()).toMinecraft()
            val lower = block.defaultBlockState()
                .setValue(DoorBlock.FACING, facing)
                .setValue(DoorBlock.HALF, DoubleBlockHalf.LOWER)
            val upper = block.defaultBlockState()
                .setValue(DoorBlock.FACING, facing)
                .setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER)
            harness.setWorldBlock(target.x, target.y, target.z, lower)
            harness.setWorldBlock(target.x, target.y + 1, target.z, upper)
            stack.shrink(1)
            return true
        }
        harness.setWorldBlock(target.x, target.y, target.z, block.defaultBlockState())
        stack.shrink(1)
        return true
    }

    override fun useItem(hand: InteractionHand): Boolean {
        val stack = harness.mcPlayer.mainHandItem
        if (stack.isEmpty) return false
        val eye = player.eyePosition
        val end = eye.add(sentRotation.viewVector.scale(player.blockInteractionRange()))
        return when {
            stack.`is`(Items.BUCKET) -> scoopBucket(eye, end)
            stack.`is`(Items.WATER_BUCKET) -> emptyWaterBucket(eye, end)
            stack.`is`(Items.LAVA_BUCKET) -> emptyLavaBucket(eye, end)
            stack.`is`(Items.ENDER_EYE) -> harness.entities.spawnEnderEye(stack)
            stack.`is`(Items.ENDER_PEARL) -> harness.entities.launchProjectile(
                stack = stack,
                speed = 1.5,
                gravity = 0.03,
                damage = 0f,
                isPearl = true,
            )
            stack.`is`(Items.SNOWBALL) || stack.`is`(Items.EGG) ->
                harness.entities.launchProjectile(stack, 1.5, 0.03, 3f)
            else -> false
        }
    }

    private fun scoopBucket(eye: Vec3, end: Vec3): Boolean {
        val hit = harness.levelView.clip(
            ClipContext(eye, end, ClipContext.Block.OUTLINE, player, ClipContext.Fluid.SOURCE_ONLY),
        )
        if (hit.type != HitResult.Type.BLOCK) return false
        val fluid = harness.world.getBlockState(hit.blockPos).fluidState
        if (!fluid.isSource) return false
        val filled = when (fluid.type) {
            AgentFluid.WATER -> Items.WATER_BUCKET
            AgentFluid.LAVA -> Items.LAVA_BUCKET
            else -> return false
        }
        harness.world.set(hit.blockPos.x, hit.blockPos.y, hit.blockPos.z, Blocks.AIR.defaultBlockState())
        if (filled === Items.WATER_BUCKET) clearHarnessWaterFlow(harness.world, hit.blockPos)
        harness.mcPlayer.inventory.setItem(harness.mcPlayer.inventory.selectedSlot, ItemStack(filled, 1))
        return true
    }

    private fun emptyWaterBucket(eye: Vec3, end: Vec3): Boolean {
        val hit = harness.levelView.clip(ClipContext(eye, end, ClipContext.Block.OUTLINE, player))
        if (hit.type != HitResult.Type.BLOCK) return false
        val target = hit.blockPos.relative(hit.direction)
        harness.world.set(target.x, target.y, target.z, Blocks.WATER.defaultBlockState())
        convertHarnessAdjacentLava(harness.world, target)
        spreadHarnessWater(harness.world, target)
        harness.mcPlayer.inventory.setItem(harness.mcPlayer.inventory.selectedSlot, ItemStack(Items.BUCKET, 1))
        return true
    }

    private fun emptyLavaBucket(eye: Vec3, end: Vec3): Boolean {
        val hit = harness.levelView.clip(ClipContext(eye, end, ClipContext.Block.OUTLINE, player))
        if (hit.type != HitResult.Type.BLOCK) return false
        val target = hit.blockPos.relative(hit.direction)
        placeHarnessLava(harness.world, target)
        harness.mcPlayer.inventory.setItem(harness.mcPlayer.inventory.selectedSlot, ItemStack(Items.BUCKET, 1))
        return true
    }

    override fun interact(entity: Entity, hand: InteractionHand): Boolean = harness.entities.interact(entity)

    override fun attack(target: Entity) = harness.entities.attack(target)

    override fun swapWithHotbar(inventorySlot: Int, hotbarSlot: Int) {
        val inv = harness.mcPlayer.inventory
        val a = inv.getItem(inventorySlot)
        val b = inv.getItem(hotbarSlot)
        inv.setItem(hotbarSlot, a)
        inv.setItem(inventorySlot, b)
    }

    override fun simulate(input: SimulatedInput, yRot: Float): PlayerSimulation.Steered =
        SimulatedPlayer.fromPlayer(harness.mcPlayer, input, false).also { it.yRot = yRot }

    override fun swing(hand: InteractionHand) = Unit
    override fun stab() = Unit

    override fun startUsingItem(hand: InteractionHand): Boolean {
        isUsingItem = true
        return true
    }

    override fun releaseUsingItem() {
        if (isUsingItem && harness.mcPlayer.mainHandItem.`is`(Items.BOW) && harness.drawTicks >= 18) {
            val inv = harness.mcPlayer.inventory
            val arrowSlot = (0 until 36).firstOrNull { inv.getItem(it).`is`(Items.ARROW) }
            if (arrowSlot != null) {
                harness.entities.launchProjectile(inv.getItem(arrowSlot), 3.0, 0.05, 9f)
            }
        }
        isUsingItem = false
    }

    override fun swapWithOffhand(inventorySlot: Int) {
        val inventory = harness.mcPlayer.inventory
        val offhand = inventory.getItem(SLOT_OFFHAND)
        inventory.setItem(SLOT_OFFHAND, inventory.getItem(inventorySlot))
        inventory.setItem(inventorySlot, offhand)
    }

    override fun drop(inventorySlot: Int, wholeStack: Boolean) {
        val stack = harness.mcPlayer.inventory.getItem(inventorySlot)
        if (stack.isEmpty) return
        val count = if (wholeStack) stack.count else 1
        val dropped = stack.copyWithCount(count)
        stack.shrink(count)
        harness.entities.spawnDroppedItem(dropped, player.eyePosition, sentRotation.viewVector)
    }

    override fun takeFromContainer(containerSlot: Int) {
        val pos = harness.openChestPos ?: return
        val chest = harness.chests[pos] ?: return
        if (containerSlot !in chest.indices) return
        val stack = chest[containerSlot]
        if (stack.isEmpty) return
        harness.mcPlayer.inventory.add(stack.copy())
        chest[containerSlot] = ItemStack.EMPTY
    }

    override fun clickContainer(containerSlot: Int, button: Int, type: ContainerInput) = Unit
    override fun clickInventory(menuSlot: Int, button: Int, type: ContainerInput) =
        playerCrafting.click(menuSlot, button, type)
    override fun closeContainer() {
        harness.openChestPos = null
    }
}

@OptIn(ExperimentalAgentApi::class)
private class FakeInventoryCraftingMenu(private val harness: SpeedrunHarness) : CraftingMenu {
    private val grid = Array(4) { ItemStack.EMPTY }
    private var cursor: ItemStack = ItemStack.EMPTY

    override val gridWidth: Int = 2
    override val gridHeight: Int = 2
    override val carried: AgentItemStack get() = cursor.toAgent()
    override val resultSlot: Slot get() = slotView(0, matchingResult(), isPlayer = false, container = 0)
    override val inputGridSlots: List<Slot>
        get() = (0 until 4).map { i -> slotView(i + 1, grid[i], isPlayer = false, container = i) }
    override val slots: List<Slot>
        get() = buildList(41) {
            add(resultSlot)
            addAll(inputGridSlots)
            for (i in 0 until 36) {
                add(slotView(i + 5, harness.mcPlayer.inventory.getItem(i), isPlayer = true, container = i))
            }
        }

    fun click(menuSlot: Int, button: Int, type: ContainerInput) {
        if (type != ContainerInput.PICKUP) return
        when {
            menuSlot == ContainerMenu.SLOT_CLICKED_OUTSIDE -> cursor = ItemStack.EMPTY
            menuSlot == 0 -> takeResult()
            button == 1 -> rightClickSlot(menuSlot)
            button == 0 -> leftClickSlot(menuSlot)
        }
    }

    private fun takeResult() {
        val out = matchingResult()
        if (out.isEmpty || !cursor.isEmpty) return
        cursor = out
        for (i in grid.indices) if (!grid[i].isEmpty) grid[i].shrink(1)
    }

    private fun rightClickSlot(menuSlot: Int) {
        if (cursor.isEmpty) return
        val current = getSlot(menuSlot)
        if (current.isEmpty) {
            setSlot(menuSlot, cursor.copyWithCount(1))
            cursor.shrink(1)
        } else if (ItemStack.isSameItemSameComponents(current, cursor) && current.count < current.maxStackSize) {
            current.grow(1)
            cursor.shrink(1)
        }
    }

    private fun leftClickSlot(menuSlot: Int) {
        val current = getSlot(menuSlot)
        if (!cursor.isEmpty && !current.isEmpty && ItemStack.isSameItemSameComponents(current, cursor)) {
            val add = minOf(cursor.count, current.maxStackSize - current.count)
            current.grow(add)
            cursor.shrink(add)
        } else {
            setSlot(menuSlot, cursor)
            cursor = current
        }
    }

    private fun getSlot(menuSlot: Int): ItemStack = when (menuSlot) {
        in 1..4 -> grid[menuSlot - 1]
        in 5..40 -> harness.mcPlayer.inventory.getItem(menuSlot - 5)
        else -> ItemStack.EMPTY
    }

    private fun setSlot(menuSlot: Int, stack: ItemStack) {
        when (menuSlot) {
            in 1..4 -> grid[menuSlot - 1] = stack
            in 5..40 -> harness.mcPlayer.inventory.setItem(menuSlot - 5, stack)
        }
    }

    private fun matchingResult(): ItemStack {
        val filled = grid.indices.filter { !grid[it].isEmpty }
        if (filled.isEmpty()) return ItemStack.EMPTY
        val minR = filled.minOf { it / 2 }
        val maxR = filled.maxOf { it / 2 }
        val minC = filled.minOf { it % 2 }
        val maxC = filled.maxOf { it % 2 }
        val w = maxC - minC + 1
        val h = maxR - minR + 1
        val recipe = GridRecipes.all.firstOrNull { r ->
            r.width == w && r.height == h && (0 until h).all { dr ->
                (0 until w).all { dc ->
                    val cell = r.cells[dr * w + dc]
                    val stack = grid[(minR + dr) * 2 + (minC + dc)]
                    if (cell == null) stack.isEmpty else !stack.isEmpty && stack.toAgent().item in cell
                }
            }
        } ?: return ItemStack.EMPTY
        return ItemStack(recipe.result.toMinecraft(), recipe.count)
    }

    private fun slotView(index: Int, stack: ItemStack, isPlayer: Boolean, container: Int): Slot = object : Slot {
        override val index: Int = index
        override val item: AgentItemStack get() = stack.toAgent()
        override val isPlayerInventory: Boolean = isPlayer
        override val containerSlot: Int = container
    }
}

private class FakeChestMenu(private val items: MutableList<ItemStack>) : ContainerMenu {
    override val carried: AgentItemStack get() = AgentItemStack.EMPTY
    override val slots: List<Slot>
        get() = items.mapIndexed { idx, stack ->
            object : Slot {
                override val index: Int = idx
                override val item: AgentItemStack get() = stack.toAgent()
                override val isPlayerInventory: Boolean = false
                override val containerSlot: Int = idx
            }
        }
}
