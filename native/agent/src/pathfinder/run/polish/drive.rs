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

use crate::pathfinder::run::ballistics::Glide;

pub(super) type Flat = [f64; 2];

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq)]
pub(super) struct Drive {
    pub push: f64,
    pub moved: f64,
    pub kept: f64,
    pub drift: Flat,
    pub gust: Flat,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq)]
pub(super) struct Moving {
    pub pos: Flat,
    pub speed: Flat,
}

/// @agent claude-opus-5-6
#[derive(Clone, Debug, Default)]
pub(super) struct Curve {
    pub path: Vec<Flat>,
    pub speeds: Vec<Flat>,
    pub controls: Vec<Flat>,
}

impl From<Glide> for Drive {
    fn from(glide: Glide) -> Self {
        Self {
            push: glide.push,
            moved: 1.0,
            kept: glide.kept,
            drift: [0.0; 2],
            gust: [0.0; 2],
        }
    }
}

/// @agent claude-opus-5-6
pub(super) fn length([x, z]: Flat) -> f64 {
    (x * x + z * z).sqrt()
}

/// @agent claude-opus-5-6
pub(super) fn walk(drives: &[Drive], start: Moving, controls: &[Flat]) -> (Vec<Flat>, Vec<Flat>) {
    let (mut pos, mut speed) = (start.pos, start.speed);
    let mut path = Vec::with_capacity(controls.len() + 1);
    path.push(pos);
    let mut speeds = Vec::with_capacity(controls.len() + 1);
    speeds.push(speed);
    for (drive, control) in drives.iter().zip(controls) {
        for axis in 0..2 {
            let pushed = speed[axis] + drive.push * control[axis];
            pos[axis] += drive.moved * pushed + drive.drift[axis];
            speed[axis] = drive.kept * pushed + drive.gust[axis];
        }
        path.push(pos);
        speeds.push(speed);
    }
    (path, speeds)
}
