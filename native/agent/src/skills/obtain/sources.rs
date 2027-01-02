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

use crate::item::{Item, Offer};
use crate::math::BlockPos;
use rustc_hash::FxHashMap;

/// @agent claude-opus-5-6
#[derive(Clone, Debug, Default)]
pub struct Sources {
    chests: FxHashMap<BlockPos, Option<Vec<(Item, u32)>>>,
    traders: FxHashMap<i32, Vec<Offer>>,
}

impl Sources {
    pub fn add_chest(&mut self, pos: BlockPos) {
        self.chests.entry(pos).or_default();
    }

    pub fn see_chest(&mut self, pos: BlockPos, items: Vec<(Item, u32)>) {
        self.chests.insert(pos, Some(items));
    }

    pub fn see_offers(&mut self, trader: i32, offers: Vec<Offer>) {
        self.traders.insert(trader, offers);
    }

    pub fn knows_trader(&self, trader: i32) -> bool {
        self.traders.contains_key(&trader)
    }

    pub fn unseen_chest(&self, feet: BlockPos) -> Option<BlockPos> {
        let chests = self.chests.iter().filter(|(_, items)| items.is_none());
        let nearest = chests.map(|(pos, _)| *pos);
        nearest.min_by_key(|pos| (pos.distance_squared(feet), pos.to_array()))
    }

    pub(super) fn stored(&self) -> impl Iterator<Item = (BlockPos, Item, u32)> {
        let chests = self.chests.iter();
        chests.flat_map(|(pos, items)| {
            let items = items.iter().flatten();
            items.map(|(item, count)| (*pos, *item, *count))
        })
    }

    pub fn store_of(&self, items: &[Item]) -> Option<(BlockPos, Item, u32)> {
        let stores = self.stored().filter(|(_, item, _)| items.contains(item));
        stores.max_by_key(|(pos, item, count)| (*count, *item, pos.to_array()))
    }

    pub fn count(&self, item: Item) -> u32 {
        let counts = self.stored().filter(|(_, other, _)| *other == item);
        counts.map(|(.., count)| count).sum()
    }

    pub fn offers_of(&self, items: &[Item]) -> Vec<(i32, usize, &Offer)> {
        let all = self.traders.iter().flat_map(|(trader, offers)| {
            let offers = offers.iter().enumerate();
            offers.map(|(index, offer)| (*trader, index, offer))
        });
        let fits = |offer: &Offer| items.contains(&offer.result.item) && offer.left > 0;
        let mut offers: Vec<_> = all.filter(|(.., offer)| fits(offer)).collect();
        offers.sort_by_key(|(trader, index, _)| (*trader, *index));
        offers
    }
}
