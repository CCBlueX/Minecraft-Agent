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

use fastrand::Rng;

const LOOT: [(&str, u32); 22] = [
    ("iron_sword", 1),
    ("stone_sword", 1),
    ("stone_axe", 1),
    ("iron_helmet", 1),
    ("iron_chestplate", 1),
    ("iron_leggings", 1),
    ("iron_boots", 1),
    ("leather_chestplate", 1),
    ("chainmail_leggings", 1),
    ("bow", 1),
    ("arrow", 12),
    ("cobblestone", 32),
    ("oak_planks", 32),
    ("cobblestone", 48),
    ("golden_apple", 1),
    ("cooked_beef", 6),
    ("bread", 5),
    ("ender_pearl", 1),
    ("snowball", 8),
    ("egg", 8),
    ("fishing_rod", 1),
    ("shield", 1),
];

pub const RARE: [(&str, u32); 5] = [
    ("diamond_sword", 1),
    ("diamond_chestplate", 1),
    ("diamond_leggings", 1),
    ("ender_pearl", 2),
    ("golden_apple", 2),
];

/// @agent claude-opus-5-6
pub fn chest((x, y, z): (i32, i32, i32), items: &[(&str, u32)], random: &mut Rng) -> String {
    let mut slots: Vec<u32> = (0..27).collect();
    random.shuffle(&mut slots);
    let items = items.iter().zip(slots);
    let items = items.map(|((name, count), slot)| {
        format!("{{Slot:{slot}b,id:\"minecraft:{name}\",count:{count}}}")
    });
    let items: Vec<String> = items.collect();
    format!("setblock {x} {y} {z} chest{{Items:[{}]}}", items.join(","))
}

/// @agent claude-opus-5-6
pub fn some(count: usize, random: &mut Rng) -> Vec<(&'static str, u32)> {
    random.choose_multiple(LOOT, count)
}
