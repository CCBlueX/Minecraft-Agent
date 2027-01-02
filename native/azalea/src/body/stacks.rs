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

use super::catalog::catalog;
use super::components::components;
use super::enchantments::Enchantments;
use super::limbs::effect;
use crate::blocks::Blocks;
use crate::motion::AttributeValues;
use azalea::core::game_type::GameMode;
use azalea::entity::inventory::Inventory;
use azalea::inventory::Menu;
use azalea::inventory::operations::{ClickOperation, PickupClick, QuickMoveClick, SwapClick};
use azalea::protocol::packets::game::ServerboundContainerClick;
use azalea::protocol::packets::game::s_container_click::HashedStack;
use azalea::registry::builtin::{Attribute, Potion};
use azalea::registry::holder::tags::TagContents;
use azalea::registry::item::components::{
    AttackRange, Damage, DataComponentTrait, MaxDamage, MobEffectDetails, PotionContents,
    Unbreakable,
};
use azalea::registry::item::{ItemComponentsExt, ItemStack};
use minecraft_agent::item::{
    self, Click, Components, Effect, EffectKind, Item, MAIN, MenuKind, OFFHAND, Stack,
    simulate_click,
};
use minecraft_agent::skills::AttackReach;
use std::sync::Arc;

/// What the facts of a stack hang on besides itself: what the server sent, and how fast a bare hand of its holder
/// attacks.
///
/// @agent claude-opus-5-6
#[derive(Clone, Debug)]
pub(crate) struct Context {
    pub enchantments: Enchantments,
    pub tags: Arc<TagContents>,
    pub attack_speed: f64,
}

impl Default for Context {
    fn default() -> Self {
        Self::new(&Enchantments::default(), &Blocks::default(), None)
    }
}

impl Context {
    pub fn new(
        enchantments: &Enchantments,
        blocks: &Blocks,
        holder: Option<&AttributeValues>,
    ) -> Self {
        let attack_speed = holder.and_then(|all| all.base(Attribute::AttackSpeed));
        Self {
            enchantments: enchantments.clone(),
            tags: Arc::clone(&blocks.tags),
            attack_speed: attack_speed.unwrap_or(4.0),
        }
    }

    pub fn is_same(&self, other: &Self) -> bool {
        Arc::ptr_eq(&self.tags, &other.tags)
            && self.enchantments.is_same(&other.enchantments)
            && self.attack_speed == other.attack_speed
    }
}

/// @agent claude-opus-5-6
#[derive(Clone, Default, PartialEq)]
struct Slot(ItemStack);

impl Stack for Slot {
    fn count(&self) -> u32 {
        self.0.count().max(0) as u32
    }

    fn set_count(&mut self, count: u32) {
        if let ItemStack::Present(data) = &mut self.0 {
            data.count = count as i32;
        }
    }

    fn is_same(&self, other: &Self) -> bool {
        match (&self.0, &other.0) {
            (ItemStack::Present(one), ItemStack::Present(other)) => {
                one.is_same_item_and_components(other)
            }
            _ => false,
        }
    }
}

/// @agent claude-opus-5-6
fn brewed(potion: Potion) -> &'static [(EffectKind, u8, u32)] {
    use EffectKind::{
        FireResistance, InstantHealth, Poison, Regeneration, Resistance, Slowness, Speed, Strength,
        Weakness,
    };
    match potion {
        Potion::Healing => &[(InstantHealth, 0, 1)],
        Potion::StrongHealing => &[(InstantHealth, 1, 1)],
        Potion::Strength => &[(Strength, 0, 3600)],
        Potion::LongStrength => &[(Strength, 0, 9600)],
        Potion::StrongStrength => &[(Strength, 1, 1800)],
        Potion::Swiftness => &[(Speed, 0, 3600)],
        Potion::LongSwiftness => &[(Speed, 0, 9600)],
        Potion::StrongSwiftness => &[(Speed, 1, 1800)],
        Potion::Regeneration => &[(Regeneration, 0, 900)],
        Potion::LongRegeneration => &[(Regeneration, 0, 1800)],
        Potion::StrongRegeneration => &[(Regeneration, 1, 450)],
        Potion::FireResistance => &[(FireResistance, 0, 3600)],
        Potion::LongFireResistance => &[(FireResistance, 0, 9600)],
        Potion::Poison => &[(Poison, 0, 900)],
        Potion::LongPoison => &[(Poison, 0, 1800)],
        Potion::StrongPoison => &[(Poison, 1, 432)],
        Potion::Slowness => &[(Slowness, 0, 1800)],
        Potion::LongSlowness => &[(Slowness, 0, 4800)],
        Potion::StrongSlowness => &[(Slowness, 3, 400)],
        Potion::Weakness => &[(Weakness, 0, 1800)],
        Potion::LongWeakness => &[(Weakness, 0, 4800)],
        Potion::TurtleMaster => &[(Slowness, 3, 400), (Resistance, 2, 400)],
        Potion::LongTurtleMaster => &[(Slowness, 3, 800), (Resistance, 2, 800)],
        Potion::StrongTurtleMaster => &[(Slowness, 5, 400), (Resistance, 3, 400)],
        _ => &[],
    }
}

/// The component of a stack, none where the stack lacks what its item comes with.
///
/// @agent claude-opus-5-6
pub(crate) fn component<T: DataComponentTrait>(stack: &ItemStack) -> Option<&T> {
    let mut patch = stack.component_patch().iter();
    let is_removed = patch.any(|(kind, component)| *kind == T::KIND && component.is_none());
    if is_removed {
        return None;
    }
    stack.get_component()
}

/// @agent claude-opus-5-6
pub(crate) fn next_damage_will_break(stack: &ItemStack) -> bool {
    let most = component::<MaxDamage>(stack);
    let damage = component::<Damage>(stack);
    let is_worn = most.zip(damage);
    let is_worn = is_worn.is_some_and(|(most, damage)| damage.amount >= most.amount - 1);
    is_worn && component::<Unbreakable>(stack).is_none()
}

/// @agent claude-opus-5-6
pub(crate) fn stack(stack: &ItemStack, context: &Context) -> item::ItemStack {
    if stack.is_empty() {
        let hand = item::ItemStack::default();
        let bare = catalog().components(&hand);
        let attack_speed = context.attack_speed as f32;
        let own = (bare.attack_speed != attack_speed).then(|| Components {
            attack_speed,
            ..bare.clone()
        });
        return item::ItemStack {
            components: own.map(Arc::new),
            ..hand
        };
    }
    let known = context.enchantments.levels(stack);
    let contents = component::<PotionContents>(stack);
    let effects: Vec<Effect> = contents.map_or_else(Vec::new, |contents| {
        let custom = contents.custom_effects.iter().filter_map(|custom| {
            let MobEffectDetails {
                amplifier,
                duration,
                ..
            } = custom.details;
            effect(custom.id, amplifier, duration)
        });
        let brewed = contents.potion.map_or(&[][..], brewed).iter();
        let brewed = brewed.map(|&(kind, amplifier, duration)| Effect {
            kind,
            amplifier,
            duration,
        });
        brewed.chain(custom).collect()
    });
    let item = Item(stack.kind() as u16);
    let own = components(stack, context);
    let default = catalog().facts(item).map(|facts| &facts.components);
    item::ItemStack {
        item,
        count: stack.count().max(0) as u32,
        damage: component::<Damage>(stack).map_or(0, |damage| damage.amount.max(0) as u32),
        enchantments: (!known.is_empty()).then(|| known.into()),
        effects: (!effects.is_empty()).then(|| effects.into()),
        components: (default != Some(&own)).then(|| own.into()),
    }
}

/// How far a hit lands: [`AttackRange`] of the weapon, else the attribute. Without a `game_mode` it is a mob's.
///
/// @agent claude-opus-5-6
pub(crate) fn attack_reach(
    range: Option<&AttackRange>,
    attributes: Option<&AttributeValues>,
    game_mode: Option<GameMode>,
) -> AttackReach {
    let Some(range) = range else {
        let max = attributes.and_then(|all| all.get(Attribute::EntityInteractionRange));
        return AttackReach {
            min: 0.0,
            max: max.unwrap_or(3.0),
            margin: 0.0,
        };
    };
    let (min, max) = match game_mode {
        Some(GameMode::Creative) => (range.min_creative_reach, range.max_creative_reach),
        Some(_) => (range.min_reach, range.max_reach),
        None => (
            range.min_reach * range.mob_factor,
            range.max_reach * range.mob_factor,
        ),
    };
    AttackReach {
        min: f64::from((min - range.hitbox_margin).max(0.0)),
        max: f64::from(max + range.hitbox_margin),
        margin: f64::from(range.hitbox_margin),
    }
}

/// @agent claude-opus-5-6
fn kind(menu: &Menu) -> MenuKind {
    match menu {
        Menu::Player(_) => MenuKind::Inventory,
        Menu::Crafting { .. } => MenuKind::Crafting,
        Menu::Furnace { .. } | Menu::Smoker { .. } | Menu::BlastFurnace { .. } => MenuKind::Furnace,
        Menu::Merchant { .. } => MenuKind::Merchant,
        _ => MenuKind::Container,
    }
}

/// @agent claude-opus-5-6
pub(super) fn menu(inventory: &Inventory, context: &Context) -> item::Menu {
    let menu = inventory.menu();
    item::Menu {
        kind: kind(menu),
        slots: menu
            .slots()
            .iter()
            .map(|slot| stack(slot, context))
            .collect(),
        carried: stack(&inventory.carried, context),
    }
}

/// @agent claude-opus-5-6
pub(super) fn slots(
    inventory: &Inventory,
    menu: &item::Menu,
    context: &Context,
) -> item::Inventory {
    let own = MAIN.map(|slot| menu.slots.get(menu.slot_of(slot)).cloned());
    let worn = (MAIN.end..=OFFHAND).map(|slot| {
        let slot = MenuKind::Inventory.slot_of(0, slot);
        let worn = inventory.inventory_menu.slot(slot);
        worn.map(|worn| stack(worn, context))
    });
    item::Inventory {
        slots: own.chain(worn).map(Option::unwrap_or_default).collect(),
        selected: usize::from(inventory.selected_hotbar_slot),
    }
}

/// @agent claude-opus-5-6
pub(super) fn click(inventory: &mut Inventory, click: Click) -> ServerboundContainerClick {
    let menu = inventory.menu();
    let mut slots: Vec<Slot> = menu.slots().iter().cloned().map(Slot).collect();
    let old = slots.clone();
    let mut carried = Slot(inventory.carried.clone());
    let max = |slot: &Slot| slot.0.max_stack_size().max(1) as u32;
    simulate_click(kind(menu), &mut slots, &mut carried, click, max);
    inventory.carried = carried.0;
    let changed = slots.into_iter().enumerate();
    let changed: Vec<(usize, Slot)> = changed.filter(|(slot, new)| old[*slot] != *new).collect();
    let menu = inventory.menu_mut();
    for (slot, new) in &changed {
        if let Some(slot) = menu.slot_mut(*slot) {
            *slot = new.0.clone();
        }
    }
    let operation = match click {
        Click::Left(slot) => PickupClick::Left {
            slot: Some(slot as u16),
        }
        .into(),
        Click::Outside => PickupClick::Left { slot: None }.into(),
        Click::Right(slot) => PickupClick::Right {
            slot: Some(slot as u16),
        }
        .into(),
        Click::QuickMove(slot) => QuickMoveClick::Left { slot: slot as u16 }.into(),
        Click::Swap { slot, hotbar } => ClickOperation::from(SwapClick {
            source_slot: slot as u16,
            target_slot: hotbar as u8,
        }),
    };
    ServerboundContainerClick {
        container_id: inventory.id,
        state_id: inventory.state_id,
        slot_num: operation.slot_num().map_or(-999, |slot| slot as i16),
        button_num: operation.button_num(),
        click_type: operation.click_type(),
        changed_slots: changed
            .iter()
            .map(|(slot, new)| (*slot as u16, HashedStack::from_item_stack(&new.0)))
            .collect(),
        carried_item: HashedStack::from_item_stack(&inventory.carried),
    }
}

/// @agent claude-opus-5-6
pub(super) fn close(inventory: &mut Inventory) {
    if let Some(menu) = inventory.container_menu.take() {
        let player = menu
            .player_slots_range()
            .zip(Menu::Player(Default::default()).player_slots_range());
        for (from, to) in player {
            let (from, to) = (menu.slot(from), inventory.inventory_menu.slot_mut(to));
            if let Some((from, to)) = from.zip(to) {
                *to = from.clone();
            }
        }
    }
    inventory.id = 0;
    inventory.container_menu_title = None;
}
