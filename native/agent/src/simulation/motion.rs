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

use super::input::Impulses;
use super::{Input, MotionTraits, Pose};
use crate::math::{Aabb, DVec3, Trig};
use crate::world::Mechanics;

pub(crate) const PLAIN_FRICTION: f32 = 0.6;
pub(crate) const SPRINT_AIR_SPEED: f32 = 0.025_999_999;

/// @agent claude-opus-5-6
#[derive(Clone, Debug)]
pub struct Motion {
    mechanics: Mechanics,
    traits: MotionTraits,
    half_width: f64,
    heights: [f64; 4],
    eye_heights: [f32; 4],
    impulses: [Impulses; 2],
    pub(super) plain: Plain,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
pub(super) struct Plain {
    pub is_possible: bool,
    pub walk: f32,
    pub sprint: f32,
    pub ground_drag: f64,
    pub air_drag: f64,
    pub vertical_drag: f64,
}

impl Motion {
    pub fn new(mechanics: Mechanics, traits: MotionTraits) -> Self {
        let poses = [
            Pose::Standing,
            Pose::Crouching,
            Pose::Swimming,
            Pose::FallFlying,
        ];
        let friction = modified(PLAIN_FRICTION, traits.friction_modifier);
        let air_drag = modified(0.91, traits.air_drag_modifier);
        Self {
            half_width: f64::from(0.6 * traits.scale / 2.0),
            heights: poses.map(|pose| f64::from(pose.height() * traits.scale)),
            eye_heights: poses.map(|pose| pose.eye_height() * traits.scale),
            impulses: [1.0, traits.sneaking_speed]
                .map(|slow| Impulses::new(traits.item_speed(), slow)),
            plain: Plain {
                is_possible: mechanics != Mechanics::V1_8
                    && traits.levitation.is_none()
                    && !traits.has_slow_falling
                    && traits.bounciness == 0.0,
                walk: grip(traits.walking_speed, friction),
                sprint: grip(traits.sprinting_speed, friction),
                ground_drag: f64::from(friction * air_drag),
                air_drag: f64::from(1.0 * air_drag),
                vertical_drag: f64::from(modified(0.98, traits.air_drag_modifier)),
            },
            mechanics,
            traits,
        }
    }

    pub fn mechanics(&self) -> Mechanics {
        self.mechanics
    }

    pub fn traits(&self) -> &MotionTraits {
        &self.traits
    }

    pub(super) fn trig(&self) -> Trig {
        self.mechanics.trig()
    }

    pub(super) fn impulses(&self, is_slow: bool) -> &Impulses {
        &self.impulses[usize::from(is_slow)]
    }

    pub(crate) fn push_of(&self, input: &Input) -> DVec3 {
        let heading = input.heading(self.trig());
        if input.jump && input.forward > 0 && input.left == 0 {
            return DVec3::new(-f64::from(heading.sin), 0.0, f64::from(heading.cos));
        }
        self.impulses(false).of(input).push(1.0, heading)
    }

    pub fn eye_height(&self, pose: Pose) -> f32 {
        self.eye_heights[pose as usize]
    }

    #[inline]
    pub fn bounds_at(&self, pos: DVec3, pose: Pose) -> Aabb {
        let wide = DVec3::new(self.half_width, 0.0, self.half_width);
        let mut max = pos + wide;
        max.y = pos.y + self.heights[pose as usize];
        Aabb::new(pos - wide, max)
    }
}

/// @agent claude-opus-5-6
#[inline]
pub(super) fn modified(friction: f32, modifier: f32) -> f32 {
    (1.0 - (1.0 - friction) * modifier).clamp(0.0, 1.0)
}

/// @agent claude-opus-5-6
#[inline]
pub(crate) fn grip(speed: f32, friction: f32) -> f32 {
    if f64::from(friction) > 0.6 {
        speed * (0.216_000_02 / (friction * friction * friction))
    } else {
        speed
    }
}
