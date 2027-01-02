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

use crate::item::{Click, HOTBAR, ItemKind, MAIN};
use crate::math::{Aabb, BlockPos, DVec3, Direction, floor};
use crate::navigation::{Rotation, pick};
use crate::skills::Body;
use crate::skills::fight::is_solid;
use crate::world::{BlockFlag, Region};
use smallvec::SmallVec;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq)]
pub(super) enum Support {
    Landing,
    Place(Rotation),
    None,
}

type Cells = SmallVec<[BlockPos; 64]>;

const SIDES: [Direction; 6] = [
    Direction::North,
    Direction::South,
    Direction::West,
    Direction::East,
    Direction::Down,
    Direction::Up,
];

/// @agent claude-opus-5-6
pub(super) fn slot_of(body: &dyn Body, kind: ItemKind) -> Option<usize> {
    let inventory = body.inventory();
    let is_kind = |slot: &usize| {
        let stack = inventory.get(*slot);
        !stack.is_empty() && body.catalog().kind(stack) == kind
    };
    let held = Some(inventory.selected).filter(is_kind);
    held.or_else(|| MAIN.clone().find(is_kind))
}

/// @agent claude-opus-5-6
pub(super) fn hold(body: &mut dyn Body, slot: usize) {
    if HOTBAR.contains(&slot) {
        return body.select(slot);
    }
    let menu = body.menu();
    if !menu.is_open() && menu.carried.is_empty() {
        let (slot, hotbar) = (menu.slot_of(slot), HOTBAR.end - 1);
        body.click(Click::Swap { slot, hotbar });
        body.select(hotbar);
    }
}

/// @agent claude-opus-5-6
fn landing_cells(body: &dyn Body, region: &Region) -> Cells {
    let mut player = *body.player();
    let keys = body.rotation().still();
    let start = player.pos.y;
    player.tick(region, body.motion(), &keys);
    let top = floor(start).min(floor(player.pos.y));
    for _ in 0..20 {
        let last = player.pos;
        player.tick(region, body.motion(), &keys);
        if player.pos.y <= f64::from(top) {
            player.pos.y = last.y;
            break;
        }
    }
    let center = player.pos;
    let Aabb { min, max } = player.bounds(body.motion());
    let mut cells = Cells::new();
    for x in floor(min.x)..=floor(max.x - 1.0e-7) {
        for z in floor(min.z)..=floor(max.z - 1.0e-7) {
            cells.push(BlockPos::new(x, top - 1, z));
        }
    }
    let distance = |cell: &BlockPos| {
        let off = cell.as_dvec3() + 0.5 - center;
        off.x * off.x + off.z * off.z
    };
    cells.sort_by(|one, other| distance(one).total_cmp(&distance(other)));
    cells
}

/// @agent claude-opus-5-6
fn face(
    region: &Region,
    cell: BlockPos,
    eye: DVec3,
    view: DVec3,
    reach: f64,
) -> Option<(f64, DVec3)> {
    let mut best: Option<(f64, DVec3)> = None;
    for side in SIDES {
        let support = cell + side.step();
        if !is_solid(region, support) {
            continue;
        }
        let point = cell.as_dvec3() + 0.5 + side.step().as_dvec3() * 0.5;
        let way = point - eye;
        let is_hidden = side == Direction::Up && way.y <= 0.05;
        if way.length_squared() > reach * reach || is_hidden {
            continue;
        }
        let share = way.normalize().dot(view);
        if best.is_none_or(|(most, _)| share > most) {
            best = Some((share, point));
        }
    }
    best
}

/// @agent claude-opus-5-6
fn placement(
    region: &Region,
    landing: &Cells,
    eye: DVec3,
    view: DVec3,
    reach: f64,
) -> Option<(Cells, DVec3)> {
    let is_open = |cell: &BlockPos| region.block_state(*cell).is(BlockFlag::Air);
    let mut seen: Cells = landing.iter().copied().filter(is_open).collect();
    let mut ring = 0..seen.len();
    for _ in 0..5 {
        let faces = seen[ring.clone()].iter();
        let faces = faces.filter_map(|cell| face(region, *cell, eye, view, reach));
        let best = faces.reduce(|best, other| if other.0 > best.0 { other } else { best });
        if let Some((_, point)) = best {
            return Some((seen, point));
        }
        let start = seen.len();
        for index in ring {
            for side in &SIDES[..4] {
                let cell = seen[index] + side.step();
                if is_open(&cell) && !seen.contains(&cell) {
                    seen.push(cell);
                }
            }
        }
        ring = start..seen.len();
    }
    None
}

/// @agent claude-opus-5-6
pub(super) fn support(body: &mut dyn Body, region: &Region) -> Support {
    let landing = landing_cells(body, region);
    if landing.iter().any(|cell| is_solid(region, *cell)) {
        return Support::Landing;
    }
    let Some(slot) = slot_of(body, ItemKind::BuildingBlock) else {
        return Support::None;
    };
    let eye = body.player().eye(body.motion());
    let (next_eye, view) = (eye + body.player().delta_movement, body.rotation().view());
    let reach = body.reach();
    let Some((cells, point)) = placement(region, &landing, next_eye, view, reach) else {
        return Support::None;
    };
    if body.is_using_item() {
        body.release_item();
        return Support::Place(Rotation::towards(next_eye, point));
    }
    hold(body, slot);
    let hit = pick(region, eye, view, reach);
    if let Some(hit) = hit.filter(|hit| cells.contains(&(hit.pos + hit.side.step()))) {
        body.use_item_on(&hit);
    }
    Support::Place(Rotation::towards(next_eye, point))
}
