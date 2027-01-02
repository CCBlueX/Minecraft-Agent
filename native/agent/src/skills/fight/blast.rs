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

use super::ground::is_solid;
use super::scene::Scene;
use super::score::{Score, Scores};
use crate::math::{Aabb, BlockPos, DVec3, IVec3, block_pos};

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Blast {
    pub pos: DVec3,
    pub target_distance: f64,
    pub own_distance: f64,
    pub is_covered: bool,
    pub is_exposed: bool,
}

impl Scores<Blast> {
    pub fn vanilla() -> Self {
        let yes = |is_so: bool| f64::from(u8::from(is_so));
        Self(vec![
            Score::new("close", 1.0, |_, blast: &Blast| -blast.target_distance),
            Score::new("safe", 0.55, |_, blast: &Blast| blast.own_distance),
            Score::new(
                "covered",
                0.9,
                move |_, blast: &Blast| yes(blast.is_covered),
            ),
            Score::new(
                "exposed",
                1.2,
                move |_, blast: &Blast| yes(blast.is_exposed),
            ),
        ])
    }
}

impl Blast {
    pub(super) fn new(scene: &Scene, pos: DVec3, is_covered: bool) -> Self {
        let target = &scene.target;
        Self {
            pos,
            target_distance: pos.distance(target.pos),
            own_distance: pos.distance(scene.player.pos),
            is_covered,
            is_exposed: target.pos.y >= pos.y - 0.25 || !target.on_ground,
        }
    }

    fn is_safe(&self, scene: &Scene) -> bool {
        self.own_distance >= 2.5
            && self.pos.distance(scene.eye) <= scene.body.reach()
            && (self.is_covered || self.target_distance <= self.own_distance - 0.35)
            && !throws_off(scene, self.pos)
    }
}

/// @agent claude-opus-5-6
pub(super) fn throws_off(scene: &Scene, from: DVec3) -> bool {
    scene.rules.guards_edges && scene.ground.can_knock_off(from, scene.player.pos)
}

/// @agent claude-opus-5-6
pub(super) fn cells_around(feet: BlockPos) -> impl Iterator<Item = BlockPos> {
    let sides = (0..9).filter(|side| *side != 4);
    sides.map(move |side| feet + IVec3::new(side / 3 - 1, 0, side % 3 - 1))
}

/// @agent claude-opus-5-6
pub(super) fn landing(scene: &Scene, pos: DVec3) -> BlockPos {
    let mut cell = block_pos(pos);
    for _ in 0..5 {
        if !is_solid(scene.region(), cell - IVec3::Y) {
            cell -= IVec3::Y;
        }
    }
    cell
}

/// @agent claude-opus-5-6
pub(super) fn has_room(scene: &Scene, pos: BlockPos, height: i32) -> bool {
    let min = pos.as_dvec3();
    let bounds = Aabb::new(min, min + DVec3::new(1.0, f64::from(height), 1.0));
    !scene.has_entity_in(&bounds)
}

/// @agent claude-opus-5-6
pub(super) fn best_blast(
    scene: &mut Scene,
    cells: impl Iterator<Item = BlockPos>,
    blast: impl Fn(&Scene, BlockPos) -> Option<Blast>,
) -> Option<BlockPos> {
    let mut best: Option<(f64, BlockPos)> = None;
    for cell in cells {
        let blast = blast(scene, cell).filter(|blast| blast.is_safe(scene));
        let Some(blast) = blast else {
            continue;
        };
        let score = scene.tactics.blasts.of(scene, &blast) + scene.placement_noise();
        if best.is_none_or(|(most, _)| score > most) {
            best = Some((score, cell));
        }
    }
    best.map(|(_, cell)| cell)
}
