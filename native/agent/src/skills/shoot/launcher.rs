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

use crate::item::ItemKind;
use crate::simulation::{ShootSpeeds, Shot};
use crate::skills::{Body, Hand};
use strum::{Display, VariantArray};

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq, Display, VariantArray)]
#[strum(serialize_all = "lowercase")]
pub enum Launcher {
    #[default]
    Bow,
    Crossbow,
    Trident,
}

impl Launcher {
    pub fn of(kind: ItemKind) -> Option<Self> {
        match kind {
            ItemKind::Bow => Some(Self::Bow),
            ItemKind::Crossbow => Some(Self::Crossbow),
            ItemKind::Trident => Some(Self::Trident),
            _ => None,
        }
    }

    pub fn kind(self) -> ItemKind {
        match self {
            Self::Bow => ItemKind::Bow,
            Self::Crossbow => ItemKind::Crossbow,
            Self::Trident => ItemKind::Trident,
        }
    }

    pub fn draw_ticks(self) -> u32 {
        match self {
            Self::Bow => 20,
            Self::Crossbow => 27,
            Self::Trident => 11,
        }
    }

    pub fn shot(self, speeds: &ShootSpeeds, drawn: u32) -> Option<Shot> {
        match self {
            Self::Bow => speeds.bow(drawn),
            Self::Crossbow => Some(Shot::CROSSBOW),
            Self::Trident => speeds.trident(),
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
