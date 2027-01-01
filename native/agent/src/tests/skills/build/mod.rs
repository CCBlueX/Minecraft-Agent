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

mod designs;
mod puppet;

use crate::skills::{Palette, StateText};

/// @agent claude-opus-5-6
fn states(name: &str, values: &[(&str, &[&str])]) -> Vec<StateText> {
    let mut states: Vec<Vec<(&str, &str)>> = vec![Vec::new()];
    for (key, options) in values {
        let longer = states.iter().flat_map(|state| {
            let options = options.iter();
            options.map(move |option| [state.as_slice(), &[(*key, *option)]].concat())
        });
        states = longer.collect();
    }
    let texts = states.iter().map(|values| StateText::new(name, values));
    texts.collect()
}

/// @agent claude-opus-5-6
fn palette() -> Palette {
    let sides: &[&str] = &["north", "south", "west", "east"];
    let halves: &[&str] = &["top", "bottom"];
    let flags: &[&str] = &["true", "false"];
    let doors = [
        ("facing", sides),
        ("half", &["upper", "lower"]),
        ("hinge", &["left", "right"]),
        ("open", flags),
    ];
    let blocks = [
        states("air", &[]),
        states("stone", &[]),
        states("oak_log", &[("axis", &["x", "y", "z"])]),
        states("oak_slab", &[("type", &["top", "bottom", "double"])]),
        states("oak_stairs", &[("facing", sides), ("half", halves)]),
        states("oak_door", &doors),
        states("torch", &[]),
        states("wall_torch", &[("facing", sides)]),
        states("furnace", &[("facing", sides), ("lit", flags)]),
        states("repeater", &[("facing", sides), ("delay", &["1", "2"])]),
    ];
    Palette::new(blocks.concat())
}

/// @agent claude-opus-5-6
fn state(palette: &Palette, name: &str, values: &[(&str, &str)]) -> u16 {
    let state = palette.find(&StateText::new(name, values));
    state.expect("a state of the palette")
}
