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

use super::blocks::is_open;
use super::danger::Afloat;
use super::farm::can_see_sky;
use super::job::Computing;
use super::{Agent, Hand, Obstacle, armor_score};
use crate::item::{Click, Item, ItemStack, MAIN, OFFHAND};
use crate::math::{BlockPos, DVec3, IVec3, block_pos};
use crate::navigation::{Ending, Flying, Gliding};
use crate::pathfinder::glide::Rockets;
use crate::pathfinder::route::{Goal, Near};
use crate::pathfinder::terrain::Terrain;
use crate::simulation::Input;
use crate::tick::next_tick;
use std::sync::Arc;

const TAKE_OFFS: u32 = 4;
const SHORE: i32 = 64;

/// @agent claude-opus-5-6
fn is_above_water(terrain: &Terrain, feet: BlockPos) -> bool {
    let region = terrain.region();
    terrain.is_standable(feet) && region.fluid_state(feet + IVec3::Y).is_empty()
}

/// @agent claude-opus-5-6
fn highest(terrain: &Terrain, column: BlockPos, max_y: i32) -> Option<BlockPos> {
    let region = terrain.region();
    let mut cells = (region.min_y()..max_y).rev().map(|y| column.with_y(y));
    cells.find(|pos| !is_open(region, *pos) || !region.fluid_state(*pos).is_empty())
}

/// @agent claude-opus-5-6
fn has_room(terrain: &Terrain, spot: BlockPos, max_y: i32) -> bool {
    let mut columns = (0..=2).flat_map(ring).map(|way| spot + way);
    columns.all(|column| highest(terrain, column, max_y).is_none_or(|top| top.y <= spot.y + 1))
}

/// @agent claude-opus-5-6
fn ring(radius: i32) -> impl Iterator<Item = IVec3> {
    (-radius..=radius).flat_map(move |x| {
        let step = match x.abs() == radius {
            true => 1,
            false => 2 * radius.max(1),
        };
        (-radius..=radius)
            .step_by(step as usize)
            .map(move |z| IVec3::new(x, 0, z))
    })
}

/// @agent claude-opus-5-6
struct TakeOff {
    terrain: Arc<Terrain>,
    from: BlockPos,
}

impl Goal for TakeOff {
    fn is_goal(&self, feet: BlockPos) -> bool {
        let region = self.terrain.region();
        let is_free = |cell| is_open(region, cell) && can_see_sky(region, cell);
        let mut around = ring(0).chain(ring(1)).map(|way| feet + way);
        self.terrain.is_standable(feet)
            && region.fluid_state(feet).is_empty()
            && is_free(feet + IVec3::Y * 3)
            && around.all(|pos| (1..=2).all(|y| is_free(pos + IVec3::Y * y)))
    }

    fn distance(&self, feet: BlockPos) -> f64 {
        if self.is_goal(feet) { 0.0 } else { 1.0 }
    }

    fn bounds(&self) -> Option<(BlockPos, BlockPos)> {
        let reach = IVec3::new(32, 24, 32);
        Some((self.from - reach, self.from + reach))
    }

    fn estimate(&self, _: BlockPos, _: &dyn Fn(IVec3) -> f64) -> f64 {
        0.0
    }
}

/// @agent claude-opus-5-6
fn landing(terrain: &Terrain, target: BlockPos) -> DVec3 {
    if is_above_water(terrain, target) || !terrain.is_known(target) {
        return terrain.feet(target);
    }
    let max_y = terrain.region().max_y();
    let surface = highest(terrain, target, max_y).filter(|top| terrain.is_water(*top));
    let (max_y, patience) = match surface {
        Some(surface) => (max_y.min(surface.y + 64), 24),
        None => (max_y, 6),
    };
    let mut nearest = None;
    for radius in 0..=SHORE {
        if nearest.is_some_and(|(found, _)| radius > found + patience) {
            break;
        }
        let tops = ring(radius).filter_map(|way| {
            let top = highest(terrain, target + way, max_y)?;
            let mut spots = [top + IVec3::Y, top].into_iter();
            spots.find(|spot| is_above_water(terrain, *spot))
        });
        let mut spots: Vec<_> = tops
            .filter(|spot| can_see_sky(terrain.region(), *spot))
            .collect();
        spots.sort_by_key(|spot| {
            let way = (*spot - target).abs();
            way.x + way.z
        });
        let open = spots.iter().find(|spot| has_room(terrain, **spot, max_y));
        if let Some(open) = open {
            return terrain.feet(*open);
        }
        nearest = nearest.or(spots.first().map(|spot| (radius, *spot)));
    }
    let shore = nearest.map(|(_, spot)| spot);
    terrain.feet(shore.or(surface).unwrap_or(target))
}

impl Agent {
    fn seek_landing(&self, target: BlockPos) -> Computing<DVec3> {
        let terrain = self.terrain();
        self.compute(move || landing(&terrain, target))
    }

    async fn landing(&self, target: BlockPos) -> DVec3 {
        let landing = self.seek_landing(target);
        loop {
            if let Some(landing) = landing.take() {
                return landing;
            }
            next_tick().await;
        }
    }

    pub async fn fly_to(&self, target: BlockPos) -> Result<(), Obstacle> {
        let can_fly = self.read(|body| body.motion().traits().can_fly);
        if can_fly {
            return self.fly(target).await;
        }
        let armor = self.wear_elytra()?;
        let ended = self.glide(target, armor.as_ref()).await;
        if let Some(armor) = armor {
            self.wear(|stack| stack.is_same(&armor));
        }
        ended
    }

    fn hovering(&self, target: BlockPos) -> DVec3 {
        let terrain = self.terrain();
        let region = terrain.region();
        let is_free = [target, target + IVec3::Y]
            .iter()
            .all(|pos| is_open(region, *pos));
        match is_free && terrain.is_known(target) {
            true => terrain.feet(target),
            false => landing(&terrain, target),
        }
    }

    async fn fly(&self, target: BlockPos) -> Result<(), Obstacle> {
        let speed = self.read(|body| body.motion().traits().flying_speed);
        let mut flight = Flying::new(self.hovering(target), 1.0, speed);
        let mut is_known = self.terrain().is_known(target);
        let mut search = None;
        loop {
            let (player, terrain) = (self.player(), self.terrain());
            if !self.is_alive() {
                return Err(Obstacle::Died);
            }
            if flight.is_lost() {
                return Err(Obstacle::NoWay(target));
            }
            if flight.has_arrived(&player, &terrain) {
                self.stand();
                return Ok(());
            }
            if !is_known && terrain.is_known(target) {
                is_known = true;
                flight.aim_at(self.hovering(target));
            }
            if let Some(next) = flight.next_search(&player, &terrain) {
                search = Some(self.compute(next));
            }
            if let Some(outcome) = search.as_ref().and_then(|search| search.take()) {
                flight.accept(outcome, &player);
            }
            let rotation = self.read(|body| body.rotation());
            self.press(flight.tick(&player, rotation, &terrain));
            next_tick().await;
        }
    }

    async fn glide(&self, target: BlockPos, armor: Option<&ItemStack>) -> Result<(), Obstacle> {
        self.tasks(|tasks| {
            if tasks.position::<Afloat>().is_none() {
                tasks.push(Afloat);
            }
        });
        let options = self.digging();
        for _ in 0..TAKE_OFFS {
            self.wear_elytra()?;
            let goal = TakeOff {
                terrain: self.terrain(),
                from: self.feet(),
            };
            if !goal.is_goal(self.feet())
                && self.walk_with(goal, options.clone()).await != Ending::Arrived
            {
                return Err(Obstacle::NoPlace("take-off"));
            }
            self.glide_once(target).await?;
            if self.player().is_fall_flying {
                self.doff_elytra(armor);
            }
            let center = self.landing(target).await;
            let distance = center.distance(self.player().pos);
            self.step(format!("landed {distance:.1} from {target}"));
            if distance < 1.5 {
                return Ok(());
            }
            let near = Near {
                center,
                radius: 1.0,
            };
            if distance < 64.0 && self.walk_with(near, options.clone()).await == Ending::Arrived {
                return Ok(());
            }
        }
        Err(Obstacle::NoWay(target))
    }

    async fn glide_once(&self, target: BlockPos) -> Result<(), Obstacle> {
        let rocket: Vec<Item> = self.catalog().item("firework_rocket").into_iter().collect();
        let mut flight = Gliding::new(self.landing(target).await, 1.0);
        let mut is_settled = is_above_water(&self.terrain(), target);
        let (mut search, mut shore) = (None, None);
        loop {
            let (player, terrain) = (self.player(), self.terrain());
            if !self.is_alive() {
                return Err(Obstacle::Died);
            }
            if flight.is_lost() {
                return Err(Obstacle::NoWay(target));
            }
            if flight.has_landed(&player, &terrain) {
                let sneak = player.on_ground;
                for _ in 0..5 {
                    let still = self.read(|body| body.rotation().still());
                    self.press(Input { sneak, ..still });
                    next_tick().await;
                }
                self.stand();
                return Ok(());
            }
            if !is_settled && terrain.is_known(target) && self.ticks().is_multiple_of(10) {
                shore = Some(self.seek_landing(target));
            }
            if let Some(landing) = shore.as_ref().and_then(|shore| shore.take()) {
                is_settled = terrain.is_standable(block_pos(landing));
                flight.aim_at(landing);
            }
            if let Some(next) = flight.next_search(&player, &terrain) {
                search = Some(self.compute(next));
            }
            if let Some(outcome) = search.as_ref().and_then(|search| search.take()) {
                flight.accept(outcome, &player);
            }
            let rockets = match self.hold(&rocket) {
                true => self.rockets(&rocket),
                false => Rockets::default(),
            };
            let motion = self.read(|body| body.motion().clone());
            self.press(flight.tick(&player, &motion, &terrain, rockets));
            if flight.fires_rocket() {
                self.act(|body| body.use_item(Hand::Main));
            }
            next_tick().await;
        }
    }

    fn rockets(&self, rocket: &[Item]) -> Rockets {
        let catalog = self.catalog();
        self.read(|body| {
            let inventory = body.inventory();
            let flight = catalog.components(inventory.held()).flight_duration;
            Rockets {
                left: inventory.count(rocket),
                burn_ticks: 10 * (1 + u32::from(flight)),
                boost_ticks: 0,
            }
        })
    }

    fn worn_glider(&self) -> Option<usize> {
        self.read(|body| {
            let (inventory, catalog) = (body.inventory(), body.catalog());
            let mut worn = MAIN.end..OFFHAND;
            worn.find(|slot| catalog.components(inventory.get(*slot)).is_glider)
        })
    }

    fn wear_elytra(&self) -> Result<Option<ItemStack>, Obstacle> {
        if self.worn_glider().is_some() {
            return Ok(None);
        }
        self.close_menu();
        let catalog = self.catalog();
        let replaced = self.wear(|stack| catalog.components(stack).is_glider);
        let replaced = replaced.ok_or_else(|| Obstacle::Missing("elytra".into()))?;
        Ok(Some(replaced).filter(|worn| armor_score(worn, &catalog).is_some()))
    }

    fn doff_elytra(&self, armor: Option<&ItemStack>) {
        self.close_menu();
        if armor.is_some_and(|armor| self.wear(|stack| stack.is_same(armor)).is_some()) {
            return;
        }
        if let Some(glider) = self.worn_glider() {
            self.act(|body| body.click(Click::QuickMove(body.menu().slot_of(glider))));
        }
    }

    fn wear(&self, is_wanted: impl Fn(&ItemStack) -> bool) -> Option<ItemStack> {
        self.act(|body| {
            let inventory = body.inventory();
            let (from, stack) = inventory.carried().find(|(_, stack)| is_wanted(stack))?;
            let worn = body.catalog().components(stack).slot?.index();
            let replaced = inventory.get(worn).clone();
            let [from, to] = [from, worn].map(|slot| body.menu().slot_of(slot));
            for slot in [from, to, from] {
                body.click(Click::Left(slot));
            }
            Some(replaced)
        })
    }
}
