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
use super::search::{Aim, Found, Target};
use super::trust::{Guess, Trust};
use crate::math::{BlockPos, DVec3};
use crate::navigation::Rotation;
use crate::prediction::trail::Trail;
use crate::prediction::{Kinematics, Places, Prediction, Trails};
use crate::simulation::Shot;
use crate::skills::{Body, Entity};
use crate::world::Region;

/// From LiquidBounce: [AutoBowPrediction.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowPrediction.kt#L57-L231)
/// @agent claude-opus-5-6
pub struct AimControl {
    pub aim_height: Option<f64>,
    pub required_hit_chance: Box<dyn Fn(f64, u32) -> f64 + Send>,
    pub are_allies: Box<dyn Fn(i32, i32) -> bool + Send>,
    trails: Trails,
    trust: Trust,
    release: Release,
    predictions: Vec<(i32, Option<Prediction>)>,
    lag: f64,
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
            required_hit_chance: Box::new(required_hit_chance),
            are_allies: Box::new(|_, _| false),
            trails: Trails::default(),
            trust: Trust::default(),
            release: Release::default(),
            predictions: Vec::new(),
            lag: 0.0,
            tick: 0,
        }
    }
}

/// @agent claude-opus-5-6
fn size(entity: &Entity) -> DVec3 {
    entity.bounds.max - entity.bounds.min
}

impl AimControl {
    pub fn tick(&mut self, body: &dyn Body, region: &Region) {
        self.tick += 1;
        self.lag = (f64::from(body.latency_millis()) / 50.0).min(40.0);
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
        likeliest(entity, &prediction.places_after(region, ahead))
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
        let Found {
            aim, has_mixture, ..
        } = self.find(body, &launch, request)?;
        if request.delay != 1 {
            return Some(aim);
        }
        if let Some(mixture) = request.mixture.filter(|_| has_mixture) {
            self.guess(body, region, request.target, mixture);
        }
        self.release
            .expect(request.target, self.tick, 1, aim.rotation);
        let later = Request {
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
        let request = Request::new(target, shot, Clearance::Wide);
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
            clearance: Clearance::Wide,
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
            let prediction = entity(body, target)
                .zip(kinematics)
                .map(|(entity, kinematics)| Prediction::new(region, size(entity), kinematics));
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
            own: likeliest(entity, &prediction.places_after(region, ticks as f64))
                .unwrap_or(entity.pos),
            host: origin + mixture.offset_after(age + ticks as f64),
        });
        self.trust.record(target, tick, guesses);
    }

    fn find(&mut self, body: &dyn Body, launch: &Launch, request: &Request) -> Option<Found> {
        let (id, region) = (request.target, launch.region);
        let entity = entity(body, id)?;
        let (size, lag, trust) = (size(entity), self.lag, self.trust.share(id));
        let aside = self.aim_height.map_or(0.0, |at| (at - 0.5) * size.y);
        let prediction = self.prediction(body, region, id);
        let stale_ticks = match &prediction {
            Some(own) => own.kinematics().stale_ticks,
            None => u64::from(request.mixture?.stale_ticks()),
        };
        let is_at_rest = stale_ticks >= Trail::REST_TICKS;
        let mixture = request
            .mixture
            .and_then(|mixture| Anchored::new(mixture, entity.pos, size, trust, is_at_rest));
        let target = Target {
            pos: entity.pos,
            size,
            lead: Kinematics::age_of(stale_ticks) + lag + f64::from(request.delay) + 0.5,
            prediction,
            mixture,
        };
        target.find(launch, aside, request.clearance)
    }
}

/// @agent claude-opus-5-6
fn entity(body: &dyn Body, id: i32) -> Option<&Entity> {
    body.entities().iter().find(|entity| entity.id == id)
}

/// @agent claude-opus-5-6
fn likeliest(entity: &Entity, places: &Places) -> Option<DVec3> {
    let size = size(entity);
    HitMap::likeliest_feet(places, size.y, 0.5 * size.x)
}
