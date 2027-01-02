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

use super::course::Course;
use super::flight::{Flight, GOOD_MARGIN, Runner};
use super::run::Run;
use crate::math::{BlockPos, DVec3};
use crate::pathfinder::terrain::Terrain;
use crate::pathfinder::walk::{Abilities, Jump};
use crate::simulation::Motion;
use crate::world::Mechanics;

const MAX_RUN_UP: f64 = 1.6;
const RUN_UP_SPACING: f64 = 0.3;
const HOP_REACH: f64 = 6.2;
const MAX_HOP_RUN_UP: f64 = 8.0;
const MAX_GROUND_TICKS: usize = 16;
const EQUAL_MARGIN: f64 = 0.05;
const TRIED_TAKEOFFS: usize = 4;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
struct Takeoff {
    tick: i32,
    margin: f64,
    runner: Option<Runner>,
}

/// @agent claude-opus-5-6
#[derive(Debug)]
pub(super) struct Planner {
    motion: Motion,
    run: Option<Run>,
    safe_fall: Option<i32>,
    can_sprint: bool,
    min_margin: f64,
    max_fall: f64,
    jump_height: f64,
    ground: Vec<Runner>,
    takeoffs: Vec<Takeoff>,
}

impl Planner {
    pub fn new(mechanics: Mechanics, abilities: &Abilities) -> Self {
        let (min_margin, extra_fall) = if abilities.risky_jumps {
            (0.15, 4.5 / abilities.traits.fall_damage_multiplier)
        } else {
            (0.35, 0.0)
        };
        Self {
            motion: Motion::new(mechanics, abilities.traits.clone()),
            run: Run::new(mechanics, abilities),
            safe_fall: (!abilities.risky_jumps).then_some(abilities.safe_fall),
            can_sprint: abilities.can_sprint,
            min_margin,
            max_fall: f64::from(abilities.safe_fall) + extra_fall,
            jump_height: abilities.traits.gait().jump_height(),
            ground: Vec::new(),
            takeoffs: Vec::new(),
        }
    }

    pub fn plan(
        &mut self,
        terrain: &Terrain,
        from: DVec3,
        to: BlockPos,
        height: f64,
    ) -> Option<Jump> {
        let motion = self.motion.clone();
        let flight = &mut Flight {
            terrain,
            motion: &motion,
            course: Course::new(terrain, motion.traits(), from, to, height),
            runner: Runner::new(terrain, &motion, from),
            can_sprint: self.can_sprint,
            max_fall: self.max_fall,
        };
        let is_safe = |safe_fall| flight.course.is_safe(terrain, safe_fall);
        if !self.safe_fall.is_none_or(is_safe) {
            return None;
        }
        let mut course = flight.course;
        let jump = self.best(flight)?;
        let height = terrain.dimensions().height + self.jump_height;
        if !course.is_near_hazard(terrain, jump.run_up, height) {
            return Some(jump);
        }
        course.is_careful = true;
        flight.course = course;
        self.best(flight)
    }

    fn best(&mut self, flight: &mut Flight) -> Option<Jump> {
        let (terrain, from) = (flight.terrain, flight.course.from);
        let min_margin = self.min_margin;
        let cheaper = |one: Option<Jump>, other: Option<Jump>| match (&one, &other) {
            (Some(best), Some(jump))
                if best.margin.min(jump.margin) >= min_margin
                    && (best.margin - jump.margin).abs() < EQUAL_MARGIN =>
            {
                if jump.ticks(from) < best.ticks(from) {
                    other
                } else {
                    one
                }
            }
            _ => better(one, other),
        };
        let mut best = self.attempt(flight, from, 0);
        if !has(&best, GOOD_MARGIN) {
            let longest = flight.course.run_up_length(terrain, MAX_RUN_UP);
            let mut back = RUN_UP_SPACING;
            while back < longest + RUN_UP_SPACING && !has(&best, GOOD_MARGIN) {
                let run_up = flight.course.behind(back.min(longest));
                best = cheaper(best, self.attempt(flight, run_up, 0));
                back += RUN_UP_SPACING;
            }
        }
        if !has(&best, self.min_margin) && flight.course.distance <= HOP_REACH {
            best = better(best, self.hopped(flight));
        }
        for offset in [0.3, -0.3] {
            let is_standing = best.as_ref().is_some_and(|jump| jump.run_up == from);
            if has(&best, GOOD_MARGIN) || is_standing && has(&best, self.min_margin) {
                break;
            }
            flight.course.aim_beside(offset);
            best = cheaper(best, self.attempt(flight, from, 0));
        }
        best.filter(|jump| jump.margin >= self.min_margin)
    }

    fn hopped(&mut self, flight: &mut Flight) -> Option<Jump> {
        let runway = flight.course.run_up_length(flight.terrain, MAX_HOP_RUN_UP);
        flight.course.edge = flight.course.edge_length(flight.terrain);
        for hops in 1..=2 {
            let start = flight.course.behind(runway);
            flight.runner = Runner::new(flight.terrain, flight.motion, start);
            flight.hop(hops)?;
            let travel = (flight.runner.player.pos - start).dot(flight.course.heading);
            let back = travel + 0.3 - flight.course.edge;
            if back > runway {
                return None;
            }
            let jump = self.attempt(flight, flight.course.behind(back), hops);
            if has(&jump, self.min_margin) {
                return jump;
            }
        }
        None
    }

    fn attempt(&mut self, flight: &mut Flight, run_up: DVec3, hops: i32) -> Option<Jump> {
        if hops == 0
            && let Some(run) = &self.run
        {
            let heading = (flight.course.aim - run_up).with_y(0.0).normalize_or_zero();
            let edge = run.ticks_to_edge(flight.terrain, run_up, heading);
            if let Some((ticks, is_at_edge)) = edge {
                return self.attempt_plain(flight, run_up, heading, ticks, is_at_edge);
            }
        }
        flight.runner = Runner::new(flight.terrain, flight.motion, run_up);
        let hop_ticks = flight.hop(hops)?;
        let mut best = None;
        if self.run_to_edge(flight) {
            let player = &flight.runner.player;
            if flight.course.middle.y < player.pos.y || player.delta_movement.y > 0.0 {
                let takeoff = hop_ticks + self.ground.len() as i32;
                best = flight.jump(run_up, (takeoff, false, hops), false);
            }
        }
        self.estimate_takeoffs(flight);
        for takeoff in self.takeoffs.iter().take(TRIED_TAKEOFFS) {
            let Some(runner) = takeoff.runner else {
                continue;
            };
            flight.runner = runner;
            let jump = flight.jump(
                run_up,
                (hop_ticks + takeoff.tick, true, hops),
                best.is_none(),
            );
            let is_good = has(&jump, GOOD_MARGIN);
            best = better(best, jump);
            if is_good {
                break;
            }
        }
        best
    }

    fn attempt_plain(
        &mut self,
        flight: &mut Flight,
        run_up: DVec3,
        heading: DVec3,
        edge: usize,
        is_at_edge: bool,
    ) -> Option<Jump> {
        let Some(run) = &self.run else {
            return None;
        };
        let course = flight.course;
        self.ground.clear();
        self.ground
            .push(Runner::new(flight.terrain, flight.motion, run_up));
        let mut best = None;
        let falls = || course.estimate_launch(run_up, heading, &run.fall(edge), self.can_sprint);
        if is_at_edge && course.middle.y < run_up.y && falls().is_some() {
            run_until(&mut self.ground, flight, edge + 1);
            best = flight.jump(run_up, (edge as i32 + 1, false, 0), false);
        }
        self.takeoffs.clear();
        for (tick, launch) in run.launches()[..=edge].iter().enumerate() {
            if let Some(margin) = course.estimate_launch(run_up, heading, launch, self.can_sprint) {
                self.takeoffs.push(Takeoff {
                    tick: tick as i32,
                    margin,
                    runner: None,
                });
            }
        }
        self.takeoffs
            .sort_by(|one, other| other.margin.total_cmp(&one.margin));
        for takeoff in self.takeoffs.iter().take(TRIED_TAKEOFFS) {
            run_until(&mut self.ground, flight, takeoff.tick as usize);
            flight.run(true);
            let jump = flight.jump(run_up, (takeoff.tick, true, 0), best.is_none());
            let is_good = has(&jump, GOOD_MARGIN);
            best = better(best, jump);
            if is_good {
                break;
            }
        }
        best
    }

    fn run_to_edge(&mut self, flight: &mut Flight) -> bool {
        self.ground.clear();
        for _ in 0..MAX_GROUND_TICKS {
            self.ground.push(flight.runner);
            flight.run(false);
            if flight.runner.is_hurt {
                return false;
            }
            if flight.runner.player.horizontal_collision && flight.runner.speed() < 0.01 {
                return false;
            }
            if !flight.runner.player.on_ground {
                return true;
            }
        }
        false
    }

    fn estimate_takeoffs(&mut self, flight: &mut Flight) {
        self.takeoffs.clear();
        for (tick, runner) in self.ground.iter().enumerate() {
            flight.runner = *runner;
            flight.run(true);
            let player = flight.runner.player;
            if player.on_ground || flight.runner.is_hurt {
                continue;
            }
            let (pos, speed) = (player.pos, player.delta_movement);
            if let Some(margin) = flight.course.estimate(pos, speed, player.is_sprinting) {
                self.takeoffs.push(Takeoff {
                    tick: tick as i32,
                    margin,
                    runner: Some(flight.runner),
                });
            }
        }
        self.takeoffs
            .sort_by(|one, other| other.margin.total_cmp(&one.margin));
    }
}

/// @agent claude-opus-5-6
fn run_until(ground: &mut Vec<Runner>, flight: &mut Flight, tick: usize) {
    flight.runner = ground[tick.min(ground.len() - 1)];
    for _ in ground.len()..=tick {
        flight.run(false);
        ground.push(flight.runner);
    }
}

/// @agent claude-opus-5-6
fn better(one: Option<Jump>, other: Option<Jump>) -> Option<Jump> {
    match (&one, &other) {
        (Some(best), Some(jump)) if jump.margin <= best.margin => one,
        (_, None) => one,
        _ => other,
    }
}

/// @agent claude-opus-5-6
fn has(jump: &Option<Jump>, margin: f64) -> bool {
    jump.as_ref().is_some_and(|jump| jump.margin >= margin)
}
