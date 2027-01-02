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

use super::{Archer, Clearance, Launcher};
use crate::item::{Charge, ItemKind};
use crate::skills::{Agent, Hand, Obstacle};
use crate::tick::{next_tick, wait_ticks};

/// @agent claude-opus-5-6
struct Draw<'a> {
    agent: &'a Agent,
    is_over: bool,
}

/// @agent claude-opus-5-6
struct Armed {
    launcher: Launcher,
    slot: usize,
    charge: Option<Charge>,
    draw_ticks: u32,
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
    fn launcher(&self) -> Option<Armed> {
        self.read(|body| {
            let (inventory, catalog) = (body.inventory(), body.catalog());
            let mut carried = inventory.carried();
            let has_arrows = carried.any(|(_, stack)| catalog.kind(stack) == ItemKind::Arrow);
            let known = inventory.carried().filter_map(|(slot, stack)| {
                let launcher = Launcher::of(stack, catalog)?;
                let components = catalog.components(stack);
                let charge = components.charge;
                let is_ready = launcher == Launcher::Trident || has_arrows || charge.is_some();
                is_ready.then_some(Armed {
                    launcher,
                    slot,
                    charge,
                    draw_ticks: match charge {
                        Some(_) => 0,
                        None => launcher.draw_ticks(components.charge_ticks),
                    },
                })
            });
            known.min_by_key(|armed| (armed.launcher, armed.draw_ticks))
        })
    }

    pub async fn shoot_at(&self, target: i32) -> Result<(), Obstacle> {
        let missing = || Obstacle::Missing("bow".into());
        let armed = self.launcher().ok_or_else(missing)?;
        let (launcher, draw_ticks) = (armed.launcher, armed.draw_ticks);
        if !self.hold_slot(armed.slot) {
            return Err(missing());
        }
        wait_ticks(2).await;
        if draw_ticks > 0 {
            self.act(|body| body.use_item(Hand::Main));
        }
        let mut draw = Draw {
            agent: self,
            is_over: false,
        };
        let mut archer = Archer::default();
        let mut is_drawn = draw_ticks == 0;
        for drawn in 1.. {
            next_tick().await;
            let (terrain, overdrawn) = (self.terrain(), drawn - draw_ticks.min(drawn));
            let region = terrain.region();
            self.read(|body| archer.tick(body, region));
            if !self.is_alive() {
                return Err(Obstacle::Died);
            }
            let shot = launcher.shot(drawn.clamp(8, 20), armed.charge);
            let aim = shot.and_then(|shot| {
                self.read(|body| archer.aim_at(body, region, target, shot, Clearance::Any))
            });
            let is_there = self.entity(target).is_some();
            let (Some(shot), true) = (shot, is_there && overdrawn < 100) else {
                return Err(Obstacle::Escaped);
            };
            if let Some(aim) = aim {
                self.press(aim.rotation.still());
            }
            if drawn == draw_ticks {
                is_drawn = true;
                if launcher == Launcher::Crossbow {
                    self.act(|body| body.release_item());
                }
            }
            let is_sure = is_drawn
                && overdrawn > 2
                && self.read(|body| archer.should_shoot(body, region, target, shot, overdrawn));
            if is_sure {
                self.act(|body| launcher.fire(body));
                draw.is_over = true;
                return Ok(());
            }
        }
        Err(Obstacle::Escaped)
    }
}
