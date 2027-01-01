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

use crate::item::{Catalog, Click, Inventory, Item, ItemStack, MAIN, Menu, MenuKind, OFFHAND};
use crate::math::{BlockPos, DVec3, block_pos};
use crate::navigation::{self, Hit, Rotation};
use crate::pathfinder::terrain::{Passage, Rules, Terrain};
use crate::simulation::{Input, Motion, MotionTraits, Player};
use crate::skills::{Agent, Body, Entity, Hand, Vitals};
use crate::testing::{AIR, BLUE_ICE, HONEY, ICE, SLIME, STONE, world};
use crate::tests::item::{catalog_with, item, stack};
use crate::world::{Mechanics, World};
use std::future::Future;
use std::sync::{Arc, LazyLock};

pub const LOG: u16 = ICE;
pub const IRON_ORE: u16 = BLUE_ICE;
pub const TABLE: u16 = SLIME;
pub const FURNACE: u16 = HONEY;

const MIN: BlockPos = BlockPos::new(-32, 0, -32);
const MAX: BlockPos = BlockPos::new(31, 63, 31);
const DROPS: [(u16, &str, &str); 5] = [
    (STONE, "stone", "cobblestone"),
    (LOG, "oak_log", "oak_log"),
    (IRON_ORE, "iron_ore", "raw_iron"),
    (TABLE, "crafting_table", "crafting_table"),
    (FURNACE, "furnace", "furnace"),
];

/// @agent claude-opus-5-6
pub struct Puppet {
    pub inventory: Inventory,
    pub menu: Menu,
    pub vitals: Vitals,
    pub entities: Vec<Entity>,
    pub day_time: u64,
    pub actions: Vec<String>,
    world: World,
    player: Player,
    motion: Motion,
    input: Input,
    using: Option<u32>,
    destroying: Option<(BlockPos, u32)>,
}

/// @agent claude-opus-5-6
pub struct Theater {
    pub agent: Agent,
    pub terrain: Arc<Terrain>,
}

/// @agent claude-opus-5-6
fn catalog() -> &'static Arc<Catalog> {
    static CATALOG: LazyLock<Arc<Catalog>> = LazyLock::new(|| {
        let world = world(Mechanics::V26_4_1, BlockPos::ZERO, BlockPos::ZERO, |_| AIR);
        let mut names = vec!["".into(); world.registry().blocks().len()];
        names[0] = "air".into();
        for (state, name, _) in DROPS {
            names[usize::from(world.registry().state(state).block)] = name.into();
        }
        catalog_with(names, &["item", "cow", "sheep"])
    });
    &CATALOG
}

impl Theater {
    pub fn new(feet: BlockPos, state_at: impl Fn(BlockPos) -> u16) -> Self {
        let world = world(Mechanics::V26_4_1, MIN, MAX, state_at);
        let rules = Arc::new(Rules::vanilla(world.registry()));
        let terrain = Terrain::new(world.region(MIN, MAX), rules, Passage::default());
        let puppet = Puppet {
            inventory: Inventory::default(),
            menu: Menu {
                slots: vec![ItemStack::default(); OFFHAND + 6],
                ..Menu::default()
            },
            vitals: Vitals {
                health: 20.0,
                max_health: 20.0,
                food_level: 20,
                ..Vitals::default()
            },
            entities: Vec::new(),
            day_time: 1000,
            actions: Vec::new(),
            world,
            player: Player::standing_at(feet.as_dvec3() + DVec3::new(0.5, 0.0, 0.5)),
            motion: Motion::new(Mechanics::V26_4_1, MotionTraits::default()),
            input: Input::default(),
            using: None,
            destroying: None,
        };
        Self {
            agent: Agent::new(puppet),
            terrain: Arc::new(terrain),
        }
    }

    pub fn on_stone() -> Self {
        Self::new(BlockPos::new(0, 11, 0), |pos| match pos.y {
            0..=10 => STONE,
            _ => AIR,
        })
    }

    pub fn puppet<T>(&self, change: impl FnOnce(&mut Puppet) -> T) -> T {
        let changed = self.agent.body(change);
        changed.expect("the body is a puppet")
    }

    pub fn give(&self, items: &[(usize, &str, u32)]) {
        self.puppet(|puppet| {
            for (slot, name, count) in items {
                puppet.set_slot(*slot, stack(name, *count));
            }
        });
    }

    pub fn tick(&mut self) {
        self.agent
            .tick(&self.terrain, |_, search| Some(search.run()));
        let revision = self.puppet(|puppet| {
            puppet.tick();
            let region = puppet.world.region(MIN, MAX);
            (puppet.world.revision() > 0).then_some(region)
        });
        if let Some(region) = revision {
            self.terrain = Arc::new(self.terrain.update(region));
        }
    }

    pub fn play<T, F>(&mut self, max_ticks: usize, run: impl FnOnce(Agent) -> F) -> T
    where
        T: Clone + Send + 'static,
        F: Future<Output = T> + Send + 'static,
    {
        let result = Arc::new(std::sync::Mutex::new(None));
        let shown = Arc::clone(&result);
        let run = run(self.agent.clone());
        let run = self.agent.start(|_| async move {
            let value = run.await;
            *shown.lock().expect("one thread") = Some(value);
        });
        for _ in 0..max_ticks {
            self.tick();
            if run.is_done() {
                break;
            }
        }
        let value = result.lock().expect("one thread").take();
        value.unwrap_or_else(|| panic!("no end: {:?}", self.agent.take_steps()))
    }

    pub fn count(&self, name: &str) -> u32 {
        self.puppet(|puppet| puppet.inventory.count(&[item(name)]))
    }
}

impl Puppet {
    pub fn set_slot(&mut self, slot: usize, stack: ItemStack) {
        let shown = self.menu.slot_of(slot);
        if let Some(place) = self.menu.slots.get_mut(shown) {
            *place = stack.clone();
        }
        self.inventory.slots[slot] = stack;
    }

    pub fn state(&self, pos: BlockPos) -> u16 {
        self.world.state_id(pos)
    }

    pub fn set_block(&mut self, pos: BlockPos, state: u16) {
        let block = self.world.set_block(pos, state, None);
        block.expect("the block is inside the world");
    }

    fn add(&mut self, name: &str) {
        let new = stack(name, 1);
        let fits = |slot: &usize| {
            let stack = self.inventory.get(*slot);
            stack.is_same(&new) && stack.count < 64
        };
        let slot = MAIN.clone().find(fits);
        let slot = slot.or_else(|| {
            MAIN.clone()
                .find(|slot| self.inventory.get(*slot).is_empty())
        });
        let slot = slot.expect("the puppet has room");
        let count = self.inventory.get(slot).count + 1;
        self.set_slot(slot, stack(name, count));
    }

    fn open(&mut self, kind: MenuKind, own: usize) {
        let mut menu = Menu {
            kind,
            slots: vec![ItemStack::default(); own + MAIN.len()],
            carried: ItemStack::default(),
        };
        for slot in MAIN {
            let shown = menu.slot_of(slot);
            menu.slots[shown] = self.inventory.get(slot).clone();
        }
        self.menu = menu;
    }

    fn take_all(&mut self) {
        while let Some((_, mut cells)) = self.menu.kind.grid()
            && !self.menu.slots[0].is_empty()
        {
            let made = self.menu.slots[0].clone();
            let name = catalog().name(made.item);
            (0..made.count).for_each(|_| self.add(name));
            for slot in cells.by_ref() {
                let count = self.menu.slots[slot].count.saturating_sub(1);
                let item = self.menu.slots[slot].item;
                self.menu.slots[slot] = match count {
                    0 => ItemStack::default(),
                    count => ItemStack::new(item, count),
                };
            }
            self.craft();
        }
    }

    fn craft(&mut self) {
        let Some((width, cells)) = self.menu.kind.grid() else {
            return;
        };
        let filled: Vec<(usize, Item)> = cells
            .enumerate()
            .filter(|(_, slot)| !self.menu.slots[*slot].is_empty())
            .map(|(cell, slot)| (cell, self.menu.slots[slot].item))
            .collect();
        let catalog = catalog();
        let recipes = catalog.items(|_| true).into_iter();
        let mut recipes = recipes.flat_map(|item| catalog.recipes().of(item));
        let made = recipes.find(|recipe| {
            let cells = recipe.cells.iter().enumerate();
            let cells = cells.filter_map(|(cell, items)| {
                let cell = cell / recipe.width * width + cell % recipe.width;
                Some((cell, items.as_ref()?))
            });
            let cells: Vec<_> = cells.collect();
            recipe.width <= width
                && cells.len() == filled.len()
                && cells
                    .iter()
                    .zip(&filled)
                    .all(|((cell, items), (at, item))| cell == at && items.contains(item))
        });
        self.menu.slots[0] = made.map_or_else(ItemStack::default, |recipe| {
            ItemStack::new(recipe.result, recipe.count)
        });
    }

    fn tick(&mut self) {
        let region = self.world.region(MIN, MAX);
        self.player.tick(&region, &self.motion, &self.input);
        if let Some(ticks) = &mut self.using {
            *ticks += 1;
            if *ticks == 32 {
                self.using = None;
                self.vitals.food_level += 5;
                let held = self.inventory.selected;
                let mut eaten = self.inventory.get(held).clone();
                eaten.count -= 1;
                self.set_slot(held, eaten);
            }
        }
    }
}

impl navigation::Body for Puppet {
    fn player(&self) -> &Player {
        &self.player
    }

    fn motion(&self) -> &Motion {
        &self.motion
    }

    fn rotation(&self) -> Rotation {
        Rotation {
            y_rot: self.input.y_rot,
            x_rot: self.input.x_rot,
        }
    }

    fn press(&mut self, input: &Input) {
        self.input = *input;
    }

    fn hold_tool(&mut self, _: BlockPos) {}

    fn destroy(&mut self, hit: &Hit) {
        let ticks = match self.destroying {
            Some((pos, ticks)) if pos == hit.pos => ticks + 1,
            _ => 0,
        };
        self.destroying = Some((hit.pos, ticks));
        if ticks == 10 {
            let state = self.state(hit.pos);
            self.set_block(hit.pos, AIR);
            if let Some((_, _, drop)) = DROPS.iter().find(|(block, ..)| *block == state) {
                self.add(drop);
            }
        }
    }

    fn stop_destroying(&mut self) {
        self.destroying = None;
    }

    fn hold_block(&mut self) -> bool {
        self.inventory.held().item == item("cobblestone")
    }

    fn use_item_on(&mut self, hit: &Hit) -> bool {
        match self.state(hit.pos) {
            TABLE => self.open(MenuKind::Crafting, 10),
            FURNACE => self.open(MenuKind::Furnace, 3),
            _ => {
                let held = self.inventory.held().clone();
                let name = catalog().name(held.item);
                let placed = DROPS.iter().find(|(_, _, drop)| *drop == name);
                if let Some((state, ..)) = placed {
                    let pos = hit.pos + hit.side.step();
                    assert_ne!(pos, block_pos(self.player.pos));
                    self.set_block(pos, *state);
                    let left = ItemStack::new(held.item, held.count - 1);
                    self.set_slot(self.inventory.selected, left);
                }
            }
        }
        true
    }
}

impl Body for Puppet {
    fn id(&self) -> i32 {
        0
    }

    fn catalog(&self) -> &Arc<Catalog> {
        catalog()
    }

    fn vitals(&self) -> &Vitals {
        &self.vitals
    }

    fn inventory(&self) -> &Inventory {
        &self.inventory
    }

    fn menu(&self) -> &Menu {
        &self.menu
    }

    fn entities(&self) -> &[Entity] {
        &self.entities
    }

    fn day_time(&self) -> u64 {
        self.day_time
    }

    fn attack_strength(&self) -> f32 {
        1.0
    }

    fn is_using_item(&self) -> bool {
        self.using.is_some()
    }

    fn is_on_cooldown(&self, _: Item) -> bool {
        false
    }

    fn destroy_ticks(&self, _: usize, _: u16) -> f32 {
        10.0
    }

    fn break_ticks(&self) -> Arc<[f32]> {
        vec![10.0; self.world.registry().states().len()].into()
    }

    fn placeable_blocks(&self) -> u32 {
        self.inventory.count(&[item("cobblestone")])
    }

    fn select(&mut self, slot: usize) {
        self.inventory.selected = slot;
    }

    fn click(&mut self, click: Click) {
        if click == Click::QuickMove(0) && self.menu.kind.grid().is_some() {
            self.take_all();
            return;
        }
        self.menu.click(click, catalog());
        for slot in MAIN {
            self.inventory.slots[slot] = self.menu.slots[self.menu.slot_of(slot)].clone();
        }
        if !self.menu.is_open() {
            for slot in MAIN.end..=OFFHAND {
                self.inventory.slots[slot] = self.menu.slots[self.menu.slot_of(slot)].clone();
            }
        }
        self.craft();
    }

    fn close_menu(&mut self) {
        self.menu = Menu {
            slots: vec![ItemStack::default(); OFFHAND + 6],
            ..Menu::default()
        };
        for slot in 0..=OFFHAND {
            let shown = self.menu.slot_of(slot);
            self.menu.slots[shown] = self.inventory.get(slot).clone();
        }
    }

    fn attack(&mut self, entity: i32) {
        self.actions.push(format!("attack {entity}"));
    }

    fn interact(&mut self, entity: i32, _: DVec3) {
        self.actions.push(format!("interact {entity}"));
    }

    fn use_item(&mut self, _: Hand) -> bool {
        self.using = Some(0);
        true
    }

    fn release_item(&mut self) {
        self.using = None;
    }

    fn swing(&mut self) {
        self.actions.push("swing".into());
    }

    fn leave_bed(&mut self) {
        self.vitals.is_sleeping = false;
    }

    fn chat(&mut self, message: &str) {
        self.actions.push(message.into());
    }
}
