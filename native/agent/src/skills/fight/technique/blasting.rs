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

use super::placing::{is_air, towards};
use super::shielding::faces;
use super::{Profile, Skill, Technique};
use crate::item::{ItemKind, MAIN};
use crate::math::{Aabb, BlockPos, DVec3, IVec3, block_pos};
use crate::navigation::Rotation;
use crate::skills::Pace;
use crate::skills::fight::blast::{Blast, best_blast, cells_around, has_room, landing, throws_off};
use crate::skills::fight::ground::is_solid;
use crate::skills::fight::scene::{Scene, top};

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
enum Phase {
    Base,
    Place,
    Cover,
    #[default]
    Detonate,
}

/// From LiquidBounce: [GameBotBlitz.kt](https://github.com/CCBlueX/LiquidBounce/blob/e603d93ac11c603588968fa504b27a5393341104/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/player/gamebot/games/GameBotBlitz.kt#L904-L935)
/// @agent claude-opus-5-6
#[derive(Debug, Default)]
pub struct Crystal {
    phase: Phase,
    base: BlockPos,
    since: u64,
    phase_at: u64,
    wait: u64,
    is_wary: bool,
    is_breaking_shield: bool,
}

/// From LiquidBounce: [GameBotBlitz.kt](https://github.com/CCBlueX/LiquidBounce/blob/e603d93ac11c603588968fa504b27a5393341104/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/player/gamebot/games/GameBotBlitz.kt#L128-L128)
/// @agent claude-opus-5-6
#[derive(Debug, Default)]
pub struct Anchor {
    phase: Phase,
    pos: BlockPos,
    since: u64,
    use_at: u64,
    cover: Option<IVec3>,
    cover_at: u64,
    tries: u32,
    is_charged: bool,
}

/// @agent claude-opus-5-6
fn has_charge(scene: &Scene, kind: ItemKind) -> bool {
    scene.has(kind) && scene.target.distance <= 5.5 && scene.player.on_ground
}

/// @agent claude-opus-5-6
fn is_base(scene: &Scene, pos: BlockPos) -> bool {
    scene.has_block(pos, "obsidian") || scene.has_block(pos, "bedrock")
}

impl Crystal {
    fn existing(scene: &Scene) -> Option<(i32, DVec3, Aabb)> {
        let (pos, target) = (scene.player.pos, &scene.target);
        let near = target.bounds.inflate(DVec3::splat(3.5));
        let mut entities = scene.body.entities().iter();
        let crystal = entities.find(|entity| {
            if scene.body.catalog().entity_name(entity.kind) != "end_crystal" {
                return false;
            }
            let (own, theirs) = (entity.pos.distance(pos), entity.pos.distance(target.pos));
            let is_below = pos.y < entity.pos.y - 0.25;
            let is_exposed = target.pos.y >= entity.pos.y - 0.25 || !target.on_ground;
            entity.bounds.intersects(&near)
                && own >= 2.5
                && (is_below && is_exposed || theirs <= own - 0.35)
                && scene
                    .body
                    .attack_reach()
                    .contains(scene.distance_to(&entity.bounds))
                && !throws_off(scene, entity.pos)
        });
        crystal.map(|crystal| (crystal.id, crystal.pos, crystal.bounds))
    }

    fn spot(scene: &mut Scene) -> Option<BlockPos> {
        let target = scene.target;
        let feet = landing(scene, target.pos);
        let has_obsidian = scene.has(ItemKind::Obsidian);
        let is_charged = scene.body.attack_strength() >= 0.7;
        let layers = [feet - IVec3::Y, feet];
        let cells = layers.into_iter().flat_map(cells_around);
        best_blast(scene, cells, |scene, pos| {
            let (is_based, above) = (is_base(scene, pos), pos + IVec3::Y);
            let at = top(pos);
            let is_busy = target.distance < 3.9 && (!is_based || is_charged);
            let can_place = pos.y == feet.y
                && has_obsidian
                && scene.may_place(pos)
                && is_air(scene, pos)
                && is_solid(scene.region(), pos - IVec3::Y)
                && has_room(scene, pos, 1);
            let is_usable = (is_based || can_place)
                && !(is_busy && target.on_ground && target.pos.y < at.y - 0.25)
                && is_air(scene, above)
                && is_air(scene, above + IVec3::Y)
                && scene.may_place(above)
                && has_room(scene, above, 2);
            let is_covered = scene.player.pos.y < at.y - 0.25;
            is_usable.then(|| Blast::new(scene, at, is_covered))
        })
    }

    fn enter(&mut self, phase: Phase, tick: u64) {
        self.phase = phase;
        self.phase_at = tick;
    }

    fn place(&mut self, scene: &mut Scene, kind: ItemKind, next: Phase) -> bool {
        let against = match kind {
            ItemKind::Obsidian => self.base - IVec3::Y,
            _ => self.base,
        };
        if !scene.hold(kind) || top(against).distance(scene.eye) > scene.body.reach() + 0.7 {
            return false;
        }
        if scene.place_on(against) {
            self.enter(next, scene.tick);
        }
        true
    }

    fn detonate(&mut self, scene: &mut Scene) -> bool {
        let elapsed = scene.tick - self.phase_at;
        let Some((id, pos, bounds)) = Self::existing(scene) else {
            return elapsed < 3;
        };
        let point = pos + DVec3::Y;
        let own = pos.distance(scene.player.pos);
        let is_covered = scene.player.pos.y < pos.y - 0.25;
        let aim = Rotation::towards(scene.eye, point);
        scene.look(aim, Pace::Flick);
        if !is_covered && (own < 3.1 || own < pos.distance(scene.target.pos) + 0.25) {
            scene.back_off();
            if own < 2.8 && elapsed < self.wait + 4 {
                return true;
            }
        }
        if elapsed < self.wait {
            return true;
        }
        let target = scene.target;
        if self.is_wary && target.is_blocking && faces(&target, pos) {
            if scene.hold_shield_breaker() {
                self.is_breaking_shield = true;
                if scene.can_strike(&target) {
                    scene.strike(target.id);
                }
            }
            scene.look_at(target.eye(), Pace::Flick);
            return true;
        }
        if !scene.is_aimed(aim, 12.0) {
            return true;
        }
        scene.hold_weapon();
        if scene.can_hit(&bounds) {
            scene.strike(id);
        }
        false
    }
}

impl Technique for Crystal {
    fn profile(&self) -> Profile {
        Profile::new(Skill::Crystal, 45, 16)
    }

    fn can_use(&mut self, scene: &mut Scene) -> bool {
        let is_safe = scene.off_hand() == ItemKind::Totem || scene.life() > 10.0;
        if !is_safe || scene.target.distance > 5.5 {
            return false;
        }
        if Self::existing(scene).is_some() {
            self.phase = Phase::Detonate;
            return true;
        }
        let target = scene.target;
        let is_finishing = scene.has_blade() && target.life <= 8.0;
        let is_ready =
            target.distance < 2.7 && target.hurt_time == 0 && scene.body.attack_strength() >= 0.8;
        if is_finishing || is_ready || !has_charge(scene, ItemKind::EndCrystal) {
            return false;
        }
        let Some(spot) = Self::spot(scene) else {
            return false;
        };
        self.base = spot;
        self.phase = match is_base(scene, spot) {
            true => Phase::Place,
            false => Phase::Base,
        };
        true
    }

    fn start(&mut self, scene: &mut Scene) {
        self.since = scene.tick;
        self.phase_at = scene.tick;
        self.is_wary = scene.random.f64() < scene.skill_level.technique;
        self.is_breaking_shield = false;
        self.wait = scene.delay(0, 10);
    }

    fn tick(&mut self, scene: &mut Scene) -> bool {
        scene.holds_attack = true;
        let longest = if self.is_breaking_shield { 24 } else { 12 };
        if scene.tick - self.since > longest + self.wait {
            return false;
        }
        if scene.target.distance < 3.5 {
            scene.back_off();
        }
        match self.phase {
            Phase::Base => self.place(scene, ItemKind::Obsidian, Phase::Place),
            Phase::Place => self.place(scene, ItemKind::EndCrystal, Phase::Detonate),
            _ => self.detonate(scene),
        }
    }
}

/// @agent claude-opus-5-6
fn is_anchor(scene: &Scene, pos: BlockPos) -> bool {
    scene.has_block(pos, "respawn_anchor")
}

impl Anchor {
    fn spot(scene: &mut Scene) -> Option<BlockPos> {
        let has_anchor = scene.has(ItemKind::RespawnAnchor);
        let cells = cells_around(landing(scene, scene.target.pos));
        best_blast(scene, cells, |scene, pos| {
            let can_place = has_anchor
                && is_air(scene, pos)
                && is_solid(scene.region(), pos - IVec3::Y)
                && has_room(scene, pos, 1);
            let is_usable = (can_place || is_anchor(scene, pos)) && scene.may_place(pos);
            is_usable.then(|| Blast::new(scene, pos.as_dvec3() + 0.5, false))
        })
    }

    fn cover_side(&self, scene: &Scene) -> Option<IVec3> {
        let side = towards(top(self.pos), scene.player.pos);
        let cell = self.pos + side;
        let is_free = scene.may_place(cell)
            && is_air(scene, cell)
            && is_solid(scene.region(), cell - IVec3::Y)
            && has_room(scene, cell, 1);
        is_free.then_some(side)
    }

    fn cover(&mut self, scene: &mut Scene) {
        let kinds = [
            ItemKind::Obsidian,
            ItemKind::BuildingBlock,
            ItemKind::Glowstone,
        ];
        let is_holding = kinds.into_iter().any(|kind| scene.hold(kind));
        let cell = self.pos + self.cover.unwrap_or_default();
        let can_cover = is_holding && is_air(scene, cell);
        let is_done = can_cover && scene.place_on(cell - IVec3::Y);
        if is_done || !can_cover || scene.tick - self.cover_at >= 10 {
            self.phase = Phase::Detonate;
            self.use_at = scene.tick + 1;
        }
    }

    fn use_anchor(&mut self, scene: &mut Scene) -> bool {
        let is_charged = self.is_charged;
        let slot = scene.find(|kind, _| (kind == ItemKind::Glowstone) != is_charged);
        let Some(slot) = slot else {
            return false;
        };
        scene.hold_slot(slot);
        scene.look_at(top(self.pos), Pace::Flick);
        if scene.tick < self.use_at || scene.top_hit(self.pos).is_none() {
            return true;
        }
        self.tries += 1;
        if self.tries > 6 {
            return false;
        }
        self.use_at = scene.tick + 1;
        if !scene.place_on(self.pos) {
            return true;
        }
        if is_charged {
            return false;
        }
        self.is_charged = true;
        self.use_at = scene.tick + scene.random.u64(1..3) + scene.delay(0, 10);
        if scene.random.f64() < scene.skill_level.technique {
            self.cover = self.cover_side(scene);
            self.cover_at = scene.tick;
            if self.cover.is_some() {
                self.phase = Phase::Cover;
            }
        }
        true
    }
}

impl Technique for Anchor {
    fn profile(&self) -> Profile {
        Profile::new(Skill::Anchor, 46, 60)
    }

    fn can_use(&mut self, scene: &mut Scene) -> bool {
        let is_safe_here = scene.body.environment().respawn_anchor_works;
        if is_safe_here || !has_charge(scene, ItemKind::Glowstone) {
            return false;
        }
        let (target, life) = (scene.target, scene.life());
        let is_safe = life > 10.0 || scene.off_hand() == ItemKind::Totem && life > 5.0;
        let is_finishing =
            scene.has_blade() && target.off_hand != ItemKind::Totem && target.life <= 8.0;
        let is_ready =
            target.distance < 3.2 && target.hurt_time == 0 && scene.body.attack_strength() >= 0.65;
        if is_finishing || is_ready || life <= 5.0 {
            return false;
        }
        let Some(pos) = Self::spot(scene) else {
            return false;
        };
        self.pos = pos;
        is_safe || life > 6.0 && self.cover_side(scene).is_some()
    }

    fn start(&mut self, scene: &mut Scene) {
        *self = Self {
            pos: self.pos,
            since: scene.tick,
            use_at: scene.tick,
            phase: match is_anchor(scene, self.pos) {
                true => Phase::Detonate,
                false => Phase::Place,
            },
            ..Self::default()
        };
    }

    fn tick(&mut self, scene: &mut Scene) -> bool {
        scene.holds_attack = true;
        let is_gone = self.phase != Phase::Place && !is_anchor(scene, self.pos);
        let distance = (self.pos.as_dvec3() + 0.5).distance(scene.eye);
        let is_far = distance > scene.body.reach() + 0.8;
        if scene.tick - self.since > 40 || is_gone || is_far {
            return false;
        }
        if scene.target.distance < 3.6 {
            scene.back_off();
        }
        match self.phase {
            Phase::Place => {
                if !scene.hold(ItemKind::RespawnAnchor) || !is_air(scene, self.pos) {
                    return false;
                }
                if scene.place_on(self.pos - IVec3::Y) {
                    self.phase = Phase::Detonate;
                    self.use_at = scene.tick + 1;
                }
                true
            }
            Phase::Cover => {
                self.cover(scene);
                true
            }
            _ => self.use_anchor(scene),
        }
    }
}

impl Scene<'_> {
    pub fn has_blade(&self) -> bool {
        let is_thrown = |slot: usize| self.kind(slot) == ItemKind::Trident;
        MAIN.into_iter()
            .any(|slot| self.is_blade(slot) && !is_thrown(slot))
    }

    pub(super) fn feet(&self) -> BlockPos {
        block_pos(self.player.pos)
    }
}
