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
package net.ccbluex.agent.skills.shoot;

import net.ccbluex.agent.math.Vec3;
import net.ccbluex.agent.pathfinder.MinecraftBootstrap;
import net.ccbluex.agent.pathfinder.TestLevel;
import net.ccbluex.agent.pathfinder.TestWorld;
import net.ccbluex.agent.prediction.Mixture;
import net.ccbluex.agent.skills.TestAgentBody;
import net.ccbluex.agent.v26_4_1.EntityViewKt;
import net.ccbluex.agent.world.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The bow aiming as Java calls it: defaults left out, and a {@link Mixture} of its own.
 */
final class AimControlFromJavaTest {

    private static final double SPEED = 0.2806;

    @BeforeAll
    static void bootstrap() {
        MinecraftBootstrap.INSTANCE.ensureInitialized();
    }

    /**
     * Expects who was at {@code origin} to run on along x.
     */
    private record Running(@NotNull Vec3 origin) implements Mixture {

        @Override
        public @NotNull Vec3 getOrigin() {
            return origin;
        }

        @Override
        public int getAge() {
            return 0;
        }

        @Override
        public int getStaleTicks() {
            return 0;
        }

        @Override
        public int getModeCount() {
            return 1;
        }

        @Override
        public double weight(int mode) {
            return 1.0;
        }

        @Override
        public @NotNull Vec3 offsetAt(int mode, double ticks) {
            return offsetAt(ticks);
        }

        @Override
        public @NotNull Vec3 deviationAt(int mode, double ticks) {
            return new Vec3(0.3, 0.1, 0.3);
        }

        @Override
        public double correlationAt(int mode, double ticks) {
            return 0.0;
        }

        @Override
        public @NotNull Vec3 offsetAt(double ticks) {
            return new Vec3(SPEED * ticks, 0.0, 0.0);
        }
    }

    @Test
    void aimsWithoutKotlinDefaults() {
        TestLevel level = new TestLevel(TestWorld.Companion.flat((x, z) -> true));
        AimControl aimControl = new AimControl(new TestAgentBody(level.player(TestWorld.Companion.feet(0, 1, 0))));
        var runner = level.player(TestWorld.Companion.feet(-10, 1, 22), -90.0f);
        Player target = EntityViewKt.toAgent(runner);
        for (int i = 0; i < 40; i++) {
            runner.setPos(runner.getX() + SPEED, runner.getY(), runner.getZ());
            aimControl.tick();
        }

        assertTrue(aimControl.canPredict(target));
        Vec3 expected = aimControl.positionInTicks(target, 5.0);
        assertNotNull(expected);
        assertEquals(runner.getX() + 5 * SPEED, expected.x, 0.3);

        Aim aim = aimControl.aimAt(target, 20);
        assertNotNull(aim);
        Aim mixed = aimControl.aimAt(target, 20, Clearance.WIDE, 1, new Running(target.position()));
        assertNotNull(mixed);
        assertEquals(aim.getRotation().getYRot(), mixed.getRotation().getYRot(), 1.0f);
        assertTrue(mixed.getHitChance() > aim.getHitChance());
        assertFalse(aimControl.shouldShoot(target, 20, 0));
    }
}
