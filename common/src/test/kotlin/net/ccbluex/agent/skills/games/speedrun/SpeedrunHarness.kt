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

import kotlinx.coroutines.launch
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.forwardImpulse
import net.ccbluex.agent.math.strafeImpulse
import net.ccbluex.agent.navigation.BreakableBlocks
import net.ccbluex.agent.navigation.Listener
import net.ccbluex.agent.navigation.NavigationRuntime
import net.ccbluex.agent.navigation.Navigator
import net.ccbluex.agent.navigation.Options
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.pathfinder.walk.BreakTimes
import net.ccbluex.agent.simulation.BlockGrid
import net.ccbluex.agent.simulation.PlayerMotion
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.AgentListener
import net.ccbluex.agent.skills.Personality
import net.ccbluex.agent.skills.Skills
import net.ccbluex.agent.skills.games.GameMode
import net.ccbluex.agent.tick.TickScope
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.world.Input
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.LevelBlocks
import net.ccbluex.agent.world.block.BlockEntityType
import net.ccbluex.agent.world.block.BlockKind as AgentBlockKind
import net.ccbluex.agent.world.block.BlockState as AgentBlockState
import net.ccbluex.agent.world.block.Blocks as AgentBlocks
import net.ccbluex.agent.world.block.Fluid as AgentFluid
import net.ccbluex.agent.world.block.VoxelShape
import net.minecraft.world.effect.MobEffectInstance
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.animal.golem.IronGolem
import net.minecraft.world.entity.boss.enderdragon.EnderDragon
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.entity.monster.Blaze
import net.minecraft.world.entity.monster.Silverfish
import net.minecraft.world.entity.monster.piglin.Piglin
import net.minecraft.world.entity.monster.piglin.PiglinBrute
import net.minecraft.world.entity.projectile.hurtingprojectile.LargeFireball
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.alchemy.PotionContents
import net.minecraft.world.item.alchemy.Potions
import net.minecraft.world.level.block.Blocks
import org.slf4j.LoggerFactory
import java.util.Random
import net.minecraft.world.level.block.state.BlockState as McBlockState
import net.minecraft.world.phys.Vec3 as McVec3

/**
 * Interactive Minecraft [TestWorld] + [TestLevel] simulation harness stepping player movement, digging,
 * portals, mob combat, fluid casting, and Ender Dragon bed blasts tick by tick.
 *
 * @agent gemini-4-neon
 */
internal class SpeedrunHarness @JvmOverloads constructor(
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
    var fallDamageTaken: Float = 0f
        private set
    var mlgSaves: Int = 0
        private set

    val roundsEnded = ArrayList<Boolean>()

    internal val chests = HashMap<BlockPos, MutableList<ItemStack>>()
    internal var openChestPos: BlockPos? = null
    internal var drawTicks: Int = 0
        private set
    internal val entities: HarnessEntities = HarnessEntities(this)

    val bedsDetonatedDuringIFrames: Int get() = entities.bedsDetonatedDuringIFrames
    val blastShieldProtectedBlasts: Int get() = entities.blastShieldProtectedBlasts
    val golemHitsTaken: Int get() = entities.golemHitsTaken
    val fireballsDeflected: Int get() = entities.fireballsDeflected
    val fireballHitsTaken: Int get() = entities.fireballHitsTaken
    val enderPearlsLanded: Int get() = entities.enderPearlsLanded
    val crystalShieldBlocks: Int get() = entities.crystalShieldBlocks
    val bastionAggroTriggers: Int get() = entities.bastionAggroTriggers

    internal val levelView = object : Level by mcLevel.toAgent() {
        override fun dimension(): String = currentDimension
        override fun snapshot(minX: Int, minY: Int, minZ: Int, maxX: Int, maxY: Int, maxZ: Int): LevelBlocks = world
        override fun getBlockEntity(pos: BlockPos): BlockEntityType? =
            if (pos in chests) BlockEntityType.CHEST else mcLevel.toAgent().getBlockEntity(pos)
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
    private var portalWarmup = 0
    private var digPos: BlockPos? = null
    private var digTicks = 0
    private var drinkTicks = 0
    private var fallStartY = Double.NaN

    val body: HarnessBody = HarnessBody(this)
    val navigator: Navigator = Navigator(
        body,
        Options(canBreak = true, canPlace = true, breakableBlocks = BreakableBlocks.NATURAL),
        Listener.NONE,
        NavigationRuntime.ticked(Random(0)) { totalTicks.toLong() },
    )
    val steps = ArrayList<String>()
    val agent: Agent = Agent(
        body,
        navigator,
        Skills(),
        Personality.BALANCED,
        listener = object : AgentListener {
            override fun step(description: String) {
                LoggerFactory.getLogger("SpeedrunHarness").info("AGENT STEP: {}", description)
                steps += description
            }

            override fun roundEnded(won: Boolean) {
                roundsEnded += won
            }
        },
    )

    fun give(item: Item, count: Int = 1) {
        mcPlayer.inventory.add(ItemStack(item, count))
    }

    fun giveFireResistancePotion() {
        mcPlayer.inventory.add(PotionContents.createItemStack(Items.POTION, Potions.FIRE_RESISTANCE))
    }

    fun setOffhand(item: Item, count: Int = 1) {
        mcPlayer.setItemSlot(EquipmentSlot.OFFHAND, ItemStack(item, count))
    }

    fun registerChest(pos: BlockPos, contents: List<ItemStack>) {
        setWorldBlock(pos.x, pos.y, pos.z, Blocks.CHEST.defaultBlockState())
        val slots = MutableList(27) { ItemStack.EMPTY }
        for ((i, stack) in contents.take(27).withIndex()) slots[i] = stack.copy()
        chests[pos.immutable()] = slots
    }

    fun registerIronGolem(golem: IronGolem, ironDrops: Int = 4) = entities.registerIronGolem(golem, ironDrops)

    fun registerFireball(fireball: LargeFireball, velocity: Vec3) = entities.registerFireball(fireball, velocity)

    fun registerSilverfish(fish: Silverfish) = entities.registerSilverfish(fish)

    fun registerPiglin(piglin: Piglin, dropItem: Item = Items.ENDER_PEARL, dropCount: Int = 4) =
        entities.registerPiglin(piglin, dropItem, dropCount)

    fun registerPiglinBrute(brute: PiglinBrute) = entities.registerPiglinBrute(brute)

    fun registerBlaze(blaze: Blaze, rodsOnDeath: Int = 1) = entities.registerBlaze(blaze, rodsOnDeath)

    fun registerDragon(dragon: EnderDragon, fountainCenter: BlockPos) =
        entities.registerDragon(dragon, fountainCenter)

    fun registerZeroCycleDragon(dragon: EnderDragon, pillarTop: BlockPos) =
        entities.registerZeroCycleDragon(dragon, pillarTop)

    fun launchPlayerUpward(vy: Double, vx: Double = 0.0, vz: Double = 0.0) {
        mcPlayer.setOnGround(false)
        mcPlayer.setDeltaMovement(vx, vy, vz)
        fallStartY = mcPlayer.y
    }

    internal fun teleportPlayerSafe(x: Double, y: Double, z: Double) {
        mcPlayer.setPos(x, y, z)
        mcPlayer.setDeltaMovement(0.0, 0.0, 0.0)
        mcPlayer.setOnGround(true)
        fallStartY = Double.NaN
        mcPlayer.fallDistance = 0.0
    }

    internal fun setWorldBlock(x: Int, y: Int, z: Int, state: McBlockState) {
        world.set(x, y, z, state)
        navigator.blockChanged(BlockPos(x, y, z))
    }

    internal fun beginOrContinueDig(pos: BlockPos) {
        if (digPos != pos) {
            digPos = pos
            digTicks = 0
        }
    }

    internal fun stopDig() {
        digPos = null
        digTicks = 0
    }

    fun runGameMode(mode: GameMode, maxTicks: Int = 2400, done: () -> Boolean): Int {
        agent.game = mode
        var elapsed = 0
        try {
            while (!done() && elapsed < maxTicks) {
                agent.tick()
                stepWorldTick()
                elapsed++
                totalTicks++
            }
        } finally {
            agent.stop()
            agent.game = null
        }
        return elapsed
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

    private fun stepWorldTick() {
        body.turn()
        stepPlayerMotion()
        stepDigging()
        entities.stepAll()
        stepPortals()
        if (body.isUsingItem && mcPlayer.offhandItem.`is`(Items.SHIELD)) shieldRaisedTicks++
        if (body.isUsingItem && mcPlayer.mainHandItem.`is`(Items.BOW)) drawTicks++ else drawTicks = 0
        if (body.isUsingItem && mcPlayer.mainHandItem.`is`(Items.POTION)) {
            if (++drinkTicks >= 24) {
                mcPlayer.addEffect(MobEffectInstance(MobEffects.FIRE_RESISTANCE, 3600))
                mcPlayer.mainHandItem.shrink(1)
                body.releaseUsingItem()
                drinkTicks = 0
            }
        } else {
            drinkTicks = 0
        }
        mcPlayer.tickCount++
    }

    private fun stepDigging() {
        val pos = digPos ?: return
        val state = world.getBlockState(pos)
        if (state.isAir) {
            stopDig()
            return
        }
        val needed = BreakTimes.capture(listOf(mcPlayer.mainHandItem.toAgent())).applyAsDouble(state)
        if (!needed.isFinite()) return
        if (++digTicks >= needed.toInt().coerceAtLeast(1)) {
            spawnDigDrop(pos, state)
            val isWet = (Direction.entries - Direction.DOWN).any {
                world.getBlockState(pos.relative(it)).fluidState.type == AgentFluid.WATER
            }
            val left = if (isWet) Blocks.WATER else Blocks.AIR
            setWorldBlock(pos.x, pos.y, pos.z, left.defaultBlockState())
            stopDig()
        }
    }

    private fun spawnDigDrop(pos: BlockPos, state: AgentBlockState) {
        when {
            state.`is`(AgentBlocks.GOLD_BLOCK) -> {
                entities.onBastionRiskAction()
                mcLevel.add(
                    ItemEntity(mcLevel, pos.x + 0.5, pos.y + 0.5, pos.z + 0.5, ItemStack(Items.GOLD_BLOCK, 1)),
                )
            }
            state.`is`(AgentBlocks.GILDED_BLACKSTONE) -> {
                entities.onBastionRiskAction()
                mcLevel.add(
                    ItemEntity(mcLevel, pos.x + 0.5, pos.y + 0.5, pos.z + 0.5, ItemStack(Items.GOLD_INGOT, 1)),
                )
            }
            state.`is`(AgentBlocks.NETHERRACK) -> mcLevel.add(
                ItemEntity(mcLevel, pos.x + 0.5, pos.y + 0.5, pos.z + 0.5, ItemStack(Items.NETHERRACK, 1)),
            )
            state.`is`(AgentBlocks.HAY_BLOCK) -> mcLevel.add(
                ItemEntity(mcLevel, pos.x + 0.5, pos.y + 0.5, pos.z + 0.5, ItemStack(Items.HAY_BLOCK, 1)),
            )
            state.`is`(AgentBlockKind.BED) -> {
                for (dir in Direction.Plane.HORIZONTAL) {
                    val adj = pos.relative(dir)
                    if (world.getBlockState(adj).`is`(AgentBlockKind.BED)) {
                        setWorldBlock(adj.x, adj.y, adj.z, Blocks.AIR.defaultBlockState())
                    }
                }
                val bedDrop = ItemStack(Blocks.BED.white().asItem(), 1)
                mcLevel.add(ItemEntity(mcLevel, pos.x + 0.5, pos.y + 0.5, pos.z + 0.5, bedDrop))
            }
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
        updateFallTracking()
        body.lastInput = Input.EMPTY
    }

    private fun updateFallTracking() {
        val feetPos = mcPlayer.blockPosition().toAgent()
        val inWater = world.getBlockState(feetPos).fluidState.type == AgentFluid.WATER
        if (inWater) {
            if (!fallStartY.isNaN() && fallStartY - motion.y > 3.5) mlgSaves++
            fallStartY = Double.NaN
            mcPlayer.fallDistance = 0.0
        } else if (!motion.onGround) {
            if (fallStartY.isNaN() || motion.y > fallStartY) fallStartY = motion.y
            mcPlayer.fallDistance = (fallStartY - motion.y).coerceAtLeast(0.0)
        } else {
            if (!fallStartY.isNaN() && fallStartY - motion.y > 3.5) {
                val dmg = (fallStartY - motion.y - 3.0).toFloat()
                fallDamageTaken += dmg
                mcPlayer.health = (mcPlayer.health - dmg).coerceAtLeast(1f)
            }
            fallStartY = Double.NaN
            mcPlayer.fallDistance = 0.0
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
}
