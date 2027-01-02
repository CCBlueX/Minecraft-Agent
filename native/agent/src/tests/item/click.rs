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

use super::{catalog, stack};
use crate::item::{Click, ItemStack, Menu, MenuKind};

/// @agent claude-opus-5-6
fn menu(kind: MenuKind, len: usize, filled: &[(usize, &str, u32)]) -> Menu {
    let mut slots = vec![ItemStack::default(); len];
    for (slot, name, count) in filled {
        slots[*slot] = stack(name, *count);
    }
    Menu {
        kind,
        slots,
        carried: ItemStack::default(),
    }
}

/// @agent claude-opus-5-6
fn click(menu: &mut Menu, clicks: &[Click]) {
    for click in clicks {
        menu.click(*click, catalog());
    }
}

/// @agent claude-opus-5-6
#[test]
fn right_clicks_halve_and_lay_one() {
    let mut menu = menu(MenuKind::Inventory, 46, &[(36, "oak_planks", 7)]);
    click(
        &mut menu,
        &[Click::Right(36), Click::Right(1), Click::Right(2)],
    );
    assert_eq!(menu.carried, stack("oak_planks", 2));
    assert_eq!(menu.slots[36], stack("oak_planks", 3));
    assert_eq!(menu.slots[1], stack("oak_planks", 1));
    click(&mut menu, &[Click::Left(36)]);
    assert_eq!(menu.slots[36], stack("oak_planks", 5));
    assert!(menu.carried.is_empty());
}

/// @agent claude-opus-5-6
#[test]
fn a_full_stack_takes_no_more() {
    let filled = [(9, "coal", 60), (10, "coal", 10), (11, "stick", 1)];
    let mut menu = menu(MenuKind::Inventory, 46, &filled);
    click(&mut menu, &[Click::Left(10), Click::Left(9)]);
    assert_eq!(menu.slots[9].count, 64);
    assert_eq!(menu.carried, stack("coal", 6));
    click(&mut menu, &[Click::Left(11)]);
    assert_eq!(menu.slots[11], stack("coal", 6));
    assert_eq!(menu.carried, stack("stick", 1));
}

/// @agent claude-opus-5-6
#[test]
fn taking_a_result_uses_one_of_each_cell() {
    let filled = [(0, "stick", 4), (1, "oak_planks", 2), (4, "oak_planks", 1)];
    let mut menu = menu(MenuKind::Crafting, 46, &filled);
    click(&mut menu, &[Click::Left(0)]);
    assert_eq!(menu.carried, stack("stick", 4));
    assert_eq!(menu.slots[1].count, 1);
    assert!(menu.slots[4].is_empty() && menu.slots[0].is_empty());
}

/// @agent claude-opus-5-6
#[test]
fn a_quick_move_fills_stacks_first() {
    let filled = [(3, "coal", 20), (40, "coal", 50), (62, "stick", 1)];
    let mut menu = menu(MenuKind::Container, 63, &filled);
    click(&mut menu, &[Click::QuickMove(3)]);
    assert_eq!(menu.slots[40].count, 64);
    assert_eq!(menu.slots[61], stack("coal", 6));
    assert!(menu.slots[3].is_empty());
    click(&mut menu, &[Click::QuickMove(62)]);
    assert_eq!(menu.slots[0], stack("stick", 1));
}

/// @agent claude-opus-5-6
#[test]
fn a_swap_goes_by_hotbar_number() {
    let filled = [(3, "coal", 2), (39 - 9 + 6, "stick", 1)];
    let mut menu = menu(MenuKind::Furnace, 39, &filled);
    click(&mut menu, &[Click::Swap { slot: 3, hotbar: 6 }]);
    assert_eq!(menu.slots[36], stack("coal", 2));
    assert_eq!(menu.slots[3], stack("stick", 1));
}
