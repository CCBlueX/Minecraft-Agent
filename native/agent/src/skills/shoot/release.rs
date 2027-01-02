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

use super::launch::Launch;
use super::search::Found;
use crate::navigation::Rotation;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
struct Expected {
    target: i32,
    tick: u64,
    ahead: u64,
    aim: Rotation,
}

/// From LiquidBounce: [AutoBowShotGate.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowShotGate.kt#L31-L208), [AutoBowAiShotGate.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowAiShotGate.kt#L31-L203)
/// @agent claude-opus-5-6
#[derive(Debug, Default)]
pub(super) struct Release {
    expected: Vec<Expected>,
}

/// @agent claude-opus-5-6
fn angle_of(blocks: f64, distance: f64) -> f64 {
    (blocks / distance.max(5.0)).to_degrees()
}

impl Release {
    pub fn expect(&mut self, target: i32, tick: u64, ahead: u64, aim: Rotation) {
        let due = tick + ahead;
        self.expected.retain(|other| {
            let is_same = other.target == target && other.ahead == ahead && other.tick == due;
            other.tick >= tick && !is_same
        });
        self.expected.push(Expected {
            target,
            tick: due,
            ahead,
            aim,
        });
    }

    pub fn clear(&mut self) {
        self.expected.clear();
    }

    fn expected(&self, target: i32, tick: u64, ahead: u64) -> Option<Rotation> {
        let mut expected = self.expected.iter();
        let is_it =
            |other: &&Expected| (other.target, other.tick, other.ahead) == (target, tick, ahead);
        expected.find(is_it).map(|expected| expected.aim)
    }

    pub fn is_steady(
        &self,
        target: i32,
        tick: u64,
        found: &Found,
        launch: &Launch,
        view: Rotation,
        overdrawn: u32,
    ) -> bool {
        let (aim, distance) = (found.aim.rotation, found.distance);
        let flight = launch.along(view, found.aim.flight_ticks);
        let hit_chance = found.hit_map.hit_chance(launch.arrival(flight));
        let limit = angle_limit(distance, overdrawn, hit_chance);
        let waits = match distance {
            14.0.. => 2,
            _ if found.has_mixture && hit_chance >= 0.72 => 0,
            _ => 1,
        };
        let is_expected = match self.expected(target, tick, 2) {
            Some(expected) => expected.degrees_to(aim) <= limit,
            None => overdrawn >= waits,
        };
        let drift = (angle_of(0.36, distance.max(6.0)) + 0.2 * f64::from(overdrawn)).max(0.42);
        let last = self.expected(target, tick, 1);
        let last = last.filter(|_| overdrawn < 3 && distance >= 12.0);
        view.degrees_to(aim) <= limit
            && is_expected
            && last.is_none_or(|last| last.degrees_to(aim) <= drift)
            && launch.clearance(flight) >= Launch::WIDE
            && (found.is_standing
                || overdrawn >= 6
                || found
                    .hit_map
                    .visible_share(|point| launch.is_visible(point))
                    >= 0.35)
    }
}

/// @agent claude-opus-5-6
fn angle_limit(distance: f64, overdrawn: u32, hit_chance: f64) -> f64 {
    let share = if hit_chance >= 0.74 { 1.3 } else { 1.0 };
    let limit = angle_of(0.21, distance).max(0.26) * share;
    let most = if distance < 15.0 { 0.88 } else { 0.92 };
    let highest = angle_of(0.42, distance).max(0.4).min(most);
    highest.min(limit + 0.095 * f64::from(overdrawn.min(12)))
}
