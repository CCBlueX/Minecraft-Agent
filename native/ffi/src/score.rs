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

use crate::puppet::{Actions, Candidate};
use minecraft_agent::skills::fight::{Blast, Move, Opponent, Scene, Score, Scores};
use std::collections::HashSet;
use std::sync::{Mutex, PoisonError};

/// @agent claude-opus-5-6
fn kept(name: &str) -> &'static str {
    static NAMES: Mutex<Option<HashSet<&'static str>>> = Mutex::new(None);
    let mut names = NAMES.lock().unwrap_or_else(PoisonError::into_inner);
    let names = names.get_or_insert_default();
    if let Some(name) = names.get(name) {
        return name;
    }
    let name: &'static str = String::from(name).leak();
    names.insert(name);
    name
}

/// @agent claude-opus-5-6
pub trait Rated: 'static {
    fn candidate(&self, scene: &Scene) -> Candidate;
}

impl Rated for Move {
    fn candidate(&self, scene: &Scene) -> Candidate {
        Candidate {
            pos: self.player.pos.to_array(),
            distance: self.range,
            entity: scene.target.id,
            forward: self.forward,
            left: self.left,
            first: self.is_ready.into(),
            second: self.is_weaving.into(),
            ..Candidate::default()
        }
    }
}

impl Rated for Opponent {
    fn candidate(&self, scene: &Scene) -> Candidate {
        let guards_edges = scene.rules.guards_edges;
        let can_fall = || scene.ground.can_knock_off(scene.player.pos, self.pos);
        Candidate {
            pos: self.pos.to_array(),
            distance: self.distance,
            reach: scene.reach(),
            entity: self.id,
            first: (self.id == scene.target.id).into(),
            second: (scene.rules.has_old_combat || self.hurt_time == 0).into(),
            third: (guards_edges && can_fall()).into(),
            ..Candidate::default()
        }
    }
}

impl Rated for Blast {
    fn candidate(&self, scene: &Scene) -> Candidate {
        Candidate {
            pos: self.pos.to_array(),
            distance: self.target_distance,
            reach: self.own_distance,
            entity: scene.target.id,
            first: self.is_covered.into(),
            second: self.is_exposed.into(),
            ..Candidate::default()
        }
    }
}

/// @agent claude-opus-5-6
pub fn change<T: Rated>(
    scores: &mut Scores<T>,
    actions: Actions,
    (kind, name): (u32, &str),
    change: Change,
) {
    match change {
        Change::Weigh(factor) => {
            if let Some(score) = scores.get_mut(name) {
                score.weight *= factor;
            }
        }
        Change::Add(index) => {
            scores
                .0
                .push(Score::new(kept(name), 1.0, move |scene, option: &T| {
                    actions.score(kind, index, &option.candidate(scene))
                }))
        }
    }
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
pub enum Change {
    Weigh(f64),
    Add(u32),
}
