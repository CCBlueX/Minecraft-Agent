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

use super::{Space, Travel};
use crate::math::{DVec3, block_pos};

impl Space {
    pub fn cross(&self, travel: &impl Travel, from: DVec3, to: DVec3) -> Option<f64> {
        let delta = to - from;
        let length = delta.length();
        let cost = travel.cost(delta);
        let count = (length / self.room.spacing).ceil().max(1.0);
        let (step, length_step) = (delta / count, length / count);
        let bare = self.room.bare();
        let mut surcharge = 0.0;
        let mut sample = 0.0;
        let mut has_skipped = false;
        let (mut far_until, mut is_far) = (0.0, false);
        while sample <= count {
            let at = from + step * sample;
            let pos = block_pos(at);
            let cube = self.cube(pos).filter(|cube| cube.is_plain);
            if let Some(cube) = cube {
                let low = cube.min.as_dvec3() + self.slack.0;
                let high = cube.max().as_dvec3() + self.slack.1;
                if at.cmpge(low).all() && at.cmple(high).all() {
                    let wall = DVec3::select(step.cmpgt(DVec3::ZERO), high, low);
                    let left =
                        DVec3::select(step.cmpeq(DVec3::ZERO), DVec3::INFINITY, (wall - at) / step);
                    sample += left.min_element().floor() + 1.0;
                    has_skipped = true;
                    continue;
                }
            }
            let along = sample * length_step;
            let is_end = along.min(length - along) < 0.5;
            let body = self.room.line_body(pos, is_end);
            if !body.fits(&self.terrain, &body.at(at)) {
                return None;
            }
            let here = bare.at(at);
            if sample >= far_until {
                let ahead = (14.0 / length_step).floor().clamp(1.0, count);
                let piece = here
                    .expand_towards(-step)
                    .expand_towards(step * (ahead + 1.0));
                is_far = self.terrain.is_far_from_harm(&piece);
                far_until = sample + ahead;
            }
            if !is_far {
                let is_harmless = (sample == count
                    || self.terrain.is_harmless_in(&here.expand_towards(step)))
                    && (!has_skipped || self.terrain.is_harmless_in(&here.expand_towards(-step)));
                if !is_harmless {
                    return None;
                }
            }
            has_skipped = false;
            if cube.is_none() {
                surcharge += travel.surcharge(self, pos, cost / count, length_step);
            }
            sample += 1.0;
        }
        Some(cost + surcharge)
    }
}
