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

use rustc_hash::FxHashMap;
use std::ops::Range;

/// @agent claude-opus-5-6
#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct StateText {
    pub name: Box<str>,
    pub values: Vec<(Box<str>, Box<str>)>,
}

/// @agent claude-opus-5-6
#[derive(Clone, Debug, Default)]
pub struct Palette {
    states: Vec<StateText>,
    blocks: FxHashMap<Box<str>, Range<u16>>,
    defaults: FxHashMap<Box<str>, u16>,
}

impl StateText {
    pub fn new(name: &str, values: &[(&str, &str)]) -> Self {
        let values = values
            .iter()
            .map(|(key, value)| ((*key).into(), (*value).into()));
        Self {
            name: name.into(),
            values: values.collect(),
        }
    }

    pub fn get(&self, key: &str) -> Option<&str> {
        let mut values = self.values.iter();
        values.find_map(|(name, value)| (**name == *key).then_some(&**value))
    }
}

impl Palette {
    pub fn new(states: Vec<StateText>) -> Self {
        let mut blocks: FxHashMap<Box<str>, Range<u16>> = FxHashMap::default();
        for (id, state) in (0..).zip(&states) {
            let ids = blocks.entry(state.name.clone()).or_insert(id..id);
            ids.end = id + 1;
        }
        Self {
            states,
            blocks,
            defaults: FxHashMap::default(),
        }
    }

    pub fn with_defaults(self, ids: impl IntoIterator<Item = u16>) -> Self {
        let named = ids
            .into_iter()
            .filter_map(|id| Some((self.get(id)?.name.clone(), id)));
        Self {
            defaults: named.collect(),
            ..self
        }
    }

    pub fn get(&self, state: u16) -> Option<&StateText> {
        self.states.get(usize::from(state))
    }

    pub fn states_of(&self, name: &str) -> Range<u16> {
        self.blocks.get(name).cloned().unwrap_or_default()
    }

    pub fn find(&self, text: &StateText) -> Option<u16> {
        let default = self.defaults.get(&text.name).and_then(|id| self.get(*id));
        self.states_of(&text.name).max_by_key(|id| {
            let state = &self.states[usize::from(*id)];
            let count = |text: &StateText| {
                let values = text.values.iter();
                values
                    .filter(|(key, value)| state.get(key) == Some(value))
                    .count()
            };
            (count(text), default.map_or(0, count), u16::MAX - id)
        })
    }
}
