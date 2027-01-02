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

use std::sync::LazyLock;

/// @agent claude-opus-5-6
#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct Profile {
    pub id: i32,
    pub name: String,
    pub team: Option<String>,
    pub latency_millis: u32,
    pub is_spectator: bool,
    pub is_invisible: bool,
}

/// @agent claude-opus-5-6
#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct Screen {
    pub title: String,
    pub subtitle: String,
    pub action_bar: String,
    pub sidebar: Vec<String>,
    pub chat: Vec<String>,
    pub players: Vec<Profile>,
}

impl Screen {
    pub(super) fn empty() -> &'static Self {
        static EMPTY: LazyLock<Screen> = LazyLock::new(Screen::default);
        &EMPTY
    }

    pub fn player(&self, id: i32) -> Option<&Profile> {
        self.players.iter().find(|player| player.id == id)
    }
}
