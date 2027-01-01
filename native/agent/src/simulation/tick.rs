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

use super::fluids::Fluids;
use super::player::Tick;
use super::{Player, Pose};
use crate::math::{DVec3, block_pos};
use crate::world::{Fluid, Mechanics};
use std::mem;

impl Player {
    pub(super) fn tick_modern(&mut self, tick: &Tick) {
        let traits = tick.motion.traits();
        let is_latest = tick.motion.mechanics() >= Mechanics::V26_4_1;
        let was_under_water = self.is_eye_in_water;
        let climbs_snow = mem::take(&mut self.is_in_powder_snow) && traits.walks_on_powder_snow;
        let fluids = self.update_fluids(tick);
        let in_water = fluids.water > 0.0;
        let is_diving = if is_latest {
            self.is_eye_in_water
        } else {
            was_under_water
        };
        self.is_swimming = self.is_sprinting
            && if self.is_swimming {
                in_water
            } else {
                is_diving && tick.region.fluid_state(block_pos(self.pos)).fluid == Fluid::Water
            };
        if !is_latest && fluids.lava > 0.0 {
            self.fall_distance *= 0.5;
        }

        self.is_swimming &= !self.is_flying;

        let is_crouching = !self.is_swimming
            && !self.is_flying
            && (self.was_sneaking || !self.fits(tick, Pose::Standing))
            && self.fits(tick, Pose::Crouching);
        let is_slow = is_crouching || self.pose == Pose::Swimming && !in_water;
        let is_shallow = in_water && !was_under_water && !self.is_flying;
        let is_unhindered = !is_slow && !self.is_fall_flying;
        self.update_sprint(tick, is_unhindered || is_diving, is_shallow, in_water);
        self.start_flying(tick, in_water || fluids.lava > 0.0);
        if in_water && tick.input.sneak && !self.is_flying {
            self.delta_movement += DVec3::new(0.0, f64::from(-0.04f32), 0.0);
        }

        self.start_ai_step();
        if self.is_flying {
            self.jump_delay = 0;
        } else {
            self.jump(tick, &fluids);
        }
        self.limit_fall_distance();
        if traits.has_slow_falling || traits.levitation.is_some() {
            self.fall_distance = 0.0;
        }
        let moved = self.travel(tick, is_slow, climbs_snow, &fluids);
        if self.on_ground {
            self.step_on(tick);
        }
        let touched_water = self.apply_inside_effects(tick, &moved);
        if is_latest {
            self.fall(self.pos.y - moved.from.y, &fluids, touched_water);
        }
        self.is_flying &= !self.on_ground;
        self.keep_inside_world();
        self.was_jumping = tick.input.flies && tick.input.jump;
        self.was_sneaking = tick.input.sneak;
        self.had_forward = tick.input.forward > 0;
        self.update_pose(tick);
        self.boost(tick);
    }

    #[inline(always)]
    pub(super) fn start_ai_step(&mut self) {
        self.jump_delay = self.jump_delay.saturating_sub(1);
        let speed = &mut self.delta_movement;
        if speed.x * speed.x + speed.z * speed.z < 9.0E-6 {
            speed.x = 0.0;
            speed.z = 0.0;
        }
        if speed.y.abs() < 0.003 {
            speed.y = 0.0;
        }
    }

    fn fall(&mut self, dy: f64, fluids: &Fluids, touched_water: bool) {
        if dy < 0.0 {
            self.fall_distance -= dy;
        }
        self.fall_distance *= fluids.fall_multiplier(touched_water);
        if self.on_ground {
            self.fall_distance = 0.0;
        }
    }

    #[inline(always)]
    pub(super) fn update_sprint(
        &mut self,
        tick: &Tick,
        is_unhindered: bool,
        is_shallow: bool,
        in_water: bool,
    ) {
        let Tick { motion, input, .. } = tick;
        let can_sprint = motion.traits().can_sprint;
        let is_slowed = motion.traits().is_slowed_by_item();
        let has_forward = input.forward > 0;
        self.sprint_window = self.sprint_window.saturating_sub(1);
        if self.was_sneaking || is_slowed || input.forward < 0 {
            self.sprint_window = 0;
        }
        if !self.is_sprinting
            && has_forward
            && can_sprint
            && !is_shallow
            && is_unhindered
            && !is_slowed
        {
            if !self.had_forward {
                if self.sprint_window > 0 {
                    self.is_sprinting = true;
                } else {
                    self.sprint_window = motion.traits().sprint_window;
                }
            }
            if input.sprint {
                self.is_sprinting = true;
            }
        }
        if self.is_sprinting {
            let stops = if self.is_swimming {
                !in_water || !has_forward && !self.on_ground && !input.sneak
            } else {
                is_shallow
                    || !has_forward
                    || self.horizontal_collision && !self.minor_horizontal_collision
            };
            self.is_sprinting = can_sprint && !stops;
        }
    }

    fn jump(&mut self, tick: &Tick, fluids: &Fluids) {
        if !tick.input.jump {
            self.jump_delay = 0;
            return;
        }
        let threshold = self.fluid_jump_threshold(tick);
        if tick.motion.mechanics() < Mechanics::V26_4_1 {
            return self.jump_early(tick, fluids, threshold);
        }
        let depth = if self.on_ground { threshold } else { 0.0 };
        if fluids.water > depth || fluids.lava > depth {
            self.delta_movement += DVec3::new(0.0, f64::from(0.04f32), 0.0);
        } else if self.on_ground && self.jump_delay == 0 {
            self.jump_from_ground(tick);
        }
    }

    fn jump_early(&mut self, tick: &Tick, fluids: &Fluids, threshold: f64) {
        let (in_water, in_lava) = (fluids.water > 0.0, fluids.lava > 0.0);
        let height = if in_lava { fluids.lava } else { fluids.water };
        let is_wet = in_water && height > 0.0;
        let is_shallow = self.on_ground && height <= threshold;
        if is_wet && !is_shallow || in_lava && !(self.on_ground && fluids.lava <= threshold) {
            self.delta_movement += DVec3::new(0.0, f64::from(0.04f32), 0.0);
        } else if (self.on_ground || is_wet && height <= threshold) && self.jump_delay == 0 {
            self.jump_from_ground(tick);
        }
    }

    pub(super) fn jump_from_ground(&mut self, tick: &Tick) {
        self.jump_delay = 10;
        let traits = tick.motion.traits();
        let power = traits.jump_strength * 1.0 * self.jump_factor(tick) + traits.jump_boost;
        if power <= 1.0E-5 {
            return;
        }
        self.delta_movement.y = f64::from(power).max(self.delta_movement.y);
        if self.is_sprinting {
            let heading = tick.input.heading(tick.motion.trig());
            self.delta_movement.x += f64::from(-heading.sin) * 0.2;
            self.delta_movement.z += f64::from(heading.cos) * 0.2;
        }
    }

    pub(super) fn update_pose(&mut self, tick: &Tick) {
        let wanted = if self.is_swimming {
            Pose::Swimming
        } else if self.is_fall_flying {
            Pose::FallFlying
        } else if tick.input.sneak && !self.is_flying {
            Pose::Crouching
        } else {
            Pose::Standing
        };
        if self.fits(tick, wanted) {
            self.pose = wanted;
        } else if self.fits(tick, Pose::Crouching) {
            self.pose = Pose::Crouching;
        } else if self.fits(tick, Pose::Swimming) {
            self.pose = Pose::Swimming;
        }
    }
}
