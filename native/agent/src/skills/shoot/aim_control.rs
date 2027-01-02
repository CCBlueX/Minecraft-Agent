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
use super::mixture::{Anchored, Mixture};
use super::release::Release;
use super::request::Request;
use super::trust::{Guess, Trust};
use crate::math::{BlockPos, DVec3, right_of};
use crate::navigation::Rotation;
use crate::prediction::trail::Trail;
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
    pub has_mixture: bool,
}

/// From LiquidBounce: [AutoBowPrediction.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowPrediction.kt#L57-L231)
/// @agent claude-opus-5-6
pub struct AimControl {
    pub aim_height: Option<f64>,
    pub lag: f64,
    pub required_hit_chance: Box<dyn Fn(f64, u32) -> f64 + Send>,
    pub are_allies: Box<dyn Fn(i32, i32) -> bool + Send>,
    trails: Trails,
    trust: Trust,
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
            required_hit_chance: Box::new(required_hit_chance),
            are_allies: Box::new(|_, _| false),
            trails: Trails::default(),
            trust: Trust::default(),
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
        self.trust.update(&self.trails, self.tick);
    }

    pub fn block_placed(&mut self, pos: BlockPos) {
        self.trails.block_placed(pos, self.tick);
    }

    pub fn clear(&mut self) {
        self.predictions.clear();
        self.trails.clear();
        self.trust.clear();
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
        let entity = entity(body, target)?;
        let lag = self.lag;
        let prediction = self.prediction(body, region, target)?;
        let ahead = prediction.kinematics().age() + lag + ticks;
        Some(likeliest(entity, &prediction.places_after(region, ahead)))
    }

    pub fn aim_at(
        &mut self,
        body: &dyn Body,
        region: &Region,
        target: i32,
        shot: Shot,
        clearance: Clearance,
    ) -> Option<Aim> {
        self.aim(body, region, &Request::new(target, shot, clearance))
    }

    pub fn aim(&mut self, body: &dyn Body, region: &Region, request: &Request) -> Option<Aim> {
        let launch = request.launch(body, region)?;
        let aim = self.find(body, &launch, request)?.aim;
        if request.delay != 1 {
            return Some(aim);
        }
        if let Some(mixture) = request.mixture {
            self.guess(body, region, request.target, mixture);
        }
        self.release
            .expect(request.target, self.tick, 1, aim.rotation);
        let later = Request {
            clearance: Clearance::Any,
            delay: 2,
            ..*request
        };
        let launch = later.launch(body, region)?;
        if let Some(next) = self.find(body, &launch, &later) {
            self.release
                .expect(request.target, self.tick, 2, next.aim.rotation);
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
        let request = Request::new(target, shot, Clearance::Any);
        self.is_due(body, region, &request, overdrawn, body.rotation())
    }

    pub fn is_due(
        &mut self,
        body: &dyn Body,
        region: &Region,
        request: &Request,
        overdrawn: u32,
        view: Rotation,
    ) -> bool {
        self.find_now(body, region, request)
            .is_some_and(|(launch, found)| {
                let flight = launch.along(view, found.aim.flight_ticks);
                let chance = found.hit_map.hit_chance(launch.arrival(flight));
                chance >= (self.required_hit_chance)(found.distance, overdrawn)
                    && self.release.is_steady(
                        request.target,
                        self.tick,
                        &found,
                        &launch,
                        view,
                        overdrawn,
                    )
            })
    }

    pub fn is_steady(
        &mut self,
        body: &dyn Body,
        region: &Region,
        request: &Request,
        overdrawn: u32,
        view: Rotation,
    ) -> bool {
        self.find_now(body, region, request)
            .is_some_and(|(launch, found)| {
                self.release
                    .is_steady(request.target, self.tick, &found, &launch, view, overdrawn)
            })
    }

    fn find_now<'a>(
        &mut self,
        body: &dyn Body,
        region: &'a Region,
        request: &Request,
    ) -> Option<(Launch<'a>, Found)> {
        let now = Request {
            clearance: Clearance::Any,
            delay: 0,
            ..*request
        };
        let launch = now.launch(body, region)?;
        let found = self.find(body, &launch, &now)?;
        Some((launch, found))
    }

    fn prediction(
        &mut self,
        body: &dyn Body,
        region: &Region,
        target: i32,
    ) -> Option<&mut Prediction> {
        let known = self.predictions.iter().position(|(id, _)| *id == target);
        let index = known.unwrap_or_else(|| {
            let eye = body.player().pos;
            let kinematics = self.trails.kinematics(target, eye, &self.are_allies);
            let kinematics = kinematics.filter(|_| self.trails.can_predict(target));
            let prediction = kinematics.map(|kinematics| Prediction::new(region, kinematics));
            self.predictions.push((target, prediction));
            self.predictions.len() - 1
        });
        self.predictions[index].1.as_mut()
    }

    fn guess(&mut self, body: &dyn Body, region: &Region, target: i32, mixture: &dyn Mixture) {
        let (Some(entity), tick) = (entity(body, target), self.tick) else {
            return;
        };
        if self.trust.has_guessed(target, tick) {
            return;
        }
        let Some(prediction) = self.prediction(body, region, target) else {
            return;
        };
        let age = f64::from(mixture.age());
        let origin = entity.pos - mixture.offset_after(age);
        let guesses = Trust::TICKS.map(|ticks| Guess {
            own: likeliest(entity, &prediction.places_after(region, ticks as f64)),
            host: origin + mixture.offset_after(age + ticks as f64),
        });
        self.trust.record(target, tick, guesses);
    }

    /// From LiquidBounce: [AutoBowAiAimSolver.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowAiAimSolver.kt#L59-L340)
    fn find(&mut self, body: &dyn Body, launch: &Launch, request: &Request) -> Option<Found> {
        let (target, region) = (request.target, launch.region);
        let entity = entity(body, target)?;
        let (height, half_width) = (height(entity), half_width(entity));
        let aside = DVec3::Y * self.aim_height.map_or(0.0, |at| (at - 0.5) * height);
        let (lag, trust) = (self.lag, self.trust.share(target));
        let is_at_rest = self.trails.of(target).is_some_and(Trail::is_at_rest);
        let mixture = request
            .mixture
            .map(|mixture| Anchored::new(mixture, entity.pos, height, trust, is_at_rest));
        let mut prediction = self.prediction(body, region, target);
        let age = match &prediction {
            Some(prediction) => prediction.kinematics().age(),
            None => f64::from(request.mixture?.stale_ticks()),
        };
        let lead = age + lag + f64::from(request.delay) + 0.5;
        let mut flight = launch.flight_to(entity.pos + DVec3::Y * 0.5 * height)?;
        for last in [false, false, true] {
            let ticks = flight.ticks;
            let own = prediction.as_deref_mut();
            let places = places(region, own, mixture.as_ref(), ticks, lead);
            let hit_map = launch.hit_map(flight, &places, height, half_width);
            let best = hit_map.best_point() + aside;
            flight = launch.flight_to(best)?;
            if last || (flight.ticks - ticks).abs() < 0.3 {
                let flight = pick(launch, &hit_map, flight, best, height, request.clearance)?;
                return Some(Found {
                    aim: Aim {
                        rotation: Rotation::towards(DVec3::ZERO, flight.velocity),
                        hit_chance: hit_map.hit_chance(launch.arrival(flight)),
                        flight_ticks: flight.ticks,
                    },
                    hit_map,
                    distance: launch.eye.distance(entity.pos),
                    is_standing: prediction.is_some_and(|own| own.is_standing()),
                    has_mixture: mixture.is_some(),
                });
            }
        }
        None
    }
}

/// @agent claude-opus-5-6
fn entity(body: &dyn Body, id: i32) -> Option<&Entity> {
    body.entities().iter().find(|entity| entity.id == id)
}

/// @agent claude-opus-5-6
fn likeliest(entity: &Entity, places: &Places) -> DVec3 {
    HitMap::likeliest_feet(places, height(entity), half_width(entity))
}

/// @agent claude-opus-5-6
fn places(
    region: &Region,
    own: Option<&mut Prediction>,
    mixture: Option<&Anchored>,
    ticks: f64,
    lead: f64,
) -> Places {
    let Some(mixture) = mixture else {
        return own.map_or_else(Places::new, |own| own.places_after(region, lead + ticks));
    };
    let share = own
        .as_ref()
        .map_or(0.0, |own| mixture.own_share(ticks, own));
    let own = own.map(|own| own.places_after(region, lead + ticks));
    let own = own.into_iter().flatten().map(|place| place.weighed(share));
    let others = mixture.places_after(region, lead + ticks);
    own.chain(others.into_iter().map(|place| place.weighed(1.0 - share)))
        .collect()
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
