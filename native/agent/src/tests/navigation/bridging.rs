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

use super::puppet::Puppet;
use crate::math::BlockPos;
use crate::navigation::Ending;
use crate::pathfinder::walk::Abilities;
use crate::skills::SkillLevel;
use crate::testing::{AIR, STONE};
use rstest::rstest;

/// @agent claude-opus-5-6
#[rstest]
#[case::easy(SkillLevel::EASY, 1.3)]
#[case::normal(SkillLevel::NORMAL, 1.7)]
#[case::hard(SkillLevel::HARD, 2.4)]
fn bridges_at_the_pace_of_people(
    #[case] level: SkillLevel,
    #[case] wanted: f64,
    #[values([15, 0], [8, 8])] way: [i32; 2],
) {
    let abilities = Abilities {
        placeable_blocks: 64,
        place_pause: level.place_pause,
        ..Abilities::default()
    };
    let far = BlockPos::new(way[0] + 2, 40, way[1] + way[1].signum() * 2);
    let is_island = |pos: BlockPos| (pos - far).abs().max_element() <= 1 && pos.y == far.y;
    let mut puppet = Puppet::new(BlockPos::new(0, 41, 0), abilities, |pos| {
        match is_island(pos) || is_island(pos + far.with_y(0)) {
            true => STONE,
            false => AIR,
        }
    });
    let walked = puppet.walk(far.with_y(41), 400);
    assert_eq!(walked.ending, Ending::Arrived);
    let placed = &puppet.placed;
    let seconds = (placed[placed.len() - 2] - placed[0]) as f64 / 20.0;
    let pace = (placed.len() - 2) as f64 / seconds;
    println!("{way:?}: {} blocks, {pace:.2} a second", placed.len());
    assert!((pace - wanted).abs() <= 0.15, "{pace} blocks a second");
}
