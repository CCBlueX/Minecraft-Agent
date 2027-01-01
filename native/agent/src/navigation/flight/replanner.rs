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

use crate::math::{DVec3, block_pos};
use crate::pathfinder::field::Fields;
use crate::pathfinder::route::{Goal, Limits, Near, Stage};
use crate::pathfinder::terrain::Terrain;
use std::sync::Arc;
use std::sync::atomic::{AtomicBool, Ordering::Relaxed};

/// @agent claude-opus-5-6
pub(super) struct Replanner {
    pub goal: Near,
    pub ticks: u32,
    pub ends_at_stage: bool,
    found_at: u32,
    due_at: u32,
    is_searching: bool,
    failures: u32,
    fields: Arc<Fields>,
    cancel: Arc<AtomicBool>,
}

/// @agent claude-opus-5-6
pub(super) struct Order {
    pub goal: Arc<dyn Goal>,
    pub is_stage: bool,
    pub fields: Arc<Fields>,
    pub limits: Limits,
}

impl Replanner {
    pub fn new(goal: Near) -> Self {
        Self {
            goal,
            ticks: 0,
            ends_at_stage: false,
            found_at: 0,
            due_at: 0,
            is_searching: false,
            failures: 0,
            fields: Arc::default(),
            cancel: Arc::default(),
        }
    }

    pub fn is_due(&self) -> bool {
        !self.is_searching && self.ticks >= self.due_at
    }

    pub fn age(&self) -> u32 {
        self.ticks - self.found_at
    }

    pub fn failures(&self) -> u32 {
        self.failures
    }

    pub fn order(
        &mut self,
        start: DVec3,
        terrain: &Arc<Terrain>,
        range: f64,
        max_nodes: u32,
    ) -> Order {
        self.is_searching = true;
        self.due_at = self.ticks + 5;
        let goal: Arc<dyn Goal> = Arc::new(self.goal);
        let center = self.goal.center;
        let is_near = center.distance(start) < range && terrain.is_known(block_pos(center));
        self.ends_at_stage = !is_near;
        let goal = match is_near {
            true => goal,
            false => Arc::new(Stage::new(goal, start, range, Arc::clone(terrain))),
        };
        Order {
            goal,
            is_stage: !is_near,
            fields: Arc::clone(&self.fields),
            limits: Limits {
                max_nodes,
                cancel: Some(Arc::clone(&self.cancel)),
            },
        }
    }

    pub fn end(&mut self, has_found: bool) {
        self.is_searching = false;
        if has_found {
            self.found_at = self.ticks;
            self.failures = 0;
        } else {
            self.due_at = self.ticks + 20;
            self.failures += 1;
        }
    }
}

impl Drop for Replanner {
    fn drop(&mut self) {
        self.cancel.store(true, Relaxed);
    }
}
