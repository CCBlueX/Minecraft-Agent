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

use super::Outcome;
use crate::skills::SkillLevel;
use rustc_hash::FxHashMap;

/// @agent claude-opus-5-6
#[derive(Clone, Debug, Default)]
pub struct Ratings(FxHashMap<(String, String), usize>);

impl Ratings {
    const LEVELS: [SkillLevel; 4] = [
        SkillLevel::BEGINNER,
        SkillLevel::EASY,
        SkillLevel::NORMAL,
        SkillLevel::HARD,
    ];

    fn rank(&self, player: &str, mode: &str) -> usize {
        let key = (player.to_owned(), mode.to_owned());
        self.0.get(&key).copied().unwrap_or(1)
    }

    pub fn skill_level(&self, player: &str, mode: &str) -> SkillLevel {
        Self::LEVELS[self.rank(player, mode)]
    }

    pub fn record(&mut self, player: &str, mode: &str, outcome: Outcome) {
        let rank = self.rank(player, mode);
        let next = match outcome {
            Outcome::Won => rank.saturating_sub(1),
            Outcome::Lost => (rank + 1).min(Self::LEVELS.len() - 1),
            Outcome::Draw => rank,
        };
        self.0.insert((player.to_owned(), mode.to_owned()), next);
    }

    pub fn forget(&mut self, player: &str) {
        self.0.retain(|(other, _), _| other != player);
    }
}
