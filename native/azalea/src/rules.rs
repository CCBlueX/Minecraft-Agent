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

use crate::blocks::registry;
use azalea::block::BlockState;
use azalea::registry::builtin::BlockKind;
use minecraft_agent::pathfinder::terrain::{self, Area, BlockRule, Host, Link};
use minecraft_agent::world::Registry;
use std::sync::{Arc, LazyLock};

/// @agent claude-opus-5-6
pub trait Rules {
    fn block(&self, state: BlockState) -> BlockRule {
        let _ = state;
        BlockRule::default()
    }

    fn areas(&self) -> Vec<Area> {
        Vec::new()
    }

    fn links(&self) -> Vec<Link> {
        Vec::new()
    }
}

/// @agent claude-opus-5-6
#[derive(Clone, Debug, Default)]
pub struct RuleTable {
    pub any_block: BlockRule,
    pub blocks: Vec<(BlockKind, BlockRule)>,
    pub areas: Vec<Area>,
    pub links: Vec<Link>,
}

impl Rules for RuleTable {
    fn block(&self, state: BlockState) -> BlockRule {
        let kind = state.as_block_kind();
        let found = self.blocks.iter().find(|(block, _)| *block == kind);
        found.map_or(self.any_block, |(_, rule)| *rule)
    }

    fn areas(&self) -> Vec<Area> {
        self.areas.clone()
    }

    fn links(&self) -> Vec<Link> {
        self.links.clone()
    }
}

/// @agent claude-opus-5-6
struct Server<'a, T>(&'a T);

impl<T: Rules> Host for Server<'_, T> {
    fn rule(&self, state: u16, _: &Registry) -> BlockRule {
        let state = BlockState::try_from(u32::from(state));
        state.map_or_else(|_| BlockRule::default(), |state| self.0.block(state))
    }

    fn areas(&self) -> Vec<Area> {
        self.0.areas()
    }

    fn links(&self) -> Vec<Link> {
        self.0.links()
    }
}

/// @agent claude-opus-5-6
#[derive(Clone, Debug)]
pub struct SharedRules(pub(crate) Arc<terrain::Rules>);

impl SharedRules {
    pub fn new(rules: &impl Rules) -> Self {
        Self(Arc::new(terrain::Rules::new(registry(), &Server(rules))))
    }
}

impl Default for SharedRules {
    fn default() -> Self {
        static VANILLA: LazyLock<Arc<terrain::Rules>> =
            LazyLock::new(|| Arc::new(terrain::Rules::vanilla(registry())));
        Self(Arc::clone(&VANILLA))
    }
}
