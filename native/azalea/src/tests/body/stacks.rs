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

use crate::body::stacks::attack_reach;
use azalea::core::game_type::GameMode;
use azalea::registry::builtin::ItemKind;
use azalea::registry::item::components::AttackRange;
use azalea::registry::item::{ItemComponentsExt, ItemStack};
use rstest::rstest;

/// @agent claude-opus-5-6
#[rstest]
#[case(Some(GameMode::Survival), 1.5, 5.5)]
#[case(Some(GameMode::Creative), 0.0, 8.5)]
#[case(None, 0.5, 3.0)]
fn a_weapon_reaches_as_far_as_its_stack_says(
    #[case] game_mode: Option<GameMode>,
    #[case] min: f64,
    #[case] max: f64,
) {
    let range = AttackRange {
        min_reach: 2.0,
        max_reach: 5.0,
        min_creative_reach: 0.25,
        max_creative_reach: 8.0,
        hitbox_margin: 0.5,
        mob_factor: 0.5,
    };
    let reach = attack_reach(Some(&range), None, game_mode);
    assert_eq!((reach.min, reach.max), (min, max));
}

/// @agent claude-opus-5-6
#[rstest]
#[case(ItemKind::DiamondSword, 0.0, 3.0)]
#[case(ItemKind::IronSpear, 1.875, 4.625)]
fn vanilla_weapons_keep_their_reach(#[case] weapon: ItemKind, #[case] min: f64, #[case] max: f64) {
    let held = ItemStack::from(weapon);
    let reach = attack_reach(held.get_component(), None, Some(GameMode::Survival));
    assert_eq!((reach.min, reach.max), (min, max));
}
