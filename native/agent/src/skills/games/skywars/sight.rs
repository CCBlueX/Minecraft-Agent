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

use super::ISLAND_RADIUS;
use super::campaign::{Campaign, Target};
use super::plan::{Foe, Place, Situation};
use crate::item::{HOTBAR, ItemKind, ItemStack};
use crate::math::{DVec3, block_pos};
use crate::skills::games::way::{WayCost, across};
use crate::skills::{Body, Entity, Living, Wanted, armor_score, weapon_score};

/// @agent claude-opus-5-6
fn armor_of<'a>(body: &dyn Body, worn: impl Iterator<Item = &'a ItemStack>) -> f64 {
    let scores = worn.filter_map(|stack| armor_score(stack, body.catalog()));
    scores.map(|(_, score)| score).sum()
}

impl Campaign<'_> {
    pub fn own_gear(&self) -> (f64, f64) {
        self.agent.read(|body| {
            let inventory = body.inventory();
            let armor = armor_of(body, (36..40).map(|slot| inventory.get(slot)));
            let carried = inventory.carried();
            let weapons = carried.map(|(_, stack)| weapon_score(stack, body.catalog()));
            (armor, weapons.fold(0.0, f64::max))
        })
    }

    fn gear_of(&self, living: &Living) -> f64 {
        self.agent.read(|body| {
            let weapon = weapon_score(&living.main_hand, body.catalog()).max(4.0);
            armor_of(body, living.armor.iter()) + weapon * 1.5
        })
    }

    fn foe(&self, entity: &Entity, allies: &[Entity], others: &[Entity]) -> Option<Foe> {
        let living = entity.living.as_ref()?;
        let near = |radius: f64, all: &[Entity]| {
            let all = all.iter().filter(|other| other.id != entity.id);
            all.filter(|other| other.distance_to(entity.pos) < radius)
                .count() as u32
        };
        let pos = self.agent.player().pos;
        Some(Foe {
            id: entity.id,
            pos: entity.pos,
            health: f64::from(living.health),
            max_health: f64::from(living.max_health),
            gear: self.gear_of(living),
            on_ground: entity.on_ground,
            way: WayCost::of(&self.agent.terrain(), pos, entity.pos),
            is_person: self.game.is_person(entity.id),
            is_busy: near(4.5, others) + near(4.5, allies) > 0,
            allies_near: near(8.0, allies),
        })
    }

    fn place(&self, pos: DVec3) -> Place {
        let own = self.agent.player().pos;
        Place {
            pos,
            way: WayCost::of(&self.agent.terrain(), own, pos),
            chests: Vec::new(),
            entity: None,
        }
    }

    pub fn situation(&self) -> Situation {
        let agent = self.agent;
        let (pos, round) = (agent.player().pos, self.game.round());
        let (foes, allies) = (self.game.opponents(), self.game.allies());
        let middle = self.memory().middle;
        let middle = middle.filter(|middle| !self.is_avoided(Target::Block(block_pos(*middle))));
        let (armor, weapon) = self.own_gear();
        let now = agent.ticks();
        let is_pearl_ready = now >= self.memory().pearl_at;
        let count = |kinds: &[ItemKind]| {
            agent.read(|body| {
                let carried = body.inventory().carried();
                let same = carried.filter(|(_, stack)| {
                    let kind = body.catalog().kind(stack.item);
                    kinds.contains(&kind)
                });
                same.map(|(_, stack)| stack.count).sum()
            })
        };
        let (health, max_health, blocks) = agent.read(|body| {
            let vitals = body.vitals();
            let (health, max) = (f64::from(vitals.health), f64::from(vitals.max_health));
            (health, max, body.placeable_blocks())
        });
        let raids = self.raids(&foes);
        let (has_looted, held_ticks) = {
            let memory = self.memory();
            (memory.has_looted, memory.held_ticks)
        };
        let seen = foes
            .iter()
            .filter(|foe| !self.is_avoided(Target::Entity(foe.id)));
        Situation {
            pos,
            island: self.island,
            health,
            max_health,
            gear: armor + weapon * 1.5,
            blocks,
            has_weapon: weapon > 0.0,
            has_armor: armor > 0.0,
            pearls: if is_pearl_ready {
                count(&[ItemKind::EnderPearl])
            } else {
                0
            },
            apples: count(&[ItemKind::GoldenApple]),
            seconds: round.seconds(),
            seconds_to_refill: round.seconds_to_refill,
            is_doom: round.is_doom,
            middle: middle.map(|middle| self.place(middle)),
            own_chests: self.lootable(|chest| across(chest - self.island) <= 7.0),
            middle_chests: middle.map_or_else(Vec::new, |middle| {
                self.lootable(|chest| across(chest - middle) <= ISLAND_RADIUS + 2.0)
            }),
            raids,
            foes: seen
                .filter_map(|foe| self.foe(foe, &allies, &foes))
                .collect(),
            stray_allies: allies
                .iter()
                .filter(|ally| ally.distance_to(pos) > 16.0)
                .filter(|ally| !self.is_avoided(Target::Entity(ally.id)))
                .map(|ally| Place {
                    entity: Some(ally.id),
                    ..self.place(ally.pos)
                })
                .collect(),
            diggable: self.diggable(),
            drop: self.nearest_wanted(),
            has_looted,
            can_hold: held_ticks < self.hold_ticks,
        }
    }

    fn raids(&self, foes: &[Entity]) -> Vec<Place> {
        let middle = self.memory().middle;
        let chests = self.lootable(|chest| {
            let is_middle = middle.is_some_and(|middle| across(chest - middle) <= 8.0);
            !is_middle && across(chest - self.island) >= ISLAND_RADIUS + 2.0
        });
        let mut raids: Vec<Place> = Vec::new();
        for chest in chests {
            let pos = chest.as_dvec3() + DVec3::new(0.5, 0.0, 0.5);
            let mut known = raids.iter_mut();
            match known.find(|raid| across(raid.pos - pos) <= ISLAND_RADIUS) {
                Some(raid) => raid.chests.push(chest),
                None => raids.push(Place {
                    chests: vec![chest],
                    ..self.place(pos)
                }),
            }
        }
        raids.retain(|raid| {
            let is_empty = foes
                .iter()
                .all(|foe| across(foe.pos - raid.pos) > ISLAND_RADIUS + 3.0);
            is_empty && !self.is_avoided(Target::Block(block_pos(raid.pos)))
        });
        raids
    }

    fn nearest_wanted(&self) -> Option<i32> {
        let pos = self.agent.player().pos;
        let avoided = |id| self.is_avoided(Target::Entity(id));
        self.agent.read(|body| {
            let drops = body.entities().iter().filter(|entity| {
                let way = (entity.pos - pos).abs();
                let wants = |stack| {
                    let (inventory, catalog) = (body.inventory(), body.catalog());
                    Wanted::default().wants(inventory, catalog, stack)
                        && inventory.has_room_for(stack, catalog)
                };
                let is_near = way.x < 10.0 && way.z < 10.0 && way.y < 4.0;
                is_near && !avoided(entity.id) && entity.item.as_ref().is_some_and(wants)
            });
            let nearest = drops.min_by(|one, other| {
                let (one, other) = (one.distance_to(pos), other.distance_to(pos));
                one.total_cmp(&other)
            });
            nearest.map(|entity| entity.id)
        })
    }

    pub fn can_shoot(&self) -> bool {
        self.agent.read(|body| {
            let has = |wanted: &[ItemKind]| {
                let mut carried = body.inventory().carried();
                carried.any(|(_, stack)| wanted.contains(&body.catalog().kind(stack.item)))
            };
            let has_bow = has(&[ItemKind::Bow, ItemKind::Crossbow]);
            let mut hotbar = HOTBAR.map(|slot| body.inventory().get(slot));
            let throws = hotbar.any(|stack| {
                let name = body.catalog().name(stack.item);
                matches!(name, "snowball" | "egg" | "wind_charge")
            });
            throws || has_bow && has(&[ItemKind::Arrow])
        })
    }
}
