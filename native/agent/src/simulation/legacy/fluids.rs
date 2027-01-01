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

use super::boxes::Boxes;
use crate::math::{Aabb, BlockPos, DVec3, Direction, IVec3, block_pos, floor};
use crate::simulation::Player;
use crate::simulation::player::Tick;
use crate::world::{BlockKind, Fluid, Region, bits};

const EYES: f32 = 1.62;
const SNEAKING_EYES: f32 = EYES - 0.08;

/// @agent claude-opus-5-6
#[derive(Clone, Copy)]
pub(super) struct Wet {
    pub water: bool,
    pub lava: bool,
}

impl Player {
    pub(super) fn update_fluids_legacy(&mut self, tick: &Tick) -> Wet {
        let bounds = self.bounds(tick.motion);
        self.is_eye_in_water = false;
        if tick.region.bits_in(&bounds) & bits::FLUID == 0 {
            return Wet {
                water: false,
                lava: false,
            };
        }
        let water = self.update_water(tick, &bounds);
        let lava = is_in_lava(tick.region, &bounds);
        if lava {
            self.fall_distance *= 0.5;
        }
        self.is_eye_in_water = self.are_eyes_in_water(tick);
        Wet { water, lava }
    }

    pub(super) fn update_water(&mut self, tick: &Tick, bounds: &Aabb) -> bool {
        let depth = DVec3::new(0.0, f64::from(-0.4f32), 0.0);
        let inner = Aabb::new(bounds.min - depth, bounds.max + depth).deflate(0.001);
        let bits = tick.region.bits_in(&inner);
        if bits & bits::FLUID == 0 || bits & bits::UNKNOWN != 0 {
            return false;
        }
        let mut is_wet = false;
        let mut flow = DVec3::ZERO;
        for pos in cells(&inner) {
            if tick.region.fluid_state(pos).fluid == Fluid::Water {
                is_wet = true;
                flow += flow_at(tick.region, pos);
            }
        }
        if length(flow) > 0.0 {
            self.delta_movement += normalize(flow) * 0.014;
        }
        if is_wet {
            self.fall_distance = 0.0;
        }
        is_wet
    }

    fn are_eyes_in_water(&self, tick: &Tick) -> bool {
        let height = if tick.input.sneak {
            SNEAKING_EYES
        } else {
            EYES
        };
        let eye = self.pos + DVec3::new(0.0, f64::from(height), 0.0);
        let pos = block_pos(eye);
        let state = tick.region.fluid_state(pos);
        let air = (level(tick.region, pos, Fluid::Water) + 1) as f32 / 9.0 - 0.111_111_11;
        state.fluid == Fluid::Water && eye.y < f64::from((pos.y + 1) as f32 - air)
    }
}

/// @agent claude-opus-5-6
pub(super) fn is_free(tick: &Tick, bounds: &Aabb) -> bool {
    let low = bounds.min.to_array().map(floor);
    let high = bounds.max.to_array().map(floor);
    let is_dry = (low[0]..=high[0]).all(|x| {
        (low[1]..=high[1])
            .all(|y| (low[2]..=high[2]).all(|z| tick.region.bits(x, y, z) & bits::FLUID == 0))
    });
    is_dry && Boxes::near(tick.region, bounds).is_empty()
}

/// @agent claude-opus-5-6
fn is_in_lava(region: &Region, bounds: &Aabb) -> bool {
    let inset = DVec3::new(f64::from(-0.1f32), f64::from(-0.4f32), f64::from(-0.1f32));
    cells(&Aabb::new(bounds.min - inset, bounds.max + inset))
        .any(|pos| region.fluid_state(pos).fluid == Fluid::Lava)
}

/// @agent claude-opus-5-6
fn cells(bounds: &Aabb) -> impl Iterator<Item = BlockPos> {
    let low = bounds.min.to_array().map(floor);
    let high = (bounds.max + 1.0).to_array().map(floor);
    (low[0]..high[0]).flat_map(move |x| {
        (low[1]..high[1]).flat_map(move |y| (low[2]..high[2]).map(move |z| BlockPos::new(x, y, z)))
    })
}

/// @agent claude-opus-5-6
fn level(region: &Region, pos: BlockPos, fluid: Fluid) -> i32 {
    let state = region.fluid_state(pos);
    if state.fluid == fluid {
        8 - i32::from(state.amount)
    } else {
        -1
    }
}

/// @agent claude-opus-5-6
fn flow_at(region: &Region, pos: BlockPos) -> DVec3 {
    let state = region.fluid_state(pos);
    let own = level(region, pos, state.fluid);
    let mut flow = IVec3::ZERO;
    for direction in Direction::HORIZONTAL {
        let beside = pos + direction.step();
        let near = level(region, beside, state.fluid);
        let below = || level(region, beside - IVec3::Y, state.fluid);
        let drop = if near >= 0 {
            near - own
        } else if region.block(beside).is(BlockKind::BlocksFluidFlow) || below() < 0 {
            0
        } else {
            below() - own + 8
        };
        flow += direction.step() * drop;
    }
    let mut flow = flow.as_dvec3();
    let is_held = |beside: BlockPos| {
        let block = region.block(beside);
        let is_solid = block.is(BlockKind::BlocksFluidFlow) && !block.is(BlockKind::Ice);
        is_solid || block.is(BlockKind::Cobweb)
    };
    if state.is_falling()
        && Direction::HORIZONTAL.into_iter().any(|direction| {
            let beside = pos + direction.step();
            is_held(beside) || is_held(beside + IVec3::Y)
        })
    {
        flow = normalize(flow) + DVec3::new(0.0, -6.0, 0.0);
    }
    normalize(flow)
}

/// @agent claude-opus-5-6
fn length(vector: DVec3) -> f64 {
    let DVec3 { x, y, z } = vector;
    f64::from((x * x + y * y + z * z).sqrt() as f32)
}

/// @agent claude-opus-5-6
fn normalize(vector: DVec3) -> DVec3 {
    let length = length(vector);
    if length < 1.0E-4 {
        DVec3::ZERO
    } else {
        vector / length + 0.0
    }
}
