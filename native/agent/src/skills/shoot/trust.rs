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
use crate::prediction::Trails;
use std::collections::VecDeque;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
pub(super) struct Guess {
    pub own: DVec3,
    pub host: DVec3,
}

/// @agent claude-opus-5-6
#[derive(Debug)]
struct Guesses {
    tick: u64,
    guesses: [Guess; 2],
}

/// @agent claude-opus-5-6
#[derive(Debug)]
struct Known {
    target: i32,
    share: f64,
    guesses: VecDeque<Guesses>,
}

/// From LiquidBounce: [AutoBowImmTracker.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowImmTracker.kt#L28-L122), [AutoBowAiSkillTracker.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowAiSkillTracker.kt#L31-L122)
/// @agent claude-opus-5-6
#[derive(Debug, Default)]
pub(super) struct Trust {
    known: Vec<Known>,
}

impl Trust {
    pub const TICKS: [u64; 2] = [4, 8];

    pub fn share(&self, target: i32) -> f64 {
        let known = self.known.iter().find(|known| known.target == target);
        known.map_or(0.5, |known| known.share)
    }

    pub fn clear(&mut self) {
        self.known.clear();
    }

    pub fn has_guessed(&self, target: i32, tick: u64) -> bool {
        let known = self.known.iter().find(|known| known.target == target);
        let last = known.and_then(|known| known.guesses.back());
        last.is_some_and(|last| last.tick == tick)
    }

    pub fn record(&mut self, target: i32, tick: u64, guesses: [Guess; 2]) {
        let index = self.known.iter().position(|known| known.target == target);
        let index = index.unwrap_or_else(|| {
            self.known.push(Known {
                target,
                share: 0.5,
                guesses: VecDeque::new(),
            });
            self.known.len() - 1
        });
        let known = &mut self.known[index].guesses;
        known.push_back(Guesses { tick, guesses });
        if known.len() > 10 {
            known.pop_front();
        }
    }

    pub fn update(&mut self, trails: &Trails, tick: u64) {
        self.known.retain(|known| trails.of(known.target).is_some());
        for known in &mut self.known {
            let trail = trails.of(known.target).filter(|trail| trail.is_fresh());
            let Some(trail) = trail else {
                continue;
            };
            let pos = trail.last().pos;
            for (ahead, off_by) in [(1, 0.78), (0, 0.42)] {
                let mut guesses = known.guesses.iter();
                let due = guesses.find(|guess| guess.tick + Self::TICKS[ahead] == tick);
                if let Some(due) = due {
                    known.share = weigh(known.share, due.guesses[ahead], pos, off_by);
                }
            }
        }
    }
}

/// @agent claude-opus-5-6
fn weigh(share: f64, guess: Guess, pos: DVec3, off_by: f64) -> f64 {
    let fit = |guessed: DVec3| {
        let off = (guessed - pos).with_y(0.0);
        -0.5 * off.length_squared() / (off_by * off_by)
    };
    let fits = [fit(guess.own), fit(guess.host)];
    let best = fits[0].max(fits[1]);
    let weight = |share: f64, fit: f64| (0.86 * share + 0.07) * (0.28 + 0.72 * (fit - best).exp());
    let (own, host) = (weight(share, fits[0]), weight(1.0 - share, fits[1]));
    (own / (own + host)).clamp(0.18, 0.82)
}
