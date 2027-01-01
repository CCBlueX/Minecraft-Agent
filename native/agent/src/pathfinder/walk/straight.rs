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
use crate::math::{Aabb, BlockPos, DVec3, Direction, block_pos, floor};
use crate::pathfinder::terrain::{STEP_HEIGHT, Terrain};
use crate::world::CollisionContext;

/// @agent claude-opus-5-6
pub fn is_straight_walk_blocked(
    terrain: &Terrain,
    from: DVec3,
    to: DVec3,
    stop_distance: f64,
    safe_fall: i32,
) -> bool {
    let way = (to - from).with_y(0.0);
    let length = way.length();
    let samples = (length * 2.0).ceil() as u32;
    let mut pos = from;
    for sample in 0..=samples {
        if sample > 0 {
            let along = (f64::from(sample) * 0.5).min(length) / length;
            pos = (from + way * along).with_y(pos.y);
            match ground_level(terrain, pos) {
                Ground::At(level) => pos.y = level,
                Ground::Unknown => return false,
                Ground::None => return true,
            }
        }
        match is_near_drop(terrain, pos, safe_fall) {
            Some(false) => {}
            is_near => return is_near.is_some(),
        }
        if pos.distance_squared(to) <= stop_distance * stop_distance {
            return false;
        }
    }
    true
}

/// @agent claude-opus-5-6
enum Ground {
    At(f64),
    Unknown,
    None,
}

/// @agent claude-opus-5-6
fn ground_level(terrain: &Terrain, pos: DVec3) -> Ground {
    let (x, z) = (floor(pos.x), floor(pos.z));
    let (low, high) = (floor(pos.y - STEP_HEIGHT), floor(pos.y + STEP_HEIGHT));
    for y in (low..=high).rev() {
        let cell = BlockPos::new(x, y, z);
        if !terrain.is_known(cell) {
            return Ground::Unknown;
        }
        let height = terrain.stand_height(cell);
        if let Some(height) = height.filter(|height| (height - pos.y).abs() <= STEP_HEIGHT) {
            let feet = pos.with_y(height);
            let context = CollisionContext {
                pos: feet,
                ..CollisionContext::default()
            };
            let is_clear = terrain.region().has_no_collision(&body(feet), &context);
            return if is_clear {
                Ground::At(height)
            } else {
                Ground::None
            };
        }
    }
    Ground::None
}

/// @agent claude-opus-5-6
fn body(feet: DVec3) -> Aabb {
    Aabb::new(
        feet - DVec3::new(0.3, 0.0, 0.3),
        feet + DVec3::new(0.3, 1.8, 0.3),
    )
}

/// @agent claude-opus-5-6
fn is_near_drop(terrain: &Terrain, feet: DVec3, safe_fall: i32) -> Option<bool> {
    let pos = block_pos(feet);
    for side in Direction::HORIZONTAL {
        let beside = pos + side.step();
        if !terrain.is_known(beside) {
            return None;
        }
        let is_open = terrain.is_passable(beside)
            && terrain.is_passable(beside + Direction::Up.step())
            && !terrain.is_water(beside);
        if is_open && !is_safe_drop(terrain, beside, feet.y, safe_fall)? {
            return Some(true);
        }
    }
    Some(false)
}

/// @agent claude-opus-5-6
fn is_safe_drop(terrain: &Terrain, pos: BlockPos, level: f64, safe_fall: i32) -> Option<bool> {
    for y in (pos.y - safe_fall - 1..=pos.y).rev() {
        let below = pos.with_y(y);
        if !terrain.is_known(below) {
            return None;
        }
        if terrain.is_water(below) {
            return Some(true);
        }
        if let Some(stand) = terrain.stand_height(below) {
            return Some(level - stand <= f64::from(safe_fall));
        }
        if !terrain.is_passable(below) {
            return Some(false);
        }
    }
    Some(false)
}
