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

use crate::math::DVec3;
use crate::pathfinder::route::Outcome;
use crate::pathfinder::terrain::Terrain;
use crate::pathfinder::walk::{Abilities, Jump, Move, Step};
use crate::simulation::{Input, Motion, Player};
use crate::testing::read_records;
use rstest::rstest;

/// @agent claude-opus-5-6
struct Walker<'a> {
    terrain: &'a Terrain,
    motion: Motion,
    player: Player,
}

impl<'a> Walker<'a> {
    fn new(terrain: &'a Terrain, abilities: &Abilities, feet: DVec3) -> Self {
        Self {
            terrain,
            motion: Motion::new(terrain.region().mechanics(), abilities.traits.clone()),
            player: Player::standing_at(feet),
        }
    }

    fn tick(&mut self, towards: DVec3, input: Input) {
        let way = towards - self.player.pos;
        let input = Input {
            y_rot: way.z.atan2(way.x).to_degrees() as f32 - 90.0,
            ..input
        };
        self.player
            .tick(self.terrain.region(), &self.motion, &input);
    }

    fn has_arrived(&self, feet: DVec3) -> bool {
        let left = (feet - self.player.pos).abs();
        self.player.on_ground && left.x.max(left.z) < 0.6 && left.y < 0.01
    }

    fn walk(&mut self, step: &Step) -> bool {
        for _ in 0..100 {
            if self.has_arrived(step.feet) {
                return true;
            }
            let left = (step.feet - self.player.pos).with_y(0.0).length();
            let is_up = step.feet.y > self.player.pos.y + 0.6;
            self.tick(
                step.feet,
                Input {
                    forward: i8::from(left > 0.1),
                    jump: is_up,
                    sneak: step.shift,
                    ..Input::default()
                },
            );
        }
        false
    }

    fn leap(&mut self, step: &Step, jump: &Jump, can_sprint: bool) -> bool {
        self.player = Player::standing_at(jump.run_up);
        let run = Input {
            forward: 1,
            sprint: can_sprint,
            ..Input::default()
        };
        for _ in 0..jump.takeoff {
            self.tick(jump.aim, run);
        }
        self.tick(
            jump.aim,
            Input {
                jump: jump.jumps,
                ..run
            },
        );
        for _ in 0..jump.air_ticks + 10 {
            if self.has_arrived(step.feet) {
                return true;
            }
            let left = (step.feet - self.player.pos).with_y(0.0);
            let coast = self.player.delta_movement.with_y(0.0) * 4.0;
            let is_far = coast.dot(left) > left.length_squared();
            let forward = if is_far { -1 } else { 1 };
            let sprint = can_sprint && !is_far;
            self.tick(
                step.feet,
                Input {
                    forward,
                    sprint,
                    ..Input::default()
                },
            );
        }
        false
    }
}

#[rstest]
#[case::tests(include_str!("../../../testdata/walk-tests.txt"))]
#[case::random(include_str!("../../../testdata/walk-random.txt"))]
fn steps_can_be_walked(#[case] text: &str) {
    let mut played = [0; 2];
    let mut wrong = Vec::new();
    for record in read_records(text) {
        let Outcome::Found(route) = record.search().run() else {
            continue;
        };
        let abilities = &record.abilities;
        let mut feet = record.terrain.feet(route.steps[0].from);
        for step in &route.steps {
            let from = std::mem::replace(&mut feet, step.feet);
            let is_plain =
                step.breaks.is_empty() && step.places.is_empty() && step.opens.is_empty();
            let is_dry = [step.from, step.to].iter().all(|pos| {
                record.terrain.stand_height(*pos).is_some() && !record.terrain.is_water(*pos)
            });
            let mut walker = Walker::new(&record.terrain, abilities, from);
            let has_arrived = match (step.kind, &step.jump) {
                _ if !is_plain || !is_dry => continue,
                (Move::Parkour, Some(jump)) => walker.leap(step, jump, abilities.can_sprint),
                (Move::Traverse | Move::Diagonal | Move::Ascend | Move::Fall, _) => {
                    walker.walk(step)
                }
                _ => continue,
            };
            played[usize::from(step.jump.is_some())] += 1;
            if !has_arrived {
                wrong.push(format!(
                    "{}: {step:?} ends at {}",
                    record.name, walker.player.pos
                ));
            }
        }
    }
    assert!(
        wrong.is_empty(),
        "{} of {played:?}\n{}",
        wrong.len(),
        wrong.join("\n")
    );
    assert!(played[0] > 100 && played[1] > 10, "{played:?}");
}
