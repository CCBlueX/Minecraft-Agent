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
use super::mixture::Anchored;
use crate::math::{DVec3, right_of, wrap_degrees};
use crate::navigation::Rotation;
use crate::prediction::{Places, Prediction};
use crate::simulation::Flight;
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
pub(crate) struct Found {
    pub aim: Aim,
    pub hit_map: HitMap,
    pub distance: f64,
    pub is_standing: bool,
    pub has_mixture: bool,
}

/// @agent claude-opus-5-6
pub(crate) struct Target<'a> {
    pub pos: DVec3,
    pub size: DVec3,
    pub lead: f64,
    pub prediction: Option<&'a mut Prediction>,
    pub mixture: Option<Anchored<'a>>,
}

impl Target<'_> {
    /// From LiquidBounce: [AutoBowAiAimSolver.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowAiAimSolver.kt#L59-L340)
    pub fn find(mut self, launch: &Launch, aside: f64, clearance: Clearance) -> Option<Found> {
        let (height, half_width) = (self.size.y, 0.5 * self.size.x);
        let mut flight = launch.flight_to(self.pos + DVec3::Y * 0.5 * height)?;
        for last in [false, false, true] {
            let ticks = flight.ticks;
            let places = self.places_after(launch.region, ticks);
            let hit_map = launch.hit_map(flight, &places, height, half_width);
            let best = hit_map.best_point()? + DVec3::Y * aside;
            flight = launch.flight_to(best)?;
            if last || (flight.ticks - ticks).abs() < 0.3 {
                let flight = pick(launch, &hit_map, flight, best, height, clearance)?;
                let Rotation { y_rot, x_rot } = Rotation::towards(DVec3::ZERO, flight.velocity);
                return Some(Found {
                    aim: Aim {
                        rotation: Rotation {
                            y_rot: wrap_degrees(y_rot),
                            x_rot,
                        },
                        hit_chance: hit_map.hit_chance(launch.arrival(flight)),
                        flight_ticks: flight.ticks,
                    },
                    hit_map,
                    distance: launch.eye.distance(self.pos),
                    is_standing: self.prediction.is_some_and(|own| own.is_standing()),
                    has_mixture: self.mixture.is_some(),
                });
            }
        }
        None
    }

    fn places_after(&mut self, region: &Region, ticks: f64) -> Places {
        let ahead = self.lead + ticks;
        let mut places = Places::new();
        let mut own_share = if self.mixture.is_some() { 0.0 } else { 1.0 };
        if let Some(own) = &mut self.prediction {
            if let Some(mixture) = &self.mixture {
                own_share = mixture.own_share(ticks, own);
            }
            let own = own.places_after(region, ahead).into_iter();
            places.extend(own.map(|place| place.weighed(own_share)));
        }
        if let Some(mixture) = &self.mixture {
            let others = mixture.places_after(region, ahead).into_iter();
            places.extend(others.map(|place| place.weighed(1.0 - own_share)));
        }
        places
    }
}

/// @agent claude-opus-5-6
pub(crate) fn pick(
    launch: &Launch,
    hit_map: &HitMap,
    first: Flight,
    point: DVec3,
    height: f64,
    clearance: Clearance,
) -> Option<Flight> {
    let free = launch.clearance(first);
    if free >= Launch::WIDE {
        return Some(first);
    }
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
    let flights = spots.iter().filter_map(|spot| launch.flight_to(*spot));
    let flights = flights.map(|flight| (flight, launch.clearance(flight)));
    let (mut wide, mut clear) = (None, None);
    let keep = |best: &mut Option<(f64, Flight)>, worth: f64, flight: Flight| {
        if best.is_none_or(|(most, _)| worth > most) {
            *best = Some((worth, flight));
        }
    };
    for (flight, free) in flights
        .chain([(first, free)])
        .filter(|(_, free)| *free > 0.0)
    {
        let chance = hit_map.hit_chance(launch.arrival(flight));
        keep(&mut clear, free * chance, flight);
        if free >= Launch::WIDE {
            keep(&mut wide, chance, flight);
        }
    }
    let least = match clearance {
        Clearance::Wide => None,
        Clearance::Clear => clear,
        Clearance::Any => clear.or(Some((0.0, first))),
    };
    wide.or(least).map(|(_, flight)| flight)
}
