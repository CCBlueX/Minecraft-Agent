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

use crate::math::{BlockPos, IVec3};
use crate::navigation::Options;
use crate::pathfinder::route::Goal;
use crate::pathfinder::terrain::Terrain;
use crate::simulation::Input;
use crate::skills::blocks::is_open;
use crate::skills::{Agent, Task};
use crate::tick::{tick_within, within};
use std::sync::Arc;

const SHORT: i32 = 140;
const PLENTY: i32 = 280;

/// @agent claude-opus-5-6
struct Breath(Arc<Terrain>);

impl Goal for Breath {
    fn is_goal(&self, pos: BlockPos) -> bool {
        let region = self.0.region();
        let head = pos + IVec3::Y;
        region.is_known(head) && is_open(region, head) && region.fluid_state(head).is_empty()
    }

    fn distance(&self, _: BlockPos) -> f64 {
        0.0
    }
}

/// @agent claude-opus-5-6
pub(in crate::skills) struct Afloat;

impl Task for Afloat {
    fn tick(&mut self, agent: &Agent) {
        if agent.is_unguided() && agent.player().is_eye_in_water {
            agent.press(Input {
                jump: true,
                ..agent.read(|body| body.rotation().still())
            });
        }
    }
}

impl Agent {
    pub fn is_short_of_air(&self) -> bool {
        self.read(|body| body.player().is_eye_in_water && body.vitals().air_supply < SHORT)
    }

    pub async fn breathe(&self) {
        self.step("come up for air");
        let options = Options {
            max_dive: i32::MAX,
            ..self.digging()
        };
        within(300, self.walk_with(Breath(self.terrain()), options)).await;
        tick_within(100, || {
            let (is_wet, air) = self.read(|body| {
                let is_wet = !body.player().on_ground || body.player().is_eye_in_water;
                (is_wet, body.vitals().air_supply)
            });
            let still = self.read(|body| body.rotation().still());
            self.press(Input {
                jump: is_wet,
                ..still
            });
            air >= PLENTY || !self.is_alive()
        })
        .await;
    }
}
