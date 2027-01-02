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

use crate::entity::{Entity, Vitals};
use crate::error::{Error, guard};
use crate::item::{Components, Effect, Enchantment, ItemStack, Span, Stacks};
use crate::memory::{array, free, get, get_mut, write};
use minecraft_agent::item::{Catalog, Inventory, OFFHAND};
use minecraft_agent::skills;
use minecraft_agent::world::Environment;
use std::fmt::{self, Display, Formatter};
use std::sync::Arc;

/// @agent claude-opus-5-6
pub struct Senses {
    pub catalog: Arc<Catalog>,
    pub vitals: skills::Vitals,
    pub environment: Environment,
    pub inventory: Inventory,
    pub entities: Vec<skills::Entity>,
}

impl Senses {
    fn show(
        &mut self,
        vitals: &Vitals,
        selected: u32,
        entities: &[Entity],
        stacks: &Stacks,
    ) -> Result<(), Error> {
        let own = Span {
            start: 0,
            count: OFFHAND as u32 + 1,
        };
        vitals.show(stacks, &mut self.vitals)?;
        self.environment = vitals.into();
        self.inventory.selected = selected as usize;
        let own = own.of(stacks.stacks, "inventory slots")?;
        for (stack, shown) in own.iter().zip(&mut self.inventory.slots) {
            stacks.show(stack, shown)?;
        }
        self.entities
            .resize_with(entities.len(), skills::Entity::default);
        for (entity, shown) in entities.iter().zip(&mut self.entities) {
            entity.show(stacks, shown)?;
        }
        Ok(())
    }
}

impl Display for Senses {
    fn fmt(&self, f: &mut Formatter<'_>) -> fmt::Result {
        writeln!(f, "{:?}", self.vitals)?;
        writeln!(f, "{:?}", self.environment)?;
        writeln!(f, "holds {}", self.inventory.selected)?;
        let slots = self.inventory.slots.iter().enumerate();
        for (slot, stack) in slots.filter(|(_, stack)| !stack.is_empty()) {
            writeln!(f, "{slot}: {} {stack:?}", self.catalog.name(stack.item))?;
        }
        for entity in &self.entities {
            writeln!(f, "{} {entity:?}", self.catalog.entity_name(entity.kind))?;
        }
        Ok(())
    }
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_senses_new(catalog: *const Arc<Catalog>, out: *mut *mut Senses) -> i32 {
    guard(|| unsafe {
        let out = get_mut(out, "the senses")?;
        let senses = Senses {
            catalog: get(catalog, "the catalog")?.clone(),
            vitals: skills::Vitals::default(),
            environment: Environment::default(),
            inventory: Inventory::default(),
            entities: Vec::new(),
        };
        *out = Box::into_raw(Box::new(senses));
        Ok(0)
    })
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_senses_show(
    senses: *mut Senses,
    vitals: *const Vitals,
    selected: u32,
    entities: *const Entity,
    entity_count: u32,
    stacks: *const ItemStack,
    stack_count: u32,
    components: *const Components,
    component_count: u32,
    enchantments: *const Enchantment,
    enchantment_count: u32,
    effects: *const Effect,
    effect_count: u32,
) -> i32 {
    guard(|| unsafe {
        let senses = get_mut(senses, "the senses")?;
        let catalog = Arc::clone(&senses.catalog);
        let stacks = Stacks {
            catalog: &catalog,
            stacks: array(stacks, stack_count, "the stacks")?,
            components: array(components, component_count, "the components")?,
            enchantments: array(enchantments, enchantment_count, "the enchantments")?,
            effects: array(effects, effect_count, "the effects")?,
        };
        let entities = array(entities, entity_count, "the entities")?;
        let vitals = get(vitals, "the vitals")?;
        senses.show(vitals, selected, entities, &stacks)?;
        Ok(0)
    })
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_senses_text(
    senses: *const Senses,
    buffer: *mut u8,
    capacity: u32,
) -> i32 {
    guard(|| unsafe {
        let text = get(senses, "the senses")?.to_string();
        write(&text, buffer, capacity)
    })
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_senses_free(senses: *mut Senses) -> i32 {
    unsafe { free(senses) }
}
