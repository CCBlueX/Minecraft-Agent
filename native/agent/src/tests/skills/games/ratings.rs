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

use crate::skills::SkillLevel;
use crate::skills::games::{Outcome, Ratings};

/// @agent claude-opus-5-6
#[test]
fn a_lost_duel_makes_the_next_harder_per_mode() {
    let mut ratings = Ratings::default();
    assert_eq!(ratings.skill_level("Foe", "sword"), SkillLevel::EASY);
    ratings.record("Foe", "sword", Outcome::Lost);
    assert_eq!(ratings.skill_level("Foe", "sword"), SkillLevel::NORMAL);
    assert_eq!(ratings.skill_level("Foe", "axe"), SkillLevel::EASY);
    ratings.record("Foe", "sword", Outcome::Won);
    ratings.record("Foe", "sword", Outcome::Draw);
    assert_eq!(ratings.skill_level("Foe", "sword"), SkillLevel::EASY);
}

/// @agent claude-opus-5-6
#[test]
fn a_rating_stays_within_the_levels() {
    let mut ratings = Ratings::default();
    (0..6).for_each(|_| ratings.record("Foe", "sumo", Outcome::Lost));
    assert_eq!(ratings.skill_level("Foe", "sumo"), SkillLevel::HARD);
    (0..6).for_each(|_| ratings.record("Foe", "sumo", Outcome::Won));
    assert_eq!(ratings.skill_level("Foe", "sumo"), SkillLevel::BEGINNER);
    ratings.forget("Foe");
    assert_eq!(ratings.skill_level("Foe", "sumo"), SkillLevel::EASY);
}
