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

package net.ccbluex.agent.skills.speedrun

import kotlinx.coroutines.launch
import net.ccbluex.agent.math.AABB
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.math.forwardImpulse
import net.ccbluex.agent.math.strafeImpulse
import net.ccbluex.agent.navigation.BodyTraits
import net.ccbluex.agent.navigation.BreakableBlocks
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.navigation.Navigator
import net.ccbluex.agent.navigation.Options
import net.ccbluex.agent.navigation.Teleporter
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.pathfinder.walk.BreakTimes
import net.ccbluex.agent.simulation.BlockGrid
import net.ccbluex.agent.simulation.PlayerMotion
import net.ccbluex.agent.simulation.PlayerSimulation
import net.ccbluex.agent.simulation.SimulatedInput
import net.ccbluex.agent.simulation.SimulatedPlayer
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.AgentBody
import net.ccbluex.agent.skills.Skills
import net.ccbluex.agent.skills.portal.PortalSite
import net.ccbluex.agent.tick.TickScope
import net.ccbluex.agent.v26_3.toAgent
import net.ccbluex.agent.v26_3.toMinecraft
import net.ccbluex.agent.world.BlockHitResult
import net.ccbluex.agent.world.ClipContext
import net.ccbluex.agent.world.ContainerInput
import net.ccbluex.agent.world.ContainerMenu
import net.ccbluex.agent.world.HitResult
import net.ccbluex.agent.world.Input
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.LevelBlocks
import net.ccbluex.agent.world.block.BlockKind as AgentBlockKind
import net.ccbluex.agent.world.block.BlockState as AgentBlockState
import net.ccbluex.agent.world.block.BlockStateProperties as AgentBlockStateProperties
import net.ccbluex.agent.world.block.Blocks as AgentBlocks
import net.ccbluex.agent.world.block.Fluid as AgentFluid
import net.ccbluex.agent.world.block.VoxelShape
import net.ccbluex.agent.world.entity.Entity
import net.ccbluex.agent.world.entity.Player
import kotlin.math.abs
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.boss.enderdragon.EndCrystal
import net.minecraft.world.entity.boss.enderdragon.EnderDragon
import net.minecraft.world.entity.boss.enderdragon.phases.EnderDragonPhase
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.entity.monster.Blaze
import net.minecraft.world.entity.monster.piglin.Piglin
import net.minecraft.world.entity.projectile.EyeOfEnder
import net.minecraft.world.item.BlockItem
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.BedBlock
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.EndPortalFrameBlock
import net.minecraft.world.level.block.state.properties.BedPart
import net.minecraft.world.level.block.state.properties.BlockStateProperties
import java.util.concurrent.ForkJoinPool
import java.util.concurrent.TimeUnit
import net.minecraft.world.level.block.state.BlockState as McBlockState
import net.minecraft.world.phys.Vec3 as McVec3

/**
 * Interactive Minecraft 26.3 [TestWorld] + [TestLevel] simulation harness that steps real player movement, digging,
 * block placement, single-bucket fluid/obsidian casting, portal ignition, [EyeOfEnder] flight, End portal activation,
 * piglin bartering, blaze combat, crystal shooting, and Ender Dragon one-cycle bed blasts tick by tick.
 *
 * @agent gemini-4-neon
 */
internal class SpeedrunHarness(
    val world: TestWorld,
    feet: BlockPos,
    startDimension: String = Level.OVERWORLD,
) {
    init {
        MinecraftBootstrap.ensureInitialized()
    }

    val mcLevel = TestLevel(world)
    val mcPlayer = mcLevel.player(TestWorld.feet(feet.x, feet.y, feet.z))
    var currentDimension: String = startDimension
    var strongholdTarget: McVec3 = McVec3(644.0, 40.0, -396.0)
    var totalTicks: Int = 0
        private set
    var shieldRaisedTicks: Int = 0
        private set
    var bedsDetonatedDuringIFrames: Int = 0
        private set
    var blastShieldProtectedBlasts: Int = 0
        private set

    private val levelView = object : Level by mcLevel.toAgent() {
        override fun dimension(): String = currentDimension
        override fun snapshot(minX: Int, minY: Int, minZ: Int, maxX: Int, maxY: Int, maxZ: Int): LevelBlocks = world
    }
    private val motionGrid = object : BlockGrid {
        override val generation: Long get() = totalTicks.toLong()
        override fun state(x: Int, y: Int, z: Int): AgentBlockState = world.getBlockState(BlockPos(x, y, z))
        override fun shape(x: Int, y: Int, z: Int): VoxelShape {
            val pos = BlockPos(x, y, z)
            return world.getBlockState(pos).getCollisionShape(world, pos)
        }
    }
    private val motion = PlayerMotion(motionGrid)
    private val activeEyes = ArrayList<ActiveEye>()
    private val activeProjectiles = ArrayList<ActiveProjectile>()
    private val activePiglins = ArrayList<ActivePiglin>()
    private val activeBlazes = ArrayList<ActiveBlaze>()
    private var activeDragon: ActiveDragon? = null
    private var portalWarmup = 0
    private var portalBedFountain: BlockPos? = null
    private var digPos: BlockPos? = null
    private var digTicks = 0
    private var drawTicks = 0

    val body: SimAgentBody = SimAgentBody()
    val navigator: Navigator = Navigator(
        body,
        options = Options(canBreak = true, canPlace = true, breakableBlocks = BreakableBlocks.NATURAL),
    )
    val agent: Agent = Agent(body, navigator, Skills())

    fun give(item: Item, count: Int = 1) {
        mcPlayer.inventory.add(ItemStack(item, count))
    }

    fun setOffhand(item: Item, count: Int = 1) {
        mcPlayer.setItemSlot(EquipmentSlot.OFFHAND, ItemStack(item, count))
    }

    fun registerPiglin(piglin: Piglin, dropItem: Item = Items.ENDER_PEARL, dropCount: Int = 4) {
        mcLevel.add(piglin)
        activePiglins += ActivePiglin(piglin, dropItem, dropCount)
    }

    fun registerBlaze(blaze: Blaze, rodsOnDeath: Int = 1) {
        mcLevel.add(blaze)
        activeBlazes += ActiveBlaze(blaze, rodsOnDeath)
    }

    fun registerDragon(dragon: EnderDragon, fountainCenter: BlockPos) {
        mcLevel.add(dragon)
        portalBedFountain = fountainCenter
        dragon.setFightOrigin(fountainCenter.toMinecraft())
        activeDragon = ActiveDragon(dragon, fountainCenter)
    }

    fun <T> run(maxTicks: Int = 2400, block: suspend Agent.() -> T): T {
        val scope = TickScope()
        var done = false
        var result: T? = null
        var failure: Throwable? = null
        scope.launch {
            try {
                result = agent.block()
            } catch (error: Throwable) {
                failure = error
            } finally {
                done = true
            }
        }
        var elapsed = 0
        while (!done && elapsed < maxTicks) {
            scope.tick()
            agent.tick()
            ForkJoinPool.commonPool().awaitQuiescence(50, TimeUnit.MILLISECONDS)
            stepWorldTick()
            elapsed++
            totalTicks++
        }
        scope.cancel()
        failure?.let { throw it }
        require(done) { "Skill did not finish within $maxTicks ticks (pos=${mcPlayer.position()})" }
        @Suppress("UNCHECKED_CAST")
        return result as T
    }

    private fun setWorldBlock(x: Int, y: Int, z: Int, state: McBlockState) {
        world.set(x, y, z, state)
        navigator.blockChanged(BlockPos(x, y, z))
    }

    private fun stepWorldTick() {
        stepPlayerMotion()
        stepDigging()
        stepItemPickups()
        stepEyes()
        stepProjectiles()
        stepPiglins()
        stepBlazes()
        stepDragon()
        stepPortals()
        if (body.isUsingItem && mcPlayer.offhandItem.`is`(Items.SHIELD)) shieldRaisedTicks++
        if (body.isUsingItem && mcPlayer.mainHandItem.`is`(Items.BOW)) drawTicks++ else drawTicks = 0
        mcPlayer.tickCount++
    }

    private fun stepDigging() {
        val pos = digPos ?: return
        val state = world.getBlockState(pos)
        if (state.isAir) {
            digPos = null
            digTicks = 0
            return
        }
        val needed = BreakTimes.capture(listOf(mcPlayer.mainHandItem.toAgent())).applyAsDouble(state)
        if (!needed.isFinite()) return
        if (++digTicks >= needed.toInt().coerceAtLeast(1)) {
            setWorldBlock(pos.x, pos.y, pos.z, Blocks.AIR.defaultBlockState())
            digPos = null
            digTicks = 0
        }
    }

    private fun stepPlayerMotion() {
        val input = body.lastInput
        motion.reset(mcPlayer.toAgent())
        motion.tick(
            yRot = mcPlayer.yRot,
            forward = input.forwardImpulse,
            strafe = input.strafeImpulse,
            jump = input.jump,
            sprint = input.sprint,
            sneak = input.shift,
        )
        mcPlayer.setPos(motion.x, motion.y, motion.z)
        mcPlayer.setDeltaMovement(motion.deltaX, motion.deltaY, motion.deltaZ)
        mcPlayer.setOnGround(motion.onGround)
        mcPlayer.isSprinting = motion.isSprinting
        mcPlayer.horizontalCollision = motion.horizontalCollision
        body.lastInput = Input.EMPTY
    }

    private fun stepItemPickups() {
        val box = mcPlayer.boundingBox.inflate(1.8, 1.2, 1.8)
        val items = mcLevel.getEntities(mcPlayer, box) { it is ItemEntity && it.isAlive }
        for (entity in items) {
            val drop = entity as ItemEntity
            mcPlayer.inventory.add(drop.item.copy())
            drop.discard()
        }
    }

    private fun stepEyes() {
        val iter = activeEyes.iterator()
        while (iter.hasNext()) {
            val active = iter.next()
            active.eye.tick()
            active.life++
            if (active.life > 80 || !active.eye.isAlive) {
                val pos = active.eye.position()
                active.eye.discard()
                val drop = ItemEntity(mcLevel, pos.x, pos.y, pos.z, ItemStack(Items.ENDER_EYE, 1))
                mcLevel.add(drop)
                iter.remove()
            }
        }
    }

    private fun stepProjectiles() {
        val iter = activeProjectiles.iterator()
        while (iter.hasNext()) {
            val proj = iter.next()
            val next = proj.pos.add(proj.vel)
            if (checkProjectileHit(proj, next) || ++proj.ticks > 120) {
                iter.remove()
                continue
            }
            proj.pos = next
            proj.vel = Vec3(proj.vel.x * 0.99, proj.vel.y * 0.99 - proj.gravity, proj.vel.z * 0.99)
        }
    }

    private fun checkProjectileHit(proj: ActiveProjectile, next: Vec3): Boolean {
        val segment = AABB(
            minOf(proj.pos.x, next.x) - 1.2,
            minOf(proj.pos.y, next.y) - 1.2,
            minOf(proj.pos.z, next.z) - 1.2,
            maxOf(proj.pos.x, next.x) + 1.2,
            maxOf(proj.pos.y, next.y) + 1.2,
            maxOf(proj.pos.z, next.z) + 1.2,
        )
        val crystals = mcLevel.getEntities(mcPlayer, segment.toMinecraft()) { it is EndCrystal && it.isAlive }
        for (entity in crystals) {
            if (entity.boundingBox.toAgent().inflate(0.6).clip(proj.pos, next) != null) {
                entity.discard()
                return true
            }
        }
        val blazes = mcLevel.getEntities(mcPlayer, segment.toMinecraft()) { it is Blaze && it.isAlive }
        for (entity in blazes) {
            if (entity.boundingBox.toAgent().inflate(0.5).clip(proj.pos, next) != null) {
                damageBlaze(entity as Blaze, proj.damage)
                return true
            }
        }
        val blockHit = levelView.clip(ClipContext(proj.pos, next, ClipContext.Block.COLLIDER, null))
        return blockHit.type != HitResult.Type.MISS
    }

    private fun stepPiglins() {
        for (state in activePiglins) {
            if (!state.piglin.isAlive || state.admireTicks <= 0) continue
            state.admireTicks--
            if (state.admireTicks == 0) {
                state.piglin.setItemSlot(EquipmentSlot.OFFHAND, ItemStack.EMPTY)
                val p = state.piglin.position()
                mcLevel.add(ItemEntity(mcLevel, p.x, p.y + 0.5, p.z, ItemStack(state.dropItem, state.dropCount)))
            }
        }
    }

    private fun stepBlazes() {
        for (state in activeBlazes) {
            if (!state.blaze.isAlive) continue
            state.phaseTick++
            val charged = state.phaseTick % 40 in 15..25
            setBlazeCharged(state.blaze, charged)
        }
    }

    private fun stepDragon() {
        val state = activeDragon ?: return
        val dragon = state.dragon
        if (!dragon.isAlive) return
        if (dragon.hurtTime > 0) dragon.hurtTime--
        state.phaseTick++
        if (state.phaseTick == 15) {
            dragon.phaseManager.setPhase(EnderDragonPhase.SITTING_FLAMING)
            val perch = state.fountainCenter
            dragon.setPos(perch.x + 0.5, perch.y + 4.0, perch.z + 0.5)
            dragon.head.setPos(perch.x + 0.5, perch.y + 2.5, perch.z + 1.5)
        }
    }

    private fun stepPortals() {
        val feet = mcPlayer.blockPosition().toAgent()
        val state = world.getBlockState(feet)
        when {
            state.`is`(AgentBlocks.NETHER_PORTAL) -> {
                if (++portalWarmup >= 80) {
                    currentDimension = if (currentDimension == Level.NETHER) Level.OVERWORLD else Level.NETHER
                    mcPlayer.setPos(100.5, 1.0, 100.5)
                    portalWarmup = 0
                }
            }
            state.`is`(AgentBlocks.END_PORTAL) -> {
                currentDimension = if (currentDimension == Level.END) Level.OVERWORLD else Level.END
                mcPlayer.setPos(100.5, 1.0, 100.5)
                portalWarmup = 0
            }
            else -> portalWarmup = 0
        }
    }

    private fun damageBlaze(blaze: Blaze, amount: Float) {
        val nextHealth = blaze.health - amount
        blaze.health = nextHealth.coerceAtLeast(0f)
        if (blaze.health <= 0f) {
            val state = activeBlazes.firstOrNull { it.blaze === blaze }
            val p = blaze.position()
            blaze.discard()
            val rods = state?.rodsOnDeath ?: 1
            if (rods > 0) mcLevel.add(ItemEntity(mcLevel, p.x, p.y + 0.5, p.z, ItemStack(Items.BLAZE_ROD, rods)))
        }
    }

    private fun handleBedExplosion(bedPos: BlockPos) {
        world.set(bedPos.x, bedPos.y, bedPos.z, Blocks.AIR.defaultBlockState())
        for (dir in Direction.Plane.HORIZONTAL) {
            val adj = bedPos.relative(dir)
            if (world.getBlockState(adj).`is`(AgentBlockKind.BED)) {
                world.set(adj.x, adj.y, adj.z, Blocks.AIR.defaultBlockState())
            }
        }
        val mid = Vec3.atCenterOf(bedPos).add(mcPlayer.position().toAgent()).scale(0.5)
        if (!world.getBlockState(BlockPos.containing(mid)).isAir) blastShieldProtectedBlasts++
        val state = activeDragon ?: return
        val dragon = state.dragon
        if (!dragon.isAlive) return
        if (dragon.hurtTime > 0) {
            bedsDetonatedDuringIFrames++
            return
        }
        val headDist = dragon.head.position().toAgent().distanceTo(Vec3.atCenterOf(bedPos))
        if (headDist <= 5.5) {
            val damage = 45f
            dragon.health = (dragon.health - damage).coerceAtLeast(0f)
            dragon.hurtTime = 10
            if (dragon.health <= 0f) {
                dragon.phaseManager.setPhase(EnderDragonPhase.DYING)
                dragon.discard()
                openEndReturnPortal(state.fountainCenter)
            }
        }
    }

    private fun openEndReturnPortal(center: BlockPos) {
        for (dx in -2..2) {
            for (dz in -2..2) {
                if (dx == 0 && dz == 0) continue
                if (abs(dx) == 2 && abs(dz) == 2) continue
                world.set(center.x + dx, center.y, center.z + dz, Blocks.END_PORTAL.defaultBlockState())
            }
        }
    }

    private fun spreadWaterCurtain(source: BlockPos) {
        val below = source.below()
        if (world.getBlockState(below).canBeReplaced()) {
            flowWaterDown(below)
            return
        }
        val drops = Direction.Plane.HORIZONTAL.filter { dir ->
            val side = source.relative(dir)
            world.getBlockState(side).canBeReplaced() && world.getBlockState(side.below()).canBeReplaced()
        }
        val flowDirs = if (drops.isNotEmpty()) drops else Direction.Plane.HORIZONTAL.toList()
        for (dir in flowDirs) {
            val side = source.relative(dir)
            if (!world.getBlockState(side).canBeReplaced()) continue
            world.set(side.x, side.y, side.z, Blocks.WATER.defaultBlockState().setValue(BlockStateProperties.LEVEL, 1))
            convertAdjacentLavaSources(side)
            if (world.getBlockState(side.below()).canBeReplaced()) flowWaterDown(side.below())
        }
    }

    private fun flowWaterDown(start: BlockPos) {
        var cur = start
        repeat(8) {
            val state = world.getBlockState(cur)
            if (state.`is`(AgentBlocks.LAVA) && state.fluidState.isSource) {
                world.set(cur.x, cur.y, cur.z, Blocks.OBSIDIAN.defaultBlockState())
                return
            }
            if (!state.canBeReplaced()) return
            world.set(cur.x, cur.y, cur.z, Blocks.WATER.defaultBlockState().setValue(BlockStateProperties.LEVEL, 8))
            convertAdjacentLavaSources(cur)
            val below = cur.below()
            val belowState = world.getBlockState(below)
            if (belowState.`is`(AgentBlocks.LAVA) && belowState.fluidState.isSource) {
                world.set(below.x, below.y, below.z, Blocks.OBSIDIAN.defaultBlockState())
                return
            }
            if (!belowState.canBeReplaced()) return
            cur = below
        }
    }

    private fun clearWaterFlowAround(source: BlockPos) {
        for (dx in -2..2) {
            for (dy in -5..1) {
                for (dz in -2..2) {
                    val pos = source.offset(dx, dy, dz)
                    val fluid = world.getBlockState(pos).fluidState
                    if (fluid.type == AgentFluid.WATER && !fluid.isSource) {
                        world.set(pos.x, pos.y, pos.z, Blocks.AIR.defaultBlockState())
                    }
                }
            }
        }
    }

    private fun convertAdjacentLavaSources(waterPos: BlockPos) {
        val neighbors = listOf(Direction.DOWN) + Direction.Plane.HORIZONTAL
        for (dir in neighbors) {
            val adj = waterPos.relative(dir)
            val state = world.getBlockState(adj)
            if (state.`is`(AgentBlocks.LAVA) && state.fluidState.isSource) {
                world.set(adj.x, adj.y, adj.z, Blocks.OBSIDIAN.defaultBlockState())
            }
        }
    }

    private fun placeLavaWithObsidianCheck(pos: BlockPos) {
        val touchingWater = (listOf(Direction.UP) + Direction.Plane.HORIZONTAL).any { dir ->
            world.getBlockState(pos.relative(dir)).fluidState.type == AgentFluid.WATER
        }
        val state = if (touchingWater) Blocks.OBSIDIAN.defaultBlockState() else Blocks.LAVA.defaultBlockState()
        world.set(pos.x, pos.y, pos.z, state)
    }

    private fun tryIgnitePortal(clickedObsidian: BlockPos): Boolean {
        val axes = listOf(Direction.EAST to Direction.SOUTH, Direction.SOUTH to Direction.EAST)
        for ((right, front) in axes) {
            for (colOffset in 1..2) {
                val origin = clickedObsidian.relative(right.opposite, colOffset)
                val site = PortalSite(origin, right, front)
                if (site.isFrameComplete(world) && site.interior.all { world.getBlockState(it).isAir }) {
                    for (cell in site.interior) {
                        world.set(cell.x, cell.y, cell.z, Blocks.NETHER_PORTAL.defaultBlockState())
                    }
                    return true
                }
            }
        }
        return false
    }

    private fun tryActivateEndPortal(filledFrame: BlockPos) {
        val frames = ArrayList<BlockPos>()
        for (dx in -6..6) {
            for (dz in -6..6) {
                val pos = filledFrame.offset(dx, 0, dz)
                val state = world.getBlockState(pos)
                if (state.`is`(AgentBlocks.END_PORTAL_FRAME) &&
                    state.getOptionalValue(AgentBlockStateProperties.EYE) == true
                ) {
                    frames += pos
                }
            }
        }
        if (frames.size < 12) return
        val cx = frames.map { it.x }.average().toInt()
        val cy = filledFrame.y
        val cz = frames.map { it.z }.average().toInt()
        for (dx in -1..1) {
            for (dz in -1..1) {
                world.set(cx + dx, cy, cz + dz, Blocks.END_PORTAL.defaultBlockState())
            }
        }
    }

    private fun setBlazeCharged(blaze: Blaze, charged: Boolean) {
        val method = Blaze::class.java.getDeclaredMethod("setCharged", Boolean::class.javaPrimitiveType)
        method.isAccessible = true
        method.invoke(blaze, charged)
    }

    inner class SimAgentBody : AgentBody {
        override val level: Level get() = levelView
        override val player: Player = mcPlayer.toAgent()
        override val sentRotation: ViewRotation get() = ViewRotation(mcPlayer.yRot, mcPlayer.xRot)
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
        override val containerMenu: ContainerMenu? = null
        var lastInput: Input = Input.EMPTY

        override fun press(input: Input, exact: Boolean) {
            lastInput = input
        }

        override fun look(rotation: ViewRotation, purpose: LookPurpose) {
            mcPlayer.yRot = rotation.yRot
            mcPlayer.xRot = rotation.xRot
        }

        override fun selectHotbarSlot(slot: Int) {
            if (slot in 0..8) mcPlayer.inventory.selectedSlot = slot
        }

        override fun releaseHotbarSlot() = Unit

        override fun startDestroy(pos: BlockPos, face: Direction): Boolean {
            if (digPos != pos) {
                digPos = pos
                digTicks = 0
            }
            return true
        }

        override fun continueDestroy(pos: BlockPos, face: Direction): Boolean {
            if (digPos != pos) {
                digPos = pos
                digTicks = 0
            }
            return true
        }

        override fun stopDestroy() {
            digPos = null
            digTicks = 0
        }

        override fun useItemOn(hand: InteractionHand, hit: BlockHitResult): Boolean {
            val clicked = world.getBlockState(hit.blockPos)
            if (clicked.`is`(AgentBlockKind.BED) && currentDimension != Level.OVERWORLD) {
                handleBedExplosion(hit.blockPos)
                return true
            }
            val stack = mcPlayer.mainHandItem
            if (stack.isEmpty) return false
            return when {
                stack.`is`(Items.FLINT_AND_STEEL) || stack.`is`(Items.FIRE_CHARGE) -> {
                    val lit = tryIgnitePortal(hit.blockPos)
                    if (lit && stack.`is`(Items.FIRE_CHARGE)) stack.shrink(1)
                    lit
                }
                stack.`is`(Items.ENDER_EYE) && clicked.`is`(AgentBlocks.END_PORTAL_FRAME) -> {
                    if (clicked.getOptionalValue(AgentBlockStateProperties.EYE) == true) {
                        return false
                    }
                    val updated = clicked.toMinecraft().setValue(EndPortalFrameBlock.HAS_EYE, true)
                    world.set(hit.blockPos.x, hit.blockPos.y, hit.blockPos.z, updated)
                    stack.shrink(1)
                    tryActivateEndPortal(hit.blockPos)
                    true
                }
                stack.item is BlockItem -> placeBlockItem(stack, hit.blockPos.relative(hit.direction))
                else -> false
            }
        }

        private fun placeBlockItem(stack: ItemStack, target: BlockPos): Boolean {
            if (!world.getBlockState(target).canBeReplaced()) return false
            val block = (stack.item as BlockItem).block
            if (block is BedBlock) {
                val facing = Direction.fromYRot(mcPlayer.yRot.toDouble())
                val head = target.relative(facing)
                val footState = block.defaultBlockState()
                    .setValue(BedBlock.FACING, facing.toMinecraft())
                    .setValue(BedBlock.PART, BedPart.FOOT)
                val headState = block.defaultBlockState()
                    .setValue(BedBlock.FACING, facing.toMinecraft())
                    .setValue(BedBlock.PART, BedPart.HEAD)
                world.set(target.x, target.y, target.z, footState)
                world.set(head.x, head.y, head.z, headState)
                stack.shrink(1)
                return true
            }
            setWorldBlock(target.x, target.y, target.z, block.defaultBlockState())
            stack.shrink(1)
            return true
        }

        override fun useItem(hand: InteractionHand): Boolean {
            val stack = mcPlayer.mainHandItem
            if (stack.isEmpty) return false
            val eye = player.eyePosition
            val end = eye.add(sentRotation.viewVector.scale(player.blockInteractionRange()))
            return when {
                stack.`is`(Items.BUCKET) -> scoopBucket(eye, end)
                stack.`is`(Items.WATER_BUCKET) -> emptyWaterBucket(eye, end)
                stack.`is`(Items.LAVA_BUCKET) -> emptyLavaBucket(eye, end)
                stack.`is`(Items.ENDER_EYE) -> spawnEnderEye(stack)
                stack.`is`(Items.SNOWBALL) || stack.`is`(Items.EGG) -> launchProjectile(stack, 1.5, 0.03, 3f)
                else -> false
            }
        }

        private fun scoopBucket(eye: Vec3, end: Vec3): Boolean {
            val hit = levelView.clip(
                ClipContext(eye, end, ClipContext.Block.OUTLINE, player, ClipContext.Fluid.SOURCE_ONLY),
            )
            if (hit.type != HitResult.Type.BLOCK) return false
            val fluid = world.getBlockState(hit.blockPos).fluidState
            if (!fluid.isSource) return false
            val filled = when (fluid.type) {
                AgentFluid.WATER -> Items.WATER_BUCKET
                AgentFluid.LAVA -> Items.LAVA_BUCKET
                else -> return false
            }
            world.set(hit.blockPos.x, hit.blockPos.y, hit.blockPos.z, Blocks.AIR.defaultBlockState())
            if (filled === Items.WATER_BUCKET) clearWaterFlowAround(hit.blockPos)
            mcPlayer.inventory.setItem(mcPlayer.inventory.selectedSlot, ItemStack(filled, 1))
            return true
        }

        private fun emptyWaterBucket(eye: Vec3, end: Vec3): Boolean {
            val hit = levelView.clip(ClipContext(eye, end, ClipContext.Block.OUTLINE, player))
            if (hit.type != HitResult.Type.BLOCK) return false
            val target = hit.blockPos.relative(hit.direction)
            world.set(target.x, target.y, target.z, Blocks.WATER.defaultBlockState())
            convertAdjacentLavaSources(target)
            spreadWaterCurtain(target)
            mcPlayer.inventory.setItem(mcPlayer.inventory.selectedSlot, ItemStack(Items.BUCKET, 1))
            return true
        }

        private fun emptyLavaBucket(eye: Vec3, end: Vec3): Boolean {
            val hit = levelView.clip(ClipContext(eye, end, ClipContext.Block.OUTLINE, player))
            if (hit.type != HitResult.Type.BLOCK) return false
            val target = hit.blockPos.relative(hit.direction)
            placeLavaWithObsidianCheck(target)
            mcPlayer.inventory.setItem(mcPlayer.inventory.selectedSlot, ItemStack(Items.BUCKET, 1))
            return true
        }

        private fun spawnEnderEye(stack: ItemStack): Boolean {
            val eye = EyeOfEnder(mcLevel, mcPlayer.x, mcPlayer.getY(0.5), mcPlayer.z)
            eye.setItem(stack.copy())
            eye.signalTo(strongholdTarget)
            mcLevel.add(eye)
            activeEyes += ActiveEye(eye)
            stack.shrink(1)
            return true
        }

        private fun launchProjectile(stack: ItemStack, speed: Double, gravity: Double, damage: Float): Boolean {
            stack.shrink(1)
            activeProjectiles += ActiveProjectile(
                pos = player.eyePosition,
                vel = sentRotation.viewVector.scale(speed),
                gravity = gravity,
                damage = damage,
            )
            return true
        }

        override fun interact(entity: Entity, hand: InteractionHand): Boolean {
            val piglinState = activePiglins.firstOrNull { it.piglin.id == entity.id } ?: return false
            if (!mcPlayer.mainHandItem.`is`(Items.GOLD_INGOT) || piglinState.admireTicks > 0) return false
            mcPlayer.mainHandItem.shrink(1)
            piglinState.piglin.setItemSlot(EquipmentSlot.OFFHAND, ItemStack(Items.GOLD_INGOT, 1))
            piglinState.admireTicks = 120
            return true
        }

        override fun attack(target: Entity) {
            val mc = target.toMinecraft()
            when (mc) {
                is EndCrystal -> mc.discard()
                is Blaze -> damageBlaze(mc, 7f)
                is EnderDragon -> {
                    if (mc.hurtTime == 0) {
                        mc.health = (mc.health - 9f).coerceAtLeast(0f)
                        mc.hurtTime = 10
                        if (mc.health <= 0f) {
                            mc.phaseManager.setPhase(EnderDragonPhase.DYING)
                            mc.discard()
                            portalBedFountain?.let(::openEndReturnPortal)
                        }
                    }
                }
            }
        }

        override fun swapWithHotbar(inventorySlot: Int, hotbarSlot: Int) {
            val a = mcPlayer.inventory.getItem(inventorySlot)
            val b = mcPlayer.inventory.getItem(hotbarSlot)
            mcPlayer.inventory.setItem(hotbarSlot, a)
            mcPlayer.inventory.setItem(inventorySlot, b)
        }

        override fun simulate(input: SimulatedInput, yRot: Float): PlayerSimulation.Steered =
            SimulatedPlayer.fromPlayer(mcPlayer, input, false).also { it.yRot = yRot }

        override fun swing(hand: InteractionHand) = Unit
        override fun stab() = Unit

        override fun startUsingItem(hand: InteractionHand): Boolean {
            isUsingItem = true
            return true
        }

        override fun releaseUsingItem() {
            if (isUsingItem && mcPlayer.mainHandItem.`is`(Items.BOW) && drawTicks >= 18) {
                val arrowSlot = (0 until 36).firstOrNull { mcPlayer.inventory.getItem(it).`is`(Items.ARROW) }
                if (arrowSlot != null) {
                    launchProjectile(mcPlayer.inventory.getItem(arrowSlot), 3.0, 0.05, 9f)
                }
            }
            isUsingItem = false
        }

        override fun swapWithOffhand(inventorySlot: Int) = Unit

        override fun drop(inventorySlot: Int, wholeStack: Boolean) {
            val stack = mcPlayer.inventory.getItem(inventorySlot)
            if (stack.isEmpty) return
            val count = if (wholeStack) stack.count else 1
            stack.shrink(count)
        }

        override fun takeFromContainer(containerSlot: Int) = Unit
        override fun clickContainer(containerSlot: Int, button: Int, type: ContainerInput) = Unit
        override fun clickInventory(menuSlot: Int, button: Int, type: ContainerInput) = Unit
        override fun closeContainer() = Unit
    }

    private class ActiveEye(val eye: EyeOfEnder, var life: Int = 0)
    private class ActiveProjectile(
        var pos: Vec3,
        var vel: Vec3,
        val gravity: Double,
        val damage: Float,
        var ticks: Int = 0,
    )
    private class ActivePiglin(val piglin: Piglin, val dropItem: Item, val dropCount: Int, var admireTicks: Int = 0)
    private class ActiveBlaze(val blaze: Blaze, val rodsOnDeath: Int, var phaseTick: Int = 0)
    private class ActiveDragon(val dragon: EnderDragon, val fountainCenter: BlockPos, var phaseTick: Int = 0)
}
