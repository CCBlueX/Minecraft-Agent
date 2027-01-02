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

use super::interpolation::Interpolations;
use super::packets::{Fallen, Looks};
use super::stacks::stack;
use super::{Hud, Limbs, catalog, limbs::effects};
use crate::navigation::Navigation;
use crate::vec::dvec3;
use crate::world::SharedWorld;
use azalea::core::game_type::GameMode;
use azalea::ecs::prelude::*;
use azalea::ecs::query::QueryData;
use azalea::entity::indexing::EntityIdIndex;
use azalea::entity::metadata::{
    AbstractAgeableBaby, AbstractEntityShiftKeyDown, AbstractLiving, AbstractLivingUsingItem,
    CustomName, Health, Invisible, ItemItem, PlayerAbsorption, SheepSheared, Sprinting,
};
use azalea::entity::{
    ActiveEffects, EntityKindComponent, LocalEntity, LookDirection, Physics, Position,
};
use azalea::local_player::TabList;
use azalea::player::GameProfileComponent;
use minecraft_agent::item::{ItemKind, ItemStack};
use minecraft_agent::math::{Aabb, DVec3, block_pos};
use minecraft_agent::navigation::Rotation;
use minecraft_agent::skills::{self, Hand, Living, Profile, Screen};
use minecraft_agent::world::{CollisionContext, World};
use std::mem::take;

const SIGHT: f64 = 64.0;

/// @agent claude-opus-5-6
#[derive(QueryData)]
pub(crate) struct Seen {
    entity: Entity,
    position: &'static Position,
    kind: &'static EntityKindComponent,
    physics: &'static Physics,
    name: Option<&'static CustomName>,
    item: Option<&'static ItemItem>,
    health: Option<&'static Health>,
    is_baby: Option<&'static AbstractAgeableBaby>,
    is_sheared: Option<&'static SheepSheared>,
    absorption: Option<&'static PlayerAbsorption>,
    is_using_item: Option<&'static AbstractLivingUsingItem>,
    is_sneaking: Option<&'static AbstractEntityShiftKeyDown>,
    is_sprinting: Option<&'static Sprinting>,
    look: Option<&'static LookDirection>,
    effects: &'static ActiveEffects,
    looks: Option<&'static Looks>,
    profile: Option<&'static GameProfileComponent>,
    is_invisible: Option<&'static Invisible>,
    is_living: Has<AbstractLiving>,
}

/// @agent claude-opus-5-6
fn has_use(stack: &ItemStack) -> bool {
    use ItemKind::{Bow, Crossbow, GoldenApple, Shield, Spear, Trident};
    let kind = catalog().kind(stack.item);
    matches!(
        kind,
        Bow | Crossbow | GoldenApple | Shield | Spear | Trident
    )
}

impl SeenItem<'_, '_> {
    fn living(&self, friction: f32, update_interval: Option<u8>) -> Living {
        let looks = self.looks.cloned().unwrap_or_default();
        let health = self.health.map_or(0.0, |health| **health);
        let is_shield = |stack: &ItemStack| catalog().kind(stack.item) == ItemKind::Shield;
        let is_using = self.is_using_item.is_some_and(|is_using| **is_using);
        let used_hand = match is_shield(&looks.off_hand) && !has_use(&looks.main_hand) {
            true => Hand::Off,
            false => Hand::Main,
        };
        Living {
            health,
            max_health: health.max(20.0),
            absorption: self.absorption.map_or(0.0, |absorption| **absorption),
            used_hand: is_using.then_some(used_hand),
            is_sneaking: self.is_sneaking.is_some_and(|is_sneaking| **is_sneaking),
            is_sprinting: self.is_sprinting.is_some_and(|is_sprinting| **is_sprinting),
            hurt_time: looks.hurt_time,
            swing_time: looks.swing_time,
            swell: looks.swell,
            is_baby: self.is_baby.is_some_and(|is_baby| **is_baby),
            is_sheared: self.is_sheared.is_some_and(|is_sheared| **is_sheared),
            wool_color: looks.wool_color,
            armor: looks.armor,
            main_hand: looks.main_hand,
            off_hand: looks.off_hand,
            effects: effects(self.effects),
            friction,
            update_interval: update_interval.unwrap_or(2),
            is_client_side: false,
        }
    }

    fn friction(&self, pos: DVec3, bounds: &Aabb, world: &World) -> f32 {
        let below = block_pos(pos - DVec3::Y * f64::from(0.500_001_f32));
        let has_support = self.profile.is_some() && self.physics.on_ground();
        let support = has_support.then(|| {
            let feet = bounds.max.with_y(bounds.min.y);
            let under = Aabb::new(bounds.min - DVec3::Y * 1.0e-6, feet);
            let context = CollisionContext {
                pos,
                ..CollisionContext::default()
            };
            let region = world.region(block_pos(bounds.min) - 1, block_pos(feet) + 1);
            region.supporting_block(&under, &context)
        });
        let below = support
            .flatten()
            .map_or(below, |support| support.with_y(below.y));
        world.registry().block(world.state_id(below)).friction
    }

    fn player(&self, id: i32, hud: &Hud, players: Option<&TabList>) -> Option<Profile> {
        let profile = &self.profile?.0;
        let listed = players.and_then(|players| players.get(&profile.uuid));
        Some(Profile {
            id,
            name: profile.name.clone(),
            team: hud.team_of(&profile.name).map(str::to_owned),
            latency_millis: listed.map_or(0, |listed| listed.latency.max(0) as u32),
            is_spectator: listed.is_some_and(|listed| listed.gamemode == GameMode::Spectator),
            is_invisible: self.is_invisible.is_some_and(|is_invisible| **is_invisible),
        })
    }

    fn entity(&self, id: i32, interpolations: &Interpolations, world: &World) -> skills::Entity {
        let pos = interpolations.pos(id);
        let pos = pos.unwrap_or_else(|| dvec3(**self.position));
        let bounds = &self.physics.bounding_box;
        let bounds = Aabb::new(dvec3(bounds.min), dvec3(bounds.max));
        let bounds = bounds.moved(pos - dvec3(**self.position));
        let living = || {
            let friction = self.friction(pos, &bounds, world);
            Box::new(self.living(friction, interpolations.update_interval(id)))
        };
        skills::Entity {
            id,
            kind: self.kind.0 as u16,
            pos,
            delta_movement: dvec3(self.physics.velocity),
            rotation: self.look.map_or_else(Rotation::default, |look| Rotation {
                y_rot: look.y_rot(),
                x_rot: look.x_rot(),
            }),
            on_ground: self.physics.on_ground(),
            owner: self.looks.and_then(|looks| looks.owner),
            bounds,
            has_custom_name: self.name.is_some_and(|name| name.is_some()),
            item: self.item.map(|item| stack(item)),
            living: self.is_living.then(living),
        }
    }
}

/// @agent claude-opus-5-6
pub(crate) fn look_around(
    mut bots: Query<
        (
            Entity,
            &Navigation,
            &Position,
            &EntityIdIndex,
            &mut Fallen,
            &mut Hud,
            &Interpolations,
            &SharedWorld,
            Option<&TabList>,
        ),
        With<LocalEntity>,
    >,
    entities: Query<Seen>,
) {
    for (bot, navigation, position, index, mut fallen, mut hud, interpolations, world, players) in
        &mut bots
    {
        let fallen = take(&mut fallen.0);
        let agent = navigation.agent();
        if !agent.has_work() {
            continue;
        }
        let world = world.0.read();
        let in_sight = entities
            .iter()
            .filter(|seen| seen.position.distance_squared_to(**position) < SIGHT * SIGHT);
        let mut screen = Screen::default();
        hud.bypass_change_detection().show(&mut screen);
        let mut near: Vec<skills::Entity> = Vec::new();
        for seen in in_sight {
            let Some(id) = index.get_by_ecs_entity(seen.entity) else {
                continue;
            };
            screen.players.extend(seen.player(id.0, &hud, players));
            if seen.entity != bot {
                near.push(seen.entity(id.0, interpolations, &world));
            }
        }
        drop(world);
        agent.body(|limbs: &mut Limbs| {
            let is_gone = |seen: &skills::Entity| near.iter().all(|other| other.id != seen.id);
            let gone = limbs
                .entities
                .extract_if(.., |seen| fallen.contains(&seen.id) && is_gone(seen));
            let gone: Vec<skills::Entity> = gone.collect();
            near.extend(gone);
            for seen in near.iter_mut().filter(|seen| fallen.contains(&seen.id)) {
                if let Some(living) = &mut seen.living {
                    living.health = 0.0;
                }
            }
            limbs.entities = near;
            limbs.screen = screen;
        });
    }
}
