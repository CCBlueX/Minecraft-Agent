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

use super::{Input, Motion, MotionTraits, Pose, Stuck};
use crate::math::{Aabb, BlockPos, DVec3};
use crate::world::{CollisionContext, Mechanics, Region};

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default, PartialEq)]
pub struct Player {
    pub pos: DVec3,
    pub delta_movement: DVec3,
    pub fall_distance: f64,
    pub support: Option<BlockPos>,
    pub jump_delay: u8,
    pub sprint_window: u8,
    pub flight_window: u8,
    pub rockets: u8,
    pub pose: Pose,
    pub stuck: Stuck,
    pub on_ground: bool,
    pub on_ground_without_blocks: bool,
    pub horizontal_collision: bool,
    pub minor_horizontal_collision: bool,
    pub is_sprinting: bool,
    pub is_swimming: bool,
    pub is_flying: bool,
    pub is_fall_flying: bool,
    pub was_sneaking: bool,
    pub was_jumping: bool,
    pub had_forward: bool,
    pub is_eye_in_water: bool,
    pub is_in_powder_snow: bool,
    pub moved_distance: f32,
    pub steps: i32,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy)]
pub(super) struct Tick<'a> {
    pub region: &'a Region,
    pub motion: &'a Motion,
    pub input: &'a Input,
}

impl Player {
    pub fn standing_at(pos: DVec3) -> Self {
        Self {
            pos,
            delta_movement: DVec3::new(0.0, -0.08 * f64::from(0.98f32), 0.0),
            on_ground: true,
            ..Self::default()
        }
    }

    #[inline]
    pub fn tick(&mut self, region: &Region, motion: &Motion, input: &Input) {
        if !self.tick_on_plain_ground(region, motion, input) {
            self.tick_anywhere(region, motion, input);
        }
    }

    pub fn tick_anywhere(&mut self, region: &Region, motion: &Motion, input: &Input) {
        let tick = Tick {
            region,
            motion,
            input,
        };
        if motion.mechanics() == Mechanics::V1_8 {
            self.tick_legacy(&tick);
        } else {
            self.tick_modern(&tick);
        }
    }

    pub fn bounds(&self, motion: &Motion) -> Aabb {
        motion.bounds_at(self.pos, self.pose)
    }

    pub fn is_refused(&self, to: DVec3, input: &Input, region: &Region, motion: &Motion) -> bool {
        if !matches!(self.pose, Pose::Swimming | Pose::Crouching) {
            return false;
        }
        let tick = Tick {
            region,
            motion,
            input,
        };
        let mut seen = *self;
        seen.is_swimming &= seen.is_sprinting && seen.update_fluids(&tick).water > 0.0;
        seen.update_pose(&tick);
        seen.pos = to;
        !seen.fits(&tick, seen.pose)
    }

    /// How many times longer digging takes in the air and under water.
    ///
    /// @agent claude-opus-5-6
    pub fn destroy_slowdown(&self, traits: &MotionTraits) -> f32 {
        let in_air = if self.on_ground { 1.0 } else { 5.0 };
        match self.is_eye_in_water {
            true => in_air / traits.submerged_mining_speed.max(0.01),
            false => in_air,
        }
    }

    pub fn eye(&self, motion: &Motion) -> DVec3 {
        let mut eye = self.pos;
        eye.y += f64::from(motion.eye_height(self.pose));
        eye
    }

    pub(crate) fn standing_on(&self, region: &Region, motion: &Motion) -> Option<BlockPos> {
        self.support.or_else(|| {
            let body = self.bounds(motion);
            let top = DVec3::new(body.max.x, body.min.y, body.max.z);
            let below = Aabb::new(body.min - DVec3::Y * 1.0E-6, top);
            let context = CollisionContext {
                pos: self.pos,
                ..CollisionContext::default()
            };
            region.supporting_block(&below, &context)
        })
    }

    pub(super) fn context(&self, tick: &Tick) -> CollisionContext {
        CollisionContext {
            pos: self.pos,
            fall_distance: self.fall_distance,
            is_descending: tick.input.sneak,
            walks_on_powder_snow: tick.motion.traits().walks_on_powder_snow,
        }
    }

    pub(super) fn has_no_collision(&self, tick: &Tick, bounds: &Aabb) -> bool {
        tick.region.has_no_collision(bounds, &self.context(tick))
    }
}
