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

use super::modifier::{Argument, Modifier, number};
use azalea::core::identifier::Identifier;
use azalea::ecs::prelude::*;
use azalea::protocol::packets::game::c_game_event::EventType;
use azalea::protocol::packets::game::c_set_time::ClockState;
use azalea::protocol::packets::game::{ClientboundGameEvent, ClientboundSetTime};
use azalea::registry::Registry;
use azalea::registry::data::{Timeline, WorldClock};
use azalea::registry::holder::Registries;
use azalea::registry::holder::dimension_type::DimensionKindElement;
use azalea::registry::holder::tags::TagContents;
use simdnbt::owned::NbtTag;

/// What the light of the sky follows: the clocks of the server and its weather.
///
/// @agent claude-opus-5-6
#[derive(Component, Debug, Default)]
pub(crate) struct Sky {
    clocks: Vec<(WorldClock, ClockState)>,
    game_time: u64,
    rain: f32,
    thunder: f32,
}

impl Sky {
    pub fn set_time(&mut self, packet: &ClientboundSetTime) {
        self.advance(packet.game_time.wrapping_sub(self.game_time) as i64);
        for (clock, state) in &packet.clock_updates {
            self.clocks.retain(|(other, _)| other != clock);
            self.clocks.push((clock.clone(), state.clone()));
        }
    }

    pub fn change_weather(&mut self, packet: &ClientboundGameEvent) {
        match packet.event {
            EventType::StartRaining => self.rain = 0.0,
            EventType::StopRaining => self.rain = 1.0,
            EventType::RainLevelChange => self.rain = packet.param.clamp(0.0, 1.0),
            EventType::ThunderLevelChange => self.thunder = packet.param.clamp(0.0, 1.0),
            _ => {}
        }
    }

    pub fn clear(&mut self) {
        (self.rain, self.thunder) = (0.0, 0.0);
    }

    pub fn tick(&mut self) {
        self.advance(1);
    }

    fn advance(&mut self, ticks: i64) {
        self.game_time = self.game_time.wrapping_add_signed(ticks);
        for (_, clock) in &mut self.clocks {
            let moved = f64::from(clock.partial_tick) + ticks as f64 * f64::from(clock.rate);
            let whole = moved.floor();
            clock.total_ticks = clock.total_ticks.saturating_add_signed(whole as i64);
            clock.partial_tick = (moved - whole) as f32;
        }
    }

    fn rate(&self, clock: &WorldClock) -> f64 {
        let clock = self.clocks.iter().find(|(other, _)| other == clock);
        clock.map_or(0.0, |(_, clock)| f64::from(clock.rate))
    }

    fn ticks(&self, clock: &WorldClock) -> f64 {
        let clock = self.clocks.iter().find(|(other, _)| other == clock);
        clock.map_or(0.0, |(_, clock)| {
            clock.total_ticks as f64 + f64::from(clock.partial_tick)
        })
    }
}

/// The light of the sky in a dimension without a fixed time.
///
/// @agent claude-opus-5-6
#[derive(Clone, Debug)]
pub(super) struct Daylight {
    level: f32,
    tracks: Vec<Track>,
    has_weather: bool,
}

/// @agent claude-opus-5-6
#[derive(Clone, Debug)]
struct Track {
    clock: WorldClock,
    period: Option<f64>,
    modifier: Modifier,
    is_constant: bool,
    keyframes: Vec<(f64, Argument)>,
}

impl Daylight {
    pub fn new(
        dimension: &DimensionKindElement,
        level: f32,
        registries: &Registries,
        tags: &TagContents,
    ) -> Self {
        let known = registries.contents.extra.get(&Timeline::NAME);
        let timelines = dimension.timelines.clone().into_iter();
        let timelines = timelines.flat_map(|set| set.into_iter(tags));
        Self {
            level,
            tracks: timelines
                .filter_map(|timeline| Track::new(known?.map.get(&timeline.into_ident())?))
                .collect(),
            has_weather: dimension.has_skylight && !dimension.has_ceiling,
        }
    }

    pub fn day_ticks(&self, sky: &Sky) -> u32 {
        let days = self.tracks.iter().filter_map(|track| {
            let rate = sky.rate(&track.clock);
            Some(track.period.filter(|_| rate > 0.0)? / rate)
        });
        days.fold(0.0, f64::max) as u32
    }

    pub fn is_dark(&self, sky: &Sky) -> bool {
        let tracks = self.tracks.iter();
        let level = tracks.fold(self.level, |level, track| track.apply(level, sky));
        let (rain, thunder) = match self.has_weather {
            true => (sky.rain, sky.rain * sky.thunder),
            false => (0.0, 0.0),
        };
        let level = level + (4.0 - level) * 0.3125 * (rain - thunder);
        let level = level + (4.0 - level) * 0.527_343_75 * thunder;
        (15.0 - level.clamp(0.0, 15.0)) as i32 >= 4
    }
}

impl Track {
    fn new(timeline: &NbtTag) -> Option<Self> {
        let timeline = timeline.compound()?;
        let tracks = timeline.get("tracks")?.compound()?;
        let track = tracks.get("minecraft:gameplay/sky_light_level")?;
        let track = track.compound()?;
        let text = |name| track.get(name).and_then(NbtTag::string);
        let keyframes = track.get("keyframes")?.list()?.compounds()?.iter();
        let keyframes = keyframes.map(|keyframe| {
            let ticks = number(keyframe.get("ticks")?)?;
            Some((ticks, Argument::read(keyframe.get("value")?)?))
        });
        let keyframes: Vec<_> = keyframes.collect::<Option<_>>()?;
        let clock = timeline.get("clock")?.string()?.to_string();
        (!keyframes.is_empty()).then_some(Self {
            clock: WorldClock::from(Identifier::new(clock)),
            period: timeline.get("period_ticks").and_then(number),
            modifier: text("modifier").map_or(Modifier::Override, Modifier::named),
            is_constant: text("ease").is_some_and(|ease| ease.to_str() == "constant"),
            keyframes,
        })
    }

    fn argument(&self, ticks: f64) -> Argument {
        let ticks = self.period.map_or(ticks, |period| ticks.rem_euclid(period));
        let last = self.keyframes.len() - 1;
        let next = self.keyframes.iter().position(|(at, _)| *at > ticks);
        let (from, to) = match (next, self.period) {
            (Some(0), None) => return self.keyframes[0].1,
            (None, None) => return self.keyframes[last].1,
            (Some(0), Some(period)) => {
                let (at, value) = self.keyframes[last];
                ((at - period, value), self.keyframes[0])
            }
            (None, Some(period)) => {
                let (at, value) = self.keyframes[0];
                (self.keyframes[last], (at + period, value))
            }
            (Some(next), _) => (self.keyframes[next - 1], self.keyframes[next]),
        };
        if self.is_constant {
            return from.1;
        }
        let share = (ticks - from.0) / (to.0 - from.0).max(1.0);
        from.1.lerp(to.1, share as f32)
    }

    fn apply(&self, level: f32, sky: &Sky) -> f32 {
        let argument = self.argument(sky.ticks(&self.clock));
        self.modifier.apply(level, argument)
    }
}
