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

use crate::body::Hud;
use crate::{Sidebar, body::Cooldowns};
use azalea::FormattedText;
use azalea::core::objectives::ObjectiveCriteria;
use azalea::protocol::packets::game::c_set_display_objective::DisplaySlot;
use azalea::protocol::packets::game::c_set_objective::Method;
use azalea::protocol::packets::game::c_set_player_team::{
    self, CollisionRule, NameTagVisibility, Parameters,
};
use azalea::protocol::packets::game::{
    ClientboundGamePacket, ClientboundResetScore, ClientboundSetDisplayObjective,
    ClientboundSetObjective, ClientboundSetPlayerTeam, ClientboundSetScore,
    ClientboundSetTitleText,
};
use minecraft_agent::item::Item;

/// @agent claude-opus-5-6
fn score(owner: &str, score: u32) -> ClientboundGamePacket {
    ClientboundGamePacket::SetScore(ClientboundSetScore {
        owner: owner.into(),
        objective_name: "game".into(),
        score,
        display: None,
        number_format: None,
    })
}

/// @agent claude-opus-5-6
#[test]
fn the_sidebar_shows_what_the_server_sent() {
    let mut hud = Hud::default();
    let text = |text: &str| FormattedText::from(text);
    assert_eq!(hud.sidebar(), None);
    for packet in [
        ClientboundGamePacket::SetTitleText(ClientboundSetTitleText { text: text("Go") }),
        ClientboundGamePacket::SetObjective(ClientboundSetObjective {
            objective_name: "game".into(),
            method: Method::Add {
                display_name: text("Game"),
                render_type: ObjectiveCriteria::Integer,
                number_format: None,
            },
        }),
        ClientboundGamePacket::SetDisplayObjective(ClientboundSetDisplayObjective {
            slot: DisplaySlot::Sidebar,
            objective_name: "game".into(),
        }),
        score("one", 1),
        score("gone", 2),
        score("three", 3),
        score("#hidden", 4),
        ClientboundGamePacket::SetPlayerTeam(ClientboundSetPlayerTeam {
            name: "team".into(),
            method: c_set_player_team::Method::Add((
                Parameters {
                    display_name: text("team"),
                    player_prefix: text("Kills: "),
                    player_suffix: text("!"),
                    nametag_visibility: NameTagVisibility::Always,
                    collision_rule: CollisionRule::Always,
                    color: None,
                    options: 0,
                },
                vec!["one".into()],
            )),
        }),
        ClientboundGamePacket::ResetScore(ClientboundResetScore {
            owner: "gone".into(),
            objective_name: None,
        }),
    ] {
        hud.read(&packet);
    }
    assert_eq!(hud.title, "Go");
    let sidebar = Sidebar {
        title: "Game".into(),
        lines: vec!["three".into(), "Kills: one!".into()],
    };
    assert_eq!(hud.sidebar(), Some(sidebar));
    assert_eq!(Cooldowns::default().of(Item(1)), 0);
}
