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

use super::trail::Trail;
use super::{Kinematics, Sample};
use crate::math::{BlockPos, DVec3};
use crate::skills::Body;
use crate::world::Region;
use std::collections::VecDeque;

/// From LiquidBounce: [AutoBowMotionHistory.kt](https://github.com/CCBlueX/LiquidBounce/blob/967e5edf80f18ced665f28125d6de906f9e77d51/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/combat/aimbot/autobow/AutoBowMotionHistory.kt#L132-L338)
/// @agent claude-opus-5-6
#[derive(Debug, Default)]
pub struct Trails {
    trails: Vec<Trail>,
    placed: VecDeque<(u64, BlockPos)>,
}

impl Trails {
    pub fn record(&mut self, body: &dyn Body, region: &Region, tick: u64) {
        let living = body.entities().iter().filter_map(|entity| {
            let living = entity.living.as_deref()?;
            (living.health > 0.0).then_some((entity, living))
        });
        for (entity, living) in living {
            let sample = Sample::of(entity, living, region, body.catalog(), tick);
            let mut trails = self.trails.iter_mut();
            match trails.find(|trail| trail.id == entity.id) {
                Some(trail) => trail.push(sample),
                None => self.trails.push(Trail::new(entity.id, sample)),
            }
        }
        self.trails.retain(|trail| trail.last().tick == tick);
        self.placed.retain(|(at, _)| tick - at <= 16);
    }

    pub fn block_placed(&mut self, pos: BlockPos, tick: u64) {
        self.placed.push_back((tick, pos));
    }

    pub fn clear(&mut self) {
        self.trails.clear();
        self.placed.clear();
    }

    pub(crate) fn of(&self, id: i32) -> Option<&Trail> {
        self.trails.iter().find(|trail| trail.id == id)
    }

    pub fn can_predict(&self, id: i32) -> bool {
        self.of(id).is_some_and(|trail| !trail.is_hovering())
    }

    pub(crate) fn kinematics(
        &self,
        target: i32,
        shooter: DVec3,
        are_allies: &dyn Fn(i32, i32) -> bool,
    ) -> Option<Kinematics> {
        let trail = self.of(target).filter(|trail| trail.len() >= 2)?;
        let pos = trail.last().pos;
        let others = self
            .trails
            .iter()
            .filter(|other| other.id != target && !are_allies(target, other.id));
        let others = others.map(|other| other.last().pos).chain([shooter]);
        let near = others.filter(|other| (other.y - pos.y).abs() <= 4.0);
        let distances = near.map(|other| other.distance(pos));
        let distance = distances.fold(f64::INFINITY, f64::min);
        Some(trail.kinematics(distance, self.has_placed_near(pos)))
    }

    fn has_placed_near(&self, pos: DVec3) -> bool {
        self.placed.iter().any(|(_, block)| {
            let off = block.as_dvec3() + DVec3::new(0.5, 0.0, 0.5) - pos;
            off.x * off.x + off.z * off.z <= 20.25 && (-2.5..=1.5).contains(&off.y)
        })
    }
}
