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

mod clutch;
mod hold;

pub use hold::EdgeHold;

use super::fight::{VOID_DEPTH, has_floor};
use super::shoot::Pearl;
use super::{Agent, Body, Hand, Task};
use crate::item::ItemKind;
use crate::math::{Aabb, BlockPos, DVec3, block_pos};
use crate::navigation::{LookPurpose, Rotation, Turning};
use crate::pathfinder::terrain::Terrain;
use crate::simulation::{Input, LedgeStop};
use crate::world::Region;
use clutch::{Support, support};
use hold::falls_into_void;

/// From LiquidBounce: [VoidSafety.kt](https://github.com/CCBlueX/LiquidBounce/blob/e603d93ac11c603588968fa504b27a5393341104/src/main/kotlin/net/ccbluex/liquidbounce/features/module/modules/player/gamebot/VoidSafety.kt#L67-L73)
/// @agent claude-opus-5-6
#[derive(Debug, Default)]
pub struct VoidRescue {
    pub spawn: Option<DVec3>,
    pub lets_go: bool,
    safe_ground: Option<DVec3>,
    is_falling: bool,
    pearl_at: u64,
}

/// @agent claude-opus-5-6
fn is_over_void(region: &Region, body: &Aabb) -> bool {
    let (min, max) = (block_pos(body.min), block_pos(body.max));
    !(min.x..=max.x)
        .any(|x| (min.z..=max.z).any(|z| has_floor(region, BlockPos::new(x, min.y, z), VOID_DEPTH)))
}

/// @agent claude-opus-5-6
pub(super) fn steer(pos: DVec3, to: DVec3, rotation: Rotation) -> Input {
    let way = to - pos;
    let turn = Rotation::towards(DVec3::ZERO, way).y_rot - rotation.y_rot;
    let (sin, cos) = f64::from(turn).to_radians().sin_cos();
    let key = |share: f64| (share * 1.3).round().clamp(-1.0, 1.0) as i8;
    let is_there = way.x.hypot(way.z) < 1.0e-3;
    let forward = if is_there { 0 } else { key(cos) };
    Input {
        forward,
        left: if is_there { 0 } else { -key(sin) },
        sprint: forward > 0,
        ..rotation.still()
    }
}

/// @agent claude-opus-5-6
fn is_moving(motion: DVec3) -> bool {
    motion.x * motion.x + motion.z * motion.z >= 1.0e-6
}

impl VoidRescue {
    pub fn step(&mut self, body: &mut dyn Body, region: &Region, tick: u64) -> Option<Input> {
        self.watch(body, region);
        self.is_falling.then(|| self.rescue(body, region, tick))
    }

    fn watch(&mut self, body: &dyn Body, region: &Region) {
        let (player, still) = (body.player(), body.rotation().still());
        if player.on_ground {
            let slips = self.safe_ground.is_some()
                && is_moving(player.delta_movement)
                && falls_into_void(body, region, &still, false);
            if !slips && !is_over_void(region, &player.bounds(body.motion())) {
                self.safe_ground = Some(player.pos);
            }
            self.is_falling = false;
            return;
        }
        if !body.vitals().is_alive() || player.is_flying {
            self.is_falling = false;
            self.safe_ground = None;
            return;
        }
        if self.is_falling || !falls_into_void(body, region, &still, true) {
            return;
        }
        let way_back = self
            .safe_ground
            .filter(|ground| player.pos.y >= ground.y - 0.1);
        let can_return = way_back.is_some_and(|ground| {
            let keys = steer(player.pos, ground, body.rotation());
            !falls_into_void(body, region, &keys, true)
        });
        self.is_falling = !can_return;
    }

    fn rescue(&mut self, body: &mut dyn Body, region: &Region, tick: u64) -> Input {
        let pos = body.player().pos;
        let aim = match support(body, region) {
            Support::Landing => None,
            Support::Place(aim) => Some(aim),
            Support::None => self.throw_pearl(body, region, tick),
        };
        let heading = match body.turning() {
            Turning::Instant => aim.unwrap_or_else(|| body.rotation()),
            Turning::Paced(_) => {
                if let Some(aim) = aim {
                    body.look(aim, LookPurpose::Steer);
                }
                body.view()
            }
        };
        let keys = self.safe_ground.map(|ground| steer(pos, ground, heading));
        keys.unwrap_or_else(|| heading.still())
    }

    fn throw_pearl(&mut self, body: &mut dyn Body, region: &Region, tick: u64) -> Option<Rotation> {
        let (pos, ground) = (body.player().pos, self.safe_ground?);
        if tick < self.pearl_at || pos.y > ground.y - 1.0 {
            return None;
        }
        let distance = |place: &DVec3| (place.x - pos.x).hypot(place.z - pos.z);
        let places = [Some(ground), self.spawn].into_iter().flatten();
        let places = places.filter(|place| distance(place) <= 36.0);
        let place = places.min_by(|one, other| distance(one).total_cmp(&distance(other)))?;
        let slot = clutch::slot_of(body, ItemKind::EnderPearl)?;
        let pearl = Pearl::new(body, region);
        let aim = pearl.to_ground(place)?;
        if body.is_using_item() {
            body.release_item();
            return Some(aim);
        }
        clutch::hold(body, slot);
        if pearl.landing(body.rotation(), pos.y).is_some() && body.use_item(Hand::Main) {
            self.pearl_at = tick + 40;
        }
        Some(aim)
    }

    fn way_in(&self, body: &dyn Body, region: &Region, rotation: Rotation) -> Option<Input> {
        let player = body.player();
        let motion = player.delta_movement;
        let ground = self
            .safe_ground
            .filter(|ground| (ground.x - player.pos.x).hypot(ground.z - player.pos.z) > 0.4);
        let brake = || is_moving(motion).then(|| player.pos - motion.with_y(0.0) * 8.0);
        let keys = steer(player.pos, ground.or_else(brake)?, rotation);
        let held = Input {
            ledge_stop: LedgeStop::Always,
            ..keys
        };
        let mut ways = [keys, held].into_iter();
        ways.find(|keys| !falls_into_void(body, region, keys, false))
    }
}

impl Task for VoidRescue {
    fn tick(&mut self, agent: &Agent) {
        if self.lets_go {
            return;
        }
        let (terrain, tick) = (agent.terrain(), agent.ticks());
        let region = terrain.region();
        if let Some(keys) = agent.act(|body| self.step(body, region, tick)) {
            agent.pause_runs();
            agent.press(keys);
        }
    }

    fn guard(&mut self, body: &dyn Body, terrain: &Terrain, input: Input) -> Input {
        let (player, region) = (body.player(), terrain.region());
        if self.is_falling || self.lets_go {
            return input;
        }
        if !player.on_ground {
            let ground = self
                .safe_ground
                .filter(|ground| player.pos.y >= ground.y - 0.1);
            let Some(ground) = ground else {
                return input;
            };
            return match falls_into_void(body, region, &input, true) {
                true => steer(player.pos, ground, Rotation::of(&input)),
                false => input,
            };
        }
        let still = Rotation::of(&input).still();
        if input == still && !is_moving(player.delta_movement) {
            return input;
        }
        let hold = EdgeHold::of(body, region, &input);
        if hold == EdgeHold::None {
            return input;
        }
        let drifts =
            is_moving(player.delta_movement) && falls_into_void(body, region, &still, false);
        if (hold == EdgeHold::Stop || drifts)
            && let Some(way_in) = self.way_in(body, region, Rotation::of(&input))
        {
            return way_in;
        }
        let keys = match hold {
            EdgeHold::Stop => still,
            _ => input,
        };
        Input {
            jump: keys.jump && hold != EdgeHold::NoJump,
            ledge_stop: LedgeStop::Always,
            ..keys
        }
    }
}
