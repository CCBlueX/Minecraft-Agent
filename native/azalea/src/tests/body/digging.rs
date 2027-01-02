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

use crate::body::{Digging, Stroke};
use azalea::registry::builtin::ItemKind;
use azalea::registry::item::ItemStack;
use minecraft_agent::math::{BlockPos, DVec3, Direction};
use minecraft_agent::navigation::Hit;

/// @agent claude-opus-5-6
fn hit(x: i32, side: Direction) -> Hit {
    Hit {
        pos: BlockPos::new(x, 0, 0),
        side,
        point: DVec3::ZERO,
    }
}

/// @agent claude-opus-5-6
fn begun(aborted: Option<i32>, is_broken: bool) -> Stroke {
    Stroke::Start {
        aborted: aborted.map(|x| BlockPos::new(x, 0, 0)),
        is_broken,
    }
}

/// @agent claude-opus-5-6
#[test]
fn a_finished_block_is_followed_by_a_pause() {
    let (mut digging, item) = (Digging::default(), ItemStack::Empty);
    let (one, two) = (hit(1, Direction::Up), hit(2, Direction::Up));
    let mut strike = |hit| digging.strike(&hit, &item, 0.5, false);
    assert_eq!(strike(one), begun(None, false));
    assert_eq!(strike(one), Stroke::Advance);
    assert_eq!(strike(one), Stroke::Finish);
    for _ in 0..5 {
        assert_eq!(strike(two), Stroke::Wait);
    }
    assert_eq!(strike(two), begun(None, false));
}

/// @agent claude-opus-5-6
#[test]
fn another_block_or_tool_starts_over() {
    let (mut digging, hand) = (Digging::default(), ItemStack::Empty);
    let pickaxe = ItemStack::new(ItemKind::IronPickaxe, 1);
    let (one, two) = (hit(1, Direction::Up), hit(2, Direction::Up));
    digging.strike(&one, &hand, 0.3, false);
    let side = hit(1, Direction::East);
    assert_eq!(digging.strike(&side, &hand, 0.3, false), Stroke::Turn);
    assert_eq!(
        digging.strike(&two, &hand, 0.3, false),
        begun(Some(1), false)
    );
    assert_eq!(
        digging.strike(&two, &pickaxe, 0.3, false),
        begun(Some(2), false)
    );
    assert_eq!(digging.release(), Some(two.pos));
    assert_eq!(digging.release(), None);
}

/// @agent claude-opus-5-6
#[test]
fn a_soft_block_breaks_without_a_pause() {
    let (mut digging, hand) = (Digging::default(), ItemStack::Empty);
    for x in 1..3 {
        let soft = hit(x, Direction::Up);
        assert_eq!(digging.strike(&soft, &hand, 1.0, false), begun(None, true));
    }
}
