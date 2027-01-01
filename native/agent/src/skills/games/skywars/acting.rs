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

use super::campaign::{Campaign, Target};
use super::plan::{Activity, Plan};
use crate::item::ItemKind;
use crate::math::{DVec3, block_pos};
use crate::navigation::{Ending, Options};
use crate::pathfinder::route::{Goal, Near};
use crate::skills::Hand;
use crate::skills::games::way::across;
use crate::skills::shoot::Pearl;
use crate::tick::{next_tick, requires, tick_within, within};

impl Campaign<'_> {
    fn bridging(&self) -> Options {
        Options {
            can_place: true,
            ..self.agent.options()
        }
    }

    pub async fn act(&self, plan: &Plan) -> Option<Target> {
        let pos = plan.pos.unwrap_or(self.island);
        let place = Target::Block(block_pos(pos));
        let arrived = match plan.activity {
            Activity::Loot | Activity::Middle | Activity::Raid if !plan.chests.is_empty() => {
                self.loot(&plan.chests).await;
                return None;
            }
            Activity::Loot | Activity::Raid => return Some(place),
            Activity::Middle => self.stay(pos, 4.0).await,
            Activity::Doom => self.stay(pos, 6.0).await,
            Activity::Hunt if plan.needs_pearl => self.pearl_to(plan.target?).await,
            Activity::Hunt => self.follow(plan.target?, 1.8).await,
            Activity::Regroup => self.follow(plan.target?, 3.0).await,
            Activity::Pickup => self.fetch(plan.target?).await,
            Activity::Gather => self.dig(pos).await,
            Activity::Hold => self.hold_ground(true).await,
            Activity::Retreat => self.hold_ground(false).await,
        };
        (!arrived).then(|| plan.target.map_or(place, Target::Entity))
    }

    pub async fn go(&self, to: DVec3, radius: f64) -> bool {
        let near = Near { center: to, radius };
        for _ in 0..3 {
            if near.is_goal(self.agent.feet()) {
                return true;
            }
            let (mut best, mut since) = (f64::INFINITY, 0);
            let gets_closer = || {
                let distance = self.agent.player().pos.distance(to);
                since += 1;
                if distance < best - 1.0 {
                    (best, since) = (distance, 0);
                }
                since <= 200
            };
            let walk = self.agent.walk_with(near, self.bridging());
            match requires(gets_closer, walk).await {
                Some(Ending::Arrived) => return true,
                Some(Ending::Stuck) => {}
                _ => return false,
            }
        }
        false
    }

    async fn stay(&self, pos: DVec3, radius: f64) -> bool {
        loop {
            if !self.go(pos, radius).await {
                return false;
            }
            self.look_out();
            next_tick().await;
        }
    }

    pub fn look_out(&self) {
        let foes = self.game.opponents();
        match foes.first() {
            Some(foe) => self.agent.look_at(foe.pos + DVec3::Y * 1.6),
            None => self.agent.stand(),
        }
    }

    async fn follow(&self, id: i32, radius: f64) -> bool {
        while let Some(target) = self.agent.entity(id) {
            let pos = target.pos;
            let is_kept = || {
                let own = self.agent.player().pos;
                let target = self.agent.entity(id);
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

    async fn fetch(&self, id: i32) -> bool {
        let Some(drop) = self.agent.entity(id) else {
            return true;
        };
        let is_gone = || self.agent.entity(id).is_none();
        self.go(drop.pos, 0.9).await && tick_within(30, is_gone).await
    }

    async fn dig(&self, center: DVec3) -> bool {
        let pos = block_pos(center);
        let catalog = self.agent.catalog();
        let is_dug = within(200, self.agent.break_block(pos)).await == Some(true);
        if is_dug {
            self.memory().dug += 1;
            let drops = catalog.items(|name| {
                matches!(name, "dirt" | "sand" | "gravel") || name.ends_with("_wool")
            });
            within(40, self.agent.pick_up(&drops, 4.0)).await;
        }
        is_dug
    }

    async fn pearl_to(&self, id: i32) -> bool {
        let agent = self.agent;
        let thrown = within(40, async {
            loop {
                let Some(target) = agent.entity(id) else {
                    return false;
                };
                let terrain = agent.terrain();
                let (aim, pearl) = agent.read(|body| {
                    let pearl = Pearl::new(body, terrain.region());
                    let all = body.catalog().items(|name| name == "ender_pearl");
                    let is_ready = target.on_ground && body.cooldown(all[0]) == 0;
                    (pearl.to(target.pos).filter(|_| is_ready), all)
                });
                if let Some(aim) = aim.filter(|_| agent.hold(&pearl)) {
                    agent.press(aim.still());
                    next_tick().await;
                    let is_aimed = agent.read(|body| {
                        let pearl = Pearl::new(body, terrain.region());
                        let landing = pearl.landing(body.rotation(), target.pos.y);
                        let held = body.catalog().kind(body.inventory().held().item);
                        let is_there = landing.is_some_and(|at| Pearl::is_at(at, target.pos));
                        is_there && held == ItemKind::EnderPearl
                    });
                    if is_aimed && agent.act(|body| body.use_item(Hand::Main)) {
                        self.memory().pearl_at = agent.ticks() + 100;
                        return true;
                    }
                }
                next_tick().await;
            }
        });
        let is_thrown = thrown.await == Some(true);
        if is_thrown {
            let from = agent.player().pos;
            tick_within(60, || agent.player().pos.distance(from) > 4.0).await;
        }
        is_thrown
    }
}
