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

use crate::error::{Error, guard};
use crate::follower::{Pressed, View};
use crate::memory::{array, free, get, get_mut};
use crate::numbers::position;
use crate::player::{MotionTraits, Player};
use crate::puppet::{Actions, Puppet};
use crate::rules::{Rules, SkillLevel};
use crate::score::{Change, change};
use crate::senses::Senses;
use minecraft_agent::item::{Inventory, Menu};
use minecraft_agent::pathfinder::terrain::Terrain;
use minecraft_agent::simulation::{self, Motion, MotionTraits as Traits};
use minecraft_agent::skills;
use minecraft_agent::skills::fight::{self, Area, Decision, Step};
use minecraft_agent::world::Mechanics;
use std::mem;
use std::str;
use std::sync::Arc;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
#[repr(C)]
pub struct Stance {
    pub attack_reach: f64,
    pub attack_strength: f32,
    pub id: i32,
    pub engaged: i32,
    pub attacker: i32,
    pub has_engaged: u8,
    pub has_attacker: u8,
    pub is_hurt: u8,
    pub is_using_item: u8,
    pub is_eating: u8,
    pub reserved: [u8; 3],
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default, PartialEq)]
#[repr(C)]
pub struct Bout {
    pub chase: [f64; 3],
    pub target: i32,
    pub has_target: u8,
    pub is_busy: u8,
    pub is_healing: u8,
    pub reserved: u8,
}

/// @agent claude-opus-5-6
pub struct Fight {
    fight: fight::Fight,
    puppet: Puppet,
    traits: Option<MotionTraits>,
    area: Option<Area>,
    engaged: Option<i32>,
    tick: u64,
}

impl Fight {
    fn change(&mut self, kind: u32, name: &str, what: Change) -> Result<(), Error> {
        let (tactics, actions) = (&mut self.fight.tactics, self.puppet.actions);
        match kind {
            0 => change(&mut tactics.moves, actions, (kind, name), what),
            1 => change(&mut tactics.targets, actions, (kind, name), what),
            2 => change(&mut tactics.blasts, actions, (kind, name), what),
            other => {
                return Err(Error::Value {
                    what: "kind of score",
                    value: other.into(),
                });
            }
        }
        Ok(())
    }

    fn engage(&mut self, engaged: Option<i32>) {
        if self.engaged != engaged {
            if let Some(last) = self.engaged {
                self.fight.leave(last);
            }
            if let Some(engaged) = engaged {
                self.fight.attack(engaged);
            }
            self.engaged = engaged;
        }
        self.fight.rules.area = self.area.filter(|_| engaged.is_none());
    }

    fn take(&mut self, stance: &Stance) {
        let puppet = &mut self.puppet;
        puppet.attack_reach = stance.attack_reach;
        puppet.attack_strength = stance.attack_strength;
        puppet.is_using_item = stance.is_using_item != 0;
        puppet.id = stance.id;
        let vitals = &mut puppet.senses.vitals;
        vitals.last_hurt_by = (stance.has_attacker != 0).then_some(stance.attacker);
        vitals.hurt_time = match stance.is_hurt {
            0 => vitals.hurt_time.min(9),
            _ => 10,
        };
    }

    fn step(&mut self, terrain: &Terrain, is_eating: bool) -> (i32, Bout) {
        self.tick += 1;
        let puppet = &mut self.puppet;
        let step = self
            .fight
            .step(puppet, terrain.region(), self.tick, is_eating);
        let mut bout = Bout::default();
        let status = match step {
            Step::Stand => {
                self.fight.rest(puppet);
                0
            }
            Step::Press(input) => {
                puppet.pressed.input = (&input).into();
                1
            }
            Step::Chase(pos) => {
                bout.chase = pos.to_array();
                2
            }
        };
        bout.target = self.fight.target().unwrap_or_default();
        bout.has_target = self.fight.target().is_some().into();
        bout.is_busy = self.fight.skill().is_some().into();
        bout.is_healing = self.fight.is_healing().into();
        (status, bout)
    }
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_fight_new(
    senses: *const Senses,
    actions: *const Actions,
    level: *const SkillLevel,
    rules: *const Rules,
    seed: u64,
    out: *mut *mut Fight,
) -> i32 {
    guard(|| unsafe {
        let out = get_mut(out, "the fight")?;
        let actions = *get(actions, "the actions")?;
        let rules = get(rules, "the rules")?;
        let level = skills::SkillLevel::from(get(level, "the skill level")?);
        let mut fight = fight::Fight::new(level, seed);
        fight.rules = rules.try_into()?;
        fight.personality = rules.personality()?;
        fight.hunt(move |entity| actions.is_opponent(entity.id));
        fight.listen(move |decision| match decision {
            Decision::Focus(entity, score, reason) => actions.decide(entity, score, reason),
            Decision::Move(.., score, reason) => actions.decide(-1, score, reason),
            _ => {}
        });
        let catalog = Arc::clone(&get(senses, "the senses")?.catalog);
        *out = Box::into_raw(Box::new(Fight {
            area: fight.rules.area,
            fight,
            puppet: Puppet {
                actions,
                player: simulation::Player::default(),
                motion: Motion::new(Mechanics::V26_4_1, Traits::default()),
                view: View::default(),
                attack_reach: 3.0,
                attack_strength: 1.0,
                is_using_item: false,
                id: 0,
                senses: Senses {
                    catalog,
                    vitals: skills::Vitals::default(),
                    inventory: Inventory::default(),
                    entities: Vec::new(),
                },
                menu: Menu::default(),
                pressed: Pressed::default(),
            },
            traits: None,
            engaged: None,
            tick: 0,
        }));
        Ok(0)
    })
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_fight_weigh_score(
    fight: *mut Fight,
    kind: u32,
    name: *const u8,
    name_length: u32,
    factor: f64,
) -> i32 {
    guard(|| unsafe {
        let name = str::from_utf8(array(name, name_length, "the name")?)?;
        get_mut(fight, "the fight")?.change(kind, name, Change::Weigh(factor))?;
        Ok(0)
    })
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_fight_add_score(
    fight: *mut Fight,
    kind: u32,
    name: *const u8,
    name_length: u32,
    index: u32,
) -> i32 {
    guard(|| unsafe {
        let name = str::from_utf8(array(name, name_length, "the name")?)?;
        get_mut(fight, "the fight")?.change(kind, name, Change::Add(index))?;
        Ok(0)
    })
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_fight_tick(
    fight: *mut Fight,
    senses: *mut Senses,
    terrain: *const Arc<Terrain>,
    traits: *const MotionTraits,
    player: *const Player,
    view: *const View,
    stance: *const Stance,
    pressed: *mut Pressed,
    out: *mut Bout,
) -> i32 {
    guard(|| unsafe {
        let fight = get_mut(fight, "the fight")?;
        let senses = get_mut(senses, "the senses")?;
        let terrain = Arc::clone(get(terrain, "the terrain")?);
        let traits = get(traits, "the traits")?;
        let stance = get(stance, "the stance")?;
        let (pressed, out) = (get_mut(pressed, "the keys")?, get_mut(out, "the bout")?);
        let player = simulation::Player::try_from(get(player, "the player")?)?;
        fight.puppet.player = simulation::Player {
            pos: position(player.pos.to_array()),
            ..player
        };
        fight.puppet.view = *get(view, "the view")?;
        fight.puppet.pressed = Pressed::default();
        if fight.traits.as_ref() != Some(traits) {
            fight.traits = Some(*traits);
            fight.puppet.motion = Motion::new(terrain.region().mechanics(), traits.into());
        }
        fight.engage((stance.has_engaged != 0).then_some(stance.engaged));
        mem::swap(&mut fight.puppet.senses, senses);
        fight.take(stance);
        let (status, bout) = fight.step(&terrain, stance.is_eating != 0);
        mem::swap(&mut fight.puppet.senses, senses);
        *pressed = fight.puppet.pressed;
        *out = bout;
        Ok(status)
    })
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_fight_rest(fight: *mut Fight) -> i32 {
    guard(|| unsafe {
        let Fight { fight, puppet, .. } = get_mut(fight, "the fight")?;
        fight.rest(puppet);
        Ok(0)
    })
}

/// @agent claude-opus-5-6
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ma_fight_free(fight: *mut Fight) -> i32 {
    unsafe { free(fight) }
}
