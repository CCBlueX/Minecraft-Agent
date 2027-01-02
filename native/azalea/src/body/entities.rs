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

use super::enchantments::Enchantments;
use super::interpolation::Interpolations;
use super::packets::{Fallen, Looks};
use super::stacks::{Context, attack_reach, stack};
use super::{Hud, Limbs, limbs::effects};
use crate::blocks::Blocks;
use crate::motion::AttributeValues;
use crate::navigation::Navigation;
use crate::vec::dvec3;
use azalea::core::game_type::GameMode;
use azalea::ecs::prelude::*;
use azalea::ecs::query::QueryData;
use azalea::entity::dimensions::EntityDimensions;
use azalea::entity::indexing::EntityIdIndex;
use azalea::entity::metadata::{
    AbstractAgeableBaby, AbstractCubeMobSize, AbstractEntityShiftKeyDown, AbstractLiving,
    AbstractLivingUsingItem, AbstractMonster, Aggressive, Creepy, CustomName, Health, Invisible,
    ItemItem, PiglinBaby, PlayerAbsorption, SheepSheared, Sprinting, ZoglinBaby, ZombieBaby,
};
use azalea::entity::{
    ActiveEffects, EntityKindComponent, LocalEntity, LookDirection, Physics, Position,
};
use azalea::local_player::TabList;
use azalea::player::GameProfileComponent;
use azalea::registry::builtin::{Attribute, EntityKind};
use minecraft_agent::math::{Aabb, DVec3};
use minecraft_agent::navigation::Rotation;
use minecraft_agent::simulation::Gait;
use minecraft_agent::skills::{self, Hand, Living, Profile, Screen};
use std::mem::take;

const SIGHT: f64 = 64.0;

/// @agent claude-opus-5-6
#[derive(QueryData)]
pub(crate) struct Seen {
    entity: Entity,
    position: &'static Position,
    kind: &'static EntityKindComponent,
    physics: &'static Physics,
    dimensions: &'static EntityDimensions,
    name: Option<&'static CustomName>,
    item: Option<&'static ItemItem>,
    health: Option<&'static Health>,
    size: Option<&'static AbstractCubeMobSize>,
    is_baby: (
        Option<&'static AbstractAgeableBaby>,
        Option<&'static ZombieBaby>,
        Option<&'static PiglinBaby>,
        Option<&'static ZoglinBaby>,
    ),
    is_sheared: Option<&'static SheepSheared>,
    absorption: Option<&'static PlayerAbsorption>,
    is_using_item: Option<&'static AbstractLivingUsingItem>,
    is_sneaking: Option<&'static AbstractEntityShiftKeyDown>,
    is_sprinting: Option<&'static Sprinting>,
    look: Option<&'static LookDirection>,
    effects: &'static ActiveEffects,
    looks: Option<&'static Looks>,
    attributes: Option<&'static AttributeValues>,
    profile: Option<&'static GameProfileComponent>,
    is_invisible: Option<&'static Invisible>,
    is_living: Has<AbstractLiving>,
    is_monster: Has<AbstractMonster>,
    is_aggressive: Option<&'static Aggressive>,
    is_creepy: Option<&'static Creepy>,
}

impl SeenItem<'_, '_> {
    fn game_mode(&self, players: Option<&TabList>) -> Option<GameMode> {
        let profile = &self.profile?.0;
        let listed = players.and_then(|players| players.get(&profile.uuid));
        Some(listed.map_or(GameMode::Survival, |listed| listed.gamemode))
    }

    /// What the game calls an `Enemy`, without those that nobody provoked.
    fn is_enemy(&self) -> bool {
        let is_aggressive = self.is_aggressive.is_some_and(|aggressive| **aggressive);
        let is_attacking = self.attributes.is_some_and(|all| all.is_attacking);
        match **self.kind {
            EntityKind::Enderman => is_attacking || self.is_creepy.is_some_and(|creepy| **creepy),
            EntityKind::ZombifiedPiglin => is_attacking || is_aggressive,
            EntityKind::Piglin => is_aggressive,
            EntityKind::Slime
            | EntityKind::MagmaCube
            | EntityKind::Phantom
            | EntityKind::Ghast
            | EntityKind::Hoglin
            | EntityKind::Shulker
            | EntityKind::EnderDragon => true,
            _ => self.is_monster,
        }
    }

    fn is_baby(&self) -> bool {
        let (ageable, zombie, piglin, zoglin) = self.is_baby;
        ageable.is_some_and(|is_baby| **is_baby)
            || zombie.is_some_and(|is_baby| **is_baby)
            || piglin.is_some_and(|is_baby| **is_baby)
            || zoglin.is_some_and(|is_baby| **is_baby)
    }

    fn gait(&self) -> Gait {
        let Some(attributes) = self.attributes else {
            return Gait::default();
        };
        let gait = attributes.traits().gait();
        let is_known = attributes.get(Attribute::MovementSpeed).is_some();
        let is_mob = is_known && **self.kind != EntityKind::Player;
        Gait {
            walking_speed: match is_mob {
                true => gait.walking_speed * gait.walking_speed,
                false => gait.walking_speed,
            },
            ..gait
        }
    }

    /// How many times as large it is as its kind: by its attribute, its size as a cube and its age.
    ///
    /// @agent claude-opus-5-6
    fn scale(&self) -> f32 {
        let scale = self.attributes.and_then(|all| all.get(Attribute::Scale));
        let scale = scale.map_or(1.0, |scale| scale as f32);
        match self.size {
            Some(size) => scale * **size as f32,
            None if self.is_baby() => scale * 0.5,
            None => scale,
        }
    }

    fn living(&self, players: Option<&TabList>) -> Living {
        let looks = self.looks.cloned().unwrap_or_default();
        let health = self.health.map_or(0.0, |health| **health);
        let is_using = self.is_using_item.is_some_and(|is_using| **is_using);
        let used_hand = match looks.uses_off_hand {
            true => Hand::Off,
            false => Hand::Main,
        };
        let attributes = self.attributes;
        let max_health = attributes.and_then(|all| all.get(Attribute::MaxHealth));
        Living {
            health,
            max_health: max_health.map_or(20.0, |health| health as f32).max(health),
            gait: self.gait(),
            absorption: self.absorption.map_or(0.0, |absorption| **absorption),
            used_hand: is_using.then_some(used_hand),
            is_blocking: is_using && looks.is_blocking(),
            is_sneaking: self.is_sneaking.is_some_and(|is_sneaking| **is_sneaking),
            is_sprinting: self.is_sprinting.is_some_and(|is_sprinting| **is_sprinting),
            hurt_time: looks.hurt_time,
            swing_time: looks.swing_time,
            swell: looks.swell,
            is_enemy: self.is_enemy(),
            is_baby: self.is_baby(),
            is_sheared: self.is_sheared.is_some_and(|is_sheared| **is_sheared),
            wool_color: looks.wool_color.filter(|_| self.is_sheared.is_some()),
            armor: looks.armor,
            attack_reach: attack_reach(
                looks.attack_range.as_ref(),
                self.attributes,
                self.game_mode(players),
            ),
            main_hand: looks.main_hand,
            off_hand: looks.off_hand,
            effects: effects(self.effects),
        }
    }

    fn player(&self, id: i32, hud: &Hud, players: Option<&TabList>) -> Option<Profile> {
        let profile = &self.profile?.0;
        Some(Profile {
            id,
            name: profile.name.clone(),
            team: hud.team_of(&profile.name).map(str::to_owned),
            is_spectator: self.game_mode(players) == Some(GameMode::Spectator),
            is_invisible: self.is_invisible.is_some_and(|is_invisible| **is_invisible),
        })
    }

    fn entity(
        &self,
        id: i32,
        pos: DVec3,
        players: Option<&TabList>,
        context: &Context,
    ) -> skills::Entity {
        let EntityDimensions {
            width,
            height,
            eye_height,
            fixed,
        } = *self.dimensions;
        let scale = if fixed { 1.0 } else { self.scale() };
        let half = f64::from(width * scale / 2.0);
        let half = DVec3::new(half, 0.0, half);
        let top = DVec3::Y * f64::from(height * scale);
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
            bounds: Aabb::new(pos - half, pos + half + top),
            eye_height: eye_height * scale,
            has_custom_name: self.name.is_some_and(|name| name.is_some()),
            item: self.item.map(|item| stack(item, context)),
            living: self.is_living.then(|| Box::new(self.living(players))),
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
            Option<&TabList>,
            (&Enchantments, &Blocks, Option<&AttributeValues>),
        ),
        With<LocalEntity>,
    >,
    entities: Query<Seen>,
) {
    for (
        bot,
        navigation,
        position,
        index,
        mut fallen,
        mut hud,
        interpolations,
        players,
        (enchantments, blocks, attributes),
    ) in &mut bots
    {
        let fallen = take(&mut fallen.0);
        let agent = navigation.agent();
        if !agent.has_work() {
            continue;
        }
        let in_sight = entities
            .iter()
            .filter(|seen| seen.position.distance_squared_to(**position) < SIGHT * SIGHT);
        let context = Context::new(enchantments, blocks, attributes);
        let mut screen = Screen::default();
        hud.bypass_change_detection().show(&mut screen);
        let mut near: Vec<skills::Entity> = Vec::new();
        for seen in in_sight {
            let Some(id) = index.get_by_ecs_entity(seen.entity) else {
                continue;
            };
            screen.players.extend(seen.player(id.0, &hud, players));
            if seen.entity != bot {
                let pos = interpolations.pos(id.0);
                let pos = pos.unwrap_or_else(|| dvec3(**seen.position));
                near.push(seen.entity(id.0, pos, players, &context));
            }
        }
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
