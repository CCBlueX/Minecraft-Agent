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

use super::{Fighter, Scenario};
use crate::math::{BlockPos, DVec3};
use crate::navigation::{Body, Rotation, clip};
use crate::simulation::{Input, ShootSpeeds};
use crate::skills::shoot::{AimControl, Clearance, Launcher};
use crate::testing::{AIR, STONE, world};
use crate::world::{Mechanics, Region};
use fastrand::Rng;
use std::fmt::{Display, Formatter, Result};
use std::sync::atomic::{AtomicUsize, Ordering};
use std::thread;
use strum::{Display as Named, VariantArray};

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq, Eq, Named, VariantArray)]
#[strum(serialize_all = "lowercase")]
pub enum Doing {
    Runs,
    Strafes,
    Jumps,
    Bridges,
}

/// @agent claude-opus-5-6
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Hits {
    pub shots: usize,
    pub rows: Vec<(Doing, Vec<Vec<bool>>)>,
}

/// @agent claude-opus-5-6
struct Runner {
    doing: Doing,
    fighter: Fighter,
    random: Rng,
    aim: Rotation,
    side: f32,
    turn: f32,
    phase: u32,
}

impl Runner {
    fn new(doing: Doing, pos: DVec3, mut random: Rng) -> Self {
        Self {
            doing,
            fighter: bow_fighter(1, pos),
            aim: Rotation::default(),
            side: if random.bool() { 90.0 } else { -90.0 },
            turn: 0.0,
            phase: random.u32(0..10),
            random,
        }
    }

    fn tick(&mut self, region: &Region, tick: u32) {
        let pos = self.fighter.player.pos;
        let back = Rotation::towards(pos, DVec3::ZERO).y_rot;
        let turns = if self.doing == Doing::Strafes { 12 } else { 40 };
        if self.random.u32(0..turns) == 0 {
            self.side = -self.side;
        }
        let side = self.side;
        let keys = match self.doing {
            Doing::Runs => {
                if self.random.u32(0..20) == 0 {
                    self.turn = self.random.f32() * 6.0 - 3.0;
                }
                self.aim.y_rot = match tick {
                    0 => side + self.random.f32() * 80.0 - 40.0,
                    _ => self.aim.y_rot + self.turn,
                };
                Input {
                    forward: 1,
                    sprint: true,
                    ..Input::default()
                }
            }
            Doing::Strafes => {
                self.aim.y_rot = back;
                Input {
                    left: if side > 0.0 { 1 } else { -1 },
                    ..Input::default()
                }
            }
            Doing::Jumps => {
                self.aim.y_rot = back + side;
                Input {
                    forward: 1,
                    jump: true,
                    sprint: true,
                    ..Input::default()
                }
            }
            Doing::Bridges => {
                self.aim = Rotation {
                    y_rot: 90.0,
                    x_rot: 78.0,
                };
                Input {
                    forward: -1,
                    sneak: (tick + self.phase) % 10 < 6,
                    ..Input::default()
                }
            }
        };
        let input = Input {
            y_rot: self.aim.y_rot,
            x_rot: self.aim.x_rot,
            ..keys
        };
        self.fighter.press(&input);
        let mut player = self.fighter.player;
        player.tick(region, self.fighter.motion(), &input);
        self.fighter.player = player;
    }
}

/// @agent claude-opus-5-6
fn bow_fighter(id: i32, pos: DVec3) -> Fighter {
    let pos = pos + DVec3::new(0.5, 0.0, 0.5);
    let scenario = Scenario::ALL[0];
    Fighter::new(id, &scenario, pos, Rotation::default(), Rng::with_seed(0))
}

/// @agent claude-opus-5-6
fn ground(doing: Doing, distance: u32) -> Region {
    let (min, max) = (BlockPos::new(-48, 0, -48), BlockPos::new(47, 31, 111));
    let world = world(Mechanics::V26_4_1, min, max, |pos| {
        let is_floor = pos.y == 0 && (doing != Doing::Bridges || pos.z == distance as i32);
        if is_floor { STONE } else { AIR }
    });
    world.region(min, max)
}

/// @agent claude-opus-5-6
fn is_hit(region: &Region, launcher: Launcher, doing: Doing, distance: u32, seed: u64) -> bool {
    let mut random = Rng::with_seed(seed << 8 | u64::from(distance));
    let mut shooter = bow_fighter(0, DVec3::Y);
    let start = DVec3::new(0.0, 1.0, f64::from(distance));
    let mut target = Runner::new(doing, start, random.fork());
    let mut aim_control = AimControl::default();
    let shot = launcher.shot(&ShootSpeeds::default(), 20);
    let shot = shot.expect("the bow is drawn");
    let mut aim = None;
    for tick in 0..40 {
        target.tick(region, tick);
        shooter.entities.clear();
        shooter.entities.push(target.fighter.seen());
        aim_control.tick(&shooter, region);
        if tick >= 20 {
            aim = aim_control.aim_at(&shooter, region, 1, shot, Clearance::Any);
        }
    }
    target.tick(region, 40);
    let Some(aim) = aim else {
        return false;
    };
    let mut spread = || 0.0172275 * (random.f64() - random.f64());
    let way = aim.rotation.view() + DVec3::new(spread(), spread(), spread());
    let mut pos = shooter.eye() - DVec3::Y * 0.1;
    let mut velocity = way * shot.speed;
    for tick in 1..=40 {
        target.tick(region, 40 + tick);
        let to = pos + velocity;
        let wall = clip(region, pos, to);
        let end = wall.map_or(to, |hit| hit.point);
        let margin = ((f64::from(tick) - 2.0) / 20.0).clamp(0.0, 0.3);
        let bounds = target.fighter.bounds().inflate(DVec3::splat(margin));
        if bounds.clip(pos, end).is_some() || bounds.contains(pos) {
            return true;
        }
        if wall.is_some() {
            return false;
        }
        pos = to;
        velocity = shot.slow(velocity);
    }
    false
}

/// @agent claude-opus-5-6
pub fn hits(launcher: Launcher, shots: usize, threads: usize) -> Hits {
    let cases: Vec<_> = Doing::VARIANTS
        .iter()
        .flat_map(|doing| Hits::DISTANCES.map(|distance| (*doing, distance)))
        .map(|(doing, distance)| (doing, distance, ground(doing, distance)))
        .collect();
    let next = AtomicUsize::new(0);
    let shoot = || {
        let mut shot = Vec::new();
        loop {
            let index = next.fetch_add(1, Ordering::Relaxed);
            let Some((doing, distance, region)) = cases.get(index / shots) else {
                return shot;
            };
            let seed = (index % shots) as u64;
            shot.push((index, is_hit(region, launcher, *doing, *distance, seed)));
        }
    };
    let mut all: Vec<(usize, bool)> = thread::scope(|scope| {
        let workers: Vec<_> = (0..threads).map(|_| scope.spawn(shoot)).collect();
        let shot = workers.into_iter().map(|worker| worker.join());
        shot.flat_map(|shot| shot.expect("an arrow lands"))
            .collect()
    });
    all.sort_unstable();
    let all: Vec<bool> = all.into_iter().map(|(_, is_hit)| is_hit).collect();
    let mut cases = all.chunks(shots).map(<[bool]>::to_vec);
    let rows = Doing::VARIANTS.iter().map(|doing| {
        let row = cases.by_ref().take(Hits::DISTANCES.len());
        (*doing, row.collect())
    });
    Hits {
        shots,
        rows: rows.collect(),
    }
}

impl Hits {
    pub const DISTANCES: [u32; 3] = [15, 30, 50];

    pub fn percent(&self, doing: Doing) -> Vec<usize> {
        let row = self.rows.iter().find(|(other, _)| *other == doing);
        let row = row.into_iter().flat_map(|(_, row)| row);
        row.map(|shots| 100 * shots.iter().filter(|is_hit| **is_hit).count() / self.shots)
            .collect()
    }

    pub fn checksum(&self) -> u64 {
        let shots = self.rows.iter().flat_map(|(_, row)| row).flatten();
        shots.fold(0xcbf2_9ce4_8422_2325, |sum: u64, is_hit| {
            (sum ^ u64::from(*is_hit)).wrapping_mul(0x0100_0000_01b3)
        })
    }
}

impl Display for Hits {
    fn fmt(&self, formatter: &mut Formatter) -> Result {
        writeln!(formatter, "| target | 15 | 30 | 50 |\n|---|---:|---:|---:|")?;
        for (doing, _) in &self.rows {
            write!(formatter, "| {doing} |")?;
            for percent in self.percent(*doing) {
                write!(formatter, " {percent}% |")?;
            }
            writeln!(formatter)?;
        }
        Ok(())
    }
}
