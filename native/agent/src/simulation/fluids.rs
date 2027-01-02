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

use super::Player;
use super::player::Tick;
use crate::math::{Aabb, BlockPos, DVec3, ceil, floor, normalize};
use crate::world::{Fluid, bits};

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default)]
pub(super) struct Current {
    flow: DVec3,
    count: u32,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default)]
pub(super) struct Fluids {
    pub water: f64,
    pub lava: f64,
    is_eye_in_water: bool,
    water_current: Current,
    lava_current: Current,
}

impl Fluids {
    pub fn fall_multiplier(&self, touched_water: bool) -> f64 {
        if touched_water || self.water > 0.0 {
            0.0
        } else if self.lava > 0.0 {
            0.5
        } else {
            1.0
        }
    }
}

impl Current {
    fn impulse(&self, scale: f64) -> DVec3 {
        if self.count == 0 || self.flow.length_squared() < f64::from(1.0E-5f32) {
            DVec3::ZERO
        } else {
            self.flow * (1.0 / f64::from(self.count)) * scale
        }
    }
}

impl Player {
    pub(super) fn update_fluids(&mut self, tick: &Tick) -> Fluids {
        let bounds = self.bounds(tick.motion);
        self.is_eye_in_water = false;
        if tick.region.bits_in(&bounds) & bits::FLUID == 0 {
            return Fluids::default();
        }
        let fluids = self.find_fluids(tick, &bounds);
        self.is_eye_in_water = fluids.is_eye_in_water;
        let lava_scale = if tick.region.has_fast_lava() {
            0.007
        } else {
            0.0023333333333333335
        };
        let water = fluids.water_current.impulse(0.014);
        let lava = fluids.lava_current.impulse(lava_scale);
        if tick.motion.mechanics().updates_fluids_while_moving() {
            if fluids.water > 0.0 {
                self.fall_distance = 0.0;
                self.push_apart(water);
            }
            if fluids.lava > 0.0 {
                self.push_apart(lava);
            }
        } else {
            self.push_together(water + lava);
        }
        fluids
    }

    fn push_apart(&mut self, impulse: DVec3) {
        let speed = self.delta_movement;
        let is_still = speed.x.abs() < 0.003 && speed.z.abs() < 0.003;
        let is_weak = impulse != DVec3::ZERO && impulse.length() < 0.0045000000000000005;
        self.delta_movement += if is_still && is_weak {
            normalize(impulse) * 0.0045000000000000005
        } else {
            impulse
        };
    }

    fn push_together(&mut self, impulse: DVec3) {
        let speed = self.delta_movement + impulse;
        let length = impulse.length();
        let is_weak = length > f64::from(1.0E-5f32) && length < 0.0045000000000000005;
        self.delta_movement += if speed.x * speed.x + speed.z * speed.z < 9.0E-6 && is_weak {
            normalize(impulse) * 0.0045000000000000005
        } else {
            impulse
        };
    }

    fn find_fluids(&self, tick: &Tick, bounds: &Aabb) -> Fluids {
        let region = tick.region;
        let mut fluids = Fluids::default();
        let inner = bounds.deflate(0.001);
        let low = inner.min.to_array().map(floor);
        let high = inner.max.to_array().map(|end| ceil(end) - 1);
        let wide = DVec3::new(1.0, 0.0, 1.0);
        if region.bits_in(&Aabb::new(inner.min - wide, inner.max + wide)) & bits::UNKNOWN != 0 {
            return fluids;
        }
        let eye = self.eye(tick.motion);
        for x in low[0]..=high[0] {
            for y in low[1]..=high[1] {
                for z in low[2]..=high[2] {
                    if region.bits(x, y, z) & bits::FLUID == 0 {
                        continue;
                    }
                    let pos = BlockPos::new(x, y, z);
                    let bottom = f64::from(y);
                    let top = bottom + f64::from(region.fluid_height(pos));
                    if top < inner.min.y {
                        continue;
                    }
                    let is_water = region.fluid_state(pos).fluid == Fluid::Water;
                    if is_water
                        && x == floor(eye.x)
                        && z == floor(eye.z)
                        && eye.y >= bottom
                        && eye.y <= bottom + f64::from(region.fluid_height_for_camera(pos))
                    {
                        fluids.is_eye_in_water = true;
                    }
                    let (height, current) = if is_water {
                        (&mut fluids.water, &mut fluids.water_current)
                    } else {
                        (&mut fluids.lava, &mut fluids.lava_current)
                    };
                    *height = (top - bounds.min.y).max(*height);
                    let flow = region.flow(pos);
                    current.flow += if *height < 0.4 { flow * *height } else { flow };
                    current.count += 1;
                }
            }
        }
        fluids
    }

    pub(super) fn is_free(&self, tick: &Tick, delta: DVec3) -> bool {
        let bounds = self.bounds(tick.motion).moved(delta);
        self.has_no_collision(tick, &bounds) && !has_any_fluid(tick, &bounds)
    }
}

/// @agent claude-opus-5-6
fn has_any_fluid(tick: &Tick, bounds: &Aabb) -> bool {
    let low = bounds.min.to_array().map(floor);
    let high = bounds.max.to_array().map(floor);
    (low[0]..=high[0]).any(|x| {
        (low[1]..=high[1])
            .any(|y| (low[2]..=high[2]).any(|z| tick.region.bits(x, y, z) & bits::FLUID != 0))
    })
}
