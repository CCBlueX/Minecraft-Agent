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
use super::packets::Looks;
use super::stacks::stack;
use super::{Limbs, limbs::effects};
use crate::navigation::Navigation;
use crate::vec::dvec3;
use azalea::ecs::prelude::*;
use azalea::ecs::query::QueryData;
use azalea::entity::indexing::EntityIdIndex;
use azalea::entity::metadata::{
    AbstractAgeableBaby, AbstractLiving, CustomName, Health, ItemItem, SheepSheared,
};
use azalea::entity::{ActiveEffects, EntityKindComponent, LocalEntity, Physics, Position};
use minecraft_agent::math::{Aabb, DVec3};
use minecraft_agent::skills::{self, Living};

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
    effects: &'static ActiveEffects,
    looks: Option<&'static Looks>,
    is_living: Has<AbstractLiving>,
}

impl SeenItem<'_, '_> {
    fn living(&self) -> Living {
        let looks = self.looks.cloned().unwrap_or_default();
        Living {
            health: self.health.map_or(0.0, |health| **health),
            hurt_time: looks.hurt_time,
            swing_time: looks.swing_time,
            is_baby: self.is_baby.is_some_and(|is_baby| **is_baby),
            is_sheared: self.is_sheared.is_some_and(|is_sheared| **is_sheared),
            wool_color: looks.wool_color,
            armor: looks.armor,
            main_hand: looks.main_hand,
            off_hand: looks.off_hand,
            effects: effects(self.effects),
        }
    }

    fn entity(&self, id: i32, pos: DVec3) -> skills::Entity {
        let bounds = &self.physics.bounding_box;
        let bounds = Aabb::new(dvec3(bounds.min), dvec3(bounds.max));
        skills::Entity {
            id,
            kind: self.kind.0 as u16,
            pos,
            delta_movement: dvec3(self.physics.velocity),
            bounds: bounds.moved(pos - dvec3(**self.position)),
            has_custom_name: self.name.is_some_and(|name| name.is_some()),
            item: self.item.map(|item| stack(item)),
            living: self.is_living.then(|| Box::new(self.living())),
        }
    }
}

/// @agent claude-opus-5-6
pub(crate) fn look_around(
    bots: Query<
        (
            Entity,
            &Navigation,
            &Position,
            &EntityIdIndex,
            &Interpolations,
        ),
        With<LocalEntity>,
    >,
    entities: Query<Seen>,
) {
    for (bot, navigation, position, index, interpolations) in &bots {
        let agent = navigation.agent();
        if !agent.has_work() {
            continue;
        }
        let near = entities.iter().filter(|seen| {
            seen.entity != bot && seen.position.distance_squared_to(**position) < SIGHT * SIGHT
        });
        let near = near.filter_map(|seen| {
            let id = index.get_by_ecs_entity(seen.entity)?;
            let pos = interpolations.pos(id.0);
            Some(seen.entity(id.0, pos.unwrap_or_else(|| dvec3(**seen.position))))
        });
        let near: Vec<skills::Entity> = near.collect();
        agent.body(|limbs: &mut Limbs| limbs.entities = near);
    }
}
