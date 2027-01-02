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
use std::iter::once;
use std::mem::take;

const REFUSAL: f64 = 100.0;

/// @agent claude-opus-5-6
#[derive(Clone, Debug)]
pub(super) struct Rollout {
    pub ticks: Vec<Tick>,
    pub end: Player,
    pub score: f64,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
pub(super) struct Tick {
    pub wanted: Input,
    pub pressed: Input,
    pub view: Rotation,
    pub pos: DVec3,
    pub delta_movement: DVec3,
    pub left: f64,
}

/// @agent claude-opus-5-6
pub(super) type Try = (Gait, f64, bool);

/// @agent claude-opus-5-6
type Touched = (Option<BlockPos>, BlockPos, BlockPos);

/// @agent claude-opus-5-6
const FAST: [Try; 6] = [
    (Gait::Hop, 6.0, true),
    (Gait::Hop, 3.0, true),
    (Gait::Sprint, 4.0, true),
    (Gait::Sprint, 2.0, true),
    (Gait::Sprint, 1.0, false),
    (Gait::Sprint, 1.0, true),
];

/// @agent claude-opus-5-6
const SLOW: [Try; 3] = [
    (Gait::Walk, 1.5, true),
    (Gait::Walk, 0.6, false),
    (Gait::Sneak, 0.6, true),
];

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
    pub fn tick(&self, player: &mut Player, view: &mut Rotation, wanted: Input) -> Tick {
        let pressed = self.turning.steer(view, &wanted);
        player.tick(self.terrain.region(), self.motion, &pressed);
        Tick {
            wanted,
            pressed,
            view: *view,
            pos: player.pos,
            delta_movement: player.delta_movement,
            left: 0.0,
        }
    }

    pub fn plan(
        &self,
        player: &Player,
        progress: Progress,
        habit: &mut Option<Try>,
    ) -> Option<Rollout> {
        let can_sprint = self.abilities.can_sprint && self.motion.traits().can_sprint;
        let mut best = None;
        if can_sprint {
            let usual = habit.filter(|usual| FAST.contains(usual));
            let others = FAST.iter().filter(|one| Some(**one) != usual);
            self.improve(&mut best, player, progress, usual.iter().chain(others));
        }
        let is_good = |(_, best): &(Try, Rollout)| self.is_good(best, progress);
        if !best.as_ref().is_some_and(is_good) {
            self.improve(&mut best, player, progress, SLOW.iter());
        }
        let (usual, rollout) = best?;
        *habit = Some(usual);
        Some(rollout)
    }

    pub fn plan_hastily(
        &self,
        player: &Player,
        progress: Progress,
        habit: Option<Try>,
    ) -> Option<Rollout> {
        if !self.abilities.can_sprint || !self.motion.traits().can_sprint {
            return None;
        }
        habit.iter().chain(&FAST).find_map(|one| {
            let mut best = None;
            self.improve(&mut best, player, progress, once(one));
            let rollout = best.map(|(_, rollout)| rollout);
            rollout.filter(|rollout| self.is_good(rollout, progress))
        })
    }

    fn is_good(&self, rollout: &Rollout, progress: Progress) -> bool {
        rollout.score < self.track.left(progress) + rollout.ticks.len() as f64 * 0.2
    }

    fn improve<'a>(
        &self,
        best: &mut Option<(Try, Rollout)>,
        player: &Player,
        progress: Progress,
        tries: impl Iterator<Item = &'a Try>,
    ) {
        let max_rise = self.motion.traits().ascent().max_rise();
        let mut spare = Vec::new();
        for &(gait, distance, jumps_early) in tries {
            if !jumps_early && gait == Gait::Sprint && !self.has_rise(progress.index) {
                continue;
            }
            let pilot = Pilot {
                terrain: self.terrain,
                track: self.track,
                limit: self.limit,
                gait,
                distance,
                jumps_early,
                turning: self.turning,
                jump_climbs: self.abilities.jump_climbs,
                max_rise,
            };
            let mut ticks = take(&mut spare);
            ticks.clear();
            let rival = best.as_ref().map(|(_, rollout)| rollout);
            let end = self.simulate(player, progress, &pilot, rival, &mut ticks);
            let is_best = end.as_ref().is_some_and(|(end, score)| {
                rival.is_none_or(|rival| *score < rival.score) && self.can_stop(end)
            });
            if let Some((end, score)) = end.filter(|_| is_best) {
                let rollout = Rollout { ticks, end, score };
                let beaten = best.replace(((gait, distance, jumps_early), rollout));
                spare = beaten.map_or_else(Vec::new, |(_, rollout)| rollout.ticks);
            } else {
                spare = ticks;
            }
        }
    }

    fn simulate(
        &self,
        player: &Player,
        mut progress: Progress,
        pilot: &Pilot,
        rival: Option<&Rollout>,
        ticks: &mut Vec<Tick>,
    ) -> Option<(Player, f64)> {
        let mut player = *player;
        let mut view = self.view;
        let mut touched = self.touched(&player);
        let was_hurt = self.hurts(&touched);
        let first = progress.index;
        let mut harm = 0.0;
        while ticks.len() < 14 || !self.is_supported(&player) {
            if ticks.len() >= 70 {
                return None;
            }
            let wanted = pilot.input(&player, progress, view);
            let (region, before) = (self.terrain.region(), player);
            let mut tick = self.tick(&mut player, &mut view, wanted);
            let has_landed =
                player.on_ground && before.fall_distance > self.max_fall(first, progress.index);
            let touches = self.touched(&player);
            let is_hurt = touches != touched && !was_hurt && self.hurts(&touches);
            touched = touches;
            if has_landed || is_hurt {
                return None;
            }
            if before.is_refused(player.pos, &tick.pressed, region, self.motion) {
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
            tick.left = self.track.left(progress) + harm;
            let faster = rival.and_then(|rival| rival.ticks.get(ticks.len()));
            if ticks.len() >= 10 && faster.is_some_and(|faster| faster.left + 2.0 < tick.left) {
                return None;
            }
            ticks.push(tick);
            if self.is_supported(&player) && self.is_at_end(&player) {
                break;
            }
        }
        let is_off = progress.off > 0.8 && !self.terrain.is_standable(block_pos(player.pos));
        let score = ticks.len() as f64 + self.track.left(progress) + harm;
        (!is_off).then_some((player, score))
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
        if !player.on_ground || self.is_at_end(&player) || self.is_open(&player) {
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

    fn is_open(&self, player: &Player) -> bool {
        let feet = block_pos(player.pos);
        let is_level = player.pos.y - f64::from(feet.y) < 1.0E-3;
        is_level
            && (-1..=1).all(|x| {
                (-1..=1).all(|z| {
                    let cell = feet + BlockPos::new(x, 0, z);
                    !self.terrain.has_hazard(cell - BlockPos::Y, cell)
                        && (self.terrain.is_standable(cell) || self.terrain.is_solid(cell))
                })
            })
    }

    pub fn is_at_end(&self, player: &Player) -> bool {
        block_pos(player.pos) == self.track.end()
    }

    pub fn is_supported(&self, player: &Player) -> bool {
        let feet = block_pos(player.pos);
        player.on_ground || self.terrain.is_water(feet) || self.terrain.is_climbable(feet)
    }

    pub fn max_fall(&self, from: usize, to: usize) -> f64 {
        let traits = self.motion.traits();
        let harmless = traits.safe_fall_distance + 0.99 / traits.fall_damage_multiplier;
        let steps = &self.track.steps[from..=to];
        let planned = steps.iter().map(|step| match step.from.y - step.to.y {
            0 => 0.0,
            drop @ 1.. => f64::from(drop) + 0.3,
            climb => {
                let jump_height = traits.ascent().jump_height();
                (jump_height + f64::from(climb)).clamp(0.0, harmless)
            }
        });
        planned.fold(f64::from(self.abilities.safe_fall), f64::max)
    }

    fn is_hurt(&self, player: &Player) -> bool {
        let touched = self.touched(player);
        self.hurts(&touched)
    }

    fn hurts(&self, (support, low, high): &Touched) -> bool {
        support.is_some_and(|support| self.terrain.has_hazard(support, support))
            || self.terrain.has_hazard(*low, *high)
    }

    fn touched(&self, player: &Player) -> Touched {
        let bounds = player.bounds(self.motion);
        let (low, high) = (
            block_pos(bounds.min + DVec3::splat(1.0E-7)),
            block_pos(bounds.max - DVec3::splat(1.0E-7)),
        );
        let floor = block_pos(player.pos - DVec3::Y * 0.2);
        let support = player.support.unwrap_or(floor);
        (player.on_ground.then_some(support), low, high)
    }
}
