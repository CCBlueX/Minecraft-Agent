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

package net.ccbluex.agent.skills.games.smp

import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.navigation.Listener
import net.ccbluex.agent.navigation.LookPurpose
import net.ccbluex.agent.navigation.Navigator
import net.ccbluex.agent.navigation.TestBody
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.skills.Agent
import net.ccbluex.agent.skills.AgentBody
import net.ccbluex.agent.skills.AgentListener
import net.ccbluex.agent.skills.ItemMatch
import net.ccbluex.agent.skills.Skills
import net.ccbluex.agent.skills.TestInventories
import net.ccbluex.agent.skills.games.FakeAgentBody
import net.ccbluex.agent.skills.games.RoundState
import net.ccbluex.agent.skills.games.playerNamed
import net.ccbluex.agent.skills.market.BuyOrder
import net.ccbluex.agent.skills.market.Conversion
import net.ccbluex.agent.skills.market.Economy
import net.ccbluex.agent.skills.market.Listing
import net.ccbluex.agent.skills.market.MenuButton
import net.ccbluex.agent.skills.market.SellQuote
import net.ccbluex.agent.skills.market.Trading
import net.ccbluex.agent.skills.market.stripFormatting
import net.ccbluex.agent.v26_3.toAgent
import net.ccbluex.agent.v26_3.toMinecraft
import net.ccbluex.agent.world.BlockHitResult
import net.ccbluex.agent.world.ContainerInput
import net.ccbluex.agent.world.ContainerMenu
import net.ccbluex.agent.world.Heightmap
import net.ccbluex.agent.world.Input
import net.ccbluex.agent.world.InteractionHand
import net.ccbluex.agent.world.Level
import net.ccbluex.agent.world.LevelBlocks
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.entity.Entity
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.entity.Player
import net.ccbluex.agent.world.item.Item
import net.ccbluex.agent.world.item.ItemStack
import net.ccbluex.agent.world.item.Items
import net.minecraft.core.component.DataComponents
import net.minecraft.network.chat.Component
import net.minecraft.world.item.BlockItem
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import net.ccbluex.agent.navigation.Options as NavOptions
import net.minecraft.world.entity.player.Player as McPlayer
import net.minecraft.world.item.ItemStack as McItemStack
import net.minecraft.world.level.block.Blocks as McBlocks

/**
 * Tick-driven mock SMP server over [TestWorld] and [TestLevel] reproducing protected spawns, warmup-gated teleports,
 * double-confirm homes, 15s combat tags that count blocked-command violations, persistent ender chests, graves, heart
 * withdrawals and TPA requests. GUI chest menus live in [MockSmpMenus].
 *
 * @agent gemini-4-neon
 */
internal class MockSmpServer(
    val mode: Mode = Mode.ECONOMY,
    startingBalance: Double = 1500.0,
    startingHearts: Int? = if (mode == Mode.LIFESTEAL) 10 else null,
    val warmupDurationTicks: Int = 100,
    val combatTagDurationTicks: Int = 300,
    val wildLanding: BlockPos = BlockPos(300, 10, 300),
) {

    init {
        MinecraftBootstrap.ensureInitialized()
        TestInventories.bootstrap()
    }

    val world: TestWorld = buildTerrain(wildLanding)
    val level: TestLevel = TestLevel(world)
    val mcPlayer: McPlayer = level.playerNamed("Bot", Vec3(0.5, 1.0, 0.5))

    var balance: Double = startingBalance
    var totalEarned: Double = 0.0
    var sellRevenue: Double = 0.0
    var orderRevenue: Double = 0.0
    var flipSpent: Double = 0.0
    var shopSpent: Double = 0.0
    var hearts: Int? = startingHearts
    var combatTagTicks: Int = 0
    var teleportCooldownTicks: Int = 0
    var serverHome: BlockPos? = null
    var activeGrave: Grave? = null
    var pendingRequest: TeleportRequest? = null
    var clockMillis: Long = 1_000_000L

    val teammates = HashSet<String>()
    val opponents = HashSet<String>()
    val protectedRegion = HashSet<BlockPos>()
    val multipliers = linkedMapOf("blocks" to 2.5, "crops" to 1.0, "default" to 1.0)
    val sellQuotes = ArrayList<SellQuote>()
    val buyOrders = ArrayList<BuyOrder>()
    val listings = ArrayList<Listing>()
    val conversions = ArrayList<Conversion>()
    val enderChest = Array(27) { McItemStack.EMPTY }
    val chests = HashMap<BlockPos, Array<McItemStack>>()
    val graveLoot = HashMap<BlockPos, Array<McItemStack>>()

    val commandLog = ArrayList<String>()
    val stepLog = ArrayList<String>()
    var combatTagViolations = 0
    var warmupsCompleted = 0
    var warmupsCanceled = 0
    var tpaAccepted = 0
    var tpaDenied = 0
    var setHomeConfirmCount = 0
    var pearlsThrown = 0
    var ticksElapsed = 0

    internal var currentMenu: ContainerMenu? = null
    private var pendingTeleport: PendingTeleport? = null
    private var awaitingSetHomeConfirm = false
    private var lastInput: Input = Input.EMPTY
    internal val menus = MockSmpMenus(this)

    val economy: Economy = object : Economy {
        override val balance: Double get() = this@MockSmpServer.balance
        override fun sellMultiplier(category: String): Double = multipliers[category] ?: 1.0
        override val sellQuotes: List<SellQuote> get() = this@MockSmpServer.sellQuotes.toList()
        override val buyOrders: List<BuyOrder> get() = this@MockSmpServer.buyOrders.toList()
        override val listings: List<Listing> get() = this@MockSmpServer.listings.toList()
        override val conversions: List<Conversion> get() = this@MockSmpServer.conversions.toList()
    }

    val senses: Senses = object : Senses {
        override val state: RoundState = RoundState.PLAYING
        override val countdownSeconds: Int? = null
        override val matchSeconds: Int get() = ticksElapsed / 20
        override fun isOpponent(entity: Entity): Boolean = entity is Player && entity.scoreboardName in opponents
        override fun isTeammate(entity: Entity): Boolean = entity is Player && entity.scoreboardName in teammates
        override val isSpectator: Boolean = false
        override val ownSpawn: Vec3 = Vec3(0.5, 1.0, 0.5)
        override val isInSpawn: Boolean get() = mcPlayer.position().toAgent().distanceTo(ownSpawn) <= spawnRadius
        override val spawnRadius: Double = 128.0
        override val serverHome: BlockPos? get() = this@MockSmpServer.serverHome
        override fun onHomeSet(pos: BlockPos) {
            this@MockSmpServer.serverHome = pos
        }
        override val combatTagTicks: Int get() = this@MockSmpServer.combatTagTicks
        override val teleportCooldownTicks: Int get() = this@MockSmpServer.teleportCooldownTicks
        override val economy: Economy get() = this@MockSmpServer.economy
        override val hearts: Int? get() = this@MockSmpServer.hearts
        override val heartItem: ItemMatch = ItemMatch { stack ->
            !stack.isEmpty && stack.hoverName?.let(::stripFormatting)?.contains("Heart", ignoreCase = true) == true
        }
        override val activeGrave: Grave? get() = this@MockSmpServer.activeGrave
        override fun onGraveCleared(grave: Grave) {
            if (this@MockSmpServer.activeGrave == grave) this@MockSmpServer.activeGrave = null
        }
        override val pendingTeleportRequest: TeleportRequest? get() = pendingRequest
        override fun onTeleportRequestHandled(request: TeleportRequest, accepted: Boolean) {
            if (pendingRequest == request) pendingRequest = null
            if (accepted) tpaAccepted++ else tpaDenied++
        }
        override fun canModify(pos: BlockPos): Boolean = !isInSpawn && pos !in protectedRegion
        override val clockMillis: Long get() = this@MockSmpServer.clockMillis
        override val commands: Commands = Commands(
            teleport = TeleportCommands(
                randomTeleport = "/rtp",
                randomTeleportMenu = listOf(MenuButton.ByName("Overworld")),
                home = "/home base",
                setHome = "/sethome base",
                confirmSetHomeTwice = true,
            ),
            market = MarketCommands(sell = "/sell", shop = "/shop", orders = "/orders", auction = "/ah"),
            utility = UtilityCommands(
                enderChest = "/ec",
                graves = "/graves",
                gravesMenu = listOf(MenuButton.ByName("Grave"), MenuButton.ByName("Teleport")),
                withdrawHeart = "/withdraw 1",
                acceptTeleport = "/tpaccept",
                denyTeleport = "/tpdeny",
            ),
        )

        override fun sendCommand(command: String) = dispatchCommand(command)
    }

    private val testBody = TestBody(mcPlayer, canDestroy = true)
    private val fakeBody = FakeAgentBody(testBody).apply {
        instantLook = true
        levelOverride = object : Level by this@MockSmpServer.level.toAgent() {
            override fun snapshot(minX: Int, minY: Int, minZ: Int, maxX: Int, maxY: Int, maxZ: Int): LevelBlocks =
                world
        }
    }

    val body: AgentBody = object : AgentBody by fakeBody {
        override val containerMenu: ContainerMenu? get() = currentMenu

        override fun press(input: Input, exact: Boolean) {
            lastInput = input
            fakeBody.press(input, exact)
        }

        override fun look(rotation: ViewRotation, purpose: LookPurpose) {
            mcPlayer.yRot = rotation.yRot
            mcPlayer.xRot = rotation.xRot
            fakeBody.look(rotation, purpose)
        }

        override fun startDestroy(pos: BlockPos, face: Direction): Boolean = breakBlockAt(pos)

        override fun continueDestroy(pos: BlockPos, face: Direction): Boolean = breakBlockAt(pos)

        override fun useItemOn(hand: InteractionHand, hit: BlockHitResult): Boolean = handleUseBlock(hit)

        override fun useItem(hand: InteractionHand): Boolean = handleUseItem()

        override fun swapWithOffhand(inventorySlot: Int) {
            val prev = mcPlayer.inventory.getItem(Inventory.SLOT_OFFHAND)
            mcPlayer.inventory.setItem(Inventory.SLOT_OFFHAND, mcPlayer.inventory.getItem(inventorySlot))
            mcPlayer.inventory.setItem(inventorySlot, prev)
        }

        override fun clickContainer(containerSlot: Int, button: Int, type: ContainerInput) =
            menus.handleClick(containerSlot, type)

        override fun closeContainer() = menus.handleClose()
    }

    val agent: Agent = Agent(
        body = body,
        navigator = Navigator(body, NavOptions(), Listener.NONE) { ticksElapsed * 50_000_000L },
        skills = Skills.builtIn(body),
        listener = object : AgentListener {
            override fun step(description: String) {
                stepLog += description
            }
        },
    )

    fun tick() {
        ticksElapsed++
        clockMillis += 50L
        if (combatTagTicks > 0) combatTagTicks--
        if (teleportCooldownTicks > 0) teleportCooldownTicks--
        applyMovementPhysics()
        tickPendingTeleport()
        agent.tick()
    }

    fun runFor(smp: Smp, ticks: Int) {
        if (agent.game !== smp) agent.game = smp
        repeat(ticks) { tick() }
    }

    fun triggerPvpHit(attacker: McPlayer, damage: Float = 4f) {
        combatTagTicks = combatTagDurationTicks
        mcPlayer.health = (mcPlayer.health - damage).coerceAtLeast(1f)
        pendingTeleport?.let {
            pendingTeleport = null
            warmupsCanceled++
        }
        agent.damaged(attacker.toAgent())
    }

    fun simulateDeath(): Double {
        var lostValue = 0.0
        for (slot in 0 until Inventory.INVENTORY_SIZE) {
            val stack = mcPlayer.inventory.getItem(slot)
            if (!stack.isEmpty) {
                lostValue += itemValue(stack.toAgent())
                mcPlayer.inventory.setItem(slot, McItemStack.EMPTY)
            }
        }
        hearts?.let { hearts = (it - 1).coerceAtLeast(0) }
        return lostValue
    }

    fun stashedEnderChestValue(): Double = enderChest.sumOf { if (it.isEmpty) 0.0 else itemValue(it.toAgent()) }

    fun stashedEnderChestCount(): Int = enderChest.sumOf { if (it.isEmpty) 0 else it.count }

    fun itemValue(stack: ItemStack): Double {
        if (stack.isEmpty) return 0.0
        if (senses.heartItem?.matches(stack) == true) return 5000.0
        return when (stack.item) {
            Items.TOTEM_OF_UNDYING -> 2000.0 * stack.count
            Items.DIAMOND -> 400.0 * stack.count
            Items.EMERALD -> 200.0 * stack.count
            Items.DIAMOND_SWORD -> 1000.0 * stack.count
            else -> Trading.directUnitPrice(economy, stack.item) * stack.count
        }
    }

    fun giveItem(item: Item, count: Int, customName: String? = null) {
        val stack = McItemStack(item.toMinecraft(), count)
        if (customName != null) stack.set(DataComponents.CUSTOM_NAME, Component.literal(customName))
        mcPlayer.inventory.add(stack)
    }

    fun placeGrave(pos: BlockPos, loot: List<McItemStack>, causedByLava: Boolean = false) {
        world.set(pos.x, pos.y, pos.z, McBlocks.PLAYER_HEAD.defaultBlockState())
        val slots = Array(27) { McItemStack.EMPTY }
        loot.forEachIndexed { idx, stack -> if (idx < slots.size) slots[idx] = stack.copy() }
        graveLoot[pos] = slots
        activeGrave = Grave(pos, clockMillis, causedByLava)
    }

    internal fun startWarmup(destination: Vec3) {
        pendingTeleport = PendingTeleport(mcPlayer.position().toAgent(), destination, warmupDurationTicks)
    }

    private fun dispatchCommand(raw: String) {
        val cmd = raw.trim()
        commandLog += cmd
        if (combatTagTicks > 0 && isBlockedInCombat(cmd)) {
            combatTagViolations++
            return
        }
        when {
            cmd == "/rtp" -> menus.openRtpDimensionMenu()
            cmd.startsWith("/sethome") -> handleSetHome()
            cmd.startsWith("/home") -> serverHome?.let { startWarmup(Vec3.atBottomCenterOf(it)) }
            cmd == "/sell" -> menus.openSellMenu()
            cmd == "/shop" -> menus.openShopMenu()
            cmd == "/ah" -> menus.openAuctionMenu()
            cmd == "/orders" -> menus.openOrdersMenu()
            cmd == "/ec" -> menus.openEnderChestMenu()
            cmd == "/graves" -> menus.openGravesMenu()
            cmd.startsWith("/withdraw") -> handleWithdrawHeart()
            cmd == "/tpaccept" || cmd == "/tpdeny" -> Unit
        }
    }

    private fun isBlockedInCombat(cmd: String): Boolean =
        BLOCKED_COMBAT_PREFIXES.any(cmd::startsWith)

    private fun handleSetHome() {
        val feet = mcPlayer.blockPosition().toAgent()
        if (serverHome != null && !awaitingSetHomeConfirm) {
            awaitingSetHomeConfirm = true
            return
        }
        awaitingSetHomeConfirm = false
        setHomeConfirmCount++
        serverHome = feet
    }

    private fun handleWithdrawHeart() {
        val current = hearts ?: return
        if (current <= 1) return
        hearts = current - 1
        giveItem(Items.EMERALD, 1, "§cHeart")
    }

    private fun tickPendingTeleport() {
        val tp = pendingTeleport ?: return
        val moved = mcPlayer.position().toAgent().distanceTo(tp.origin)
        if (moved > 0.25 || combatTagTicks > 0) {
            pendingTeleport = null
            warmupsCanceled++
            return
        }
        tp.remainingTicks--
        if (tp.remainingTicks <= 0) {
            pendingTeleport = null
            warmupsCompleted++
            mcPlayer.snapTo(tp.destination.toMinecraft(), mcPlayer.yRot, mcPlayer.xRot)
            mcPlayer.setOnGround(true)
        }
    }

    private fun applyMovementPhysics() {
        val input = lastInput
        lastInput = Input.EMPTY
        val (nx, ny, nz) = stepHorizontal(input)
        val finalY = if (world.getBlockState(BlockPos.containing(nx, ny - 0.05, nz)).isAir) ny - 1.0 else ny
        mcPlayer.snapTo(nx, finalY, nz, mcPlayer.yRot, mcPlayer.xRot)
        mcPlayer.setOnGround(!world.getBlockState(BlockPos.containing(nx, finalY - 0.05, nz)).isAir)
    }

    private fun stepHorizontal(input: Input): Triple<Double, Double, Double> {
        val forward = axisDelta(input.forward, input.backward)
        val strafe = axisDelta(input.left, input.right)
        if (forward == 0.0 && strafe == 0.0) return Triple(mcPlayer.x, mcPlayer.y, mcPlayer.z)
        val speed = when {
            input.sprint -> 0.28
            input.shift -> 0.08
            else -> 0.22
        }
        val rad = Math.toRadians(mcPlayer.yRot.toDouble())
        val dx = -sin(rad) * forward + cos(rad) * strafe
        val dz = cos(rad) * forward + sin(rad) * strafe
        val len = sqrt(dx * dx + dz * dz).coerceAtLeast(1e-6)
        val nx = mcPlayer.x + dx / len * speed
        val nz = mcPlayer.z + dz / len * speed
        return when {
            isPassable(nx, mcPlayer.y, nz) -> Triple(nx, mcPlayer.y, nz)
            isPassable(nx, mcPlayer.y + 1.0, nz) -> Triple(nx, mcPlayer.y + 1.0, nz)
            else -> Triple(mcPlayer.x, mcPlayer.y, mcPlayer.z)
        }
    }

    private fun axisDelta(positive: Boolean, negative: Boolean): Double =
        (if (positive) 1.0 else 0.0) - (if (negative) 1.0 else 0.0)

    private fun isPassable(x: Double, y: Double, z: Double): Boolean {
        val feet = BlockPos.containing(x, y, z)
        val head = BlockPos.containing(x, y + 1.0, z)
        return world.getBlockState(feet).getCollisionShape(level.toAgent(), feet).isEmpty &&
            world.getBlockState(head).getCollisionShape(level.toAgent(), head).isEmpty
    }

    private fun breakBlockAt(pos: BlockPos): Boolean {
        if (!senses.canModify(pos)) return false
        val state = world.getBlockState(pos)
        if (state.isAir) return true
        world.set(pos.x, pos.y, pos.z, Blocks.AIR.defaultBlockState())
        when (state.block.id) {
            "minecraft:bamboo" -> giveItem(Items.BAMBOO, 2)
            "minecraft:sugar_cane" -> giveItem(Items.SUGAR_CANE, 2)
            "minecraft:wheat" -> giveItem(Items.WHEAT, 2)
            "minecraft:dirt", "minecraft:grass_block", "minecraft:stone" -> giveItem(Items.COBBLESTONE, 1)
            "minecraft:player_head" -> graveLoot.remove(pos)?.forEach { if (!it.isEmpty) mcPlayer.inventory.add(it) }
        }
        return true
    }

    private fun handleUseBlock(hit: BlockHitResult): Boolean {
        val state = world.getBlockState(hit.blockPos)
        if (state.`is`(Blocks.CHEST) || state.block.id == "minecraft:player_head") {
            menus.openWorldContainer(hit.blockPos, isChest = state.`is`(Blocks.CHEST))
            return true
        }
        val held = mcPlayer.inventory.getItem(mcPlayer.inventory.selectedSlot)
        val blockItem = held.item as? BlockItem ?: return false
        val placePos = hit.blockPos.relative(hit.direction)
        if (!senses.canModify(placePos) || !world.getBlockState(placePos).canBeReplaced()) return false
        world.set(placePos.x, placePos.y, placePos.z, blockItem.block.defaultBlockState())
        held.shrink(1)
        if (blockItem.block == McBlocks.CHEST) chests[placePos] = Array(27) { McItemStack.EMPTY }
        return true
    }

    private fun handleUseItem(): Boolean {
        val held = mcPlayer.inventory.getItem(mcPlayer.inventory.selectedSlot)
        if (held.item != Items.ENDER_PEARL.toMinecraft()) return false
        held.shrink(1)
        pearlsThrown++
        val rad = Math.toRadians(mcPlayer.yRot.toDouble())
        val nx = mcPlayer.x - sin(rad) * 14.0
        val nz = mcPlayer.z + cos(rad) * 14.0
        val y = level.toAgent().getHeight(Heightmap.MOTION_BLOCKING_NO_LEAVES, nx.toInt(), nz.toInt()).toDouble()
        mcPlayer.snapTo(nx, y, nz, mcPlayer.yRot, mcPlayer.xRot)
        mcPlayer.setOnGround(true)
        return true
    }

    private fun buildTerrain(wild: BlockPos): TestWorld {
        val dirt = McBlocks.DIRT.defaultBlockState()
        val stone = McBlocks.STONE.defaultBlockState()
        return TestWorld()
            .fill(-20, -4, -20, 20, 0, 20, stone)
            .fill(wild.x - 40, wild.y - 6, wild.z - 40, wild.x + 40, wild.y - 1, wild.z + 40, dirt)
            .fill(wild.x - 40, wild.y - 7, wild.z - 40, wild.x + 40, wild.y - 7, wild.z + 40, stone)
    }

    private class PendingTeleport(val origin: Vec3, val destination: Vec3, var remainingTicks: Int)

    private companion object {
        val BLOCKED_COMBAT_PREFIXES = listOf(
            "/rtp", "/home", "/sethome", "/sell", "/shop", "/orders", "/ah", "/ec", "/withdraw", "/graves",
        )
    }
}
