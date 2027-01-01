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

use azalea::block::BlockState;
use azalea::registry::builtin::BlockKind;
use minecraft_agent::skills::{Palette, StateText};
use std::sync::LazyLock;

/// @agent claude-opus-5-6
pub fn palette() -> &'static Palette {
    static PALETTE: LazyLock<Palette> = LazyLock::new(|| {
        let states = (0..=u32::from(BlockState::MAX_ID))
            .filter_map(|id| BlockState::try_from(id).ok())
            .map(|state| {
                let block = state.to_trait();
                let mut values: Vec<(&str, &str)> = block.property_map().into_iter().collect();
                values.sort_unstable();
                StateText::new(block.id(), &values)
            });
        let kinds = (0..=BlockKind::MAX_ID).filter_map(BlockKind::from_u32);
        let defaults = kinds.map(|kind| BlockState::from(kind).id());
        Palette::new(states.collect()).with_defaults(defaults)
    });
    &PALETTE
}
