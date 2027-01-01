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

use super::campaign::Campaign;
use super::defence::{Fill, is_cover, is_solid};
use crate::math::Direction;
use crate::skills::shop::{Catalogue, Currency, Offer, Wish, count};
use crate::tick::{next_tick, within};

impl Campaign<'_> {
    fn catalogue(&self) -> Catalogue {
        Catalogue {
            tiers: self.plan(|plan| plan.tiers.clone()),
            ..self.mode.catalogue.clone()
        }
    }

    pub fn affords(&self, offer: &Offer) -> bool {
        self.agent
            .read(|body| offer.is_affordable(body.inventory(), body.catalog()))
    }

    pub fn is_met(&self, wish: &Wish) -> bool {
        self.agent
            .read(|body| wish.is_met(body.inventory(), body.catalog()))
    }

    pub fn coins(&self, currency: Currency) -> u32 {
        let coin: &str = currency.into();
        self.agent
            .read(|body| count(body.inventory(), body.catalog(), |name| name == coin))
    }

    pub fn wool(&self) -> u32 {
        self.agent.read(|body| {
            count(body.inventory(), body.catalog(), |name| {
                name.ends_with("_wool")
            })
        })
    }

    pub fn next_wish(&self) -> Option<Wish> {
        let seconds = self.game.round().seconds();
        let can_gather = |currency| self.own_generator(currency).is_some();
        self.agent.read(|body| {
            let (inventory, catalog) = (body.inventory(), body.catalog());
            let catalogue = &self.mode.catalogue;
            self.wishes
                .next(catalogue, inventory, catalog, seconds, can_gather)
        })
    }

    pub fn next_upgrade(&self, needs_money: bool) -> Option<Offer> {
        let catalogue = self.catalogue();
        let has_generator = self.own_generator(Currency::Iron).is_some();
        let is_allowed =
            |offer: &Offer| catalogue.is_next(offer) && (!needs_money || self.affords(offer));
        let offer = self.wishes.upgrade(&catalogue, has_generator, is_allowed);
        offer.cloned()
    }

    fn keeper(&self, is_upgrade: bool) -> Option<i32> {
        let spawn = self.spawn();
        let name = match is_upgrade {
            true => &self.mode.upgrader,
            false => &self.mode.shopkeeper,
        };
        self.agent.read(|body| {
            let keepers = body.entities().iter().filter(|entity| {
                let is_keeper = body.catalog().entity_name(entity.kind) == name;
                is_keeper && entity.distance_to(spawn) < 24.0
            });
            let nearest = keepers
                .min_by(|one, other| one.distance_to(spawn).total_cmp(&other.distance_to(spawn)));
            nearest.map(|entity| entity.id)
        })
    }

    async fn buy(&self, offer: &Offer) {
        let now = self.agent.ticks();
        if now < self.memory().shop_at {
            self.gather(offer.currency).await;
            return;
        }
        if !self.is_on_island() {
            self.go_home().await;
            return;
        }
        self.game.phase("Buying");
        let is_bought = match self.keeper(offer.is_upgrade) {
            Some(keeper) => self.agent.buy(offer, &keeper).await.is_ok(),
            None => false,
        };
        if is_bought {
            self.memory().refusals = 0;
            if offer.is_upgrade {
                self.plan(|plan| *plan.tiers.entry(offer.name.clone()).or_default() += 1);
            }
            return;
        }
        let mut memory = self.memory();
        memory.refusals += 1;
        let pause = if memory.refusals.is_multiple_of(3) {
            1200
        } else {
            100
        };
        memory.shop_at = self.agent.ticks() + pause;
    }

    async fn obtain(&self, offer: &Offer) {
        if self.affords(offer) {
            self.buy(offer).await;
        } else {
            self.gather(offer.currency).await;
        }
    }

    pub async fn obtain_blocks(&self, fill: Fill) -> bool {
        let offer = self.mode.catalogue.cheapest(|name| fill.is(name));
        let Some(offer) = offer else {
            return false;
        };
        self.obtain(offer).await;
        true
    }

    pub fn can_buy_wool(&self) -> bool {
        self.mode
            .catalogue
            .cheapest(|name| Fill::Wool.is(name))
            .is_some()
    }

    pub async fn obtain_wool(&self, amount: u32) -> bool {
        self.wool() < amount && self.obtain_blocks(Fill::Wool).await
    }

    pub async fn restock(&self) {
        let stocking = async {
            while self.is_on_island() && self.obtain_wool(32).await {
                next_tick().await;
            }
        };
        within(400, stocking).await;
        self.memory().needs_wool = false;
    }

    pub async fn gear_up(&self) {
        while let Some(wish) = self.next_wish() {
            let Some(offer) = wish.offer(&self.mode.catalogue) else {
                return;
            };
            self.obtain(offer).await;
            next_tick().await;
        }
    }

    pub async fn upgrade(&self) {
        while let Some(offer) = self.next_upgrade(true) {
            self.buy(&offer).await;
            next_tick().await;
        }
    }

    pub async fn kit_up(&self, target: usize) -> bool {
        if self.obtain_wool(self.wool_for(target)).await {
            return true;
        }
        let is_late = self.game.round().seconds() > 90;
        let needed = [
            (self.is_covered(target), Wish::PICKAXE),
            (is_late, Wish::STONE_SWORD),
            (is_late, Wish::CHAIN_ARMOR),
            (false, Wish::STONE_SWORD),
            (false, Wish::CHAIN_ARMOR),
            (false, Wish::SHEARS),
        ];
        for (is_needed, wish) in needed {
            let Some(offer) = wish.offer(&self.mode.catalogue) else {
                continue;
            };
            if !self.is_met(&wish) && (is_needed || self.affords(offer)) {
                self.obtain(offer).await;
                return true;
            }
        }
        false
    }

    pub fn is_covered(&self, target: usize) -> bool {
        let (terrain, catalog) = (self.agent.terrain(), self.agent.catalog());
        let region = terrain.region();
        self.bed_of(target).is_some_and(|bed| {
            let mut sides = Direction::ALL.iter().map(|side| bed + side.step());
            sides.any(|pos| is_solid(region, pos) && is_cover(region, &catalog, pos))
        })
    }
}
