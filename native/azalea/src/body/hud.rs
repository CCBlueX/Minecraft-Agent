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

use azalea::FormattedText;
use azalea::ecs::prelude::*;
use azalea::packet::game::ReceiveGamePacketEvent;
use azalea::protocol::packets::game::ClientboundGamePacket;
use azalea::protocol::packets::game::c_set_display_objective::DisplaySlot;
use azalea::protocol::packets::game::{c_set_objective, c_set_player_team};
use minecraft_agent::skills::Screen;
use rustc_hash::FxHashMap;
use std::cmp::Reverse;
use std::{iter, mem};

const MAX_LINES: usize = 15;

/// @agent claude-opus-5-6
#[derive(Clone, Debug, Default)]
struct Objective {
    title: String,
    scores: FxHashMap<String, (i32, Option<String>)>,
}

/// @agent claude-opus-5-6
#[derive(Clone, Debug, Default)]
struct Team {
    prefix: String,
    suffix: String,
    members: Vec<String>,
}

/// @agent claude-opus-5-6
#[derive(Clone, Component, Debug, Default)]
pub struct Hud {
    pub title: String,
    pub subtitle: String,
    pub action_bar: String,
    sidebar: String,
    objectives: FxHashMap<String, Objective>,
    teams: FxHashMap<String, Team>,
    chat: Vec<String>,
}

/// @agent claude-opus-5-6
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Sidebar {
    pub title: String,
    pub lines: Vec<String>,
}

impl Hud {
    pub fn sidebar(&self) -> Option<Sidebar> {
        let objective = self.objectives.get(&self.sidebar)?;
        let mut scores: Vec<_> = objective
            .scores
            .iter()
            .filter(|(owner, _)| !owner.starts_with('#'))
            .collect();
        scores.sort_by_key(|(owner, (score, _))| (Reverse(*score), owner.to_lowercase()));
        let lines = scores.into_iter().take(MAX_LINES);
        let lines = lines.map(|(owner, (_, display))| match display {
            Some(display) => display.clone(),
            None => self.name_of(owner),
        });
        Some(Sidebar {
            title: objective.title.clone(),
            lines: lines.collect(),
        })
    }

    pub fn team_of(&self, name: &str) -> Option<&str> {
        self.team(name).map(|(team, _)| team)
    }

    fn team(&self, name: &str) -> Option<(&str, &Team)> {
        let is_member = |team: &Team| team.members.iter().any(|member| member == name);
        let mut teams = self.teams.iter();
        let (team, members) = teams.find(|(_, team)| is_member(team))?;
        Some((team, members))
    }

    pub(super) fn show(&mut self, screen: &mut Screen) {
        screen.title.clone_from(&self.title);
        screen.subtitle.clone_from(&self.subtitle);
        screen.action_bar.clone_from(&self.action_bar);
        screen.sidebar = self.sidebar().map_or_else(Vec::new, |sidebar| {
            iter::once(sidebar.title).chain(sidebar.lines).collect()
        });
        screen.chat = mem::take(&mut self.chat);
    }

    pub fn name_of(&self, owner: &str) -> String {
        self.team(owner).map_or_else(
            || owner.to_owned(),
            |(_, team)| format!("{}{owner}{}", team.prefix, team.suffix),
        )
    }

    pub(crate) fn read(&mut self, packet: &ClientboundGamePacket) {
        let text = |text: &FormattedText| text.to_string();
        match packet {
            ClientboundGamePacket::SetTitleText(packet) => self.title = text(&packet.text),
            ClientboundGamePacket::SetSubtitleText(packet) => self.subtitle = text(&packet.text),
            ClientboundGamePacket::SetActionBarText(packet) => self.action_bar = text(&packet.text),
            ClientboundGamePacket::SystemChat(packet) if packet.overlay => {
                self.action_bar = text(&packet.content);
            }
            ClientboundGamePacket::SystemChat(packet) => {
                if self.chat.len() == 100 {
                    self.chat.remove(0);
                }
                self.chat.push(text(&packet.content));
            }
            ClientboundGamePacket::ClearTitles(_) => {
                self.title.clear();
                self.subtitle.clear();
            }
            ClientboundGamePacket::SetDisplayObjective(packet) => {
                if packet.slot == DisplaySlot::Sidebar {
                    self.sidebar.clone_from(&packet.objective_name);
                }
            }
            ClientboundGamePacket::SetObjective(packet) => {
                let name = packet.objective_name.clone();
                match &packet.method {
                    c_set_objective::Method::Add { display_name, .. }
                    | c_set_objective::Method::Change { display_name, .. } => {
                        self.objectives.entry(name).or_default().title = text(display_name);
                    }
                    c_set_objective::Method::Remove => {
                        self.objectives.remove(&name);
                    }
                }
            }
            ClientboundGamePacket::SetScore(packet) => {
                if let Some(objective) = self.objectives.get_mut(&packet.objective_name) {
                    let score = (packet.score as i32, packet.display.as_ref().map(text));
                    objective.scores.insert(packet.owner.clone(), score);
                }
            }
            ClientboundGamePacket::ResetScore(packet) => {
                let name = packet.objective_name.as_ref();
                let objectives = self.objectives.iter_mut();
                for (_, objective) in
                    objectives.filter(|(other, _)| name.is_none_or(|n| n == *other))
                {
                    objective.scores.remove(&packet.owner);
                }
            }
            ClientboundGamePacket::SetPlayerTeam(packet) => self.change_team(packet),
            _ => {}
        }
    }

    fn change_team(&mut self, packet: &c_set_player_team::ClientboundSetPlayerTeam) {
        if packet.method == c_set_player_team::Method::Remove {
            self.teams.remove(&packet.name);
            return;
        }
        if let c_set_player_team::Method::Add((_, members))
        | c_set_player_team::Method::Join(members) = &packet.method
        {
            for team in self.teams.values_mut() {
                team.members.retain(|member| !members.contains(member));
            }
        }
        let team = self.teams.entry(packet.name.clone()).or_default();
        if let c_set_player_team::Method::Add((parameters, _))
        | c_set_player_team::Method::Change(parameters) = &packet.method
        {
            team.prefix = parameters.player_prefix.to_string();
            team.suffix = parameters.player_suffix.to_string();
        }
        match &packet.method {
            c_set_player_team::Method::Add((_, members))
            | c_set_player_team::Method::Join(members) => team.members.extend_from_slice(members),
            c_set_player_team::Method::Leave(members) => {
                team.members.retain(|member| !members.contains(member));
            }
            _ => {}
        }
    }
}

/// @agent claude-opus-5-6
pub(crate) fn update_hud(
    mut packets: MessageReader<ReceiveGamePacketEvent>,
    mut huds: Query<&mut Hud>,
) {
    for event in packets.read() {
        if let Ok(mut hud) = huds.get_mut(event.entity) {
            hud.bypass_change_detection().read(&event.packet);
        }
    }
}
