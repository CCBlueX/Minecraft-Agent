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

use super::Fight;
use crate::skills::void_rescue::VoidRescue;
use crate::skills::{Agent, Obstacle, SkillLevel};
use crate::tick::next_tick;

/// @agent claude-opus-5-6
struct Bout<'a> {
    agent: &'a Agent,
    target: i32,
}

impl Drop for Bout<'_> {
    fn drop(&mut self) {
        self.agent.tasks(|tasks| {
            if let Some(fight) = tasks.get_mut::<Fight>() {
                fight.leave(self.target);
            }
        });
    }
}

impl Agent {
    pub fn defend(&self) {
        self.with_fight(|_| ());
    }

    pub fn with_fight<T>(&self, change: impl FnOnce(&mut Fight) -> T) -> T {
        let seed = self.read(|body| body.id() as u64);
        self.tasks(|tasks| {
            if tasks.position::<VoidRescue>().is_none() {
                tasks.insert(0, VoidRescue::default());
            }
            if tasks.position::<Fight>().is_none() {
                tasks.push(Fight::new(SkillLevel::NORMAL, seed));
            }
            let fight = tasks.get_mut::<Fight>();
            change(fight.expect("the fight is one of the tasks"))
        })
    }

    pub async fn fight(&self, target: i32) -> Result<(), Obstacle> {
        self.with_fight(|fight| fight.attack(target));
        let _bout = Bout {
            agent: self,
            target,
        };
        loop {
            next_tick().await;
            if !self.is_alive() {
                return Err(Obstacle::Died);
            }
            if let Some(is_won) = self.with_fight(|fight| fight.has_won(target)) {
                return is_won.then_some(()).ok_or(Obstacle::Escaped);
            }
        }
    }
}
