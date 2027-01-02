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

use crate::item::{
    Catalog, Components, Effect, EffectKind, Inventory, Item, ItemFacts, ItemKind, ItemStack,
    OFFHAND,
};
use crate::math::{Aabb, DVec3};
use crate::navigation::Rotation;
use crate::skills::Entity;
use crate::testing::{CHARGED_ANCHOR, COBWEB, OBSIDIAN, PLANKS, RESPAWN_ANCHOR, STONE, registry};
use crate::world::Mechanics;
use std::sync::{Arc, LazyLock};

const ITEMS: [(&str, f32, f32); 32] = [
    ("air", 0.0, 0.0),
    ("iron_sword", 6.0, -2.4),
    ("diamond_sword", 7.0, -2.4),
    ("netherite_sword", 8.0, -2.4),
    ("iron_axe", 9.0, -3.1),
    ("diamond_axe", 9.0, -3.0),
    ("netherite_axe", 10.0, -3.0),
    ("mace", 6.0, -3.4),
    ("bow", 0.0, 0.0),
    ("arrow", 0.0, 0.0),
    ("fishing_rod", 0.0, 0.0),
    ("golden_apple", 0.0, 0.0),
    ("shield", 0.0, 0.0),
    ("totem_of_undying", 0.0, 0.0),
    ("wind_charge", 0.0, 0.0),
    ("ender_pearl", 0.0, 0.0),
    ("end_crystal", 0.0, 0.0),
    ("obsidian", 0.0, 0.0),
    ("respawn_anchor", 0.0, 0.0),
    ("glowstone", 0.0, 0.0),
    ("cobweb", 0.0, 0.0),
    ("oak_planks", 0.0, 0.0),
    ("oak_log", 0.0, 0.0),
    ("water_bucket", 0.0, 0.0),
    ("lava_bucket", 0.0, 0.0),
    ("splash_potion", 0.0, 0.0),
    ("cooked_beef", 0.0, 0.0),
    ("mushroom_stew", 0.0, 0.0),
    ("bowl", 0.0, 0.0),
    ("snowball", 0.0, 0.0),
    ("iron_chestplate", 0.0, 0.0),
    ("netherite_chestplate", 0.0, 0.0),
];
const ENTITIES: [&str; 8] = [
    "player",
    "end_crystal",
    "arrow",
    "fishing_bobber",
    "ender_pearl",
    "snowball",
    "splash_potion",
    "wind_charge",
];
const BLOCKS: [(u16, &str); 7] = [
    (0, "air"),
    (STONE, "stone"),
    (COBWEB, "cobweb"),
    (OBSIDIAN, "obsidian"),
    (RESPAWN_ANCHOR, "respawn_anchor"),
    (CHARGED_ANCHOR, "respawn_anchor"),
    (PLANKS, "oak_planks"),
];

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Armor {
    None,
    Iron,
    Netherite,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
pub struct Kit {
    pub items: &'static [(&'static str, u32)],
    pub armor: Armor,
    pub has_old_combat: bool,
    pub has_instant_soup: bool,
    pub is_harmless: bool,
    pub blast_weight: f64,
}

/// @agent claude-opus-5-6
pub fn catalog() -> &'static Arc<Catalog> {
    static CATALOG: LazyLock<Arc<Catalog>> = LazyLock::new(|| {
        let registry = registry(Mechanics::V26_4_1);
        let mut blocks = vec!["".into(); registry.blocks().len()];
        for (state, name) in BLOCKS {
            blocks[usize::from(registry.state(state).block)] = name.into();
        }
        let items = ITEMS.map(|(name, attack_damage, attack_speed)| ItemFacts {
            name: name.into(),
            is_building_block: matches!(name, "oak_planks" | "oak_log"),
            components: Components {
                max_stack: 64,
                attack_damage,
                attack_speed: 4.0 + attack_speed,
                disable_blocking_ticks: if name.ends_with("_axe") { 100 } else { 0 },
                blocks_attacks: name == "shield",
                disable_cooldown_scale: 1.0,
                is_arrow: name == "arrow",
                is_healing: name == "golden_apple",
                protects_from_death: name == "totem_of_undying",
                nutrition: if name == "golden_apple" { 4 } else { 0 },
                consume_ticks: match name {
                    "golden_apple" | "mushroom_stew" => 32,
                    _ => 0,
                },
                ..Components::default()
            },
        });
        let entities = ENTITIES.map(Into::into);
        Arc::new(Catalog::new(items.into(), blocks, entities.into()))
    });
    &CATALOG
}

/// @agent claude-opus-5-6
pub(super) fn kind(stack: &ItemStack) -> ItemKind {
    catalog().kind(stack)
}

/// @agent claude-opus-5-6
pub(super) fn components(stack: &ItemStack) -> &Components {
    catalog().components(stack)
}

/// @agent claude-opus-5-6
pub(super) fn item(name: &str) -> Item {
    catalog().item(name).expect("the arena knows its items")
}

/// @agent claude-opus-5-6
pub(super) fn entity(
    id: i32,
    name: &str,
    pos: DVec3,
    delta_movement: DVec3,
    width: f64,
    height: f64,
) -> Entity {
    let kind = ENTITIES.iter().position(|other| *other == name);
    let half = DVec3::new(width / 2.0, 0.0, width / 2.0);
    Entity {
        id,
        kind: kind.expect("the arena knows its entities") as u16,
        pos,
        delta_movement,
        rotation: Rotation::default(),
        on_ground: false,
        owner: None,
        bounds: Aabb::new(pos - half, pos + half + DVec3::Y * height),
        eye_height: height as f32 * 0.85,
        has_custom_name: false,
        item: None,
        living: None,
    }
}

/// @agent claude-opus-5-6
fn stack(name: &str, count: u32) -> ItemStack {
    let effect = |kind, duration| {
        let effects = [Effect {
            kind,
            amplifier: 1,
            duration,
        }];
        (item("splash_potion"), Some(effects.into()))
    };
    let (item, effects) = match name {
        "strong_healing" => effect(EffectKind::InstantHealth, 1),
        "strong_strength" => effect(EffectKind::Strength, 1800),
        "strong_swiftness" => effect(EffectKind::Speed, 1800),
        name => (item(name), None),
    };
    ItemStack {
        effects,
        ..ItemStack::new(item, count)
    }
}

impl Kit {
    pub const fn new(items: &'static [(&'static str, u32)]) -> Self {
        Self {
            items,
            armor: Armor::Iron,
            has_old_combat: false,
            has_instant_soup: false,
            is_harmless: false,
            blast_weight: 0.0,
        }
    }

    pub(super) fn inventory(&self) -> Inventory {
        let mut inventory = Inventory::default();
        let mut stacks: Vec<ItemStack> = Vec::new();
        for (name, count) in self.items {
            match *name {
                "mushroom_stew" => stacks.extend((0..*count).map(|_| stack(name, 1))),
                name => stacks.push(stack(name, *count)),
            }
        }
        let held_off = [ItemKind::Totem, ItemKind::Shield];
        let off_hand = held_off.iter().find_map(|wanted| {
            let mut stacks = stacks.iter();
            stacks.position(|stack| kind(stack) == *wanted)
        });
        if let Some(index) = off_hand {
            inventory.slots[OFFHAND] = ItemStack::new(stacks[index].item, 1);
            stacks[index].count -= 1;
            if stacks[index].count == 0 {
                stacks.remove(index);
            }
        }
        for (slot, stack) in inventory.slots.iter_mut().zip(stacks) {
            *slot = stack;
        }
        inventory
    }
}

impl Armor {
    pub(super) fn reduce(self, damage: f64) -> f64 {
        let (armor, toughness) = match self {
            Self::None => (0.0, 0.0),
            Self::Iron => (15.0, 0.0),
            Self::Netherite => (20.0, 12.0),
        };
        let kept = armor - damage / (2.0 + toughness / 4.0);
        damage * (1.0 - kept.clamp(armor * 0.2, 20.0) / 25.0)
    }

    pub(super) fn knockback_resistance(self) -> f64 {
        if self == Self::Netherite { 0.4 } else { 0.0 }
    }

    pub(super) fn chestplate(self) -> ItemStack {
        match self {
            Self::None => ItemStack::default(),
            Self::Iron => stack("iron_chestplate", 1),
            Self::Netherite => stack("netherite_chestplate", 1),
        }
    }
}
