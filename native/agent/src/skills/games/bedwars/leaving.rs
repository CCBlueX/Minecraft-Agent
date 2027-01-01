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

use super::campaign::Campaign;
use crate::math::{DVec3, IVec3, block_pos};
use crate::navigation::Rotation;
use crate::simulation::{Input, LedgeStop};
use crate::skills::Agent;
use crate::skills::games::way::{across, is_void};
use crate::skills::void_rescue::VoidRescue;
use crate::tick::{next_tick, within};
use std::f64::consts::TAU;

/// @agent claude-opus-5-6
struct Leap<'a>(&'a Agent);

impl Drop for Leap<'_> {
    fn drop(&mut self) {
        let _ = lets_go(self.0, false);
    }
}

/// @agent claude-opus-5-6
fn lets_go(agent: &Agent, lets_go: bool) -> Option<()> {
    agent.tasks(|tasks| {
        let rescue = tasks.get_mut::<VoidRescue>()?;
        rescue.lets_go = lets_go;
        Some(())
    })
}

impl Campaign<'_> {
    pub async fn go_home(&self) -> bool {
        self.game.phase("Heading home");
        let is_there = self.game.go(self.spawn(), 3.0).await;
        let blocks = self.agent.read(|body| body.placeable_blocks());
        let ways = {
            let mut memory = self.memory();
            memory.lost_ways = if is_there { 0 } else { memory.lost_ways + 1 };
            memory.lost_ways
        };
        let is_lost = ways > 0 && blocks == 0 || ways > 3;
        if is_lost && self.has_bed() && !self.is_on_island() {
            self.leap().await;
        }
        is_there
    }

    async fn leap(&self) {
        self.game.phase("Jumping off to respawn");
        let agent = self.agent;
        let Some(way) = self.way_off() else {
            return;
        };
        let _leap = Leap(agent);
        let _ = lets_go(agent, true);
        let falling = async {
            loop {
                let y_rot = Rotation::towards(DVec3::ZERO, way).y_rot;
                agent.press(Input {
                    y_rot,
                    forward: 1,
                    ledge_stop: LedgeStop::Never,
                    ..Input::default()
                });
                next_tick().await;
            }
        };
        within::<()>(200, falling).await;
        self.memory().lost_ways = 0;
    }

    fn way_off(&self) -> Option<DVec3> {
        let (terrain, pos) = (self.agent.terrain(), self.agent.player().pos);
        let away = (pos - self.spawn()).with_y(0.0).normalize_or_zero();
        let ways = (0..8).filter_map(|turn| {
            let (z, x) = (f64::from(turn) * TAU / 8.0).sin_cos();
            let way = DVec3::new(x, 0.0, z);
            let mut steps = (1..=10).map(|step| (step, pos + way * f64::from(step)));
            let (step, _) = steps.find(|(_, pos)| {
                let feet = block_pos(*pos);
                let is_blocked =
                    !terrain.is_passable(feet) && !terrain.is_passable(feet + IVec3::Y);
                is_blocked || is_void(terrain.region(), *pos + DVec3::Y * 0.5)
            })?;
            let edge = pos + way * f64::from(step);
            let is_open = is_void(terrain.region(), edge + DVec3::Y * 0.5);
            is_open.then(|| (f64::from(step) - way.dot(away) * 0.5, way))
        });
        let best = ways.min_by(|one, other| one.0.total_cmp(&other.0));
        best.map(|(_, way)| way).filter(|way| across(*way) > 0.0)
    }
}
