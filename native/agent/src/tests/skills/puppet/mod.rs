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

mod theater;

pub use theater::Theater;

use crate::item::{
    Catalog, Click, Inventory, Item, ItemStack, MAIN, Menu, MenuKind, OFFHAND, Recipes,
};
use crate::math::{Aabb, BlockPos, DVec3, block_pos};
use crate::navigation::{self, Hit, Rotation};
use crate::simulation::{Input, Motion, Player};
use crate::skills::{AttackReach, Body, Entity, Hand, Living, Screen, Vitals};
use crate::testing::{AIR, BED, BLUE_ICE, COBWEB, HONEY, LOG, SLIME, STONE, WOOL, world};
use crate::tests::item::{catalog_with, item, recipes, stack};
use crate::world::{Environment, Mechanics, World};
use std::sync::{Arc, LazyLock};

pub const ZOMBIE: u16 = 3;
pub const CREEPER: u16 = 4;
pub const GHAST: u16 = 5;
pub const IRON_ORE: u16 = BLUE_ICE;
pub const TABLE: u16 = SLIME;
pub const FURNACE: u16 = HONEY;

const MIN: BlockPos = BlockPos::new(-32, 0, -32);
const MAX: BlockPos = BlockPos::new(31, 63, 31);
const DROPS: [(u16, &str, &str); 6] = [
    (STONE, "stone", "cobblestone"),
    (LOG, "oak_log", "oak_log"),
    (IRON_ORE, "iron_ore", "raw_iron"),
    (TABLE, "crafting_table", "crafting_table"),
    (FURNACE, "furnace", "furnace"),
    (WOOL, "white_wool", "white_wool"),
];

/// @agent claude-opus-5-6
pub struct Puppet {
    pub inventory: Inventory,
    pub menu: Menu,
    pub vitals: Vitals,
    pub entities: Vec<Entity>,
    pub day_time: u64,
    pub environment: Environment,
    pub recipes: Arc<Recipes>,
    pub actions: Vec<String>,
    pub screen: Screen,
    world: World,
    pub player: Player,
    pub motion: Motion,
    input: Input,
    using: Option<u32>,
    destroying: Option<(BlockPos, u32)>,
    burning: u32,
    cooking: u32,
    pub stall: Option<(usize, usize)>,
    pub reach: f64,
    pub attack_reach: AttackReach,
    pub attack_strength: f32,
}

/// @agent claude-opus-5-6
pub fn catalog() -> &'static Arc<Catalog> {
    static CATALOG: LazyLock<Arc<Catalog>> = LazyLock::new(|| {
        let world = world(Mechanics::V26_4_1, BlockPos::ZERO, BlockPos::ZERO, |_| AIR);
        let mut names = vec!["".into(); world.registry().blocks().len()];
        names[0] = "air".into();
        for (state, name, _) in DROPS {
            names[usize::from(world.registry().state(state).block)] = name.into();
        }
        for (state, name) in [(BED, "red_bed"), (COBWEB, "cobweb")] {
            names[usize::from(world.registry().state(state).block)] = name.into();
        }
        catalog_with(
            names,
            &["item", "cow", "sheep", "zombie", "creeper", "ghast"],
        )
    });
    &CATALOG
}

/// @agent claude-opus-5-6
pub fn drops_for(block: &str, stack: &ItemStack) -> bool {
    let pickaxes = [
        "wooden_pickaxe",
        "stone_pickaxe",
        "iron_pickaxe",
        "diamond_pickaxe",
    ];
    let least = match block {
        "stone" | "furnace" | "coal_ore" => 0,
        "iron_ore" => 1,
        "gold_ore" | "diamond_ore" => 2,
        _ => return true,
    };
    let name = catalog().name(stack.item);
    pickaxes[least..].contains(&name)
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

    pub fn meet(&mut self, kind: u16, pos: DVec3) {
        self.entities.push(Entity {
            id: self.entities.len() as i32 + 1,
            kind,
            pos,
            delta_movement: DVec3::ZERO,
            rotation: Rotation::default(),
            on_ground: true,
            owner: None,
            bounds: Aabb::new(
                pos - DVec3::new(0.3, 0.0, 0.3),
                pos + DVec3::new(0.3, 1.9, 0.3),
            ),
            eye_height: 1.62,
            has_custom_name: false,
            item: None,
            living: Some(Box::new(Living {
                health: 20.0,
                is_enemy: [ZOMBIE, CREEPER, GHAST].contains(&kind),
                ..Living::default()
            })),
        });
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

    fn sell(&mut self, click: Click, page: usize, slot: usize) {
        if click == Click::Left(page) {
            self.menu.slots[slot] = stack("white_wool", 16);
        } else if click == Click::Left(slot) && !self.menu.slots[slot].is_empty() {
            self.set_slot(0, stack("iron_ingot", 6));
            self.set_slot(1, stack("white_wool", 16));
        }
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
        let made = recipes().all().iter().find(|recipe| {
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

    fn shrink(&mut self, slot: usize) {
        let stack = &mut self.menu.slots[slot];
        *stack = match stack.count {
            0 | 1 => ItemStack::default(),
            count => ItemStack::new(stack.item, count - 1),
        };
    }

    fn cook(&mut self) {
        if self.menu.kind != MenuKind::Furnace {
            return;
        }
        let recipes = Arc::clone(&self.recipes);
        let Some(smelting) = recipes.smelted(self.menu.slots[0].item) else {
            return;
        };
        if self.burning == 0 {
            self.burning = catalog().components(&self.menu.slots[1]).burn_ticks;
            self.shrink(1);
        }
        if self.burning == 0 {
            return;
        }
        (self.burning, self.cooking) = (self.burning - 1, self.cooking + 1);
        if self.cooking == smelting.ticks {
            self.cooking = 0;
            self.shrink(0);
            let count = self.menu.slots[2].count + smelting.count;
            self.menu.slots[2] = ItemStack::new(smelting.result, count);
        }
    }

    fn tick(&mut self) {
        self.cook();
        let region = self.world.region(MIN, MAX);
        self.player.tick(&region, &self.motion, &self.input);
        let can_glide = (MAIN.end..OFFHAND).any(|slot| {
            let worn = self.inventory.get(slot);
            catalog().components(worn).is_glider
        });
        self.player.is_fall_flying &= !self.player.on_ground && can_glide;
        self.day_time += 1;
        let air = &mut self.vitals.air_supply;
        *air = match self.player.is_eye_in_water {
            true => *air - 1,
            false => (*air + 4).min(300),
        };
        if let Some(ticks) = &mut self.using {
            *ticks += 1;
            if *ticks == catalog().components(self.inventory.held()).consume_ticks {
                self.using = None;
                self.eat();
            }
        }
    }

    fn eat(&mut self) {
        self.vitals.food_level += 5;
        let held = self.inventory.selected;
        let mut eaten = self.inventory.get(held).clone();
        eaten.count -= 1;
        self.set_slot(held, eaten);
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

    fn reach(&self) -> f64 {
        self.reach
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
    fn screen(&self) -> &Screen {
        &self.screen
    }

    fn id(&self) -> i32 {
        0
    }

    fn catalog(&self) -> &Arc<Catalog> {
        catalog()
    }

    fn recipes(&self) -> &Arc<Recipes> {
        &self.recipes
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

    fn environment(&self) -> Environment {
        Environment {
            is_dark_outside: (12_600..23_400).contains(&(self.day_time % 24_000)),
            ..self.environment
        }
    }

    fn cooldown(&self, _: usize) -> u32 {
        0
    }

    fn attack_reach(&self) -> AttackReach {
        self.attack_reach
    }

    fn entity_reach(&self) -> f64 {
        3.0
    }

    fn attack_strength(&self) -> f32 {
        self.attack_strength
    }

    fn is_using_item(&self) -> bool {
        self.using.is_some()
    }

    fn destroy_ticks(&self, _: usize, _: u16) -> f32 {
        10.0
    }

    fn drops_for(&self, stack: &ItemStack, state: u16) -> bool {
        drops_for(
            catalog().block_name(self.world.registry().state(state)),
            stack,
        )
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
        if let Some((page, slot)) = self.stall
            && self.menu.kind == MenuKind::Container
        {
            self.sell(click, page, slot);
            return;
        }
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
        if self.stall.is_some() {
            self.open(MenuKind::Container, 54);
        }
    }

    fn use_item(&mut self, _: Hand) -> bool {
        let components = catalog().components(self.inventory.held());
        if components.nutrition > 0 && components.consume_ticks == 0 {
            self.eat();
        } else {
            self.using = Some(0);
        }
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
