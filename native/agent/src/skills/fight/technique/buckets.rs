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

use super::placing::is_air;
use super::{Profile, Skill, Technique};
use crate::item::ItemKind;
use crate::math::{BlockPos, DVec3, IVec3, block_pos};
use crate::navigation::Rotation;
use crate::skills::Pace;
use crate::skills::fight::ground::is_solid;
use crate::skills::fight::opponent::flat_distance;
use crate::skills::fight::scene::{Scene, top};
use crate::world::{Fluid, Region};

/// From LiquidBounce: [GameBotBedWars.kt](https://github.com/CCBlueX/LiquidBounce/blob/e603d93ac11c603588968fa504b27a5393341104/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/player/gamebot/games/GameBotBedWars.kt#L150-L180)
/// @agent claude-opus-5-6
#[derive(Debug, Default)]
pub struct WaterClutch {
    water: Option<BlockPos>,
    since: u64,
}

/// From LiquidBounce: [GameBotBedWars.kt](https://github.com/CCBlueX/LiquidBounce/blob/e603d93ac11c603588968fa504b27a5393341104/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/player/gamebot/games/GameBotBedWars.kt#L150-L180)
/// @agent claude-opus-5-6
#[derive(Debug, Default)]
pub struct WebEscape {
    poured_at: Option<u64>,
    since: u64,
}

/// @agent claude-opus-5-6
#[derive(Debug, Default)]
pub struct Drain {
    water: BlockPos,
    since: u64,
}

/// @agent claude-opus-5-6
#[derive(Debug, Default)]
pub struct LavaTap {
    cell: BlockPos,
    poured_at: Option<u64>,
    since: u64,
    wait: u64,
}

/// @agent claude-opus-5-6
fn is_source(region: &Region, pos: BlockPos, fluid: Fluid) -> bool {
    let state = region.fluid_state(pos);
    state.is_source && state.fluid == fluid
}

/// @agent claude-opus-5-6
fn middle(pos: BlockPos, height: f64) -> DVec3 {
    pos.as_dvec3() + DVec3::new(0.5, height, 0.5)
}

/// @agent claude-opus-5-6
fn can_pour(scene: &Scene) -> bool {
    scene.has(ItemKind::WaterBucket) && !scene.body.environment().water_evaporates
}

/// @agent claude-opus-5-6
fn use_at(scene: &mut Scene, kind: ItemKind, point: DVec3) -> bool {
    scene.hold(kind);
    scene.look_at(point, Pace::Flick);
    scene.main_hand() == kind && scene.is_aimed_at(point) && scene.use_held()
}

impl WaterClutch {
    fn ground(scene: &Scene) -> Option<BlockPos> {
        let feet = scene.feet();
        for depth in 1..=5 {
            let below = feet - IVec3::Y * depth;
            if !scene.region().fluid_state(below).is_empty() {
                return None;
            }
            if is_solid(scene.region(), below) {
                let above = below + IVec3::Y;
                return (is_air(scene, above) && scene.may_place(above)).then_some(below);
            }
        }
        None
    }
}

impl Technique for WaterClutch {
    fn profile(&self) -> Profile {
        Profile {
            is_defensive: true,
            ..Profile::new(Skill::WaterClutch, 90, 40)
        }
    }

    fn can_use(&mut self, scene: &mut Scene) -> bool {
        let player = &scene.player;
        let traits = scene.body.motion().traits();
        let harmless = traits.safe_fall_distance + 1.0 / traits.fall_damage_multiplier;
        !player.on_ground
            && player.fall_distance > harmless
            && player.delta_movement.y < -0.4
            && can_pour(scene)
            && Self::ground(scene).is_some()
    }

    fn start(&mut self, scene: &mut Scene) {
        self.water = None;
        self.since = scene.tick;
    }

    fn tick(&mut self, scene: &mut Scene) -> bool {
        scene.holds_attack = true;
        scene.holds_keys = true;
        let Some(water) = self.water else {
            if let Some(ground) = Self::ground(scene) {
                let top = top(ground);
                let is_near = top.distance(scene.eye) <= scene.body.reach();
                scene.hold(ItemKind::WaterBucket);
                scene.look_at(top, Pace::Flick);
                if is_near && use_at(scene, ItemKind::WaterBucket, top) {
                    self.water = Some(ground + IVec3::Y);
                    self.since = scene.tick;
                }
            }
            return !scene.player.on_ground && scene.tick - self.since < 40;
        };
        let is_down = scene.player.on_ground || scene.feet() == water;
        scene.look_at(middle(water, 0.5), Pace::Flick);
        let is_poured = is_source(scene.region(), water, Fluid::Water);
        let is_scooped =
            is_down && is_poured && use_at(scene, ItemKind::Bucket, middle(water, 0.5));
        !is_scooped && scene.tick - self.since < 12
    }
}

impl WebEscape {
    fn is_webbed(scene: &Scene) -> bool {
        let feet = scene.feet();
        scene.has_block(feet, "cobweb") || scene.has_block(feet + IVec3::Y, "cobweb")
    }
}

impl Technique for WebEscape {
    fn profile(&self) -> Profile {
        Profile::new(Skill::WebEscape, 85, 40)
    }

    fn can_use(&mut self, scene: &mut Scene) -> bool {
        can_pour(scene) && scene.may_place(scene.feet()) && Self::is_webbed(scene)
    }

    fn start(&mut self, scene: &mut Scene) {
        self.poured_at = None;
        self.since = scene.tick;
    }

    fn tick(&mut self, scene: &mut Scene) -> bool {
        scene.holds_attack = true;
        scene.holds_keys = true;
        let Some(poured_at) = self.poured_at else {
            scene.hold(ItemKind::WaterBucket);
            let aim = scene.look_down();
            if !scene.is_aimed(aim, 8.0) {
                return scene.tick - self.since < 8;
            }
            self.poured_at = Some(scene.tick);
            return scene.use_held();
        };
        let feet = scene.feet();
        let mut cells = (0..=3).map(|up| feet + IVec3::Y * up);
        let water = cells.find(|cell| is_source(scene.region(), *cell, Fluid::Water));
        let Some(water) = water else {
            return false;
        };
        let is_above = f64::from(water.y) + 0.5 > scene.eye.y;
        let aim = Rotation {
            x_rot: if is_above { -88.0 } else { 88.0 },
            ..scene.body.rotation()
        };
        scene.look(aim, Pace::Flick);
        let elapsed = scene.tick - poured_at;
        if Self::is_webbed(scene) && elapsed < 15 {
            return true;
        }
        let is_scooped =
            scene.is_aimed(aim, 8.0) && scene.hold(ItemKind::Bucket) && scene.use_held();
        !is_scooped && elapsed < 25
    }
}

impl Technique for Drain {
    fn profile(&self) -> Profile {
        Profile::new(Skill::Drain, 55, 20)
    }

    fn can_use(&mut self, scene: &mut Scene) -> bool {
        if !scene.has(ItemKind::Bucket) {
            return false;
        }
        let (feet, own) = (block_pos(scene.target.pos), scene.feet());
        let mut cells = (0..=2).map(|up| feet + IVec3::Y * up);
        let water = cells.find(|cell| {
            (cell.x, cell.z) != (own.x, own.z)
                && is_source(scene.region(), *cell, Fluid::Water)
                && middle(*cell, 0.5).distance(scene.eye) <= scene.body.reach() - 0.2
        });
        self.water = water.unwrap_or_default();
        water.is_some()
    }

    fn start(&mut self, scene: &mut Scene) {
        self.since = scene.tick;
    }

    fn tick(&mut self, scene: &mut Scene) -> bool {
        scene.holds_attack = true;
        is_source(scene.region(), self.water, Fluid::Water)
            && !use_at(scene, ItemKind::Bucket, middle(self.water, 0.5))
            && scene.tick - self.since < 8
    }
}

impl LavaTap {
    fn is_usable(&self, scene: &Scene) -> bool {
        let point = middle(self.cell, 0.2);
        scene.may_place(self.cell)
            && is_air(scene, self.cell)
            && is_solid(scene.region(), self.cell - IVec3::Y)
            && scene.eye.y > point.y + 0.5
            && scene.eye.distance(point) <= scene.body.reach() - 0.2
            && flat_distance(scene.player.pos, point) >= 1.3
    }
}

impl Technique for LavaTap {
    fn profile(&self) -> Profile {
        Profile::new(Skill::LavaTap, 42, 40)
    }

    fn can_use(&mut self, scene: &mut Scene) -> bool {
        self.cell = block_pos(scene.target.pos);
        scene.target.on_ground
            && scene.target.distance <= scene.body.reach()
            && scene.has(ItemKind::LavaBucket)
            && self.is_usable(scene)
    }

    fn start(&mut self, scene: &mut Scene) {
        self.poured_at = None;
        self.since = scene.tick;
        self.wait = scene.delay(0, 8);
    }

    fn tick(&mut self, scene: &mut Scene) -> bool {
        scene.holds_attack = true;
        scene.holds_keys = true;
        let point = middle(self.cell, 0.2);
        scene.look_at(point, Pace::Flick);
        if let Some(poured_at) = self.poured_at {
            return is_source(scene.region(), self.cell, Fluid::Lava)
                && !use_at(scene, ItemKind::Bucket, point)
                && scene.tick - poured_at < 5;
        }
        let elapsed = scene.tick - self.since;
        if elapsed < self.wait {
            return true;
        }
        if !self.is_usable(scene) {
            return false;
        }
        if use_at(scene, ItemKind::LavaBucket, point) {
            self.poured_at = Some(scene.tick);
            return true;
        }
        !scene.is_aimed_at(point) && elapsed < 6 + self.wait
    }
}
