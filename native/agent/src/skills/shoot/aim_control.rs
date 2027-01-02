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

use super::hit_map::HitMap;
use super::launch::{Clearance, Launch};
use super::release::Release;
use crate::math::{BlockPos, DVec3, right_of};
use crate::navigation::Rotation;
use crate::prediction::{Places, Prediction, Trails};
use crate::simulation::{Flight, Shot};
use crate::skills::{Body, Entity};
use crate::world::Region;
use smallvec::SmallVec;

/// From LiquidBounce: [AutoBowPrediction.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowPrediction.kt#L46-L49)
/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Aim {
    pub rotation: Rotation,
    pub hit_chance: f64,
    pub flight_ticks: f64,
}

/// @agent claude-opus-5-6
pub(super) struct Found {
    pub aim: Aim,
    pub hit_map: HitMap,
    pub distance: f64,
    pub is_standing: bool,
}

/// From LiquidBounce: [AutoBowPrediction.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowPrediction.kt#L57-L231)
/// @agent claude-opus-5-6
pub struct AimControl {
    pub aim_height: Option<f64>,
    pub lag: f64,
    pub required_hit_chance: fn(f64, u32) -> f64,
    pub are_allies: fn(i32, i32) -> bool,
    trails: Trails,
    release: Release,
    predictions: Vec<(i32, Option<Prediction>)>,
    tick: u64,
}

/// From LiquidBounce: [AutoBowMotionBayes.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowMotionBayes.kt#L212-L231)
/// @agent claude-opus-5-6
pub fn required_hit_chance(distance: f64, overdrawn: u32) -> f64 {
    let (wanted, lowest): (f64, f64) = match distance {
        45.0.. => (0.72, 0.62),
        38.0.. => (0.56, 0.44),
        25.0.. => (0.46, 0.3),
        16.0.. => (0.38, 0.3),
        8.0.. => (0.42, 0.3),
        _ => (0.0, 0.0),
    };
    match overdrawn {
        ..10 => lowest.max(wanted - 0.02 * f64::from(overdrawn)),
        _ => lowest,
    }
}

impl Default for AimControl {
    fn default() -> Self {
        Self {
            aim_height: None,
            lag: 0.0,
            required_hit_chance,
            are_allies: |_, _| false,
            trails: Trails::default(),
            release: Release::default(),
            predictions: Vec::new(),
            tick: 0,
        }
    }
}

/// @agent claude-opus-5-6
fn height(entity: &Entity) -> f64 {
    entity.bounds.max.y - entity.bounds.min.y
}

/// @agent claude-opus-5-6
fn half_width(entity: &Entity) -> f64 {
    0.5 * (entity.bounds.max.x - entity.bounds.min.x)
}

impl AimControl {
    pub fn tick(&mut self, body: &dyn Body, region: &Region) {
        self.tick += 1;
        self.predictions.clear();
        self.trails.record(body, region, self.tick);
    }

    pub fn block_placed(&mut self, pos: BlockPos) {
        self.trails.block_placed(pos, self.tick);
    }

    pub fn clear(&mut self) {
        self.predictions.clear();
        self.trails.clear();
        self.release.clear();
    }

    pub fn can_predict(&self, target: i32) -> bool {
        self.trails.can_predict(target)
    }

    pub fn expect(
        &mut self,
        body: &dyn Body,
        region: &Region,
        target: i32,
        ticks: f64,
    ) -> Option<DVec3> {
        let entity = body.entities().iter().find(|entity| entity.id == target)?;
        let places = self.places(body, region, target, ticks)?;
        let (height, half_width) = (height(entity), half_width(entity));
        Some(HitMap::likeliest_feet(&places, height, half_width))
    }

    pub fn aim_at(
        &mut self,
        body: &dyn Body,
        region: &Region,
        target: i32,
        shot: Shot,
        clearance: Clearance,
    ) -> Option<Aim> {
        let launch = launch(body, region, target, shot, 1.0)?;
        let aim = self.find(body, &launch, target, clearance, 1.0)?.aim;
        self.release.expect(target, self.tick, 1, aim.rotation);
        if let Some(next) = self.find(body, &launch, target, Clearance::Any, 2.0) {
            self.release.expect(target, self.tick, 2, next.aim.rotation);
        }
        Some(aim)
    }

    pub fn should_shoot(
        &mut self,
        body: &dyn Body,
        region: &Region,
        target: i32,
        shot: Shot,
        overdrawn: u32,
    ) -> bool {
        let view = body.rotation();
        let found = launch(body, region, target, shot, 0.0).and_then(|launch| {
            let found = self.find(body, &launch, target, Clearance::Any, 0.0)?;
            Some((launch, found))
        });
        found.is_some_and(|(launch, found)| {
            let flight = launch.along(view, found.aim.flight_ticks);
            let chance = found.hit_map.hit_chance(launch.arrival(flight));
            chance >= (self.required_hit_chance)(found.distance, overdrawn)
                && self
                    .release
                    .is_steady(target, self.tick, &found, &launch, view, overdrawn)
        })
    }

    pub(crate) fn is_steady(
        &mut self,
        body: &dyn Body,
        region: &Region,
        target: i32,
        shot: Shot,
        overdrawn: u32,
        view: Rotation,
    ) -> bool {
        launch(body, region, target, shot, 0.0).is_some_and(|launch| {
            let found = self.find(body, &launch, target, Clearance::Any, 0.0);
            found.is_some_and(|found| {
                self.release
                    .is_steady(target, self.tick, &found, &launch, view, overdrawn)
            })
        })
    }

    fn places(
        &mut self,
        body: &dyn Body,
        region: &Region,
        target: i32,
        ticks: f64,
    ) -> Option<Places> {
        let known = self.predictions.iter().position(|(id, _)| *id == target);
        let index = known.unwrap_or_else(|| {
            let eye = body.player().pos;
            let kinematics = self.trails.kinematics(target, eye, self.are_allies);
            let kinematics = kinematics.filter(|_| self.trails.can_predict(target));
            let prediction = kinematics.map(|kinematics| Prediction::new(region, kinematics));
            self.predictions.push((target, prediction));
            self.predictions.len() - 1
        });
        let prediction = self.predictions[index].1.as_mut()?;
        let ahead = prediction.age() + self.lag + ticks;
        Some(prediction.places_after(region, ahead))
    }

    /// From LiquidBounce: [AutoBowAiAimSolver.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowAiAimSolver.kt#L59-L340)
    fn find(
        &mut self,
        body: &dyn Body,
        launch: &Launch,
        target: i32,
        clearance: Clearance,
        delay: f64,
    ) -> Option<Found> {
        let entity = body.entities().iter().find(|entity| entity.id == target)?;
        let (height, half_width) = (height(entity), half_width(entity));
        let aside = DVec3::Y * self.aim_height.map_or(0.0, |at| (at - 0.5) * height);
        let mut flight = launch.flight_to(entity.pos + DVec3::Y * 0.5 * height)?;
        for last in [false, false, true] {
            let ahead = delay + 0.5 + flight.ticks;
            let places = self.places(body, launch.region, target, ahead)?;
            let hit_map = launch.hit_map(flight, &places, height, half_width);
            let best = hit_map.best_point() + aside;
            let ticks = flight.ticks;
            flight = launch.flight_to(best)?;
            if last || (flight.ticks - ticks).abs() < 0.3 {
                let flight = pick(launch, &hit_map, flight, best, height, clearance)?;
                let prediction = self.predictions.iter().find(|(id, _)| *id == target);
                let prediction = prediction.and_then(|(_, prediction)| prediction.as_ref());
                return Some(Found {
                    aim: Aim {
                        rotation: Rotation::towards(DVec3::ZERO, flight.velocity),
                        hit_chance: hit_map.hit_chance(launch.arrival(flight)),
                        flight_ticks: flight.ticks,
                    },
                    hit_map,
                    distance: launch.eye.distance(entity.pos),
                    is_standing: prediction.is_some_and(Prediction::is_standing),
                });
            }
        }
        None
    }
}

/// @agent claude-opus-5-6
fn launch<'a>(
    body: &dyn Body,
    region: &'a Region,
    target: i32,
    shot: Shot,
    delay: f64,
) -> Option<Launch<'a>> {
    let target = body.entities().iter().find(|entity| entity.id == target)?;
    let player = body.player();
    let mut carried = player.delta_movement;
    if player.on_ground {
        carried.y = 0.0;
    }
    let eye = player.eye(body.motion()) + carried * delay;
    Some(Launch {
        region,
        eye,
        source: Launch::source(eye, target.pos - eye, region.mechanics()),
        shot,
        carried,
    })
}

/// @agent claude-opus-5-6
fn pick(
    launch: &Launch,
    hit_map: &HitMap,
    first: Flight,
    point: DVec3,
    height: f64,
    clearance: Clearance,
) -> Option<Flight> {
    let free = launch.clearance(first, 0.12);
    if free >= Launch::WIDE {
        return Some(first);
    }
    let worth = |flight: Flight, free: f64| free * hit_map.hit_chance(launch.arrival(flight));
    let least = if clearance == Clearance::Wide {
        Launch::WIDE
    } else {
        0.0
    };
    let right = right_of(point - launch.source);
    let around = [
        (0.10, 0.0),
        (0.20, 0.0),
        (0.34, 0.0),
        (-0.10, 0.0),
        (0.04, 0.2),
        (0.04, -0.2),
        (0.20, 0.22),
        (0.20, -0.22),
    ];
    let around = around.map(|(up, aside)| point + DVec3::Y * (height * up) + right * aside);
    let elsewhere = hit_map.likeliest();
    let elsewhere = elsewhere.filter(|spot| spot.distance_squared(point) > 0.09);
    let elsewhere = elsewhere.flat_map(|spot| [spot, spot + DVec3::Y * (height * 0.18)]);
    let spots: SmallVec<[DVec3; 12]> = around.into_iter().chain(elsewhere).collect();
    let mut best = (free > least).then(|| (worth(first, free), first));
    for flight in spots.iter().filter_map(|spot| launch.flight_to(*spot)) {
        let free = launch.clearance(flight, 0.12);
        let worth = worth(flight, free);
        if free > least && best.is_none_or(|(most, _)| worth > most) {
            best = Some((worth, flight));
        }
    }
    let first = (clearance == Clearance::Any).then_some(first);
    best.map(|(_, flight)| flight).or(first)
}
