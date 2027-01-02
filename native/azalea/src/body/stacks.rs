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

use crate::motion::AttributeValues;
use azalea::core::game_type::GameMode;
use azalea::entity::inventory::Inventory;
use azalea::inventory::Menu;
use azalea::inventory::operations::{ClickOperation, PickupClick, QuickMoveClick, SwapClick};
use azalea::protocol::packets::game::ServerboundContainerClick;
use azalea::protocol::packets::game::s_container_click::HashedStack;
use azalea::registry::builtin::{Attribute, Potion};
use azalea::registry::data;
use azalea::registry::item::components::{AttackRange, Damage, Enchantments, PotionContents};
use azalea::registry::item::{ItemComponentsExt, ItemStack};
use minecraft_agent::item::{
    self, Click, Effect, EffectKind, Enchantment, Item, MAIN, MenuKind, OFFHAND, Stack,
    simulate_click,
};
use minecraft_agent::skills::AttackReach;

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
fn enchantment(kind: &data::Enchantment) -> Option<Enchantment> {
    Some(match kind {
        data::Enchantment::Breach => Enchantment::Breach,
        data::Enchantment::Density => Enchantment::Density,
        data::Enchantment::Infinity => Enchantment::Infinity,
        data::Enchantment::WindBurst => Enchantment::WindBurst,
        data::Enchantment::Efficiency => Enchantment::Efficiency,
        data::Enchantment::FireAspect => Enchantment::FireAspect,
        data::Enchantment::Fortune => Enchantment::Fortune,
        data::Enchantment::Knockback => Enchantment::Knockback,
        data::Enchantment::Loyalty => Enchantment::Loyalty,
        data::Enchantment::Protection => Enchantment::Protection,
        data::Enchantment::Sharpness => Enchantment::Sharpness,
        data::Enchantment::SilkTouch => Enchantment::SilkTouch,
        _ => return None,
    })
}

/// @agent claude-opus-5-6
fn potion(contents: &PotionContents) -> Option<Effect> {
    let (kind, amplifier) = match contents.potion? {
        Potion::Healing => (EffectKind::InstantHealth, 0),
        Potion::StrongHealing => (EffectKind::InstantHealth, 1),
        Potion::Strength | Potion::LongStrength => (EffectKind::Strength, 0),
        Potion::StrongStrength => (EffectKind::Strength, 1),
        Potion::Swiftness | Potion::LongSwiftness => (EffectKind::Speed, 0),
        Potion::StrongSwiftness => (EffectKind::Speed, 1),
        _ => return None,
    };
    Some(Effect {
        kind,
        amplifier,
        duration: 0,
    })
}

/// @agent claude-opus-5-6
pub(crate) fn stack(stack: &ItemStack) -> item::ItemStack {
    if stack.is_empty() {
        return item::ItemStack::default();
    }
    let levels = stack.get_component::<Enchantments>();
    let levels = levels.iter().flat_map(|all| &all.levels);
    let mut enchantments: Vec<_> = levels
        .filter_map(|(kind, level)| Some((enchantment(kind)?, *level as u8)))
        .collect();
    enchantments.sort_unstable();
    let contents = stack.get_component::<PotionContents>();
    let potion = contents.and_then(potion);
    item::ItemStack {
        item: Item(stack.kind() as u16),
        count: stack.count().max(0) as u32,
        damage: stack
            .get_component::<Damage>()
            .map_or(0, |damage| damage.amount.max(0) as u32),
        enchantments: (!enchantments.is_empty()).then(|| enchantments.into()),
        potion: potion.map(|effect| [effect].into()),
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
pub(super) fn menu(inventory: &Inventory) -> item::Menu {
    let menu = inventory.menu();
    item::Menu {
        kind: kind(menu),
        slots: menu.slots().iter().map(stack).collect(),
        carried: stack(&inventory.carried),
    }
}

/// @agent claude-opus-5-6
pub(super) fn slots(inventory: &Inventory, menu: &item::Menu) -> item::Inventory {
    let own = MAIN.map(|slot| menu.slots.get(menu.slot_of(slot)).cloned());
    let worn = (MAIN.end..=OFFHAND).map(|slot| {
        let slot = MenuKind::Inventory.slot_of(0, slot);
        inventory.inventory_menu.slot(slot).map(stack)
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
