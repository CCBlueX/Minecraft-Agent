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

use super::course::{Run, Runner};
use super::hop::{Hop, direction};
use super::keys::wrap;
use crate::math::DVec3;
use crate::simulation::Player;

const AROUND: usize = 5;
const SLOWEST: f64 = 0.08;
const AHEAD: f64 = 4.0;
pub(crate) const SPEED_WORTH: f64 = 5.0;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
struct Point {
    pos: DVec3,
    pace: DVec3,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
struct Leg {
    tick: usize,
    from: DVec3,
    to: DVec3,
    hop: Hop,
}

/// @agent claude-opus-5-6
/// @agent gemini-4-neon
#[derive(Debug)]
pub(crate) struct Lane {
    points: Vec<Point>,
    legs: Vec<Leg>,
    time: f64,
    width: f64,
    height: f64,
}

impl Lane {
    pub fn new(run: &Run, width: f64, height: f64) -> Self {
        let pos = |tick: usize| run.path[tick].pos;
        let last = run.ticks();
        let points = (0..=last).map(|tick| {
            let (from, to) = (tick.saturating_sub(AROUND), (tick + AROUND).min(last));
            let speed = ((pos(to) - pos(from)) / (to - from) as f64).with_y(0.0);
            Point {
                pos: pos(tick),
                pace: speed / speed.length_squared().max(SLOWEST * SLOWEST),
            }
        });
        let mut ends: Vec<usize> = run.landings().collect();
        ends.insert(0, 0);
        ends.push(last);
        let legs = ends.windows(2).map(|ends| Leg {
            tick: ends[0],
            from: pos(ends[0]),
            to: pos(ends[1]),
            hop: Hop::of(&run.inputs[ends[0]..ends[1]]),
        });
        Self {
            points: points.collect(),
            legs: legs.collect(),
            time: run.total(),
            width,
            height,
        }
    }

    pub fn place(&self, pos: DVec3, from: usize, ticks: usize) -> Option<usize> {
        let last = self.points.len() - 1;
        let range = from.saturating_sub(4).min(last)..=(from + ticks * 2 + 10).min(last);
        let away = |tick: &usize| {
            let way = self.points[*tick].pos - pos;
            (way.y.abs() < self.height)
                .then_some(way.x * way.x + way.z * way.z)
                .filter(|away| *away < self.width * self.width)
        };
        range
            .filter_map(|tick| Some((tick, away(&tick)?)))
            .min_by(|a, b| a.1.total_cmp(&b.1))
            .map(|(tick, _)| tick)
    }

    pub fn left(&self, player: &Player, place: usize) -> f32 {
        let point = &self.points[place];
        let along = (player.pos - point.pos)
            .dot(point.pace)
            .clamp(-AHEAD, AHEAD);
        let pace = player.delta_movement.dot(point.pace);
        (self.time - place as f64 - along - pace * SPEED_WORTH) as f32
    }

    pub fn alike(&self, runner: &Runner, place: usize) -> Hop {
        let away = |leg: &&Leg| leg.tick.abs_diff(place);
        let leg = self.legs.iter().min_by_key(away);
        let leg = leg.expect("every run has a start");
        let heading = |from: DVec3| direction([leg.to.x - from.x, leg.to.z - from.z]);
        let turn = wrap(heading(runner.player.pos) - heading(leg.from));
        Hop {
            launch: wrap(leg.hop.launch + turn),
            ..leg.hop
        }
    }
}
