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

import com.mojang.authlib.GameProfile
import java.util.UUID
import kotlin.math.floor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import net.ccbluex.agent.math.BlockPos
import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.v26_4_1.toAgent
import net.ccbluex.agent.v26_4_1.toMinecraft
import net.ccbluex.agent.world.ClipContext
import net.ccbluex.agent.world.HitResult
import net.ccbluex.agent.world.block.BlockStateProperties
import net.ccbluex.agent.world.block.Blocks
import net.ccbluex.agent.world.entity.Inventory
import net.ccbluex.agent.world.item.Items
import net.minecraft.world.level.GameType
import net.minecraft.world.entity.EquipmentSlot as McEquipmentSlot
import net.minecraft.world.entity.boss.enderdragon.EndCrystal as McEndCrystal
import net.minecraft.world.entity.player.Player as McPlayer
import net.minecraft.world.item.ItemStack as McItemStack
import net.minecraft.world.level.block.Blocks as McBlocks
import net.minecraft.world.level.block.RespawnAnchorBlock as McRespawnAnchor

/**
 * @agent gemini-4-neon
 * @agent claude-opus-5-6
 */
class SmpCombatTest {

    @Test
    fun `sees crystals, charged anchors and diving maces`() {
        val server = MockSmpServer()
        server.mcPlayer.snapTo(325.5, 10.0, 300.5, 0f, 0f)
        val session = Session(server.agent, server.senses, SmpConfig())
        val combat = session.defense.combat

        val crystal = server.spawnCrystal(Vec3(327.5, 10.0, 300.5))
        val blast = assertIs<CombatDecision.Evade>(combat.assess()).hazard
        assertEquals(HazardKind.END_CRYSTAL, blast.kind)
        assertTrue(blast.climbs, "has to get its feet out of the blast")
        crystal.discard()

        val anchor = BlockPos(327, 10, 300)
        val charged = McBlocks.RESPAWN_ANCHOR.defaultBlockState().setValue(McRespawnAnchor.CHARGE, 2)
        server.world.set(anchor.x, anchor.y, anchor.z, charged)
        val charges = server.world.getBlockState(anchor).getOptionalValue(BlockStateProperties.RESPAWN_ANCHOR_CHARGES)
        assertEquals(2, charges)
        assertEquals(HazardKind.RESPAWN_ANCHOR, assertIs<CombatDecision.Evade>(combat.assess()).hazard.kind)
        server.isNetherLike = true
        assertEquals(CombatDecision.Clear, combat.assess(), "fled from an anchor that works here")
        server.isNetherLike = null
        server.place(McBlocks.AIR, anchor)

        server.giveItem(Items.SHIELD, 1)
        val diver = server.spawnOpponent("MaceDiver", Vec3(327.5, 15.0, 300.5), Items.MACE)
        diver.setOnGround(false)
        diver.setDeltaMovement(0.0, -0.6, 0.0)
        val dive = assertIs<CombatDecision.Evade>(combat.assess(diver.toAgent())).hazard
        assertEquals(HazardKind.MACE_DROP, dive.kind)
        assertTrue(dive.raisesShield)
        Hazards(session).evade(dive)
        assertTrue(server.shieldRaisedCount >= 1)
    }

    @Test
    fun `puts the next totem into its hand, throws a pearl and goes home after the tag`() {
        val home = BlockPos(270, 10, 300)
        val server = MockSmpServer(warmupDurationTicks = 40, combatTagDurationTicks = 120).livingAt(home)
        server.mcPlayer.snapTo(310.5, 10.0, 300.5, 0f, 0f)
        val attacker = server.spawnOpponent("CrystalRaider", Vec3(307.5, 10.0, 300.5), Items.IRON_SWORD)
        server.mcPlayer.inventory.setItem(Inventory.SLOT_OFFHAND, mcStack(Items.TOTEM_OF_UNDYING))
        server.giveItem(Items.TOTEM_OF_UNDYING, 1)
        server.giveItem(Items.ENDER_PEARL, 2)
        server.giveItem(Items.DIAMOND_SWORD, 1)

        val smp = smpOf(server.senses, Options(teleport = TeleportOptions(warmupTicks = 40, settleTicks = 3)))
        server.runFor(smp, 2)
        assertEquals(2, server.carried(Items.TOTEM_OF_UNDYING))

        server.triggerTotemPop(attacker)
        server.runFor(smp, 5)
        assertTrue(server.holdsTotem())
        assertTrue(smp.count(Stat.TOTEMS_RESTOCKED) >= 1)
        assertTrue(server.pearlsThrown >= 1, "stayed with its last totem")
        assertEquals(0, server.combatTagViolations)

        attacker.snapTo(420.5, 10.0, 420.5, 0f, 0f)
        server.runFor(smp, 220)
        assertEquals(0, server.combatTagViolations)
        assertTrue(server.isAt(home, 6.0))
    }

    @Test
    fun `breaks off a warmup when hit and sends no command during the tag`() {
        val server = MockSmpServer()
        server.serverHome = HOME
        server.giveItem(Items.TOTEM_OF_UNDYING, 1)
        server.giveItem(Items.ENDER_PEARL, 2)
        val enemy = server.spawnOpponent("Raider", Vec3(40.5, 1.0, 0.5), Items.NETHERITE_SWORD)
        enemy.setItemSlot(McEquipmentSlot.CHEST, mcStack(Items.NETHERITE_CHESTPLATE))
        val smp = smpOf(server.senses, Options(teleport = TeleportOptions(warmupTicks = 100, settleTicks = 5)))
        server.runFor(smp, 40)

        enemy.snapTo(3.5, 1.0, 0.5, 0f, 0f)
        server.triggerPvpHit(enemy, damage = 6f)
        server.runFor(smp, 10)
        assertEquals(1, server.warmupsCanceled)
        assertTrue(server.holdsTotem())
        assertEquals(0, server.combatTagViolations)

        enemy.snapTo(60.5, 1.0, 60.5, 0f, 0f)
        server.runFor(smp, 290)
        assertEquals(0, server.combatTagViolations)
        assertEquals(0, server.combatTagTicks)

        server.runFor(smp, 160)
        assertEquals(0, server.combatTagViolations)
        assertTrue(server.warmupsCompleted >= 1)
        assertTrue(server.isAt(HOME, 4.0))
    }

    @Test
    fun `covers its feet from a crystal with a block`() {
        val server = MockSmpServer()
        server.serverHome = BlockPos(260, 10, 260)
        server.mcPlayer.snapTo(300.5, 10.0, 300.5, 0f, 0f)
        server.place(McBlocks.OBSIDIAN, BlockPos(303, 9, 300))
        val origin = Vec3(303.5, 10.0, 300.5)
        server.spawnCrystal(origin)
        server.giveItem(Items.OBSIDIAN, 4)
        server.giveItem(Items.TOTEM_OF_UNDYING, 1)
        val hazards = Hazards(Session(server.agent, server.senses, SmpConfig()))
        assertTrue(hazards.isExposedTo(origin))
        val healthWithoutCover = server.healthAfterBlast(origin)

        val smp = smpOf(server.senses, Options(restock = RestockOptions.NONE))
        server.runFor(smp, 3)
        assertTrue(server.world.getBlockState(BlockPos(301, 10, 300)).`is`(Blocks.OBSIDIAN))
        assertTrue(smp.count(Stat.BLAST_COVERS_PLACED) >= 1)
        assertFalse(hazards.isExposedTo(origin))
        val healthWithCover = server.healthAfterBlast(origin)
        assertTrue(
            healthWithCover > healthWithoutCover + 8.0,
            "$healthWithCover with and $healthWithoutCover without cover",
        )
    }

    /** @agent claude-opus-5-6 */
    @Test
    fun `covers itself with the block that stops most of the blast`() {
        val server = MockSmpServer()
        server.mcPlayer.snapTo(300.5, 10.0, 300.5, 0f, 0f)
        server.place(McBlocks.OBSIDIAN, BlockPos(303, 9, 300))
        server.spawnCrystal(Vec3(303.5, 10.0, 300.5))
        server.giveItem(Items.COBBLESTONE, 4)
        server.giveItem(Items.END_STONE, 4)
        server.runFor(smpOf(server.senses, Options(restock = RestockOptions.NONE)), 3)
        assertEquals("minecraft:end_stone", server.world.getBlockState(BlockPos(301, 10, 300)).block.id)
    }

    private fun MockSmpServer.healthAfterBlast(origin: Vec3): Double {
        val player = agent.body.player
        val box = player.boundingBox
        val source = origin.add(0.0, 0.25, 0.0)
        val xs = listOf(box.minX, (box.minX + box.maxX) * 0.5, box.maxX)
        val ys = listOf(box.minY + 0.1, (box.minY + box.maxY) * 0.5, box.maxY - 0.1)
        val zs = listOf(box.minZ, (box.minZ + box.maxZ) * 0.5, box.maxZ)
        val samples = xs.flatMap { x -> ys.flatMap { y -> zs.map { z -> Vec3(x, y, z) } } }
        val clear = samples.count { sample ->
            val line = ClipContext(source, sample, ClipContext.Block.COLLIDER, player)
            agent.body.level.clip(line).type != HitResult.Type.BLOCK
        }
        val distance = player.position().distanceTo(origin)
        val impact = (1.0 - distance / 12.0).coerceAtLeast(0.0) * clear / samples.size
        val damage = floor((impact * impact + impact) / 2.0 * 7.0 * 12.0 + 1.0)
        return (20.0 - damage * 0.25).coerceAtLeast(0.0)
    }

    @Test
    fun `breaks a shield with an axe and strikes with the sword`() {
        val server = MockSmpServer()
        server.mcPlayer.snapTo(300.5, 10.0, 300.5, 0f, 0f)
        server.mcPlayer.setItemSlot(McEquipmentSlot.HEAD, mcStack(Items.DIAMOND_HELMET))
        server.mcPlayer.setItemSlot(McEquipmentSlot.CHEST, mcStack(Items.DIAMOND_CHESTPLATE))
        server.giveItem(Items.DIAMOND_SWORD, 1)
        server.giveItem(Items.DIAMOND_AXE, 1)
        val blocker = blockingOpponent(server, Vec3(302.5, 10.0, 300.5))

        val smp = smpOf(server.senses, Options(restock = RestockOptions.NONE))
        server.runFor(smp, 8)
        assertFalse(blocker.isUsingItem)
        assertTrue(smp.count(Stat.SHIELDS_DISABLED) >= 1)
        assertTrue(server.combat.shieldsBrokenCount >= 1)
        assertTrue(server.combat.followUpSwordHits >= 1)
        assertEquals(Items.DIAMOND_AXE, server.combat.attackWeaponsLog.first())
        assertTrue(Items.DIAMOND_SWORD in server.combat.attackWeaponsLog)
    }

    private fun blockingOpponent(server: MockSmpServer, pos: Vec3): McPlayer {
        var isShielding = true
        val enemy = object : McPlayer(server.level, GameProfile(UUID.randomUUID(), "ShieldDuelist")) {
            override fun gameMode(): GameType = GameType.SURVIVAL
            override fun isBlocking(): Boolean = isShielding
            override fun isUsingItem(): Boolean = isShielding
            override fun getUseItem(): McItemStack = if (isShielding) offhandItem else McItemStack.EMPTY
            override fun stopUsingItem() {
                isShielding = false
            }
        }
        enemy.snapTo(pos.toMinecraft(), 0f, 0f)
        enemy.setOnGround(true)
        enemy.setItemSlot(McEquipmentSlot.HEAD, mcStack(Items.IRON_HELMET))
        enemy.setItemSlot(McEquipmentSlot.CHEST, mcStack(Items.IRON_CHESTPLATE))
        enemy.setItemSlot(McEquipmentSlot.MAINHAND, mcStack(Items.IRON_SWORD))
        enemy.setItemSlot(McEquipmentSlot.OFFHAND, mcStack(Items.SHIELD))
        server.level.add(enemy)
        server.opponents += enemy.scoreboardName
        return enemy
    }

    @Test
    fun `flies away from a stronger player and goes home once the tag is over`() {
        val home = BlockPos(260, 10, 260)
        val server = MockSmpServer(warmupDurationTicks = 25, combatTagDurationTicks = 80).livingAt(home)
        server.mcPlayer.snapTo(300.5, 10.0, 300.5, 0f, 0f)
        server.mcPlayer.setItemSlot(McEquipmentSlot.CHEST, mcStack(Items.ELYTRA))
        server.mcPlayer.inventory.setItem(Inventory.SLOT_OFFHAND, mcStack(Items.TOTEM_OF_UNDYING))
        server.giveItem(Items.TOTEM_OF_UNDYING, 1)
        server.giveItem(Items.ENDER_PEARL, 1)
        server.giveItem(Items.FIREWORK_ROCKET, 6)
        val hunter = server.spawnOpponent("Hunter", Vec3(305.5, 10.0, 300.5), Items.NETHERITE_SWORD)
        hunter.setItemSlot(McEquipmentSlot.HEAD, mcStack(Items.NETHERITE_HELMET))
        hunter.setItemSlot(McEquipmentSlot.CHEST, mcStack(Items.NETHERITE_CHESTPLATE))
        val options = Options(
            teleport = TeleportOptions(warmupTicks = 25, settleTicks = 2),
            restock = RestockOptions.NONE,
        )
        val smp = smpOf(server.senses, options)
        server.runFor(smp, 2)
        server.triggerTotemPop(hunter)
        server.runFor(smp, 3)
        hunter.snapTo(server.mcPlayer.x + 8.0, server.mcPlayer.y, server.mcPlayer.z, 0f, 0f)
        server.runFor(smp, 25)

        assertTrue(server.pearlsThrown >= 1)
        assertTrue(server.combat.rocketsFired >= 1)
        assertTrue(smp.count(Stat.ELYTRA_ESCAPES) >= 1)
        val distance = server.mcPlayer.distanceTo(hunter)
        assertTrue(distance >= 24f, "only $distance blocks away")
        assertEquals(0, server.combatTagViolations)

        server.runFor(smp, 160)
        assertEquals(0, server.combatTagViolations)
        assertTrue(server.isAt(home, 8.0))
    }

    @Test
    fun `does not fire or swap offhand when rockets are on cooldown`() {
        val server = MockSmpServer().livingAt(HOME)
        server.mcPlayer.snapTo(300.5, 15.0, 300.5, 0f, 0f)
        server.mcPlayer.setOnGround(false)
        server.mcPlayer.setItemSlot(McEquipmentSlot.CHEST, mcStack(Items.ELYTRA))
        server.mcPlayer.inventory.setItem(Inventory.SLOT_OFFHAND, mcStack(Items.TOTEM_OF_UNDYING))
        server.giveItem(Items.FIREWORK_ROCKET, 4)
        server.mcPlayer.startFallFlying()
        server.mcPlayer.cooldowns.addCooldown(mcStack(Items.FIREWORK_ROCKET), 40)
        val hunter = server.spawnOpponent("Hunter", Vec3(305.5, 15.0, 300.5), Items.NETHERITE_SWORD)
        val session = Session(server.agent, server.senses, SmpConfig())

        assertFalse(Flight(session).flee(hunter.toAgent(), usesPearl = false, usesElytra = true))
        assertEquals(0, server.combat.rocketsFired)
        assertTrue(server.holdsTotem())
        assertEquals(VoidRecovery.ELYTRA_ROCKET_CLIMB, Flight(session).leaveVoid(Vec3(300.5, 10.0, 300.5)))
        assertEquals(0, server.combat.rocketsFired)
        assertTrue(server.holdsTotem())
    }

    /** @agent claude-opus-5-6 */
    @Test
    fun `hits only what the held item reaches`() {
        val server = MockSmpServer().livingAt(HOME)
        server.mcPlayer.snapTo(300.5, 10.0, 300.5, 0f, 0f)
        server.giveItem(Items.DIAMOND_SWORD, 1)
        val target = server.spawnOpponent("Hunter", Vec3(303.95, 10.0, 300.5), Items.NETHERITE_SWORD)
        val combat = Session(server.agent, server.senses, SmpConfig()).defense.combat

        assertFalse(combat.strike(target.toAgent(), slot = 0), "hit a hitbox more than three blocks away")
        target.snapTo(303.0, 10.0, 300.5, 0f, 0f)
        assertTrue(combat.strike(target.toAgent(), slot = 0))
    }

    private fun MockSmpServer.spawnCrystal(pos: Vec3): McEndCrystal =
        McEndCrystal(level, pos.x, pos.y, pos.z).also(level::add)
}
