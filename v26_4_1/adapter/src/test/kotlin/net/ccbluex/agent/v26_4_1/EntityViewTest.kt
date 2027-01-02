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

package net.ccbluex.agent.v26_4_1

import net.ccbluex.agent.math.Vec3
import net.ccbluex.agent.math.ViewRotation
import net.ccbluex.agent.pathfinder.MinecraftBootstrap
import net.ccbluex.agent.pathfinder.TestLevel
import net.ccbluex.agent.pathfinder.TestWorld
import net.ccbluex.agent.world.entity.Enemy
import net.ccbluex.agent.world.entity.Raider
import net.minecraft.core.component.DataComponents
import net.minecraft.resources.Identifier
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.Mob
import net.minecraft.world.entity.ai.attributes.AttributeModifier
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.entity.animal.cow.Cow
import net.minecraft.world.entity.monster.Witch
import net.minecraft.world.entity.monster.hoglin.Hoglin
import net.minecraft.world.entity.monster.illager.Pillager
import net.minecraft.world.entity.monster.piglin.Piglin
import net.minecraft.world.entity.monster.piglin.PiglinBrute
import net.minecraft.world.entity.monster.zombie.Zombie
import net.minecraft.world.entity.monster.zombie.ZombifiedPiglin
import net.minecraft.world.entity.vehicle.boat.Boat
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.component.AttackRange
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Where a player is and looks by what the server knows of it.
 */
class EntityViewTest {

    companion object {
        init {
            MinecraftBootstrap.ensureInitialized()
        }
    }

    private val feet = TestWorld.feet(0, 1, 0)

    @Test
    fun `a client knows where others are before it has moved them there`() {
        val sent = TestWorld.feet(3, 1, 0)
        val player = TestLevel(TestWorld.flat(), isClientSide = true).player(feet, yRot = 30f)
        player.syncPacketPositionCodec(sent.x, sent.y, sent.z)
        player.moveOrInterpolateTo(sent.toMinecraft(), 60f, 12f)
        player.lerpHeadTo(90f)

        val view = player.toAgent()
        assertEquals(feet, view.position())
        assertEquals(sent, view.serverPosition)
        assertEquals(ViewRotation(90f, 12f), view.serverRotation)
    }

    @Test
    fun `a client has who rides where the vehicle is`() {
        val level = TestLevel(TestWorld.flat(), isClientSide = true)
        val rider = level.player(feet)
        rider.syncPacketPositionCodec(feet.x, feet.y, feet.z)
        val boat = Boat(EntityTypes.OAK_BOAT, level) { Items.OAK_BOAT }
        boat.setPos(feet.toMinecraft())
        assertTrue(rider.startRiding(boat, true, false))
        boat.setPos(TestWorld.feet(10, 1, 0).toMinecraft())
        boat.positionRider(rider)

        val view = rider.toAgent()
        assertEquals(10.5, view.serverPosition.x)
        assertEquals(view.position(), view.serverPosition)
    }

    @Test
    fun `a client knows by the way it went what the server saw it move`() {
        val player = TestLevel(TestWorld.flat(), isClientSide = true).player(feet)
        player.baseTick()
        player.setPos(player.position().add(0.28, 0.0, 0.0))
        player.setDeltaMovement(0.15, -0.0784, 0.0)
        player.baseTick()

        assertEquals(0.0, player.toAgent().knownMovement.distanceTo(Vec3(0.28, 0.0, 0.0)), 1.0E-9)
    }

    @Test
    fun `a server has them where they are`() {
        val player = TestLevel(TestWorld.flat()).player(feet, yRot = 30f)
        player.syncPacketPositionCodec(3.5, 1.0, 0.5)
        player.yHeadRot = 90f

        val view = player.toAgent()
        assertEquals(feet, view.serverPosition)
        assertEquals(ViewRotation(30f, 0f), view.serverRotation)
    }

    /**
     * @agent claude-opus-5-6
     */
    @Test
    fun `hits reach as far as the held stack says`() {
        val level = TestLevel(TestWorld.flat())
        val player = level.player(feet)
        val view = player.toAgent()
        assertEquals(0.0 to 3.0, view.minAttackReach to view.maxAttackReach)

        player.getAttribute(Attributes.ENTITY_INTERACTION_RANGE)!!.baseValue = 4.0
        player.setItemSlot(EquipmentSlot.MAINHAND, ItemStack(Items.DIAMOND_SWORD))
        assertEquals(0.0 to 4.0, view.minAttackReach to view.maxAttackReach)

        player.setItemSlot(EquipmentSlot.MAINHAND, ItemStack(Items.IRON_SPEAR))
        assertEquals(1.875 to 4.625, view.minAttackReach to view.maxAttackReach)

        val sword = ItemStack(Items.DIAMOND_SWORD)
        sword.set(DataComponents.ATTACK_RANGE, AttackRange(2f, 6f, 0f, 9f, 0.5f, 0.5f))
        player.setItemSlot(EquipmentSlot.MAINHAND, sword)
        assertEquals(1.5 to 6.5, view.minAttackReach to view.maxAttackReach)

        val zombie = Zombie(EntityTypes.ZOMBIE, level)
        zombie.setItemSlot(EquipmentSlot.MAINHAND, sword)
        assertEquals(0.5 to 3.5, zombie.toAgent().let { it.minAttackReach to it.maxAttackReach })
    }

    /**
     * @agent claude-opus-5-6
     */
    @Test
    fun `the game says who is an enemy`() {
        val level = TestLevel(TestWorld.flat())
        fun isEnemy(mob: Mob): Boolean = (mob.toAgent() as? Enemy)?.isNeutral == false
        val piglin = ZombifiedPiglin(EntityTypes.ZOMBIFIED_PIGLIN, level)
        assertTrue(isEnemy(Zombie(level)) && isEnemy(Hoglin(EntityTypes.HOGLIN, level)))
        assertFalse(isEnemy(Cow(EntityTypes.COW, level)) || isEnemy(piglin))
        piglin.isAggressive = true
        assertTrue(isEnemy(piglin))
        piglin.isAggressive = false
        piglin.persistentAngerEndTime = level.gameTime + 100
        assertTrue(isEnemy(piglin))
        piglin.stopBeingAngry()
        assertFalse(isEnemy(piglin))
        val attacking = Identifier.withDefaultNamespace("attacking")
        val speed = checkNotNull(piglin.getAttribute(Attributes.MOVEMENT_SPEED))
        speed.addTransientModifier(AttributeModifier(attacking, 0.05, AttributeModifier.Operation.ADD_VALUE))
        assertTrue(isEnemy(piglin))
        val trader = Piglin(EntityTypes.PIGLIN, level)
        assertFalse(isEnemy(trader))
        trader.isAggressive = true
        assertTrue(isEnemy(trader) && isEnemy(PiglinBrute(EntityTypes.PIGLIN_BRUTE, level)))
        assertTrue(Pillager(EntityTypes.PILLAGER, level).toAgent() is Raider)
        assertFalse(Witch(EntityTypes.WITCH, level).toAgent() is Raider)
    }
}
