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

use super::catalogue::{Offer, count};
use crate::item::{Click, MenuKind};
use crate::skills::{Agent, Obstacle};
use crate::tick::{next_tick, requires, tick_within, within};
use std::sync::Arc;

/// @agent claude-opus-5-6
pub trait Counter: Sync {
    fn buy(&self, agent: &Agent, offer: &Offer) -> impl Future<Output = ()> + Send;
}

/// @agent claude-opus-5-6
impl Counter for i32 {
    async fn buy(&self, agent: &Agent, offer: &Offer) {
        let Some(item) = agent.catalog().item(&offer.name) else {
            return;
        };
        let shown = || {
            agent.read(|body| {
                let menu = body.menu();
                let mut own = menu.own_slots();
                let found = own.find(|slot| menu.slots[*slot].item == item);
                found.filter(|_| menu.kind == MenuKind::Container)
            })
        };
        while shown().is_none() {
            if !agent.interact_with(*self).await {
                return;
            }
            tick_within(20, || shown().is_some()).await;
        }
        if let Some(slot) = shown() {
            agent.act(|body| body.click(Click::Left(slot)));
        }
    }
}

/// @agent claude-opus-5-6
struct Visit<'a>(&'a Agent);

impl Drop for Visit<'_> {
    fn drop(&mut self) {
        self.0.close_menu();
    }
}

impl Agent {
    pub async fn buy(&self, offer: &Offer, counter: &impl Counter) -> Result<(), Obstacle> {
        let holds = |name: &str| {
            self.read(|body| count(body.inventory(), body.catalog(), |other| other == name))
        };
        let coin: &str = offer.currency.into();
        let (coins, before) = (holds(coin), holds(&offer.name));
        if coins < offer.price {
            return Err(Obstacle::Missing(coin.into()));
        }
        let _visit = Visit(self);
        let is_bought = || {
            let has_paid = holds(coin) + offer.price <= coins;
            has_paid && (offer.is_upgrade || holds(&offer.name) > before)
        };
        let buying = within(600, requires(|| !is_bought(), counter.buy(self, offer)));
        let buying = requires(|| self.is_alive(), buying).await;
        if buying.is_none() {
            return Err(Obstacle::Died);
        }
        if is_bought() || tick_within(10, is_bought).await {
            return Ok(());
        }
        Err(Obstacle::Refused(Arc::from(&*offer.name)))
    }

    async fn interact_with(&self, entity: i32) -> bool {
        let reached = within(400, async {
            loop {
                let Some(target) = self.entity(entity) else {
                    return false;
                };
                let eye = self.eye();
                let nearest = eye.clamp(target.bounds.min, target.bounds.max);
                if eye.distance(nearest) < 2.8 {
                    self.stop_walking();
                    self.look_at(nearest);
                    next_tick().await;
                    self.act(|body| body.interact(entity, nearest));
                    return true;
                }
                if !self.walk_near(target.pos, 1.8).await {
                    return false;
                }
                next_tick().await;
            }
        });
        reached.await == Some(true)
    }
}
