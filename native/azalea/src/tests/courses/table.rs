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

/// @agent claude-opus-5-6
#[derive(Clone, Copy)]
pub struct Course {
    pub name: &'static str,
    pub blocks: &'static [&'static str],
    pub start: [i32; 3],
    pub goal: [i32; 3],
    pub item: Option<&'static str>,
    pub can_break: bool,
    pub later: Option<(u32, &'static str)>,
    pub follows: bool,
}

/// @agent claude-opus-5-6
const fn course(name: &'static str, goal: [i32; 3], blocks: &'static [&'static str]) -> Course {
    Course {
        name,
        blocks,
        start: [0, 0, 0],
        goal,
        item: None,
        can_break: false,
        later: None,
        follows: false,
    }
}

/// @agent claude-opus-5-6
macro_rules! corridor {
    ($($block:literal),* $(,)?) => {
        &[
            "fill -3 0 -2 -3 5 24 stone_bricks",
            "fill 3 0 -2 3 5 24 stone_bricks",
            "fill -3 0 -3 3 5 -3 stone_bricks",
            $($block),*
        ]
    };
}

/// @agent claude-opus-5-6
macro_rules! high {
    ($($block:literal),* $(,)?) => {
        &[
            "fill -2 11 -3 2 11 2 stone_bricks",
            $($block),*
        ]
    };
}

/// @agent claude-opus-5-6
pub const COURSES: [Course; 20] = [
    course("plain", [0, 0, 40], &[]),
    course(
        "walls",
        [0, 0, 24],
        &[
            "fill -9 0 6 4 2 6 stone_bricks",
            "fill -4 0 12 9 2 12 stone_bricks",
            "fill -9 0 18 4 2 18 stone_bricks",
        ],
    ),
    course(
        "stairs",
        [0, 5, 22],
        corridor![
            "fill -2 0 4 2 0 4 stone_brick_stairs[facing=south]",
            "fill -2 0 5 2 0 24 stone_bricks",
            "fill -2 1 5 2 1 5 stone_brick_stairs[facing=south]",
            "fill -2 1 6 2 1 24 stone_bricks",
            "fill -2 2 8 2 2 8 stone_brick_slab",
            "fill -2 2 9 2 2 24 stone_bricks",
            "fill -2 3 12 2 3 24 stone_bricks",
            "fill -2 4 16 2 4 24 stone_bricks",
        ],
    ),
    course(
        "doors",
        [0, 0, 20],
        corridor![
            "fill -2 0 5 2 5 5 stone_bricks",
            "setblock 0 0 5 oak_door[facing=south,half=lower]",
            "setblock 0 1 5 oak_door[facing=south,half=upper]",
            "fill -2 0 11 2 5 11 stone_bricks",
            "setblock 1 0 11 oak_fence_gate[facing=south]",
            "fill 1 1 11 1 2 11 air",
        ],
    ),
    Course {
        can_break: true,
        ..course("tunnel", [0, 0, 18], corridor!["fill -2 0 6 2 5 9 dirt"])
    },
    Course {
        start: [0, 12, 0],
        item: Some("cobblestone 32"),
        ..course(
            "bridge",
            [0, 12, 14],
            high!["fill -2 11 10 2 11 16 stone_bricks"],
        )
    },
    Course {
        item: Some("cobblestone 32"),
        ..course(
            "pillar",
            [0, 4, 14],
            corridor!["fill -2 0 6 2 3 24 stone_bricks"],
        )
    },
    course(
        "slow_floor",
        [0, 0, 22],
        corridor![
            "fill -2 -1 3 2 -1 8 soul_sand",
            "fill -2 -1 10 2 -1 15 blue_ice",
            "fill -2 -1 17 2 -1 19 honey_block",
        ],
    ),
    course(
        "ladder",
        [0, 5, 12],
        corridor![
            "fill -2 0 6 2 4 24 stone_bricks",
            "fill 0 0 5 0 4 5 ladder[facing=north]",
        ],
    ),
    course(
        "vines",
        [0, 5, 12],
        corridor![
            "fill -2 0 6 2 4 24 stone_bricks",
            "fill 1 0 5 1 4 5 vine[south=true]",
        ],
    ),
    course(
        "crouch",
        [0, 0, 16],
        corridor![
            "fill -2 1 6 2 1 8 stone_brick_slab[type=top]",
            "fill -2 2 6 2 5 8 stone_bricks",
        ],
    ),
    Course {
        start: [0, 12, 0],
        ..course(
            "flooded",
            [0, 12, 24],
            high![
                "fill -2 7 3 2 11 21 stone_bricks",
                "fill 0 8 4 0 9 20 water",
                "fill 0 10 4 0 11 4 water",
                "fill 0 10 20 0 11 20 water",
                "fill -2 12 10 2 14 10 stone_bricks",
                "fill -2 11 22 2 11 26 stone_bricks",
            ],
        )
    },
    course("pool", [0, 0, 20], corridor!["fill -2 -3 4 2 -1 14 water"]),
    Course {
        start: [0, 2, 0],
        ..course(
            "parkour",
            [0, 3, 24],
            &[
                "fill -2 1 -3 2 1 2 stone_bricks",
                "fill 0 1 5 0 1 6 stone_bricks",
                "fill 1 2 9 1 2 10 stone_bricks",
                "fill 0 1 13 0 1 14 stone_bricks",
                "fill 0 1 18 0 1 19 stone_bricks",
                "fill -2 2 22 2 2 26 stone_bricks",
            ],
        )
    },
    Course {
        start: [0, 12, 0],
        ..course(
            "narrow",
            [4, 12, 18],
            high![
                "fill 0 11 3 0 11 10 stone_bricks",
                "fill 0 11 10 4 11 10 stone_bricks",
                "fill 4 11 10 4 11 20 stone_bricks",
            ],
        )
    },
    Course {
        start: [0, 12, 0],
        ..course(
            "drops",
            [0, 0, 16],
            high![
                "fill -2 8 3 2 8 6 stone_bricks",
                "fill -2 5 7 2 5 9 stone_bricks",
                "fill -2 2 10 2 2 12 stone_bricks",
            ],
        )
    },
    course(
        "lava",
        [0, 0, 20],
        corridor![
            "fill -2 -1 4 2 -1 16 lava",
            "fill -2 -1 4 -2 -1 8 stone_bricks",
            "fill -2 -1 8 2 -1 8 stone_bricks",
            "fill 2 -1 8 2 -1 16 stone_bricks",
        ],
    ),
    Course {
        later: Some((25, "fill 1 0 9 1 1 9 stone_bricks")),
        ..course(
            "closing",
            [1, 0, 18],
            corridor![
                "fill -2 0 9 2 5 9 stone_bricks",
                "fill 1 0 9 1 1 9 air",
                "fill -2 0 9 -2 1 9 air",
            ],
        )
    },
    Course {
        follows: true,
        ..course("follow", [5, 0, 30], &[])
    },
    course("far", [0, 0, 220], &[]),
];
