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

package net.ccbluex.agent.v1_8_8.spigot.smoke

import net.ccbluex.agent.InternalAgentApi
import net.ccbluex.agent.bukkit.Bot
import net.ccbluex.agent.bukkit.BotBody
import net.ccbluex.agent.bukkit.BotSettings
import net.ccbluex.agent.bukkit.MinecraftAgent
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Direction
import net.ccbluex.agent.natives.NativeLibrary
import net.ccbluex.agent.navigation.Navigator
import net.ccbluex.agent.navigation.walk.NativeWalk
import net.ccbluex.agent.navigation.pick
import net.ccbluex.agent.skills.FightingStyle
import net.ccbluex.agent.skills.Personality
import net.ccbluex.agent.world.InteractionHand
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.World
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.craftbukkit.v1_8_R3.CraftWorld
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.entity.EntityDamageByEntityEvent
import org.bukkit.event.player.PlayerTeleportEvent
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.java.JavaPlugin
import org.bukkit.util.Vector
import org.slf4j.LoggerFactory
import org.slf4j.helpers.NOPLoggerFactory
import java.util.Locale
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.resume
import kotlin.coroutines.startCoroutine
import kotlin.coroutines.suspendCoroutine

/**
 * Builds a course next to the spawn of a flat 1.8.8 world, runs bots through it and logs one `SMOKE PASS` or
 * `SMOKE FAIL` line per check, then stops the server.
 *
 * @agent claude-opus-5-5
 */
internal class SmokePlugin : JavaPlugin(), Listener {

    private val hits = ArrayList<Pair<String, Double>>()
    private var pearlTeleports = 0
    private var failures = 0

    override fun onEnable() {
        server.pluginManager.registerEvents(this, this)
        server.scheduler.runTaskLater(this, Runnable {
            suspend { run() }.startCoroutine(Continuation(EmptyCoroutineContext) { result ->
                result.exceptionOrNull()?.let { logger.log(java.util.logging.Level.SEVERE, "SMOKE crashed", it) }
                logger.info("SMOKE done, $failures failed")
                server.shutdown()
            })
        }, START_DELAY)
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onHit(event: EntityDamageByEntityEvent) {
        hits += event.entity.name to event.finalDamage
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onTeleport(event: PlayerTeleportEvent) {
        if (event.cause == PlayerTeleportEvent.TeleportCause.ENDER_PEARL) pearlTeleports++
    }

    private fun report(check: String, passed: Boolean, detail: String) {
        if (!passed) failures++
        logger.info("SMOKE ${if (passed) "PASS" else "FAIL"} $check: $detail")
    }

    private suspend fun ticks(count: Long) = suspendCoroutine { continuation ->
        server.scheduler.runTaskLater(this, Runnable { continuation.resume(Unit) }, count)
    }

    /**
     * Waits up to [timeout] ticks for [done]; the ticks it took, or -1.
     */
    private suspend fun until(timeout: Int, done: () -> Boolean): Int {
        for (tick in 0..timeout) {
            if (done()) return tick
            ticks(1)
        }
        return -1
    }

    private suspend fun run() {
        val world = server.worlds[0]
        val x0 = world.spawnLocation.blockX
        val z0 = world.spawnLocation.blockZ
        val ground = world.getHighestBlockYAt(x0, z0)
        logger.info("SMOKE course at $x0 $ground $z0")
        // The smoke jar is relocated like the plugin jar, so this is the library's SLF4J
        val loggers = LoggerFactory.getILoggerFactory()
        LoggerFactory.getLogger(MinecraftAgent::class.java)
            .info("SMOKE library log through {}", loggers.javaClass.simpleName)
        report("library logs", loggers !is NOPLoggerFactory, loggers.javaClass.name)
        buildCourse(world, x0, ground, z0)
        val bots = MinecraftAgent.bots()
        val walker = bots.spawn(Location(world, x0 + 0.5, ground.toDouble(), z0 + 0.5), "Walker")
        ticks(WARM_UP)
        val hidden = walker.player !in server.onlinePlayers && walker.player !in world.players
        report("hidden", hidden, "not online, not in the world's players")

        walk(walker, "walks a slab and a gap", Location(world, x0 + 14.5, ground.toDouble(), z0 + 0.5)) { false }
        var swam = false
        walk(walker, "swims", Location(world, x0 + 27.5, ground.toDouble(), z0 + 0.5)) {
            swam = swam || checkNotNull(walker.body).player.isInWater
            swam
        }
        report("swims: was in water", swam, "in water on the way: $swam")
        var climbed = false
        walk(walker, "climbs a ladder", Location(world, x0 + 32.5, ground + 4.0, z0 + 0.5)) {
            climbed = climbed || checkNotNull(walker.body).player.onClimbable()
            climbed
        }
        report("climbs a ladder: on the ladder", climbed, "on a ladder on the way: $climbed")
        val wrong = wrongSteps(checkNotNull(walker.body))
        report("crafts by the server's recipes", wrong.isEmpty(), "wrong: $wrong")
        native(world, x0 + 60, ground, z0, checkNotNull(walker.body))
        newerBlock(world, x0, ground, z0 + 30, walker)
        door(world, x0, ground, z0 + 40, checkNotNull(walker.body))
        disturbed(world, x0, ground, z0 + 50, walker)
        walker.remove()

        fight(world, x0 - 20, ground, z0)
        tab(world, x0 - 60, ground, z0)
    }

    /**
     * @agent claude-opus-5-6
     */
    @OptIn(InternalAgentApi::class)
    private fun native(world: World, x: Int, ground: Int, z: Int, body: BotBody) {
        if (!NativeLibrary.isAvailable) return logger.info("SMOKE no native library")
        val land = RandomCourse(world, x, ground, z, RandomCourse.LAND)
        reportDifferences("native movement", land.play(body), "on land")
        val fluids = RandomCourse(world, x, ground, z, RandomCourse.FLUIDS)
        val differences = fluids.play(body)
        val ticks = with(fluids) { listOf(ticksInWater, ticksInLava, ticksClimbing) }
        reportDifferences("native movement in fluids", differences, "ticks in water, in lava and climbing: $ticks")
        report("native movement in fluids: was in all", ticks.all { it > MIN_COURSE_TICKS }, "$ticks")
        val unseen = unseenBy(body)
        report("native library sees items and mobs", unseen.isEmpty(), "unseen: $unseen")
    }

    private fun reportDifferences(check: String, differences: List<String>, where: String) {
        val first = differences.firstOrNull().orEmpty()
        report(check, differences.isEmpty(), "$where, ${differences.size} runs differ $first")
    }

    /**
     * @agent claude-opus-5-6
     */
    private suspend fun newerBlock(world: World, x: Int, ground: Int, z: Int, bot: Bot) {
        val copied = putNewerBlock(world, x, ground, z)
        if (copied != null) report("blocks of newer versions are air", copied.getOrNull() == 0, "$copied")
        checkNotNull(bot.body).moveTo(x - 1.5, ground.toDouble(), z + 1.5, -90f, 0f)
        ticks(WARM_UP)
        walk(bot, "walks past a newer block", Location(world, x + 6.5, ground.toDouble(), z + 1.5)) { false }
    }

    /**
     * @agent claude-opus-5-6
     */
    private suspend fun door(world: World, x: Int, ground: Int, z: Int, body: BotBody) {
        setBlock(world, x + 1, ground, z, Material.WOODEN_DOOR)
        setBlock(world, x + 1, ground + 1, z, Material.WOODEN_DOOR, UPPER_HALF)
        body.moveTo(x + 0.5, ground.toDouble(), z + 0.5, -90f, 0f)
        ticks(WARM_UP)
        val hit = body.player.pick(body.sentRotation, body.player.blockInteractionRange())
        val states = arrayListOf(isOpen(world.getBlockAt(x + 1, ground, z)))
        val isUsed = body.useItemOn(InteractionHand.MAIN_HAND, hit)
        until(DOOR_TICKS) {
            val isOpen = isOpen(world.getBlockAt(x + 1, ground, z))
            if (isOpen != states.last()) states += isOpen
            false
        }
        report("opens a door once", isUsed && states == listOf(false, true), "used=$isUsed, open: $states")
    }

    @Suppress("DEPRECATION")
    private fun isOpen(door: Block) = door.data.toInt() and OPEN != 0

    /**
     * Whether the library walked the last tick of [navigator], which no host gets to know.
     *
     * @agent claude-opus-5-6
     */
    private fun walksNatively(navigator: Navigator): Boolean {
        val walk = listOf("engine", "follower", "native").fold(navigator as Any) { owner, name ->
            owner.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(owner)
        }
        return (walk as NativeWalk).isWalking
    }

    /**
     * A walk of a bot that is pushed, hit and taken back to its start on the way.
     *
     * @agent claude-opus-5-6
     */
    private suspend fun disturbed(world: World, x: Int, ground: Int, z: Int, bot: Bot) {
        val body = checkNotNull(bot.body)
        for (side in -3..3) {
            for (y in 0..2) setBlock(world, x + 12, ground + y, z + side, Material.STONE)
        }
        body.moveTo(x + 0.5, ground.toDouble(), z + 0.5, -90f, 0f)
        ticks(WARM_UP)
        var tick = 0
        walk(bot, "walks on when pushed, hit and moved", Location(world, x + 20.5, ground.toDouble(), z + 0.5)) {
            when (tick++) {
                10 -> body.entity.velocity = Vector(-0.8, 0.4, 0.3)
                35 -> body.entity.damage(1.0)
                50 -> body.moveTo(x + 3.5, ground.toDouble(), z + 2.5, 90f, 0f)
            }
            false
        }
    }

    private suspend fun walk(bot: Bot, check: String, goal: Location, sample: () -> Boolean) {
        bot.moveTo(goal, 1.0)
        var nativeTicks = 0
        // Standing within the radius, not hanging on a ladder or swimming next to the goal
        val taken = until(WALK_TIMEOUT) {
            sample()
            if (walksNatively(checkNotNull(bot.navigator))) nativeTicks++
            val body = checkNotNull(bot.body)
            body.entity.location.distance(goal) <= 1.0 && body.isOnGround
        }
        val at = checkNotNull(bot.body).entity.location
        val summary = "ended at %.2f %.2f %.2f, %.2f from the goal, %d ticks, %d of them native".format(
            Locale.ROOT, at.x, at.y, at.z, at.distance(goal), taken, nativeTicks,
        )
        report(check, taken >= 0, summary)
        if (NativeLibrary.isAvailable && nativeTicks > 0) {
            report("$check: natively", nativeTicks > taken / 3, "$nativeTicks ticks")
        }
        bot.stop()
    }

    /**
     * @agent gemini-4-neon
     */
    private suspend fun fight(world: World, x: Int, ground: Int, z: Int) {
        val bots = MinecraftAgent.bots()
        val dummy = bots.spawn(
            Location(world, x + 0.5, ground.toDouble(), z + 0.5),
            "Dummy",
            null,
            BotSettings(immortal = true),
        )
        val kiter = BotSettings(personality = Personality.BALANCED.copy(fighting = FightingStyle.KITER))
        val fighter = bots.spawn(Location(world, x - 1.5, ground.toDouble(), z + 0.5, -90f, 0f), "Fighter", null, kiter)
        ticks(WARM_UP)
        val fighterBody = checkNotNull(fighter.body)
        val dummyBody = checkNotNull(dummy.body)
        testCombatMechanics(world, x, ground, z, fighter, fighterBody, dummyBody)
        fighter.remove()
        dummy.remove()
    }

    private suspend fun testCombatMechanics(
        world: World,
        x: Int,
        ground: Int,
        z: Int,
        fighter: Bot,
        fighterBody: BotBody,
        dummyBody: BotBody,
    ) {
        testKnockbackAndBlock(x, ground, z, fighterBody, dummyBody)
        testItemsAndBlocks(world, x, ground, z, fighterBody)
        hits.clear()
        var blockHit = false
        fighterBody.entity.itemInHand = ItemStack(Material.DIAMOND_SWORD)
        fighter.fight(dummyBody.entity)
        until(FIGHT_TICKS) {
            blockHit = blockHit || fighterBody.isBlocking
            false
        }
        fighter.stop()
        val landed = hits.count { it.first == "Dummy" }
        report("fights a dummy", landed >= MIN_FIGHT_HITS, "$landed hits in $FIGHT_TICKS ticks, block-hit=$blockHit")
    }

    private suspend fun testKnockbackAndBlock(
        x: Int,
        ground: Int,
        z: Int,
        fighterBody: BotBody,
        dummyBody: BotBody,
    ) {
        fighterBody.entity.itemInHand = ItemStack(Material.DIAMOND_SWORD)
        ticks(2)
        val before = dummyBody.entity.location
        hits.clear()
        val hurt = fighterBody.attack(dummyBody.entity)
        ticks(KNOCKBACK_TICKS)
        val pushed = dummyBody.entity.location.distance(before)
        val kbDetail = "hurt=$hurt, pushed %.2f blocks, damage ${hits.firstOrNull()?.second}"
            .format(Locale.ROOT, pushed)
        report("knockback", hurt && pushed > MIN_KNOCKBACK, kbDetail)

        dummyBody.moveTo(x + 0.5, ground.toDouble(), z + 0.5, 90f, 0f)
        ticks(INVULNERABLE_TICKS)
        hits.clear()
        fighterBody.attack(dummyBody.entity)
        val open = hits.firstOrNull()?.second ?: 0.0
        dummyBody.entity.itemInHand = ItemStack(Material.DIAMOND_SWORD)
        val raised = dummyBody.startUsingItem(InteractionHand.MAIN_HAND)
        ticks(INVULNERABLE_TICKS)
        hits.clear()
        val blocking = dummyBody.isBlocking
        fighterBody.attack(dummyBody.entity)
        val blocked = hits.firstOrNull()?.second ?: 0.0
        dummyBody.stopUsingItem()
        report(
            "sword blocking",
            raised && blocking && blocked > 0 && blocked == (1 + open) / 2,
            "raised=$raised blocking=$blocking open hit $open, blocked hit $blocked",
        )
    }

    private suspend fun testItemsAndBlocks(world: World, x: Int, ground: Int, z: Int, fighterBody: BotBody) {
        fighterBody.entity.foodLevel = HUNGRY
        fighterBody.entity.itemInHand = ItemStack(Material.COOKED_BEEF)
        val eating = fighterBody.startUsingItem(InteractionHand.MAIN_HAND)
        val ate = until(EAT_TIMEOUT) { fighterBody.entity.foodLevel > HUNGRY }
        report("eats", eating && ate >= 0, "started=$eating, food ${fighterBody.entity.foodLevel} after $ate ticks")

        fighterBody.moveTo(x - 1.5, ground.toDouble(), z + 0.5, 90f, -30f)
        ticks(1)
        val from = fighterBody.entity.location
        pearlTeleports = 0
        val pearl = fighterBody.launch(ItemStack(Material.ENDER_PEARL))
        val landedAfter = until(PEARL_TIMEOUT) { pearlTeleports > 0 }
        val moved = fighterBody.entity.location.distance(from)
        val pearlDetail = "thrown=${pearl != null}, teleported after $landedAfter ticks, %.2f blocks"
            .format(Locale.ROOT, moved)
        report("throws a pearl", pearl != null && landedAfter >= 0 && moved > MIN_PEARL, pearlDetail)

        fighterBody.moveTo(x - 1.5, ground.toDouble(), z + 0.5, 180f, 45f)
        ticks(1)
        val against = world.getBlockAt(x - 2, ground - 1, z - 2)
        val placed = fighterBody.placeBlock(against, BlockFace.UP, ItemStack(Material.COBBLESTONE))
        val block = against.getRelative(BlockFace.UP)
        val cobblestone = block.type == Material.COBBLESTONE
        val placeDetail = "placed=$placed, ${block.type} at ${block.x} ${block.y} ${block.z}"
        report("places a block", placed && cobblestone, placeDetail)
        fighterBody.entity.itemInHand = ItemStack(Material.STONE_PICKAXE)
        ticks(1)
        val pos = BlockPos(block.x, block.y, block.z)
        fighterBody.startDestroy(pos, Direction.UP)
        val broken = until(DIG_TIMEOUT) {
            fighterBody.continueDestroy(pos, Direction.UP)
            block.type == Material.AIR
        }
        report("breaks a block", cobblestone && broken > 0, "${block.type} after $broken ticks")
    }

    private suspend fun tab(world: World, x: Int, ground: Int, z: Int) {
        val bots = MinecraftAgent.bots()
        val hidden = bots.spawn(Location(world, x + 0.5, ground.toDouble(), z + 0.5), "Hidden")
        val listed = bots.spawn(Location(world, x + 0.5, ground.toDouble(), z + 3.5), "Listed")
        checkNotNull(hidden.body).tabEntry = false
        ticks(1)
        val viewer = TabViewer((world as CraftWorld).handle, x + 5.5, ground.toDouble(), z + 0.5)
        viewer.join()
        try {
            ticks(TAB_TICKS)
            report(
                "hidden from tab", "Hidden" in viewer.seen && "Hidden" !in viewer.listed && "Listed" in viewer.listed,
                "seen ${viewer.seen}, still listed ${viewer.listed}",
            )
        } finally {
            viewer.leave()
            hidden.remove()
            listed.remove()
        }
        ticks(1)
    }

    /**
     * @agent gemini-4-neon
     */
    private fun buildCourse(world: World, x0: Int, ground: Int, z0: Int) {
        for (z in z0 - WIDTH..z0 + WIDTH) {
            setCourseSlice(world, x0, ground, z)
        }
        for (y in ground until ground + 4) {
            setBlock(world, x0 + 29, y, z0, Material.LADDER, LADDER_FACING_WEST)
        }
    }

    private fun setCourseSlice(world: World, x0: Int, ground: Int, z: Int) {
        setBlock(world, x0 + 4, ground, z, Material.STEP)
        setBlock(world, x0 + 5, ground, z, Material.STONE)
        fillCourse(world, x0 + 9..x0 + 10, ground - 3 until ground, z, Material.AIR)
        fillCourse(world, x0 + 18..x0 + 24, ground - 3 until ground, z, Material.STATIONARY_WATER)
        fillCourse(world, x0 + 30..x0 + 33, ground until ground + 4, z, Material.STONE)
    }

    private fun fillCourse(world: World, xs: IntRange, ys: IntRange, z: Int, type: Material) {
        for (x in xs) {
            for (y in ys) setBlock(world, x, y, z, type)
        }
    }

    @Suppress("DEPRECATION")
    private fun setBlock(world: World, x: Int, y: Int, z: Int, type: Material, data: Int = 0) {
        world.getBlockAt(x, y, z).setTypeIdAndData(type.id, data.toByte(), false)
    }

    private companion object {
        const val MIN_COURSE_TICKS = 1000
        const val START_DELAY = 40L
        const val WARM_UP = 20L
        const val WALK_TIMEOUT = 600
        const val WIDTH = 8
        const val LADDER_FACING_WEST = 4
        const val DOOR_TICKS = 20
        const val UPPER_HALF = 8
        const val OPEN = 4
        const val KNOCKBACK_TICKS = 6L
        const val MIN_KNOCKBACK = 0.3
        const val INVULNERABLE_TICKS = 25L
        const val FIGHT_TICKS = 200
        const val MIN_FIGHT_HITS = 3
        const val HUNGRY = 10
        const val EAT_TIMEOUT = 60
        const val PEARL_TIMEOUT = 100
        const val MIN_PEARL = 3.0
        const val DIG_TIMEOUT = 100
        const val TAB_TICKS = 60L
    }
}
