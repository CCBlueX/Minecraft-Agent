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

use super::Game;
use super::way::across;
use crate::math::DVec3;
use crate::navigation::{Ending, Options};
use crate::pathfinder::route::{Goal, Near};
use crate::tick::{next_tick, requires};

impl Game {
    /// @agent claude-opus-5-6
    fn bridging(&self) -> Options {
        let agent = self.agent();
        Options {
            can_place: true,
            place_pause: agent.with_fight(|fight| fight.skill_level.place_pause),
            ..agent.options()
        }
    }

    /// @agent claude-opus-5-6
    pub(crate) async fn go(&self, to: DVec3, radius: f64) -> bool {
        let agent = self.agent();
        let near = Near { center: to, radius };
        self.draw_blocks(16);
        for _ in 0..3 {
            if near.is_goal(agent.feet()) {
                return true;
            }
            let (mut best, mut since) = (f64::INFINITY, 0);
            let gets_closer = || {
                let distance = agent.player().pos.distance(to);
                since += 1;
                if distance < best - 1.0 {
                    (best, since) = (distance, 0);
                }
                since <= 200
            };
            let walk = agent.walk_with(near, self.bridging());
            match requires(gets_closer, walk).await {
                Some(Ending::Arrived) => return true,
                Some(Ending::Stuck) => {}
                _ => return false,
            }
        }
        false
    }

    /// @agent claude-opus-5-6
    pub(crate) async fn stay(&self, pos: DVec3, radius: f64) -> bool {
        loop {
            if !self.go(pos, radius).await {
                return false;
            }
            self.look_out();
            next_tick().await;
        }
    }

    /// @agent claude-opus-5-6
    pub(crate) fn look_out(&self) {
        match self.opponents().first() {
            Some(foe) => self.agent().look_at(foe.pos + DVec3::Y * 1.6),
            None => self.agent().stand(),
        }
    }

    /// @agent claude-opus-5-6
    pub(crate) async fn follow(&self, id: i32, radius: f64) -> bool {
        let agent = self.agent();
        while let Some(target) = agent.entity(id) {
            let pos = target.pos;
            let is_kept = || {
                let own = agent.player().pos;
                let target = agent.entity(id);
                target.is_some_and(|target| {
                    let slack = if across(own - pos) > 10.0 { 4.0 } else { 1.0 };
                    target.pos.distance(pos) <= slack
                })
            };
            match requires(is_kept, self.go(pos, radius)).await {
                Some(false) => return false,
                Some(true) => self.look_out(),
                None => {}
            }
            next_tick().await;
        }
        true
    }
}
