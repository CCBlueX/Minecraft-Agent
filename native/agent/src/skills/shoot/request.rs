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

use super::launch::{Clearance, Launch};
use super::mixture::Mixture;
use crate::math::DVec3;
use crate::simulation::Shot;
use crate::skills::Body;
use crate::world::{Mechanics, Region};

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Stance {
    pub eye: DVec3,
    pub step: DVec3,
    pub movement: DVec3,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy)]
pub struct Request<'a> {
    pub target: i32,
    pub shot: Shot,
    pub clearance: Clearance,
    pub delay: u32,
    pub mixture: Option<&'a dyn Mixture>,
    pub stance: Option<Stance>,
}

impl Stance {
    pub(crate) fn of(body: &dyn Body, mechanics: Mechanics) -> Self {
        let (player, mut movement) = (body.player(), body.known_movement());
        if player.on_ground {
            movement.y = 0.0;
        }
        Self {
            eye: player.eye(body.motion()),
            step: body.eye_step(),
            movement: match mechanics {
                Mechanics::V1_8 => DVec3::ZERO,
                _ => movement,
            },
        }
    }
}

impl Request<'_> {
    pub fn new(target: i32, shot: Shot, clearance: Clearance) -> Self {
        Self {
            target,
            shot,
            clearance,
            delay: 1,
            mixture: None,
            stance: None,
        }
    }

    pub(super) fn launch<'a>(&self, body: &dyn Body, region: &'a Region) -> Option<Launch<'a>> {
        let target = body
            .entities()
            .iter()
            .find(|entity| entity.id == self.target)?;
        let Stance {
            eye,
            step,
            movement,
        } = self
            .stance
            .unwrap_or_else(|| Stance::of(body, region.mechanics()));
        let eye = eye + step * f64::from(self.delay);
        Some(Launch {
            region,
            eye,
            source: Launch::source(eye, target.pos - eye, region.mechanics()),
            shot: self.shot,
            carried: movement,
        })
    }
}
