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

use std::sync::Arc;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq, PartialOrd, Ord, Hash)]
pub struct Item(pub u16);

impl Item {
    pub const AIR: Self = Self(0);
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq, Eq, PartialOrd, Ord, Hash)]
pub enum Enchantment {
    Efficiency,
    FireAspect,
    Fortune,
    Knockback,
    Protection,
    Sharpness,
    SilkTouch,
}

/// @agent claude-opus-5-6
#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct ItemStack {
    pub item: Item,
    pub count: u32,
    pub damage: u32,
    pub enchantments: Option<Arc<[(Enchantment, u8)]>>,
}

impl ItemStack {
    pub fn new(item: Item, count: u32) -> Self {
        Self {
            item,
            count,
            ..Self::default()
        }
    }

    pub fn is_empty(&self) -> bool {
        self.count == 0 || self.item == Item::AIR
    }

    pub fn is_same(&self, other: &Self) -> bool {
        (self.item, self.damage, &self.enchantments)
            == (other.item, other.damage, &other.enchantments)
    }

    pub fn enchantment(&self, enchantment: Enchantment) -> u8 {
        let all = self.enchantments.iter().flat_map(|all| all.iter());
        let mut levels = all.filter(|(kind, _)| *kind == enchantment);
        levels.next().map_or(0, |(_, level)| *level)
    }
}
