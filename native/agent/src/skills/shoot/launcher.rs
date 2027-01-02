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

use crate::item::{Catalog, Charge, ItemKind, ItemStack};
use crate::simulation::Shot;
use crate::skills::{Body, Hand};
use strum::{Display, VariantArray};

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq, PartialOrd, Ord, Display, VariantArray)]
#[strum(serialize_all = "lowercase")]
pub enum Launcher {
    #[default]
    Bow,
    Crossbow,
    Trident,
}

impl Launcher {
    pub fn of(stack: &ItemStack, catalog: &Catalog) -> Option<Self> {
        match catalog.kind(stack) {
            ItemKind::Bow => Some(Self::Bow),
            ItemKind::Crossbow => Some(Self::Crossbow),
            ItemKind::Trident if catalog.components(stack).can_throw => Some(Self::Trident),
            _ => None,
        }
    }

    pub fn draw_ticks(self, charge_ticks: u32) -> u32 {
        match self {
            Self::Bow => 20,
            Self::Crossbow => charge_ticks + 2,
            Self::Trident => 11,
        }
    }

    pub fn shot(self, drawn: u32, charge: Option<Charge>) -> Option<Shot> {
        match self {
            Self::Bow => Shot::bow(drawn),
            Self::Crossbow if charge == Some(Charge::Firework) => Some(Shot::FIREWORK),
            Self::Crossbow => Some(Shot::CROSSBOW),
            Self::Trident => Some(Shot::TRIDENT),
        }
    }

    pub fn fire(self, body: &mut dyn Body) {
        match self {
            Self::Crossbow => {
                body.use_item(Hand::Main);
            }
            _ => body.release_item(),
        }
    }
}
