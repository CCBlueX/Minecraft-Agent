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

use super::{Hostile, Menace, way_out};
use crate::item::{Item, ItemStack, Recipe};
use crate::math::{BlockPos, DVec3};
use crate::pathfinder::route::Near;
use crate::skills::gather::{Prey, Resource};
use crate::skills::{Agent, Eat, Gear, Obstacle, weapon_score};
use crate::tick::{requires, wait_ticks, within};
use rustc_hash::FxHashMap;
use std::future::poll_fn;
use std::pin::Pin;
use std::sync::atomic::{AtomicU32, Ordering};
use std::sync::{Mutex, PoisonError};
use std::task::Poll;

const HURT: f32 = 0.4;
const HUNGRY: u8 = 8;
const ESCAPES: u32 = 4;
const FORGINGS: u32 = 8;
const STANDOFFS: u32 = 3;

/// @agent claude-opus-5-6
#[derive(Clone, Debug, PartialEq)]
enum Need {
    Breathe,
    Escape(Vec<DVec3>),
    Fight(i32),
    Heal,
    Rest,
    Food(Prey, Item),
    Weapon,
}

/// @agent claude-opus-5-6
#[derive(Default)]
struct Memory {
    escapes: Mutex<FxHashMap<i32, u32>>,
    standoffs: Mutex<FxHashMap<i32, u32>>,
    forgings: AtomicU32,
    healed_in_vain: Mutex<Option<(f32, u8)>>,
}

impl Memory {
    fn escapes_from(&self, id: i32) -> u32 {
        let escapes = self.escapes.lock().unwrap_or_else(PoisonError::into_inner);
        escapes.get(&id).copied().unwrap_or(0)
    }

    fn note_escape(&self, id: i32) {
        let mut escapes = self.escapes.lock().unwrap_or_else(PoisonError::into_inner);
        *escapes.entry(id).or_insert(0) += 1;
    }

    fn is_out_of_reach(&self, hostile: &Hostile) -> bool {
        let standoffs = self
            .standoffs
            .lock()
            .unwrap_or_else(PoisonError::into_inner);
        hostile.distance > 4.0 && standoffs.get(&hostile.id).copied().unwrap_or(0) >= STANDOFFS
    }

    fn can_heal(&self, health: f32, food_level: u8) -> bool {
        let vain = self.healed_in_vain.lock();
        let mut vain = vain.unwrap_or_else(PoisonError::into_inner);
        if health > HURT {
            *vain = None;
        }
        vain.is_none_or(|(least, food)| health > least || food_level > food)
    }

    fn note_vain_heal(&self, health: f32, food_level: u8) {
        let vain = self.healed_in_vain.lock();
        *vain.unwrap_or_else(PoisonError::into_inner) = Some((health, food_level));
    }

    fn note_standoff(&self, id: i32) {
        let mut standoffs = self
            .standoffs
            .lock()
            .unwrap_or_else(PoisonError::into_inner);
        *standoffs.entry(id).or_insert(0) += 1;
    }
}

/// @agent claude-opus-5-6
async fn interrupted<T>(
    work: &mut (impl Future<Output = T> + Unpin),
    mut need: impl FnMut() -> Option<Need>,
) -> Result<T, Need> {
    poll_fn(|context| match need() {
        Some(need) => Poll::Ready(Err(need)),
        None => Pin::new(&mut *work).poll(context).map(Ok),
    })
    .await
}

impl Agent {
    pub fn survive<T>(&self, work: impl Future<Output = T>) -> impl Future<Output = T> {
        let mut work = Box::pin(work);
        async move {
            self.tasks(|tasks| {
                if tasks.position::<Eat>().is_none() {
                    tasks.push(Eat::default());
                }
                if tasks.position::<Gear>().is_none() {
                    tasks.push(Gear::default());
                }
            });
            let memory = Memory::default();
            loop {
                let need = || self.danger(&memory).or_else(|| self.want(&memory));
                match interrupted(&mut work, need).await {
                    Ok(result) => return result,
                    Err(need) => self.meet(need, &memory).await,
                }
            }
        }
    }

    fn on_guard<T>(
        &self,
        work: impl Future<Output = T>,
        memory: &Memory,
    ) -> impl Future<Output = T> {
        let mut work = Box::pin(work);
        async move {
            loop {
                match interrupted(&mut work, || self.danger(memory)).await {
                    Ok(result) => return result,
                    Err(need) => self.ward_off(need, memory).await,
                }
            }
        }
    }

    pub fn hostiles(&self, radius: f64) -> Vec<Hostile> {
        let (terrain, eye) = (self.terrain(), self.eye());
        self.read(|body| {
            let region = terrain.region();
            Hostile::around(region, body.catalog(), eye, body.entities(), radius)
        })
    }

    fn is_armed(&self) -> bool {
        self.read(|body| {
            let mut carried = body.inventory().carried();
            carried.any(|(_, stack)| weapon_score(stack, body.catalog()) > 1.0)
        })
    }

    fn danger(&self, memory: &Memory) -> Option<Need> {
        let (health, is_up) = self.read(|body| {
            let vitals = body.vitals();
            (
                vitals.health_share(),
                vitals.is_alive() && !vitals.is_sleeping,
            )
        });
        if !is_up {
            return None;
        }
        if self.is_short_of_air() {
            return Some(Need::Breathe);
        }
        let is_dark = self.is_dark_outside();
        let mut near = self.hostiles(16.0);
        near.retain(|hostile| {
            hostile.distance < hostile.menace.range(is_dark) && !memory.is_out_of_reach(hostile)
        });
        let nearest = near.first()?;
        let has_creeper = near.iter().any(|hostile| hostile.menace == Menace::Creeper);
        let is_tired = memory.escapes_from(nearest.id) >= ESCAPES;
        let is_even = near.len() <= if health > 0.8 { 2 } else { 1 };
        let is_near = nearest.menace != Menace::Archer || nearest.distance < 5.0;
        let can_win = self.is_armed() && is_even && is_near && health > HURT || is_tired;
        if can_win && !has_creeper {
            return Some(Need::Fight(nearest.id));
        }
        let can_ignore =
            nearest.menace == Menace::Archer && nearest.distance > 10.0 && health >= 0.9;
        if can_ignore {
            return None;
        }
        Some(Need::Escape(
            near.iter().map(|hostile| hostile.pos).collect(),
        ))
    }

    fn want(&self, memory: &Memory) -> Option<Need> {
        let (health, food_level, is_up, has_food) = self.read(|body| {
            let vitals = body.vitals();
            let catalog = body.catalog();
            let mut carried = body.inventory().carried();
            let has_food = carried.any(|(_, stack)| catalog.components(stack).nutrition > 1);
            let is_up = vitals.is_alive() && !vitals.is_sleeping;
            (vitals.health_share(), vitals.food_level, is_up, has_food)
        });
        if !is_up || self.is_resting() {
            return None;
        }
        let can_heal = memory.can_heal(health, food_level);
        if health <= HURT && can_heal && (has_food || food_level >= 18) {
            return Some(Need::Heal);
        }
        let has_morning = || self.read(|body| body.environment().day_ticks > 0);
        if self.is_dark_outside() && has_morning() {
            return self.is_under_sky().then_some(Need::Rest);
        }
        let can_forge = memory.forgings.load(Ordering::Relaxed) < FORGINGS;
        if can_forge && self.weapon_recipe().is_some() {
            return Some(Need::Weapon);
        }
        if food_level > HUNGRY || has_food {
            return None;
        }
        self.game_near().map(|(prey, drop)| Need::Food(prey, drop))
    }

    fn weapon_recipe(&self) -> Option<Recipe> {
        if self.is_armed() {
            return None;
        }
        let recipes = self.recipes();
        let (recipe, has_table) = self.read(|body| {
            let (inventory, catalog) = (body.inventory(), body.catalog());
            let has = |name| {
                let item = catalog.item(name);
                item.is_some_and(|item| inventory.count(&[item]) > 0)
            };
            if body.menu().is_open() {
                return None;
            }
            let has_parts = |recipe: &&Recipe| {
                let mut parts = recipe.ingredients().into_iter();
                parts.all(|(items, count)| inventory.count(&items) >= count)
            };
            let mut made = recipes.of(catalog.item("stone_sword")?).iter();
            let recipe = made.find(has_parts)?.clone();
            Some((recipe, has("crafting_table")))
        })?;
        let has_table = || has_table || self.find_station("crafting_table").is_some();
        let iron = self.state_of(Resource::Iron)?;
        let can_mine = self.read(|body| {
            let mut carried = body.inventory().carried();
            carried.any(|(_, stack)| body.drops_for(stack, iron))
        });
        let can_craft = can_mine && (!recipe.needs_table() || has_table());
        can_craft.then_some(recipe)
    }

    async fn craft_weapon(&self) {
        if let Some(recipe) = self.weapon_recipe() {
            self.step("craft a sword");
            let _ = self.craft(&recipe, 1).await;
        }
    }

    fn show(&self, hostiles: &[Hostile]) -> String {
        let pos = self.player().pos;
        self.read(|body| {
            let names = hostiles.iter().map(|hostile| {
                let name = body.catalog().entity_name(hostile.kind);
                format!("{name} {:.0}", hostile.pos.distance(pos))
            });
            let names: Vec<String> = names.collect();
            format!("{} at health {}", names.join(", "), body.vitals().health)
        })
    }

    fn game_near(&self) -> Option<(Prey, Item)> {
        let pos = self.player().pos;
        let catalog = self.catalog();
        ["beef", "porkchop", "mutton"].into_iter().find_map(|drop| {
            let (prey, item) = (Prey::with(drop)?, catalog.item(drop)?);
            let prey_near = self.nearest_prey(prey, &Default::default())?;
            (prey_near.distance_to(pos) < 32.0).then_some((prey, item))
        })
    }

    async fn meet(&self, need: Need, memory: &Memory) {
        match need {
            Need::Breathe | Need::Escape(_) | Need::Fight(_) => self.ward_off(need, memory).await,
            Need::Heal => {
                self.step("shut in to heal");
                let state =
                    || self.read(|body| (body.vitals().health_share(), body.vitals().food_level));
                let (before, _) = state();
                self.on_guard(self.heal(), memory).await;
                let (health, food_level) = state();
                if health <= before {
                    memory.note_vain_heal(health, food_level);
                }
            }
            Need::Rest => {
                self.step("spend the night");
                self.on_guard(self.spend_night(), memory).await;
            }
            Need::Weapon => {
                memory.forgings.fetch_add(1, Ordering::Relaxed);
                self.on_guard(self.craft_weapon(), memory).await;
            }
            Need::Food(prey, drop) => {
                self.step(format!("hungry, hunt {}", prey.name));
                let hunt = within(900, self.hunt(prey, drop, 3));
                let _ = self.on_guard(hunt, memory).await;
            }
        }
    }

    async fn ward_off(&self, need: Need, memory: &Memory) {
        self.stop_walking();
        self.act(|body| body.stop_destroying());
        self.close_menu();
        match need {
            Need::Breathe => self.breathe().await,
            Need::Fight(id) => {
                self.step(format!("fight {}", self.show(&self.hostiles(16.0))));
                self.hold_weapon();
                let is_bearable = || {
                    let near = self.hostiles(6.0);
                    let mut others = near.iter();
                    let has_creeper = others.any(|other| other.menace == Menace::Creeper);
                    let health = self.read(|body| body.vitals().health_share());
                    !has_creeper && (health > HURT * 0.75 || health <= 0.0)
                };
                let fought = requires(is_bearable, within(300, self.fight(id))).await;
                if fought == Some(None) || fought == Some(Some(Err(Obstacle::Escaped))) {
                    memory.note_standoff(id);
                }
                if fought.flatten() != Some(Ok(())) && self.is_alive() {
                    memory.note_escape(id);
                    self.stop_walking();
                    self.escape(memory).await;
                }
            }
            _ => self.escape(memory).await,
        }
    }

    async fn escape(&self, memory: &Memory) {
        for _ in 0..6 {
            let near = self.hostiles(16.0);
            let Some(nearest) = near.first().filter(|_| self.is_alive()) else {
                return;
            };
            memory.note_escape(nearest.id);
            let dangers: Vec<DVec3> = near.iter().map(|hostile| hostile.pos).collect();
            let Some(to) = way_out(&self.terrain(), self.feet(), &dangers) else {
                let is_close = nearest.distance < 3.5 && nearest.menace != Menace::Creeper;
                if is_close {
                    self.hold_weapon();
                    let _ = within(40, self.fight(nearest.id)).await;
                } else {
                    memory.note_standoff(nearest.id);
                    self.step(format!("shut in from {}", self.show(&near)));
                    self.shut_in(&dangers).await;
                }
                return;
            };
            self.step(format!("escape to {to} from {}", self.show(&near)));
            within(60, self.run_to(to)).await;
        }
    }

    async fn run_to(&self, pos: BlockPos) {
        let near = Near {
            center: pos.as_dvec3() + DVec3::new(0.5, 0.0, 0.5),
            radius: 1.5,
        };
        self.walk_to(near).await;
        wait_ticks(1).await;
    }

    pub(in crate::skills) fn hold_weapon(&self) {
        let weapon = self.read(|body| {
            let catalog = body.catalog();
            let score = |stack: &ItemStack| weapon_score(stack, catalog);
            body.inventory().best_slot(score)
        });
        if let Some(weapon) = weapon {
            self.hold_slot(weapon);
        }
    }
}
