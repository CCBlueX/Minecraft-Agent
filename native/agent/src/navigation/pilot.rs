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

use super::body::Rotation;
use super::track::{Progress, Track};
use super::turning::{Turning, press_towards};
use crate::math::{BlockPos, DVec3, block_pos};
use crate::pathfinder::terrain::{STEP_HEIGHT, Terrain};
use crate::pathfinder::walk::{Move, Step};
use crate::simulation::{Input, Motion, Player};
use crate::world::BlockFlag;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub(super) enum Gait {
    Sprint,
    Hop,
    Walk,
    Sneak,
    Stop,
}

/// @agent claude-opus-5-6
/// @agent gemini-4-neon
#[derive(Clone, Copy, Debug)]
pub(super) struct Pilot<'a> {
    pub terrain: &'a Terrain,
    pub motion: &'a Motion,
    pub track: &'a Track,
    pub limit: usize,
    pub gait: Gait,
    pub distance: f64,
    pub jumps_early: bool,
    pub turning: Turning,
    pub jump_climbs: bool,
}

impl Pilot<'_> {
    /// @agent claude-opus-5-6
    /// @agent gemini-4-neon
    pub fn input(&self, player: &Player, progress: Progress, view: Rotation) -> Input {
        let step = &self.track.steps[progress.index];
        let to = self
            .track
            .ahead(player.pos, progress, self.distance, self.limit);
        let way = self
            .past_panel(player, step)
            .unwrap_or_else(|| (to - player.pos).with_y(0.0));
        let distance = way.length();
        let feet = block_pos(player.pos);
        let is_wet = self.terrain.is_water(feet);
        let climbs = self.terrain.is_climbable(feet);
        let look = self.track.look_ahead(player.pos, progress, to);
        let mut input = Input {
            y_rot: look.map_or(view.y_rot, |at| Rotation::towards(player.pos, at).y_rot),
            forward: i8::from(distance > 0.05 && self.gait != Gait::Stop),
            sprint: matches!(self.gait, Gait::Sprint | Gait::Hop),
            sneak: self.gait == Gait::Sneak || self.is_low(player.pos, progress),
            ..Input::default()
        };
        if input.forward > 0 {
            press_towards(&mut input, way);
            input.sprint &= input.forward > 0;
        }
        let height = if progress.index >= self.limit {
            to.y
        } else {
            step.feet.y
        };
        if is_wet {
            let rise = height + 0.2 - player.pos.y;
            input.jump = rise > 0.1;
            input.sneak = rise < -0.2 && !input.sprint;
            if player.is_swimming && !input.sprint {
                (input.forward, input.sneak) = (0, false);
            }
            if player.is_swimming || input.sprint && player.is_eye_in_water {
                let level = distance.max(0.5);
                input.x_rot = -rise.atan2(level).to_degrees() as f32;
            }
        } else if climbs && !player.on_ground || climbs && height > player.pos.y + 0.1 {
            input.jump = height > player.pos.y + 1.0E-3;
            let goes_down = height < player.pos.y - 0.1;
            input.sneak = self.gait == Gait::Sneak && goes_down;
            input.sprint = false;
            if input.jump && !self.jump_climbs {
                self.press_to_wall(&mut input, feet);
            }
        } else if player.on_ground {
            input.jump = self.gait == Gait::Hop && distance > 1.0 || self.rises(player, progress);
            input.y_rot += self.turning.stray();
        }
        input
    }

    /// @agent gemini-4-neon
    fn past_panel(&self, player: &Player, step: &Step) -> Option<DVec3> {
        if step.to.x != step.from.x && step.to.z != step.from.z {
            return None;
        }
        let region = self.terrain.region();
        let cells = [step.to, step.to + BlockPos::Y];
        if !cells
            .iter()
            .any(|&pos| region.block_state(pos).is(BlockFlag::Open))
        {
            return None;
        }
        let on_z = step.to.x != step.from.x;
        let body = player.bounds(self.motion);
        let (body_min, body_max) = if on_z {
            (body.min.z, body.max.z)
        } else {
            (body.min.x, body.max.x)
        };
        let center = f64::from(if on_z { step.to.z } else { step.to.x }) + 0.5;
        for pos in cells {
            if !region.block_state(pos).is(BlockFlag::Open) {
                continue;
            }
            let offset = pos.as_dvec3();
            for part in region.collision_shape(pos).boxes() {
                let part = part.moved(offset);
                let (min, max) = if on_z {
                    (part.min.z, part.max.z)
                } else {
                    (part.min.x, part.max.x)
                };
                if max - min < 0.5 && max > body_min && min < body_max {
                    let aside = if (min + max) * 0.5 < center {
                        1.0
                    } else {
                        -1.0
                    };
                    let mut way = (step.to - step.from).as_dvec3().with_y(0.0);
                    if on_z {
                        way.z = aside;
                    } else {
                        way.x = aside;
                    }
                    return Some(way);
                }
            }
        }
        None
    }

    /// @agent claude-opus-5-6
    /// @agent gemini-4-neon
    fn press_to_wall(&self, input: &mut Input, feet: BlockPos) {
        let Some(side) = self.terrain.climb_side(feet) else {
            return;
        };
        press_towards(input, side.step().as_dvec3());
    }

    fn is_low(&self, pos: DVec3, progress: Progress) -> bool {
        let steps = &self.track.steps;
        let is_near = |index: usize| {
            index < self.limit
                && steps.get(index).is_some_and(|step| {
                    step.shift && (self.track.from(index) - pos).with_y(0.0).length() < 1.0
                })
        };
        steps[progress.index].shift || is_near(progress.index + 1)
    }

    fn rises(&self, player: &Player, progress: Progress) -> bool {
        let pos = player.pos;
        let last = (progress.index + 2)
            .min(self.limit)
            .min(self.track.steps.len());
        self.track.steps[progress.index.min(last)..last]
            .iter()
            .any(|step| {
                let way = (step.feet - pos).with_y(0.0);
                let speed = player.delta_movement.dot(way.normalize_or_zero());
                let reach = if self.jumps_early {
                    1.0 + 3.0 * speed.max(0.0)
                } else {
                    0.95
                };
                step.kind != Move::Parkour
                    && step.feet.y - pos.y > STEP_HEIGHT
                    && step.feet.y - pos.y < 1.3
                    && way.length() < reach
            })
    }
}
