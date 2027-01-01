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

use super::{Profile, Skill, Technique};
use crate::item::ItemKind;
use crate::math::{BlockPos, DVec3, IVec3, block_pos};
use crate::skills::fight::ground::is_solid;
use crate::skills::fight::scene::Scene;
use crate::world::BlockFlag;

/// @agent claude-opus-5-6
#[derive(Debug, Default)]
pub struct BlockPearl {
    pearl: Option<i32>,
    level: i32,
    since: u64,
}

/// @agent claude-opus-5-6
#[derive(Debug, Default)]
pub struct Cobweb {
    against: BlockPos,
    since: u64,
}

/// @agent claude-opus-5-6
pub(super) fn towards(from: DVec3, to: DVec3) -> IVec3 {
    let way = to - from;
    match way.x.abs() > way.z.abs() {
        true => IVec3::X * way.x.signum() as i32,
        false => IVec3::Z * way.z.signum() as i32,
    }
}

/// @agent claude-opus-5-6
pub(super) fn is_air(scene: &Scene, pos: BlockPos) -> bool {
    scene.region().block_state(pos).is(BlockFlag::Air)
}

/// @agent claude-opus-5-6
pub(super) fn wall(scene: &mut Scene, point: DVec3, level: i32) -> Option<bool> {
    let pos = scene.player.pos;
    let cell = block_pos(pos) + towards(pos, point) + IVec3::Y * level;
    let below = cell - IVec3::Y;
    if is_solid(scene.region(), cell) {
        return Some(true);
    }
    let can_build = scene.may_place(cell) && is_solid(scene.region(), below);
    if !can_build || !scene.hold(ItemKind::BuildingBlock) {
        return Some(false);
    }
    scene.place_on(below).then_some(true)
}

impl BlockPearl {
    fn incoming(&self, scene: &Scene) -> Option<i32> {
        let mut entities = scene.body.entities().iter();
        let pearl = entities.find(|entity| {
            let to_us = scene.player.pos - entity.pos;
            scene.body.catalog().entity_name(entity.kind) == "ender_pearl"
                && entity.owner == Some(scene.target.id)
                && to_us.x.abs().max(to_us.z.abs()) < 12.0
                && to_us
                    .normalize_or_zero()
                    .dot(entity.delta_movement.normalize_or_zero())
                    > 0.8
        });
        pearl.map(|pearl| pearl.id)
    }
}

impl Technique for BlockPearl {
    fn profile(&self) -> Profile {
        Profile::new(Skill::BlockPearl, 60, 40)
    }

    fn can_use(&mut self, scene: &mut Scene) -> bool {
        self.pearl = self.incoming(scene);
        self.pearl.is_some() && scene.has(ItemKind::BuildingBlock)
    }

    fn start(&mut self, scene: &mut Scene) {
        self.level = 0;
        self.since = scene.tick;
    }

    fn tick(&mut self, scene: &mut Scene) -> bool {
        let mut entities = scene.body.entities().iter();
        let pearl = entities.find(|entity| Some(entity.id) == self.pearl);
        let Some(pos) = pearl.map(|pearl| pearl.pos) else {
            return false;
        };
        match wall(scene, pos, self.level) {
            None => scene.tick - self.since < 20,
            Some(is_built) => {
                self.level += 1;
                is_built && self.level <= 1
            }
        }
    }
}

impl Technique for Cobweb {
    fn profile(&self) -> Profile {
        Profile::new(Skill::Cobweb, 35, 80)
    }

    fn can_use(&mut self, scene: &mut Scene) -> bool {
        let feet = block_pos(scene.target.pos);
        self.against = feet - IVec3::Y;
        scene.target.distance <= 3.5
            && scene.target.on_ground
            && scene.has(ItemKind::Cobweb)
            && scene.may_place(feet)
            && is_air(scene, feet)
            && is_solid(scene.region(), self.against)
    }

    fn start(&mut self, scene: &mut Scene) {
        self.since = scene.tick;
    }

    fn tick(&mut self, scene: &mut Scene) -> bool {
        scene.holds_attack = true;
        scene.hold(ItemKind::Cobweb);
        let can_click = scene.top_hit(self.against).is_some();
        scene.place_on(self.against);
        !can_click && scene.tick - self.since <= 10
    }
}
