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

use super::{AimControl, Clearance, Launcher};
use crate::item::{Item, ItemKind, MAIN};
use crate::skills::{Agent, Hand, Obstacle};
use crate::tick::{next_tick, wait_ticks};

/// @agent claude-opus-5-6
struct Draw<'a> {
    agent: &'a Agent,
    is_over: bool,
}

impl Drop for Draw<'_> {
    fn drop(&mut self) {
        if !self.is_over {
            self.agent.act(|body| {
                let held = body.inventory().selected;
                body.select((held + 1) % 9);
                body.select(held);
            });
        }
    }
}

impl Agent {
    fn launcher(&self) -> Option<(Launcher, Item)> {
        self.read(|body| {
            let inventory = body.inventory();
            let kind = |slot: usize| body.catalog().kind(inventory.get(slot).item);
            let has_arrows = MAIN.clone().any(|slot| kind(slot) == ItemKind::Arrow);
            let known = MAIN.clone().filter_map(|slot| {
                let launcher = Launcher::of(kind(slot))?;
                let is_ready = launcher == Launcher::Trident || has_arrows;
                is_ready.then_some((launcher, inventory.get(slot).item))
            });
            known.min_by_key(|(launcher, _)| launcher.draw_ticks().abs_diff(20))
        })
    }

    pub async fn shoot_at(&self, target: i32) -> Result<(), Obstacle> {
        let (launcher, item) = self
            .launcher()
            .ok_or_else(|| Obstacle::Missing("bow".into()))?;
        if !self.hold(&[item]) {
            return Err(Obstacle::Missing("bow".into()));
        }
        wait_ticks(2).await;
        self.act(|body| body.use_item(Hand::Main));
        let mut draw = Draw {
            agent: self,
            is_over: false,
        };
        let mut aim_control = AimControl::default();
        let mut is_drawn = false;
        for drawn in 1.. {
            next_tick().await;
            let (terrain, overdrawn) = (self.terrain(), drawn - launcher.draw_ticks().min(drawn));
            let region = terrain.region();
            self.read(|body| aim_control.tick(body, region));
            if !self.is_alive() {
                return Err(Obstacle::Died);
            }
            let shot =
                self.read(|body| launcher.shot(body.catalog().shoot_speeds(), drawn.clamp(8, 20)));
            let aim = shot.and_then(|shot| {
                self.read(|body| aim_control.aim_at(body, region, target, shot, Clearance::Any))
            });
            let is_there = self.entity(target).is_some();
            let (Some(shot), true) = (shot, is_there && overdrawn < 100) else {
                return Err(Obstacle::Escaped);
            };
            if let Some(aim) = aim {
                self.press(aim.rotation.still());
            }
            if drawn == launcher.draw_ticks() {
                is_drawn = true;
                if launcher == Launcher::Crossbow {
                    self.act(|body| body.release_item());
                }
            }
            let is_sure = is_drawn
                && overdrawn > 2
                && self
                    .read(|body| aim_control.should_shoot(body, region, target, shot, overdrawn));
            if is_sure {
                self.act(|body| launcher.fire(body));
                draw.is_over = true;
                return Ok(());
            }
        }
        Err(Obstacle::Escaped)
    }
}
