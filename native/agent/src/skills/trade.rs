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

use super::{Agent, Obstacle};
use crate::item::{Click, ItemStack, MAIN, MenuKind, Offer};
use crate::pathfinder::route::{Goal, Near};
use crate::tick::{next_tick, tick_within, wait_ticks, within};
use std::sync::Arc;

const RANGE: f64 = 24.0;
const TRADERS: [&str; 2] = ["villager", "wandering_trader"];

impl Agent {
    pub(super) fn unmet_trader(&self) -> Option<i32> {
        let pos = self.player().pos;
        let ids: Vec<i32> = self.read(|body| {
            let all = body.entities().iter().filter(|entity| {
                let is_trader = TRADERS.contains(&body.catalog().entity_name(entity.kind));
                let is_adult = entity.living.as_ref().is_some_and(|living| !living.is_baby);
                is_trader && is_adult && entity.distance_to(pos) < RANGE
            });
            all.map(|entity| entity.id).collect()
        });
        ids.into_iter()
            .find(|id| !self.sources(|sources| sources.knows_trader(*id)))
    }

    pub async fn offers_of(&self, trader: i32) -> Vec<Offer> {
        let is_open = within(400, self.open_trader(trader)).await == Some(true);
        let offers = self.read(|body| body.offers().to_vec());
        let offers = if is_open { offers } else { Vec::new() };
        self.stop_walking();
        self.close_menu();
        self.sources(|sources| sources.see_offers(trader, offers.clone()));
        offers
    }

    async fn open_trader(&self, trader: i32) -> bool {
        let mut failures = 0;
        let is_shown = || {
            let is_open = |kind| kind == MenuKind::Merchant;
            self.read(|body| is_open(body.menu().kind) && !body.offers().is_empty())
        };
        self.close_menu();
        while failures < 3 {
            let Some(target) = self.entity(trader) else {
                return false;
            };
            let eye = self.eye();
            let nearest = eye.clamp(target.bounds.min, target.bounds.max);
            let reach = self.read(|body| body.entity_reach());
            if eye.distance(nearest) < reach - 0.2 {
                self.stop_walking();
                self.look_at(nearest);
                next_tick().await;
                self.act(|body| body.interact(trader, nearest));
                if tick_within(20, is_shown).await {
                    return true;
                }
                failures += 1;
                continue;
            }
            let near = Near {
                center: target.pos,
                radius: (reach - 1.2).max(1.0),
            };
            if near.is_goal(self.feet()) {
                return false;
            }
            let walk = self.start_walk(Arc::new(near), None);
            tick_within(20, || self.ending_of(walk).is_some()).await;
        }
        false
    }

    pub async fn trade(&self, trader: i32, index: usize, times: u32) -> Result<(), Obstacle> {
        let is_open = within(400, self.open_trader(trader)).await == Some(true);
        self.stop_walking();
        let offer = self.read(|body| body.offers().get(index).cloned());
        let Some(offer) = offer.filter(|_| is_open) else {
            self.close_menu();
            self.sources(|sources| sources.see_offers(trader, Vec::new()));
            return Err(Obstacle::Refused("trade".into()));
        };
        let result = [offer.result.item];
        let wanted = self.count(&result) + offer.result.count * times;
        self.act(|body| body.select_offer(index));
        let mut is_ready = true;
        while is_ready && !self.has(&result, wanted) {
            let is_shown = || {
                let result = |slot: &ItemStack| slot.item == offer.result.item;
                self.read(|body| body.menu().slots.get(2).is_some_and(result))
            };
            is_ready = tick_within(20, is_shown).await;
            let before = self.count(&result);
            is_ready &= self.take_result(&offer);
            is_ready &= tick_within(10, || self.count(&result) > before).await;
            wait_ticks(2).await;
        }
        let offers = self.read(|body| body.offers().to_vec());
        self.sources(|sources| sources.see_offers(trader, offers));
        self.close_menu();
        wait_ticks(5).await;
        match self.has(&result, wanted) {
            true => Ok(()),
            false => {
                let name = self.catalog().name(offer.result.item).into();
                Err(Obstacle::Refused(name))
            }
        }
    }

    fn take_result(&self, offer: &Offer) -> bool {
        self.act(|body| {
            let inventory = body.inventory();
            let max = body.catalog().facts(offer.result.item);
            let max = max.map_or(1, |facts| facts.max_stack);
            let fits = |slot: &usize| {
                let stack = inventory.get(*slot);
                let is_same = stack.item == offer.result.item;
                is_same && stack.count + offer.result.count <= max
            };
            let empty = || {
                MAIN.into_iter()
                    .find(|slot| inventory.get(*slot).is_empty())
            };
            let Some(slot) = MAIN.into_iter().find(fits).or_else(empty) else {
                return false;
            };
            let slot = body.menu().slot_of(slot);
            body.click(Click::Left(2));
            body.click(Click::Left(slot));
            true
        })
    }
}
