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

use super::server::{
    Console, CorrectionPlugin, Corrections, GROUND, Server, bot_name, join, shifted,
};
use crate::{AgentPlugins, PlayerState};
use azalea::app::{App, Plugin};
use azalea::core::tick::GameTick;
use azalea::ecs::prelude::*;
use azalea::entity::{Jumping, LookDirection};
use azalea::interact::handle_start_use_item_queued;
use azalea::physics::PhysicsSystems;
use azalea::swarm::DefaultSwarmPlugins;
use azalea::{Client, ClientMovementState, WalkDirection};
use minecraft_agent::math::DVec3;
use std::sync::Arc;
use std::time::Duration;

const TICKS: u32 = 160;

/// @agent claude-opus-5-6
struct Lane {
    name: &'static str,
    blocks: &'static [&'static str],
    jump: fn(u32) -> bool,
    sneak: fn(u32) -> bool,
}

/// @agent claude-opus-5-6
const fn lane(name: &'static str, blocks: &'static [&'static str]) -> Lane {
    Lane {
        name,
        blocks,
        jump: |tick| tick % 40 > 20,
        sneak: |_| false,
    }
}

/// @agent claude-opus-5-6
const LANES: [Lane; 20] = [
    lane("grass", &[]),
    lane("soul_sand", &["fill 0 -1 3 2 -1 24 soul_sand"]),
    lane("slime", &["fill 0 -1 3 2 -1 24 slime_block"]),
    lane("honey", &["fill 0 -1 3 2 -1 24 honey_block"]),
    lane("ice", &["fill 0 -1 3 2 -1 40 blue_ice"]),
    lane("cobweb", &["fill 0 0 4 2 1 6 cobweb"]),
    lane(
        "berries",
        &["fill 0 0 4 2 0 8 sweet_berry_bush[age=1] strict"],
    ),
    lane("powder_snow", &["fill 0 -2 4 2 -1 8 powder_snow"]),
    Lane {
        jump: |tick| tick > 30,
        ..lane(
            "water",
            &["fill -1 -4 4 3 -1 20 stone", "fill 0 -3 5 2 -1 19 water"],
        )
    },
    Lane {
        jump: |_| false,
        ..lane(
            "swim",
            &["fill -1 -4 4 3 -1 30 stone", "fill 0 -3 5 2 -1 29 water"],
        )
    },
    lane(
        "stream",
        &[
            "fill -1 -1 4 3 0 20 stone",
            "fill 0 0 4 2 0 20 air",
            "setblock 1 0 19 water",
        ],
    ),
    lane(
        "ladder",
        &[
            "fill 0 0 9 2 6 9 stone",
            "fill 0 0 8 2 6 8 ladder[facing=north]",
        ],
    ),
    lane(
        "stairs",
        &[
            "fill 0 0 5 2 0 5 oak_stairs[facing=south]",
            "fill 0 0 6 2 0 6 stone",
            "fill 0 1 6 2 1 6 oak_slab",
            "fill 0 0 7 2 1 12 stone",
        ],
    ),
    lane(
        "beds",
        &[
            "fill 0 0 1 2 0 8 stone",
            "fill 0 1 2 2 1 8 stone",
            "fill 0 2 3 2 2 8 stone",
            "fill 0 3 4 2 3 8 stone",
            "fill 0 0 9 2 0 9 red_bed[facing=south] strict",
            "fill 0 0 10 2 0 10 red_bed[facing=south] strict",
        ],
    ),
    lane(
        "fence",
        &["fill -1 0 8 3 0 8 oak_fence[east=true,west=true]"],
    ),
    Lane {
        jump: |_| true,
        ..lane(
            "bubbles",
            &[
                "fill -1 -2 3 3 6 9 stone",
                "fill 0 0 4 2 5 8 water",
                "fill 0 -1 4 2 -1 8 soul_sand",
                "fill 0 0 3 2 1 3 oak_sign strict",
                "fill 0 6 4 2 6 8 air",
            ],
        )
    },
    Lane {
        sneak: |tick| tick % 60 > 30,
        ..lane("sneak", &["fill 0 0 6 2 0 10 white_carpet"])
    },
    Lane {
        jump: |_| false,
        sneak: |_| true,
        ..lane("edge", &["fill 0 -2 8 2 -1 12 air"])
    },
    lane(
        "snow",
        &[
            "fill 0 0 4 2 0 6 snow[layers=3]",
            "fill 0 0 7 2 0 9 snow[layers=7]",
        ],
    ),
    lane(
        "scaffolding",
        &["fill 0 0 8 2 5 8 scaffolding[bottom=false,distance=0] strict"],
    ),
];

/// @agent claude-opus-5-6
#[derive(Clone, Component, Copy, Debug, Default)]
struct Keys {
    lane: usize,
    ticks: Option<u32>,
}

/// @agent claude-opus-5-6
struct KeysPlugin;

impl Plugin for KeysPlugin {
    fn build(&self, app: &mut App) {
        app.add_systems(
            GameTick,
            press_keys
                .before(PhysicsSystems)
                .before(handle_start_use_item_queued),
        );
    }
}

/// @agent claude-opus-5-6
fn press_keys(
    mut bots: Query<(
        &mut Keys,
        &mut ClientMovementState,
        &mut Jumping,
        &mut LookDirection,
    )>,
) {
    for (mut keys, mut movement, mut jumping, mut look) in &mut bots {
        let Some(tick) = keys.ticks else { continue };
        let lane = &LANES[keys.lane];
        let is_over = tick >= TICKS;
        *look = LookDirection::new(tick as f32 / 20.0, 5.0);
        movement.move_direction = if is_over {
            WalkDirection::None
        } else {
            WalkDirection::Forward
        };
        movement.trying_to_sprint = !is_over;
        movement.trying_to_crouch = !is_over && (lane.sneak)(tick);
        **jumping = !is_over && (lane.jump)(tick);
        keys.ticks = Some(tick + 1);
    }
}

/// @agent claude-opus-5-6
async fn walk(bot: Client, lane: usize, console: Console) -> (usize, DVec3) {
    let (name, x) = (bot_name(lane), lane as i32 * 16);
    console.run(&format!(
        "effect give {name} instant_health infinite 3 true"
    ));
    console.run(&format!("tp {name} {}.5 {GROUND} 0.5 0 0", x + 1));
    bot.wait_ticks(60).await;
    let corrections = || bot.component::<Corrections>().expect("the bot is there").0;
    let before = corrections();
    bot.ecs.write().entity_mut(bot.entity).insert(Keys {
        lane,
        ticks: Some(0),
    });
    bot.wait_ticks(TICKS as usize + 20).await;
    let state = bot.component::<PlayerState>().expect("the bot is there");
    (corrections() - before, state.player.pos)
}

/// @agent claude-opus-5-6
#[tokio::test(flavor = "multi_thread")]
#[ignore = "starts a server, which MINECRAFT_SERVER names"]
async fn the_server_corrects_no_move() {
    let server = Server::start("motion");
    for (index, lane) in LANES.iter().enumerate() {
        let x = index as i32 * 16;
        server
            .console
            .run(&format!("forceload add {x} 0 {} 48", x + 4));
        server
            .console
            .run(&format!("fill {x} {GROUND} 0 {} {GROUND} 0 air", x + 2));
        for block in lane.blocks {
            server.console.run(&shifted(block, x));
        }
    }
    let plugins = (
        AgentPlugins,
        DefaultSwarmPlugins,
        CorrectionPlugin,
        KeysPlugin,
    );
    let host = server.console.clone();
    let work = move |bot, lane| Box::pin(walk(bot, lane, host.clone())) as _;
    let limit = Duration::from_secs(40);
    let lanes = join(&server, LANES.len(), plugins, limit, Arc::new(work)).await;
    for (lane, (corrections, pos)) in LANES.iter().zip(&lanes) {
        println!(
            "{:<12} {corrections} corrections, ended at {pos}",
            lane.name
        );
    }
    let complaints = server.console.complaints_after("Teleported");
    assert!(
        lanes
            .iter()
            .all(|(corrections, _): &(usize, DVec3)| *corrections == 0),
        "{complaints:#?}"
    );
    assert!(complaints.is_empty(), "{complaints:#?}");
}
