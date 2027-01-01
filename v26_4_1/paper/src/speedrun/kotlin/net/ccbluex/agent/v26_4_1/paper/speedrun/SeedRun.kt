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

package net.ccbluex.agent.v26_4_1.paper.speedrun

import net.ccbluex.agent.bukkit.Bot
import net.ccbluex.agent.bukkit.BotSettings
import net.ccbluex.agent.bukkit.MinecraftAgent
import net.ccbluex.agent.navigation.BreakableBlocks
import net.ccbluex.agent.navigation.NavigationRuntime
import net.ccbluex.agent.navigation.Options
import net.ccbluex.agent.skills.AgentListener
import net.ccbluex.agent.skills.Personality
import net.ccbluex.agent.skills.SkillLevel
import net.ccbluex.agent.skills.games.speedrun.Speedrun
import net.ccbluex.agent.skills.games.speedrun.SpeedrunOptions
import net.ccbluex.agent.v26_4_1.paper.PaperBody
import net.ccbluex.agent.world.entity.Entity
import org.bukkit.Bukkit
import org.bukkit.entity.Enemy
import org.bukkit.entity.Player
import org.bukkit.event.entity.EntityDamageByEntityEvent
import org.bukkit.plugin.java.JavaPlugin
import java.io.File
import java.util.Locale
import java.util.Random

/**
 * Plays one [Speedrun] from the spawn of this server's world, writes how far it got to the file named by the
 * `speedrun.result` property and stops the server.
 *
 * The run does not depend on the speed of the machine: routes are searched within the tick, and a tick waits for the
 * chunks a client would have around it.
 *
 * @agent claude-opus-5-6
 */
internal class SeedRun : JavaPlugin() {

    private val reached = LinkedHashMap<Milestone, Long>()
    private var deathMessage: String? = null
    private var ending: String? = null
    private var goal: String? = null
    private var ticks = 0L
    private var health = 0.0

    override fun onEnable() {
        MinecraftAgent.start(this)
        server.scheduler.runTask(this, Runnable(::begin))
    }

    override fun onDisable() {
        MinecraftAgent.stop()
    }

    private fun begin() {
        val maxTicks = System.getProperty("speedrun.ticks").toLong()
        val bots = MinecraftAgent.bots()
        bots.runtime = NavigationRuntime.ticked(Random(0)) { ticks }
        val spawn = server.worlds.first().spawnLocation.toCenterLocation()
        spawn.y = server.worlds.first().getHighestBlockYAt(spawn) + 1.0
        val bot = bots.spawn(
            spawn,
            "Runner",
            null,
            BotSettings(
                respawns = false,
                minigame = true,
                skillLevel = SkillLevel.HARD,
                personality = Personality.BALANCED,
                navigation = Options(
                    canBreak = true,
                    canPlace = true,
                    canBoat = true,
                    canEat = true,
                    breakableBlocks = BreakableBlocks.NATURAL,
                ),
            ),
        )
        bot.player?.let(Start.valueOf(System.getProperty("speedrun.start").uppercase(Locale.ROOT))::equip)
        bot.addAgentListener(Journal(bot))
        bot.play(Speedrun(SpeedrunOptions(maxRunTicks = maxTicks.toInt())))
        server.scheduler.runTaskTimer(this, Runnable { tick(bot, maxTicks) }, 0L, 1L)
        server.serverTickManager.requestGameToSprint((maxTicks + 1_000).toInt())
    }

    private fun tick(bot: Bot, maxTicks: Long) {
        ticks++
        val player = bot.player
        if (player == null || player.isDead || ending != null || ticks > maxTicks + 100) {
            finish(player)
            return
        }
        (bot.body as? PaperBody)?.playAsPlayer()
        if (player.health < health - 0.5) {
            logger.info("RUN $ticks [${position(player)}] hurt to ${player.health.toInt()} by ${player.hurtBy()}, " +
                "${player.getNearbyEntities(8.0, 4.0, 8.0).count { it is Enemy }} near, " +
                "holds ${player.inventory.itemInMainHand.type} and ${player.inventory.itemInOffHand.type}" +
                if (player.isBlocking) ", blocking" else "")
        }
        health = player.health
        val doing = bot.game?.goal
        if (doing != goal || ticks % 600 == 0L) logger.info("RUN $ticks [${position(player)}] goal $doing")
        goal = doing
        Milestone.entries.filter { it !in reached && it.isReached(player) }.forEach {
            reached[it] = ticks
            logger.info("RUN $ticks reached ${it.name} at ${position(player)}")
        }
    }

    private fun finish(player: Player?) {
        server.scheduler.cancelTasks(this)
        val end = when {
            player?.isDead == true || player == null ->
                "died: " + (deathMessage ?: player?.lastDamageCause?.cause?.name?.lowercase(Locale.ROOT) ?: "gone")
            ending != null -> ending
            else -> "out of ticks"
        }
        val row = listOf(server.worlds.first().seed.toString()) +
            Milestone.entries.map { reached[it]?.toString().orEmpty() } + ticks.toString() + end.orEmpty()
        logger.info("RUN $ticks over: $end")
        File(System.getProperty("speedrun.result")).writeText(row.joinToString("\t") + "\n")
        Bukkit.shutdown()
    }

    private fun Player.hurtBy(): String =
        listOfNotNull(lastDamageCause?.cause, (lastDamageCause as? EntityDamageByEntityEvent)?.damager?.type)
            .joinToString(" ") { it.toString().lowercase(Locale.ROOT) }

    private fun position(player: Player?): String = player?.location?.let {
        "${it.world.environment.name.lowercase(Locale.ROOT)} ${it.blockX} ${it.blockY} ${it.blockZ}"
    } ?: "nowhere"

    /**
     * Writes what the bot does into the server's log, by tick and place.
     *
     * @agent claude-opus-5-6
     */
    private inner class Journal(private val bot: Bot) : AgentListener {

        override fun phase(name: String) = write("phase $name")

        override fun step(description: String) = write(description)

        override fun died(killer: Entity?) {
            val player = bot.player
            val cause = player?.lastDamageCause?.cause?.name?.lowercase(Locale.ROOT)
            deathMessage = listOfNotNull(cause, killer?.scoreboardName?.let { "by $it" }).joinToString(" ")
            write("died: $deathMessage")
        }

        override fun roundEnded(won: Boolean) {
            ending = if (won) "won" else "gave up at " + bot.game?.goal
        }

        private fun write(what: String) {
            val player = bot.player
            val health = player?.let { "%.0f hp %d food".format(Locale.ROOT, it.health, it.foodLevel) }
            logger.info("RUN $ticks [${position(player)}, $health] $what")
        }
    }
}
