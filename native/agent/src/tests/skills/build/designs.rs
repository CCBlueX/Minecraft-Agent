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

use super::{palette, state};
use crate::item::{Catalog, ItemFacts};
use crate::math::{BlockPos, Direction};
use crate::skills::{Blueprint, Design, Palette, StateText, Way, ways};
use rstest::rstest;

const ITEMS: [&str; 9] = [
    "air",
    "stone",
    "oak_log",
    "oak_slab",
    "oak_stairs",
    "oak_door",
    "torch",
    "furnace",
    "repeater",
];

/// @agent claude-opus-5-6
fn catalog() -> Catalog {
    let facts = ITEMS.map(|name| ItemFacts {
        name: name.into(),
        max_stack: 64,
        max_damage: 0,
        nutrition: 0,
        attack_damage: 1.0,
        attack_speed: 4.0,
        is_building_block: false,
    });
    Catalog::new(facts.into(), Vec::new(), Vec::new())
}

/// @agent claude-opus-5-6
fn design(palette: &Palette, name: &str, values: &[(&str, &str)]) -> Design {
    let design = Design::new(palette, &catalog(), state(palette, name, values));
    design.expect("a design")
}

/// @agent claude-opus-5-6
#[rstest]
#[case("oak_log", &[("axis", "y")], Way::on(|face| matches!(face, Direction::Up | Direction::Down)))]
#[case("oak_slab", &[("type", "top")], Way { upper: Some(true), ..Way::ANY })]
#[case("oak_stairs", &[("facing", "east"), ("half", "top")], Way { upper: Some(true), ..Way::looking(Direction::East) })]
#[case("furnace", &[("facing", "east")], Way::looking(Direction::West))]
#[case("torch", &[], Way::on(|face| face == Direction::Up))]
#[case("wall_torch", &[("facing", "north")], Way::on(|face| face == Direction::North))]
fn a_block_is_placed_its_way(
    #[case] name: &str,
    #[case] values: &[(&str, &str)],
    #[case] way: Way,
) {
    assert_eq!(ways(&StateText::new(name, values)), [way]);
}

/// @agent claude-opus-5-6
#[test]
fn a_door_is_opened_after_it_is_placed() {
    let palette = palette();
    let open = [
        ("facing", "east"),
        ("half", "lower"),
        ("hinge", "left"),
        ("open", "true"),
    ];
    let shut = [open[0], open[1], open[2], ("open", "false")];
    let other = [open[0], open[1], ("hinge", "right"), open[3]];
    let door = design(&palette, "oak_door", &open);
    let shut = state(&palette, "oak_door", &shut);
    assert!(door.is_placed(shut) && !door.is_finished(shut));
    assert!(door.is_finished(door.state) && door.is_fixed);
    assert!(!door.is_placed(state(&palette, "oak_door", &other)));
}

/// @agent claude-opus-5-6
#[test]
fn a_double_slab_takes_two_items() {
    let palette = palette();
    let double = design(&palette, "oak_slab", &[("type", "double")]);
    let half = state(&palette, "oak_slab", &[("type", "bottom")]);
    assert!(double.is_double() && double.is_half(half));
    assert!(double.ways_on(half).iter().all(|way| way.is_stacked));
    assert!(double.ways_on(0).iter().all(|way| !way.is_stacked));
    let blueprint = Blueprint::new(&palette, &catalog(), [(BlockPos::ZERO, double.state)]);
    assert_eq!(blueprint.materials(), [(double.item, 2)]);
}

/// @agent claude-opus-5-6
#[test]
fn a_blueprint_leaves_out_what_places_itself() {
    let palette = palette();
    let half = |half| {
        let values = [
            ("facing", "north"),
            ("half", half),
            ("hinge", "left"),
            ("open", "false"),
        ];
        state(&palette, "oak_door", &values)
    };
    let cells = [
        (BlockPos::ZERO, half("lower")),
        (BlockPos::new(0, 1, 0), half("upper")),
        (BlockPos::new(1, 0, 0), 0),
        (BlockPos::new(2, 0, 0), 9999),
    ];
    let blueprint = Blueprint::new(&palette, &catalog(), cells);
    assert_eq!(blueprint.len(), 1);
    assert!(blueprint.is_reserved(BlockPos::new(0, 1, 0)));
    assert_eq!(blueprint.unknown(), [BlockPos::new(2, 0, 0)]);
}

/// @agent claude-opus-5-6
#[test]
fn values_left_out_are_those_of_the_default() {
    let palette = palette();
    let values = [
        ("facing", "west"),
        ("half", "lower"),
        ("hinge", "right"),
        ("open", "false"),
    ];
    let default = state(&palette, "oak_door", &values);
    let palette = palette.with_defaults([default]);
    let door = palette.get(state(&palette, "oak_door", &[("facing", "east")]));
    let door = door.expect("a door");
    assert_eq!(
        ["facing", "half", "hinge", "open"].map(|key| door.get(key)),
        [Some("east"), Some("lower"), Some("right"), Some("false")]
    );
}
