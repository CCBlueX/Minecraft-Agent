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

use azalea::app::{App, Last, Plugin};
use azalea::core::tick::GameTick;
use azalea::ecs::prelude::*;
use azalea::ecs::schedule::Schedules;
use azalea::packet::game::ReceiveGamePacketEvent;
use azalea::protocol::packets::game::ClientboundGamePacket;
use std::time::{Duration, Instant};

const MOST_TICKS: u32 = 10;

/// @agent claude-opus-5-6
#[derive(Debug, Default)]
pub(crate) struct TimerPlugin;

/// Runs a tick every `tick`, and no faster than the server.
///
/// @agent claude-opus-5-6
#[derive(Debug, Resource)]
pub(crate) struct Timer {
    pub tick: Duration,
    server: Duration,
    is_frozen: bool,
    steps: u32,
    runs_normally: bool,
    last: Option<Instant>,
    waited: Duration,
}

impl Default for Timer {
    fn default() -> Self {
        Self {
            tick: Duration::from_millis(50),
            server: Duration::ZERO,
            is_frozen: false,
            steps: 0,
            runs_normally: true,
            last: None,
            waited: Duration::ZERO,
        }
    }
}

impl Timer {
    fn tick_length(&self) -> Duration {
        match self.is_frozen && self.steps == 0 {
            true => self.tick,
            false => self.tick.max(self.server),
        }
    }

    pub fn advance(&mut self, now: Instant) -> u32 {
        let tick = self.tick_length();
        let last = self.last.replace(now).unwrap_or(now);
        self.waited += now.duration_since(last);
        let ticks = self.waited.as_nanos() / tick.as_nanos();
        let ticks = u32::try_from(ticks).unwrap_or(u32::MAX);
        self.waited -= tick.saturating_mul(ticks);
        ticks.min(MOST_TICKS)
    }

    pub fn follow(&mut self, packet: &ClientboundGamePacket) {
        let before = self.tick_length();
        match packet {
            ClientboundGamePacket::Login(_) => {
                (self.server, self.is_frozen, self.steps) = (Duration::ZERO, false, 0);
            }
            ClientboundGamePacket::TickingState(packet) => {
                self.server = Duration::from_secs_f32(1.0 / packet.tick_rate.max(1.0));
                self.is_frozen = packet.is_frozen;
            }
            ClientboundGamePacket::TickingStep(packet) => self.steps = packet.tick_steps,
            _ => return,
        }
        let change = self.tick_length().as_secs_f64() / before.as_secs_f64();
        self.waited = self.waited.mul_f64(change);
    }

    pub fn start_tick(&mut self) {
        self.runs_normally = !self.is_frozen || self.steps > 0;
        self.steps = self.steps.saturating_sub(1);
    }

    /// Whether the world moves, which a frozen server stops for everything but players.
    ///
    /// @agent claude-opus-5-6
    pub fn runs_normally(&self) -> bool {
        self.runs_normally
    }
}

/// @agent claude-opus-5-6
#[derive(Resource)]
struct Ticking(Schedule);

impl Plugin for TimerPlugin {
    fn build(&self, app: &mut App) {
        app.init_resource::<Timer>()
            .add_message::<ReceiveGamePacketEvent>()
            .add_systems(Last, (follow_server, run_ticks).chain());
    }

    fn cleanup(&self, app: &mut App) {
        let mut schedules = app.world_mut().resource_mut::<Schedules>();
        if let Some(ticking) = schedules.insert(Schedule::new(GameTick)) {
            app.insert_resource(Ticking(ticking));
        }
    }
}

/// @agent claude-opus-5-6
fn follow_server(mut packets: MessageReader<ReceiveGamePacketEvent>, mut timer: ResMut<Timer>) {
    for event in packets.read() {
        timer.follow(&event.packet);
    }
}

/// @agent claude-opus-5-6
fn run_ticks(world: &mut World) {
    let ticks = world.resource_mut::<Timer>().advance(Instant::now());
    if ticks == 0 {
        return;
    }
    let Some(Ticking(mut ticking)) = world.remove_resource::<Ticking>() else {
        return;
    };
    for _ in 0..ticks {
        world.resource_mut::<Timer>().start_tick();
        ticking.run(world);
    }
    world.insert_resource(Ticking(ticking));
}
