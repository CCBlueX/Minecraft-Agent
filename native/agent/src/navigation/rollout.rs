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
use super::pilot::{Gait, Pilot};
use super::track::{Progress, Track};
use super::turning::Turning;
use crate::math::{BlockPos, DVec3, block_pos};
use crate::pathfinder::terrain::Terrain;
use crate::pathfinder::walk::{Abilities, costs};
use crate::simulation::{Input, Motion, Player};

const REFUSAL: f64 = 100.0;

/// @agent claude-opus-5-6
#[derive(Clone, Debug)]
pub(super) struct Rollout {
    pub inputs: Vec<Input>,
    pub end: Player,
    pub score: f64,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
pub(super) struct Course<'a> {
    pub terrain: &'a Terrain,
    pub motion: &'a Motion,
    pub abilities: &'a Abilities,
    pub track: &'a Track,
    pub limit: usize,
    pub turning: Turning,
    pub view: Rotation,
}

impl Course<'_> {
    pub fn plan(&self, player: &Player, progress: Progress) -> Option<Rollout> {
        let can_sprint = self.abilities.can_sprint && self.motion.traits().can_sprint;
        let fast = [
            (Gait::Hop, 6.0, true),
            (Gait::Hop, 3.0, true),
            (Gait::Sprint, 4.0, true),
            (Gait::Sprint, 2.0, true),
            (Gait::Sprint, 1.0, false),
            (Gait::Sprint, 1.0, true),
        ];
        let slow = [
            (Gait::Walk, 1.5, true),
            (Gait::Walk, 0.6, false),
            (Gait::Sneak, 0.6, true),
        ];
        let fast = if can_sprint { &fast[..] } else { &[] };
        let best = self.best_of(player, progress, fast);
        let is_good = best.as_ref().is_some_and(|best| {
            best.score < self.track.left(progress) + best.inputs.len() as f64 * 0.2
        });
        if is_good {
            return best;
        }
        let careful = self.best_of(player, progress, &slow);
        match (best, careful) {
            (Some(best), Some(careful)) if careful.score < best.score => Some(careful),
            (best, careful) => best.or(careful),
        }
    }

    fn best_of(
        &self,
        player: &Player,
        progress: Progress,
        tries: &[(Gait, f64, bool)],
    ) -> Option<Rollout> {
        let mut rollouts: Vec<Rollout> = tries
            .iter()
            .filter(|(gait, _, jumps_early)| {
                *jumps_early || *gait != Gait::Sprint || self.has_rise(progress.index)
            })
            .filter_map(|&(gait, distance, jumps_early)| {
                let pilot = Pilot {
                    terrain: self.terrain,
                    track: self.track,
                    limit: self.limit,
                    gait,
                    distance,
                    jumps_early,
                    turning: self.turning,
                    jump_climbs: self.abilities.jump_climbs,
                };
                self.simulate(player, progress, &pilot)
            })
            .collect();
        rollouts.sort_by(|one, other| one.score.total_cmp(&other.score));
        rollouts
            .into_iter()
            .find(|rollout| self.can_stop(&rollout.end))
    }

    fn simulate(&self, player: &Player, mut progress: Progress, pilot: &Pilot) -> Option<Rollout> {
        let (mut player, mut inputs) = (*player, Vec::with_capacity(32));
        let mut view = self.view;
        let was_hurt = self.is_hurt(&player);
        let first = progress.index;
        let mut harm = 0.0;
        while inputs.len() < 14 || !self.is_supported(&player) {
            if inputs.len() >= 70 {
                return None;
            }
            let wanted = pilot.input(&player, progress, view);
            let input = self.turning.steer(&mut view, &wanted);
            let (region, before) = (self.terrain.region(), player);
            player.tick(region, self.motion, &input);
            inputs.push(wanted);
            let has_landed =
                player.on_ground && before.fall_distance > self.max_fall(first, progress.index);
            if has_landed || !was_hurt && self.is_hurt(&player) {
                return None;
            }
            if before.is_refused(player.pos, region, self.motion) {
                harm += REFUSAL;
            }
            let fallen = before.fall_distance + (before.pos.y - player.pos.y).max(0.0);
            if player.on_ground && fallen > 0.5 {
                let BlockPos { x, z, .. } = block_pos(player.pos);
                let floor = self.terrain.floor_block(x, z, player.pos.y);
                harm += costs::trample(self.terrain.block(floor));
            }
            progress = self.track.locate(player.pos, progress.index, 3, self.limit);
            let is_below = player.on_ground && self.track.is_above(player.pos, progress.index);
            if progress.off > 1.5 || is_below {
                return None;
            }
            if self.is_supported(&player) && self.is_at_end(&player) {
                break;
            }
        }
        let is_off = progress.off > 0.8 && !self.terrain.is_standable(block_pos(player.pos));
        (!is_off).then(|| Rollout {
            score: inputs.len() as f64 + self.track.left(progress) + harm,
            inputs,
            end: player,
        })
    }

    pub fn is_plain(&self, from: usize) -> bool {
        let steps = &self.track.steps;
        let last = steps.len().min(from + 8);
        last <= self.limit
            && steps[from..last]
                .iter()
                .all(|step| step.to.y == step.from.y && !self.terrain.is_water(step.to))
    }

    fn has_rise(&self, from: usize) -> bool {
        let last = self.limit.min(self.track.steps.len());
        let steps = &self.track.steps[from.min(last)..last.min(from + 8)];
        steps.iter().any(|step| step.to.y > step.from.y)
    }

    pub fn can_stop(&self, player: &Player) -> bool {
        let mut player = *player;
        let brake = Input {
            sneak: true,
            ..Input::default()
        };
        if !player.on_ground || self.is_at_end(&player) {
            return true;
        }
        for _ in 0..8 {
            player.tick(self.terrain.region(), self.motion, &brake);
            if player.on_ground && player.delta_movement.with_y(0.0).length_squared() < 1.0E-3 {
                return !self.is_hurt(&player);
            }
            if !player.on_ground && player.fall_distance > 0.7 || self.is_hurt(&player) {
                return false;
            }
        }
        true
    }

    pub fn is_at_end(&self, player: &Player) -> bool {
        block_pos(player.pos) == self.track.end()
    }

    pub fn is_supported(&self, player: &Player) -> bool {
        let feet = block_pos(player.pos);
        player.on_ground || self.terrain.is_water(feet) || self.terrain.is_climbable(feet)
    }

    pub fn max_fall(&self, from: usize, to: usize) -> f64 {
        let steps = &self.track.steps[from..=to];
        let planned = steps.iter().map(|step| {
            let drop = f64::from(step.from.y - step.to.y);
            if drop > 0.0 { drop + 0.3 } else { 0.0 }
        });
        planned.fold(f64::from(self.abilities.safe_fall), f64::max)
    }

    fn is_hurt(&self, player: &Player) -> bool {
        let bounds = player.bounds(self.motion);
        let (low, high) = (
            block_pos(bounds.min + DVec3::splat(1.0E-7)),
            block_pos(bounds.max - DVec3::splat(1.0E-7)),
        );
        let floor = block_pos(player.pos - DVec3::Y * 0.2);
        let support = player.support.unwrap_or(floor);
        player.on_ground && self.terrain.has_hazard(support, support)
            || self.terrain.has_hazard(low, high)
    }
}
