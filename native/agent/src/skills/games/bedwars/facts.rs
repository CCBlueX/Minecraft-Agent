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

use super::campaign::Campaign;
use super::defence::Fill;
use super::scores::{Activity, Facts};
use crate::math::DVec3;
use crate::skills::games::way::across;
use crate::skills::shop::{Currency, Wish};

impl Campaign<'_> {
    pub fn facts(&self) -> Facts {
        let (agent, now) = (self.agent, self.agent.ticks());
        let (terrain, pos) = (agent.terrain(), agent.player().pos);
        let (foes, allies) = (self.game.opponents(), self.game.allies());
        let spot = self.next_spot();
        let cheapest = |fill: Fill| self.mode.catalogue.cheapest(|name| fill.is(name));
        let cover = spot.and_then(|spot| cheapest(spot.fill));
        let has_cover_blocks = spot.is_some_and(|spot| self.has_blocks(spot.fill));
        let wish = self.next_wish();
        let offer = wish.and_then(|wish| wish.offer(&self.mode.catalogue));
        let (wanted, upgrade) = (self.next_upgrade(false), self.next_upgrade(true));
        let target = self.rush_target();
        let bed = target.and_then(|target| self.bed_of(target));
        let (avoided, ore_at, hunt_at, current, has_set_out) = {
            let memory = self.memory();
            let avoided = target.and_then(|target| memory.avoided.get(&target).copied());
            let ore_at = memory.ore_at.clone();
            let (current, has_set_out) = (memory.current, memory.has_set_out);
            (avoided, ore_at, memory.hunt_at, current, has_set_out)
        };
        let is_guarded = target.zip(bed).is_some_and(|(target, bed)| {
            let members = self.members(target);
            let near = |member: &DVec3| member.distance(bed.as_dvec3()) < 8.0;
            self.is_covered(target) && members.iter().any(|member| near(&member.pos))
        });
        let can_get = |currency: Currency| {
            let rests = ore_at
                .get(<&str>::from(currency))
                .is_some_and(|at| now < *at);
            !rests && self.neutral_generator(currency).is_some()
        };
        let brawl = self.brawl();
        let count = |activity| self.plan(|plan| plan.count(activity, self.id));
        let spawn = self.spawn();
        let away = (across(pos - spawn) / 60.0).min(1.0);
        Facts {
            seconds: self.game.round().seconds(),
            has_bed: self.has_bed(),
            away: if self.is_on_island() { 0.0 } else { away },
            current,
            has_set_out,
            cover_layer: spot
                .filter(|_| cover.is_some() || has_cover_blocks)
                .map(|spot| spot.layer),
            has_cover_blocks,
            affords_cover: cover.is_some_and(|offer| self.affords(offer)),
            coverers: count(Activity::Cover),
            open_spots: self.plan(|plan| plan.open_spots(terrain.region())),
            intruder_distance: self.intruder().map(|foe| foe.distance_to(self.home())),
            defenders: count(Activity::Defend),
            intruders: self.intruders(&foes).len(),
            is_nobody_home: allies.iter().all(|ally| across(ally.pos - spawn) >= 12.0),
            is_almost_there: bed.is_some_and(|bed| bed.as_dvec3().distance(pos) < 14.0),
            wish_urgency: wish.filter(|_| offer.is_some()).map(|wish| wish.urgency),
            wishes_wool: wish.is_some_and(|wish| wish.name == "wool"),
            affords_wish: offer.is_some_and(|offer| self.affords(offer)),
            can_get_diamonds: wanted.is_some() && can_get(Currency::Diamond),
            diamond_mates: count(Activity::Diamonds),
            has_enough_diamonds: self.has_enough(Currency::Diamond),
            can_get_emeralds: can_get(Currency::Emerald),
            emerald_mates: count(Activity::Emeralds),
            has_enough_emeralds: self.has_enough(Currency::Emerald),
            has_sword: self.is_met(&Wish::STONE_SWORD),
            has_iron_sword: self.is_met(&Wish::IRON_SWORD),
            has_armor: self.is_met(&Wish::CHAIN_ARMOR),
            upgrade: upgrade.map(|offer| Some(offer.name) == wanted.map(|wanted| wanted.name)),
            has_target: target.is_some(),
            is_target_avoided: avoided.is_some_and(|until| until > now),
            is_target_weak: bed.is_some() && !is_guarded,
            is_last_target: self.targets() == 1,
            rushers: target.map_or(0, |team| self.plan(|plan| plan.rushers(team, self.id))),
            wool: self.wool(),
            has_prey: now >= hunt_at && self.prey().is_some(),
            hunters: count(Activity::Hunt),
            brawl_distance: brawl.as_ref().map(|(_, foe)| foe.distance_to(pos)),
            helps_person: brawl.is_some_and(|(mate, _)| self.game.is_person(mate.id)),
        }
    }
}
