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
use crate::math::DVec3;
use crate::skills::games::way::across;
use crate::skills::shop::Currency;
use crate::tick::{next_tick, wait_ticks, within};

impl Campaign<'_> {
    pub async fn gather_up(&self) {
        loop {
            let wish = self.next_wish();
            let offer = wish.and_then(|wish| wish.offer(&self.mode.catalogue));
            let currency = offer.map_or(Currency::Iron, |offer| offer.currency);
            self.gather(currency).await;
            next_tick().await;
        }
    }

    pub async fn gather(&self, currency: Currency) {
        if !self.is_on_island() {
            self.go_home().await;
            return;
        }
        let iron = self.own_generator(Currency::Iron);
        let gold = self.own_generator(Currency::Gold);
        let own = if currency == Currency::Gold {
            gold.or(iron)
        } else {
            iron
        };
        let Some(mut at) = own else {
            self.game.phase("Looking for the generator");
            let aside = self.game.random(|random| random.f64() * 6.0 - 3.0);
            self.game.go(self.spawn() + DVec3::X * aside, 1.0).await;
            wait_ticks(20).await;
            return;
        };
        if let (Some(iron), Some(gold)) = (iron, gold)
            && across(iron - gold) < 3.5
        {
            at = (iron + gold) / 2.0;
        }
        self.game.phase("Collecting");
        let aside = self
            .game
            .random(|random| [(); 2].map(|()| f64::from(random.i32(-1..=1))));
        self.game
            .go(at + DVec3::new(aside[0], 0.0, aside[1]), 0.6)
            .await;
        self.game.look_out();
        wait_ticks(self.game.random(|random| random.u32(20..80))).await;
    }

    pub fn has_enough(&self, currency: Currency) -> bool {
        if currency == Currency::Emerald {
            return self.coins(currency) >= 6;
        }
        let wanted = self.next_upgrade(false);
        wanted.is_none_or(|offer| self.coins(currency) >= offer.price)
    }

    fn rest(&self, currency: Currency, ticks: u64) {
        let until = self.agent.ticks() + ticks;
        self.memory().ore_at.insert(currency.into(), until);
    }

    pub async fn ore(&self, currency: Currency) {
        while !self.has_enough(currency) {
            if self.wool() < 12 && self.is_on_island() && self.obtain_wool(16).await {
                continue;
            }
            let Some(at) = self.neutral_generator(currency) else {
                return;
            };
            self.game.phase("Getting ore");
            if !self.game.go(at, 1.0).await {
                self.rest(currency, 1200);
                if self.agent.read(|body| body.placeable_blocks()) == 0 {
                    self.go_home().await;
                }
                return;
            }
            let held = self.coins(currency);
            let patience = (300.0 * (0.5 + self.traits.patience)) as u32;
            self.game.phase("Waiting for ore");
            let waiting = async {
                while self.coins(currency) == held {
                    self.game.look_out();
                    next_tick().await;
                }
            };
            if within(patience, waiting).await.is_none() {
                self.rest(currency, 900);
                return;
            }
            next_tick().await;
        }
    }
}
