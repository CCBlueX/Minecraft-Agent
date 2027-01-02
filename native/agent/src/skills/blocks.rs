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

use super::agent::Agent;
use super::body::Body;
use crate::item::{Click, HOTBAR, Inventory, Item, ItemStack};
use crate::math::{Aabb, BlockPos, DVec3, Direction, block_pos};
use crate::navigation::{Ending, Hit, find_visible, pick};
use crate::pathfinder::route::{Goal, Near};
use crate::tick::{next_tick, tick_within, within};
use crate::world::{BlockFlag, BlockKind, Region};

const DROP_TICKS: u32 = 6;

/// @agent claude-opus-5-6
enum Aim {
    On(Hit),
    Turning,
    Hidden,
}

/// @agent claude-opus-5-6
struct Digging<'a>(&'a Agent);

impl Drop for Digging<'_> {
    fn drop(&mut self) {
        self.0.act(|body| body.stop_destroying());
    }
}

/// @agent claude-opus-5-6
pub(super) fn is_open(region: &Region, pos: BlockPos) -> bool {
    let state = region.block_state(pos);
    state.is(BlockFlag::Air) || state.is(BlockFlag::Replaceable)
}

/// @agent claude-opus-5-6
pub(super) fn spare_slot(inventory: &Inventory, body: &dyn Body) -> usize {
    let worth = |slot: &usize| {
        let stack = inventory.get(*slot);
        let facts = body.catalog().facts(stack.item);
        match facts {
            _ if stack.is_empty() => 0,
            Some(facts) if facts.max_damage > 0 => 3,
            Some(facts) if facts.nutrition > 0 => 2,
            _ => 1,
        }
    };
    HOTBAR.min_by_key(worth).unwrap_or(0)
}

impl Agent {
    pub fn feet(&self) -> BlockPos {
        block_pos(self.player().pos)
    }

    pub fn hold(&self, items: &[Item]) -> bool {
        self.act(|body| {
            let inventory = body.inventory();
            let Some(slot) = inventory.slot_of(items) else {
                return false;
            };
            if HOTBAR.contains(&slot) {
                body.select(slot);
                return true;
            }
            if body.menu().is_open() {
                return false;
            }
            let hotbar = spare_slot(inventory, body);
            let slot = body.menu().slot_of(slot);
            body.click(Click::Swap { slot, hotbar });
            body.select(hotbar);
            true
        })
    }

    fn aim(&self, is_wanted: impl Fn(&Hit) -> bool, targets: &[(BlockPos, &[Direction])]) -> Aim {
        let (terrain, eye) = (self.terrain(), self.eye());
        let (view, reach) = self.read(|body| (body.rotation().view(), body.reach()));
        let region = terrain.region();
        if let Some(hit) = pick(region, eye, view, reach).filter(is_wanted) {
            self.stand();
            return Aim::On(hit);
        }
        let hits = targets
            .iter()
            .filter_map(|(pos, sides)| find_visible(region, eye, *pos, sides, reach));
        let nearest = hits.min_by(|one, other| {
            let distance = |hit: &Hit| hit.point.distance_squared(eye);
            distance(one).total_cmp(&distance(other))
        });
        nearest.map_or(Aim::Hidden, |hit| {
            self.look_at(hit.point);
            Aim::Turning
        })
    }

    pub async fn break_block(&self, pos: BlockPos) -> bool {
        let state = self.terrain().region().state_id(pos);
        let ticks = self.read(|body| {
            let slots = HOTBAR.map(|slot| body.destroy_ticks(slot, state));
            slots.fold(f32::INFINITY, f32::min)
        });
        if !ticks.is_finite() {
            return false;
        }
        let digging = Digging(self);
        let mut hidden = 0;
        let ticks = ticks * self.player().destroy_slowdown();
        let is_broken = within((ticks * 3.0) as u32 + 40, async {
            loop {
                if self.terrain().region().state_id(pos) != state {
                    return true;
                }
                match self.aim(|hit| hit.pos == pos, &[(pos, &Direction::ALL)]) {
                    Aim::On(hit) => self.act(|body| {
                        body.hold_tool(pos);
                        body.destroy(&hit);
                    }),
                    Aim::Turning => {}
                    Aim::Hidden => {
                        hidden += 1;
                        if hidden > 3 {
                            return false;
                        }
                    }
                }
                next_tick().await;
            }
        });
        let is_broken = is_broken.await;
        drop(digging);
        is_broken.unwrap_or(false)
    }

    pub async fn place_block(&self, pos: BlockPos, items: &[Item]) -> bool {
        self.place(pos, || self.hold(items)).await
    }

    pub(super) async fn place(&self, pos: BlockPos, hold: impl Fn() -> bool) -> bool {
        if !hold() {
            return false;
        }
        let before = self.terrain().region().state_id(pos);
        let is_placed = within(30, async {
            let mut delay = 0;
            loop {
                let terrain = self.terrain();
                let region = terrain.region();
                if region.state_id(pos) != before {
                    return true;
                }
                let supports = Direction::ALL.map(|side| (pos + side.step(), [side.opposite()]));
                let is_support = |pos: BlockPos| {
                    !is_open(region, pos) && !region.block(pos).is(BlockKind::Interactive)
                };
                let mut targets: Vec<(BlockPos, &[Direction])> = supports
                    .iter()
                    .filter(|(beside, _)| is_support(*beside))
                    .map(|(beside, sides)| (*beside, &sides[..]))
                    .collect();
                targets.push((pos, &Direction::ALL));
                let is_wanted = |hit: &Hit| {
                    hit.pos == pos || hit.pos + hit.side.step() == pos && is_support(hit.pos)
                };
                let cell = Aabb::BLOCK.moved(pos.as_dvec3());
                let is_free =
                    self.read(|body| !body.player().bounds(body.motion()).intersects(&cell));
                let aim = self.aim(is_wanted, &targets);
                if let (Aim::On(hit), true, 0) = (&aim, is_free, delay)
                    && self.act(|body| body.use_item_on(hit))
                {
                    delay = 8;
                }
                delay = delay.max(1) - 1;
                next_tick().await;
            }
        });
        is_placed.await.unwrap_or(false)
    }

    pub async fn use_block(&self, pos: BlockPos, sides: &[Direction]) -> bool {
        let is_used = within(10, async {
            loop {
                let is_wanted = |hit: &Hit| hit.pos == pos && sides.contains(&hit.side);
                if let Aim::On(hit) = self.aim(is_wanted, &[(pos, sides)])
                    && self.act(|body| body.use_item_on(&hit))
                {
                    return true;
                }
                next_tick().await;
            }
        });
        is_used.await.unwrap_or(false)
    }

    pub async fn open_block(&self, pos: BlockPos) -> bool {
        if !self.walk_into_reach(pos, &Direction::ALL).await {
            return false;
        }
        let has_items = || self.read(|body| body.inventory().carried().next().is_some());
        let had_items = has_items();
        let is_shown = || {
            let is_open = self.read(|body| body.menu().is_open());
            is_open && (has_items() || !had_items)
        };
        for _ in 0..4 {
            if self.use_block(pos, &Direction::ALL).await && tick_within(10, is_shown).await {
                return true;
            }
        }
        false
    }

    pub fn close_menu(&self) {
        self.act(|body| {
            if body.menu().is_open() {
                body.close_menu();
            }
        });
    }

    fn nearest_drop(&self, items: &[Item], radius: f64, skipped: &[i32]) -> Option<(i32, DVec3)> {
        let pos = self.player().pos;
        self.read(|body| {
            let drops = body.entities().iter().filter(|entity| {
                let fits = |item: &ItemStack| body.inventory().has_room_for(item, body.catalog());
                let is_wanted = |item: &&ItemStack| items.contains(&item.item) && fits(item);
                let is_near = entity.distance_to(pos) < radius;
                is_near
                    && !skipped.contains(&entity.id)
                    && entity.item.as_ref().filter(is_wanted).is_some()
            });
            let nearest =
                drops.min_by(|one, other| one.distance_to(pos).total_cmp(&other.distance_to(pos)));
            nearest.map(|entity| (entity.id, entity.pos))
        })
    }

    pub async fn pick_up(&self, items: &[Item], radius: f64) -> u32 {
        let count = || self.read(|body| body.inventory().count(items));
        let before = count();
        let mut skipped = Vec::new();
        let is_dropped = || count() > before || self.nearest_drop(items, radius, &[]).is_some();
        tick_within(DROP_TICKS, is_dropped).await;
        while let Some((id, center)) = self.nearest_drop(items, radius, &skipped) {
            let near = Near {
                center,
                radius: 0.9,
            };
            let is_taken =
                || self.read(|body| body.entities().iter().all(|entity| entity.id != id));
            let is_there = near.is_goal(self.feet()) || {
                let walk = self.walk_with(near, self.digging());
                within(200, walk).await == Some(Ending::Arrived)
            };
            if !is_there || !tick_within(30, is_taken).await {
                skipped.push(id);
            }
        }
        count().saturating_sub(before)
    }

    pub fn count(&self, items: &[Item]) -> u32 {
        self.read(|body| body.inventory().count(items))
    }

    pub fn has(&self, items: &[Item], count: u32) -> bool {
        self.count(items) >= count
    }

    pub fn has_room(&self) -> bool {
        self.read(|body| body.inventory().empty_slots() > 0)
    }
}
