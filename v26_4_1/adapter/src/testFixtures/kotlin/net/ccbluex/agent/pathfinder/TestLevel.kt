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

package net.ccbluex.agent.pathfinder

import com.mojang.authlib.GameProfile
import net.ccbluex.agent.pathfinder.level.SectionCache
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.minecraft.core.BlockPos
import net.minecraft.core.Holder
import net.minecraft.core.RegistryAccess
import net.minecraft.core.particles.ExplosionParticleInfo
import net.minecraft.core.particles.ParticleOptions
import net.minecraft.core.registries.Registries
import net.minecraft.resources.RegistryDataLoader
import net.minecraft.resources.ResourceKey
import net.minecraft.server.RegistryLayer
import net.minecraft.server.packs.PackType
import net.minecraft.server.packs.repository.ServerPacksSource
import net.minecraft.server.packs.resources.MultiPackResourceManager
import net.minecraft.sounds.SoundEvent
import net.minecraft.sounds.SoundSource
import net.minecraft.tags.TagLoader
import net.minecraft.util.random.WeightedList
import net.minecraft.world.Difficulty
import net.minecraft.world.TickRateManager
import net.minecraft.world.attribute.EnvironmentAttributeSystem
import net.minecraft.world.clock.ClockInstance
import net.minecraft.world.clock.ClockManager
import net.minecraft.world.damagesource.DamageSource
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.boss.enderdragon.EnderDragonPart
import net.minecraft.world.entity.player.Player
import net.minecraft.world.flag.FeatureFlagSet
import net.minecraft.world.flag.FeatureFlags
import net.minecraft.world.item.crafting.RecipeAccess
import net.minecraft.world.item.crafting.RecipePropertySet
import net.minecraft.world.item.crafting.SelectableRecipe
import net.minecraft.world.item.crafting.StonecutterRecipe
import net.minecraft.world.level.BlockGetter
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.ExplosionDamageCalculator
import net.minecraft.world.level.GameType
import net.minecraft.world.level.Level
import net.minecraft.world.level.biome.Biome
import net.minecraft.world.level.biome.Biomes
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.entity.BlockEntity
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.border.WorldBorder
import net.minecraft.world.level.chunk.ChunkAccess
import net.minecraft.world.level.chunk.ChunkSource
import net.minecraft.world.level.chunk.LevelChunk
import net.minecraft.world.level.chunk.status.ChunkStatus
import net.minecraft.world.level.dimension.BuiltinDimensionTypes
import net.minecraft.world.level.dimension.DimensionType
import net.minecraft.world.level.entity.LevelEntityGetter
import net.minecraft.world.level.gameevent.GameEvent
import net.minecraft.world.level.levelgen.Heightmap
import net.minecraft.world.level.lighting.LevelLightEngine
import net.minecraft.world.level.material.Fluid
import net.minecraft.world.level.material.FluidState
import net.minecraft.world.level.saveddata.maps.MapId
import net.minecraft.world.level.saveddata.maps.MapItemSavedData
import net.minecraft.world.level.storage.LevelData
import net.minecraft.world.level.storage.WritableLevelData
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import net.minecraft.world.scores.Scoreboard
import net.minecraft.world.ticks.BlackholeTickAccess
import net.minecraft.world.ticks.LevelTickAccess
import java.util.UUID
import java.util.function.BooleanSupplier
import java.util.function.Predicate
import net.ccbluex.agent.math.BlockPos as AgentBlockPos
import net.ccbluex.agent.math.Vec3 as AgentVec3

/**
 * A [Level] over the blocks of [world], a server's or a client's, so entities such as players move through a [TestWorld]
 * as they do in the game. It holds the [Entity]s [add]ed to it for entity lookups; nothing in it ever ticks by itself,
 * and what a game changes in a level (blocks, sounds, particles) is dropped.
 *
 * Call [MinecraftBootstrap.ensureInitialized] before the test class first names [TestLevel]: loading [Level] already
 * needs the registries.
 *
 * @agent claude-opus-5-5
 * @agent gemini-4-neon
 */
public class TestLevel @JvmOverloads constructor(
    private val world: TestWorld,
    isClientSide: Boolean = false,
    dimension: ResourceKey<DimensionType> = BuiltinDimensionTypes.OVERWORLD,
) : Level(
    LEVEL_DATA,
    Level.OVERWORLD,
    registries,
    registries.lookupOrThrow(Registries.DIMENSION_TYPE).getOrThrow(dimension),
    isClientSide,
    0,
) {

    private val members = ArrayList<Entity>()

    /**
     * What the clock of the day shows, and how much it goes on a tick.
     */
    public var clockTicks: Long = 0
    public var clockRate: Float = 1f

    private val clock = object : ClockInstance {
        override fun totalTicks(): Long = clockTicks
        override fun partialTick(): Float = 0f
        override fun rate(): Float = clockRate
        override fun isPaused(): Boolean = false
    }

    /**
     * The ticks a test lets pass.
     *
     * @agent claude-opus-5-6
     */
    public var ticks: Long = 0

    override fun getGameTime(): Long = ticks
    private val chunks = HashMap<ChunkPos, ChunkAccess>()
    private val border = WorldBorder()
    private val chunkSource = object : ChunkSource() {
        override fun getChunk(x: Int, z: Int, targetStatus: ChunkStatus, loadOrGenerate: Boolean): ChunkAccess? =
            if (world.isKnown(x shl 4, 0, z shl 4)) this@TestLevel.getChunk(x, z, targetStatus, loadOrGenerate) else null

        override fun tick(haveTime: BooleanSupplier, tickChunks: Boolean) = Unit
        override fun gatherStats(): String = "test"
        override fun getLoadedChunksCount(): Int = chunks.size
        override fun getLightEngine(): LevelLightEngine = unsupported()
        override fun getLevel(): BlockGetter = this@TestLevel
    }
    private val plains: Holder<Biome> = registries.lookupOrThrow(Registries.BIOME).getOrThrow(Biomes.PLAINS)
    private val tickRates = TickRateManager()

    /**
     * What the dimension does, which a test may change.
     *
     * @agent claude-opus-5-6
     */
    public var attributes: EnvironmentAttributeSystem =
        EnvironmentAttributeSystem.builder().addConstantLayer(dimensionType().attributes()).build()

    /**
     * Gives [entity] the next id and lets [getEntities] find it.
     */
    public fun add(entity: Entity): TestLevel = apply {
        members += entity
        entity.setId(members.size)
    }

    /**
     * A survival player standing still at [feet], facing [yRot], added to this level.
     */
    @JvmOverloads
    public fun player(feet: AgentVec3, yRot: Float = 0f, mode: GameType = GameType.SURVIVAL): Player {
        val player = object : Player(this, GameProfile(UUID.randomUUID(), "Tester")) {
            override fun gameMode(): GameType = mode
        }
        player.snapTo(feet.toMinecraft(), yRot, 0f)
        player.yHeadRot = yRot
        player.setOnGround(true)
        add(player)
        return player
    }

    override fun getBlockState(pos: BlockPos): BlockState = world.blocks.getBlockState(pos)

    override fun getBlockEntity(pos: BlockPos): BlockEntity? = null

    override fun getFluidState(pos: BlockPos): FluidState = world.blocks.getFluidState(pos)

    override fun getHeight(heightmapType: Heightmap.Types, x: Int, z: Int): Int {
        val opaque = heightmapType.isOpaque()
        val topY = world.minY + world.height - 1
        for (y in topY downTo world.minY) {
            if (opaque.test(world.getBlockState(AgentBlockPos(x, y, z)).toMinecraft())) {
                return y + 1
            }
        }
        return world.minY
    }

    override fun getChunkForCollisions(chunkX: Int, chunkZ: Int): BlockGetter = world.blocks

    override fun hasChunk(chunkX: Int, chunkZ: Int): Boolean = true

    /**
     * The blocks of [world] as they were when a chunk was first asked for; entities find fluids through it.
     *
     * @agent claude-opus-5-5
     * @agent claude-opus-5-6
     */
    override fun getChunk(chunkX: Int, chunkZ: Int, status: ChunkStatus, loadOrGenerate: Boolean): ChunkAccess =
        chunks.getOrPut(ChunkPos(chunkX, chunkZ)) { copyChunk(chunkX, chunkZ) }

    /**
     * Changes a block for everything in this level, as a host tells its library unless it is not [isReported].
     *
     * @agent claude-opus-5-6
     */
    public fun change(pos: BlockPos, state: BlockState, isReported: Boolean = true) {
        world.set(pos.x, pos.y, pos.z, state)
        chunks[ChunkPos(pos.x shr 4, pos.z shr 4)]?.getSection(getSectionIndex(pos.y))
            ?.setBlockState(pos.x and 15, pos.y and 15, pos.z and 15, state)
        if (isReported) SectionCache.blockChanged(this, pos)
    }

    private fun copyChunk(chunkX: Int, chunkZ: Int): ChunkAccess {
        val chunk = LevelChunk(this, ChunkPos(chunkX, chunkZ))
        for (pos in BlockPos.betweenClosed(0, minY, 0, 15, maxY, 15)) {
            val state = world.blocks.getBlockState(pos.offset(chunkX shl 4, 0, chunkZ shl 4))
            if (!state.isAir) {
                chunk.getSection(getSectionIndex(pos.y)).setBlockState(pos.x, pos.y and 15, pos.z, state)
            }
        }
        return chunk
    }

    override fun isLoaded(pos: BlockPos): Boolean = true

    override fun getEntities(except: Entity?, box: AABB, predicate: Predicate<in Entity>): List<Entity> =
        members.filter { it !== except && !it.isRemoved && it.boundingBox.intersects(box) && predicate.test(it) }

    override fun setBlock(pos: BlockPos, state: BlockState, flags: Int, maxUpdateDepth: Int): Boolean = false

    override fun sendBlockUpdated(pos: BlockPos, old: BlockState, new: BlockState, flags: Int) {}

    override fun playSeededSound(
        except: Entity?,
        x: Double,
        y: Double,
        z: Double,
        sound: Holder<SoundEvent>,
        source: SoundSource,
        volume: Float,
        xRot: Float,
        seed: Long,
    ) {}

    override fun playSeededSound(
        except: Entity?,
        from: Entity,
        sound: Holder<SoundEvent>,
        source: SoundSource,
        volume: Float,
        xRot: Float,
        seed: Long,
    ) {}

    override fun explode(
        source: Entity?,
        damageSource: DamageSource?,
        damageCalculator: ExplosionDamageCalculator?,
        x: Double,
        y: Double,
        z: Double,
        r: Float,
        fire: Boolean,
        interactionType: ExplosionInteraction,
        smallExplosionParticles: ParticleOptions?,
        largeExplosionParticles: ParticleOptions?,
        blockParticles: WeightedList<ExplosionParticleInfo>,
        explosionSound: Holder<SoundEvent>?,
    ) {}

    override fun addParticle(
        particle: ParticleOptions,
        x: Double,
        y: Double,
        z: Double,
        xd: Double,
        yd: Double,
        zd: Double,
    ) {}

    override fun levelEvent(source: Entity?, type: Int, pos: BlockPos, data: Int) {}

    override fun gameEvent(event: Holder<GameEvent>, position: Vec3, context: GameEvent.Context) {}

    override fun destroyBlockProgress(id: Int, blockPos: BlockPos, progress: Int) {}

    override fun setRespawnData(respawnData: LevelData.RespawnData) {}

    override fun getRespawnData(): LevelData.RespawnData = LevelData.RespawnData.DEFAULT

    override fun getEntity(id: Int): Entity? = members.firstOrNull { it.id == id }

    override fun getEntity(id: UUID): Entity? = members.firstOrNull { it.uuid == id }

    override fun dragonParts(): Collection<EnderDragonPart> = emptyList()

    override fun tickRateManager(): TickRateManager = tickRates

    override fun getMapData(id: MapId): MapItemSavedData? = null

    override fun getScoreboard(): Scoreboard = unsupported()

    /**
     * @agent claude-opus-5-5
     * @agent claude-opus-5-6
     */
    override fun recipeAccess(): RecipeAccess = object : RecipeAccess {
        override fun propertySet(id: ResourceKey<RecipePropertySet>): RecipePropertySet = RecipePropertySet.EMPTY
        override fun stonecutterRecipes(): SelectableRecipe.SingleInputSet<StonecutterRecipe> = unsupported()
    }

    override fun getEntities(): LevelEntityGetter<Entity> = unsupported()

    /**
     * @agent claude-opus-5-5
     * @agent claude-opus-5-6
     */
    override fun clockManager(): ClockManager = ClockManager { clock }

    override fun environmentAttributes(): EnvironmentAttributeSystem = attributes

    /**
     * @agent claude-opus-5-5
     * @agent claude-opus-5-6
     */
    override fun getChunkSource(): ChunkSource = chunkSource

    override fun getBlockTicks(): LevelTickAccess<Block> = BlackholeTickAccess.emptyLevelList()

    override fun getFluidTicks(): LevelTickAccess<Fluid> = BlackholeTickAccess.emptyLevelList()

    override fun players(): List<Player> = members.filterIsInstance<Player>().filterNot(Entity::isRemoved)

    override fun getWorldBorder(): WorldBorder = border

    override fun getUncachedBiome(x: Int, y: Int, z: Int): Holder<Biome> = plains

    override fun getSeaLevel(): Int = SEA_LEVEL

    override fun enabledFeatures(): FeatureFlagSet = FeatureFlags.DEFAULT_FLAGS

    private fun unsupported(): Nothing = throw UnsupportedOperationException("not in a TestLevel")

    public companion object {
        private const val SEA_LEVEL = 63

        /**
         * The vanilla registries with their data pack entries, as a server loads them before its first level.
         */
        private val registries: RegistryAccess by lazy {
            MinecraftBootstrap.ensureInitialized()
            val vanilla = ServerPacksSource.createVanillaPackSource().fullResources()
            val resources = MultiPackResourceManager(PackType.SERVER_DATA, listOf(vanilla))
            val layers = RegistryLayer.createRegistryAccess()
            val tags = TagLoader.loadTagsForExistingRegistries(resources, layers.getLayer(RegistryLayer.STATIC))
            val lookups = TagLoader.buildUpdatedLookups(layers.getAccessForLoading(RegistryLayer.WORLD), tags)
            val world = RegistryDataLoader.load(resources, lookups, RegistryDataLoader.WORLD_REGISTRIES, Runnable::run)
                .join()
            layers.replaceFrom(RegistryLayer.WORLD, world).compositeAccess()
        }

        private val LEVEL_DATA = object : WritableLevelData {
            override fun getRespawnData(): LevelData.RespawnData = LevelData.RespawnData.DEFAULT

            override fun setSpawn(respawnData: LevelData.RespawnData) {}

            override fun getGameTime(): Long = 0L

            override fun isHardcore(): Boolean = false

            override fun getDifficulty(): Difficulty = Difficulty.NORMAL

            override fun isDifficultyLocked(): Boolean = false
        }
    }
}
