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

use super::blast::Blast;
use super::footwork::Move;
use super::ground::Ground;
use super::opponent::{Opponent, nearest_point};
use super::rules::Rules;
use super::score::Scores;
use super::striking::Striking;
use super::technique::Skill;
use crate::item::{Click, Components, HOTBAR, ItemKind, ItemStack, MAIN, OFFHAND};
use crate::math::{Aabb, BlockPos, DVec3, Direction, gaussian};
use crate::navigation::{Hit, Rotation, can_hit, has_line_of_sight, pick};
use crate::simulation::{Input, Player};
use crate::skills::shoot::Archer;
use crate::skills::{Body, FightingStyle, Hand, Pace, Proficiency, SkillLevel};
use crate::world::Region;
use fastrand::Rng;
use smallvec::SmallVec;

/// @agent claude-opus-5-6
pub struct Tactics {
    pub moves: Scores<Move>,
    pub targets: Scores<Opponent>,
    pub blasts: Scores<Blast>,
}

impl Default for Tactics {
    fn default() -> Self {
        Self {
            moves: Scores::<Move>::vanilla(),
            targets: Scores::<Opponent>::vanilla(),
            blasts: Scores::<Blast>::vanilla(),
        }
    }
}

/// @agent claude-opus-5-6
pub struct Scene<'a> {
    pub body: &'a mut dyn Body,
    pub ground: Ground<'a>,
    pub tick: u64,
    pub player: Player,
    pub eye: DVec3,
    pub target: Opponent,
    pub others: SmallVec<[Opponent; 8]>,
    pub rules: &'a Rules,
    pub tactics: &'a Tactics,
    pub skill_level: &'a SkillLevel,
    pub style: FightingStyle,
    pub patience: f64,
    pub proficiency: Proficiency,
    pub random: &'a mut Rng,
    pub striking: &'a mut Striking,
    pub archer: &'a mut Archer,
    pub popped_at: Option<u64>,
    pub active: Option<Skill>,
    pub keys: Input,
    pub look: Option<(Rotation, Pace)>,
    pub holds_keys: bool,
    pub holds_attack: bool,
    pub has_released: bool,
}

impl<'a> Scene<'a> {
    pub fn region(&self) -> &'a Region {
        self.ground.region()
    }

    pub fn health(&self) -> f64 {
        self.life() / f64::from(self.body.vitals().max_health.max(1.0))
    }

    pub fn life(&self) -> f64 {
        let vitals = self.body.vitals();
        f64::from(vitals.health + vitals.absorption)
    }

    pub fn is_low(&self, share: f64) -> bool {
        self.health() < share * self.style.heal()
    }

    pub fn kind(&self, slot: usize) -> ItemKind {
        self.body.catalog().kind(self.body.inventory().get(slot))
    }

    pub fn components(&self, slot: usize) -> &Components {
        let stack = self.body.inventory().get(slot);
        self.body.catalog().components(stack)
    }

    pub fn held(&self) -> &Components {
        self.components(self.body.inventory().selected)
    }

    pub fn main_hand(&self) -> ItemKind {
        self.kind(self.body.inventory().selected)
    }

    pub fn off_hand(&self) -> ItemKind {
        self.kind(OFFHAND)
    }

    pub fn find(&self, matches: impl Fn(ItemKind, &ItemStack) -> bool) -> Option<usize> {
        let inventory = self.body.inventory();
        let is_match = |slot: &usize| {
            let stack = inventory.get(*slot);
            !stack.is_empty() && matches(self.kind(*slot), stack)
        };
        let held = Some(inventory.selected).filter(is_match);
        held.or_else(|| MAIN.clone().find(is_match))
    }

    pub fn has(&self, kind: ItemKind) -> bool {
        self.find(|other, _| other == kind).is_some()
    }

    pub fn hold(&mut self, kind: ItemKind) -> bool {
        let slot = self.find(|other, _| other == kind);
        slot.inspect(|slot| self.hold_slot(*slot)).is_some()
    }

    pub fn find_with(&self, matches: impl Fn(&Components) -> bool) -> Option<usize> {
        let catalog = self.body.catalog();
        self.find(|_, stack| matches(catalog.components(stack)))
    }

    /// What disables the shield of who blocks a hit with it.
    pub fn shield_breaker(&self) -> Option<usize> {
        self.find_with(|components| components.disable_blocking_ticks > 0)
    }

    pub fn hold_shield_breaker(&mut self) -> bool {
        let slot = self.shield_breaker();
        slot.inspect(|slot| self.hold_slot(*slot)).is_some()
    }

    pub fn shield(&self) -> Option<usize> {
        let is_raised_off_hand = self.components(OFFHAND).blocks_attacks;
        let carried = || self.find_with(|components| components.blocks_attacks);
        is_raised_off_hand.then_some(OFFHAND).or_else(carried)
    }

    pub fn hold_slot(&mut self, slot: usize) {
        if HOTBAR.contains(&slot) {
            self.body.select(slot);
        } else {
            let hotbar = HOTBAR.end - 1;
            self.swap(slot, hotbar);
            self.body.select(hotbar);
        }
    }

    pub fn swap(&mut self, slot: usize, hotbar: usize) {
        let menu = self.body.menu();
        if !menu.is_open() && menu.carried.is_empty() {
            let slot = menu.slot_of(slot);
            self.body.click(Click::Swap { slot, hotbar });
        }
    }

    pub fn use_held(&mut self) -> bool {
        self.body.use_item(Hand::Main)
    }

    pub fn charge_per_tick(&self) -> f64 {
        f64::from(self.held().attack_speed) / 20.0
    }

    pub fn distance_to(&self, bounds: &Aabb) -> f64 {
        self.eye.distance(nearest_point(bounds, self.eye))
    }

    pub fn is_cooling(&self, kind: ItemKind) -> bool {
        let slot = self.find(|other, _| other == kind);
        let slot = slot.or_else(|| (self.off_hand() == kind).then_some(OFFHAND));
        slot.is_some_and(|slot| self.body.cooldown(slot) > 0)
    }

    pub fn carries_totems(&self) -> bool {
        self.holds_totem() || self.totem().is_some()
    }

    pub fn holds_totem(&self) -> bool {
        self.components(OFFHAND).protects_from_death
    }

    pub fn totem(&self) -> Option<usize> {
        self.find_with(|components| components.protects_from_death)
    }

    pub fn min_reach(&self) -> f64 {
        self.body.attack_reach().min
    }

    pub fn max_reach(&self) -> f64 {
        self.body.attack_reach().max
    }

    pub fn reach(&self) -> f64 {
        self.max_reach() * self.skill_level.reach - self.striking.reach_slack
    }

    pub fn sees(&self, opponent: &Opponent) -> bool {
        has_line_of_sight(self.region(), self.eye, opponent.eye)
    }

    pub fn is_aimed(&self, aim: Rotation, degrees: f64) -> bool {
        self.body.rotation().is_near(aim, degrees)
    }

    pub fn is_aimed_at(&self, point: DVec3) -> bool {
        let distance = self.eye.distance(point).max(0.5);
        let aim = Rotation::towards(self.eye, point);
        self.is_aimed(aim, 0.3f64.atan2(distance).to_degrees())
    }

    pub fn can_hit(&self, bounds: &Aabb) -> bool {
        let view = self.body.rotation().view();
        let reach = self.body.attack_reach();
        let is_in_reach = match self.held().is_piercing {
            true => {
                let stab = [reach.min + reach.margin, reach.max - reach.margin];
                let [from, to] = stab.map(|reach| self.eye + view * reach);
                bounds.contains(from) || bounds.clip(from, to).is_some()
            }
            false => reach.contains(self.distance_to(bounds)),
        };
        is_in_reach && can_hit(self.region(), self.eye, view, reach.max + 3.0, bounds)
    }

    pub fn look(&mut self, aim: Rotation, pace: Pace) {
        self.look = Some((aim, pace));
    }

    pub fn look_at(&mut self, point: DVec3, pace: Pace) {
        self.look(Rotation::towards(self.eye, point), pace);
    }

    pub fn look_down(&mut self) -> Rotation {
        let aim = Rotation {
            x_rot: 88.0,
            ..self.body.rotation()
        };
        self.look(aim, Pace::Flick);
        aim
    }

    pub fn strike(&mut self, entity: i32) {
        self.body.attack(entity);
        let opponents = self.others.iter().chain([&self.target]);
        let mut opponents = opponents.filter(|other| other.id == entity).copied();
        let struck = opponents.next();
        self.striking
            .strike(self.tick, struck, self.rules, self.skill_level, self.random);
    }

    pub fn back_off(&mut self) {
        self.holds_keys = true;
        self.keys.forward = if self.style.retreats() { -1 } else { 0 };
    }

    pub fn delay(&self, quickest: u64, slowest: u64) -> u64 {
        quickest + ((slowest - quickest) as f64 * self.proficiency.slowness).round() as u64
    }

    pub fn is_click_lucky(&mut self) -> bool {
        self.random.f64() < 0.5 + 0.5 * self.proficiency.placement
    }

    pub fn placement_noise(&mut self) -> f64 {
        gaussian(self.random) * (1.0 - self.proficiency.placement) * 2.5
    }

    pub fn has_block(&self, pos: BlockPos, name: &str) -> bool {
        let state = self.region().block_state(pos);
        self.body.catalog().block_name(state) == name
    }

    pub fn has_entity_in(&self, bounds: &Aabb) -> bool {
        let own = self.player.bounds(self.body.motion());
        let mut entities = self.body.entities().iter();
        own.intersects(bounds)
            || entities.any(|entity| {
                let name = self.body.catalog().entity_name(entity.kind);
                let is_solid = entity.living.is_some() || name == "end_crystal";
                is_solid && entity.bounds.intersects(bounds)
            })
    }

    pub fn may_place(&self, pos: BlockPos) -> bool {
        self.rules.is_inside(pos.as_dvec3() + 0.5)
    }

    pub fn top_hit(&self, pos: BlockPos) -> Option<Hit> {
        let view = self.body.rotation().view();
        let hit = pick(self.region(), self.eye, view, self.body.reach())?;
        (hit.pos == pos && hit.side == Direction::Up).then_some(hit)
    }

    pub fn place_on(&mut self, pos: BlockPos) -> bool {
        self.look_at(top(pos), Pace::Flick);
        let hit = self.top_hit(pos);
        hit.is_some_and(|hit| self.is_click_lucky() && self.body.use_item_on(&hit))
    }
}

/// @agent claude-opus-5-6
pub(super) fn top(pos: BlockPos) -> DVec3 {
    pos.as_dvec3() + DVec3::new(0.5, 1.0, 0.5)
}
