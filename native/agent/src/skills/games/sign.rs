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

use super::round::{Outcome, Referee, Round, RoundState};
use crate::skills::Screen;
use std::mem;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Place {
    Title,
    Subtitle,
    ActionBar,
    Sidebar,
    Chat,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Meaning {
    Lobby,
    Countdown,
    Started,
    Won,
    Lost,
    Draw,
    Over,
    Refilled,
    RefillsIn,
    Doom,
    DeathmatchIn,
    Deathmatch,
}

/// @agent claude-opus-5-6
#[derive(Clone, Debug, Default)]
pub struct Signs {
    signs: Vec<(Meaning, Place, String)>,
    seen: Option<Screen>,
}

impl Signs {
    pub fn new(signs: impl IntoIterator<Item = (Meaning, Place, &'static str)>) -> Self {
        let signs = signs.into_iter();
        Self {
            signs: signs
                .map(|(meaning, place, text)| (meaning, place, text.to_owned()))
                .collect(),
            seen: None,
        }
    }

    fn read(&self, own_name: &str, place: Place, line: &str) -> Option<(Meaning, Option<u32>)> {
        let signs = self.signs.iter().filter(|(_, at, _)| *at == place);
        signs.into_iter().find_map(|(meaning, _, text)| {
            let found = captured(&text.replace("{me}", own_name), line.trim())?;
            let number = found.first().and_then(|found| seconds(found));
            let needs_number = matches!(
                meaning,
                Meaning::Countdown | Meaning::RefillsIn | Meaning::DeathmatchIn
            );
            (number.is_some() || !needs_number).then_some((*meaning, number))
        })
    }
}

/// @agent claude-opus-5-6
pub(crate) fn captured<'a>(pattern: &str, line: &'a str) -> Option<Vec<&'a str>> {
    let mut parts = pattern.split("{}");
    let mut left = line.strip_prefix(parts.next()?)?;
    let mut found = Vec::new();
    let mut parts = parts.peekable();
    while let Some(part) = parts.next() {
        let at = match parts.peek() {
            None => left.ends_with(part).then(|| left.len() - part.len()),
            Some(_) => left.find(part),
        }?;
        found.push(&left[..at]);
        left = &left[at + part.len()..];
    }
    left.is_empty().then_some(found)
}

/// @agent claude-opus-5-6
pub(crate) fn seconds(text: &str) -> Option<u32> {
    let mut parts = text.trim().split(':');
    parts.try_fold(0u32, |total, part| {
        let part: u32 = part.parse().ok()?;
        total.checked_mul(60)?.checked_add(part)
    })
}

impl Meaning {
    fn tell(self, number: Option<u32>, round: &mut Round) {
        match self {
            Self::Lobby => round.state = RoundState::Lobby,
            Self::Countdown if round.state == RoundState::Playing => {}
            Self::Countdown => {
                round.state = RoundState::Countdown;
                round.countdown = number;
            }
            Self::Started => round.start(),
            Self::Won => round.end(Some(Outcome::Won)),
            Self::Lost => round.end(Some(Outcome::Lost)),
            Self::Draw => round.end(Some(Outcome::Draw)),
            Self::Over => round.end(None),
            Self::Refilled => round.refills += 1,
            Self::RefillsIn => round.seconds_to_refill = number,
            Self::Doom => round.is_doom = true,
            Self::DeathmatchIn => round.seconds_to_deathmatch = number,
            Self::Deathmatch => round.is_deathmatch = true,
        }
    }
}

impl Referee for Signs {
    fn watch(&mut self, own_name: &str, screen: &Screen, round: &mut Round) {
        let seen = mem::take(&mut self.seen);
        let seen = seen.unwrap_or_else(|| Screen {
            title: screen.title.clone(),
            subtitle: screen.subtitle.clone(),
            ..Screen::default()
        });
        let singles = [
            (Place::Title, &seen.title, &screen.title),
            (Place::Subtitle, &seen.subtitle, &screen.subtitle),
            (Place::ActionBar, &seen.action_bar, &screen.action_bar),
        ];
        let singles = singles.into_iter().filter(|(_, old, new)| old != new);
        let singles = singles.map(|(place, _, new)| (place, new));
        let sidebar = screen.sidebar.iter();
        let sidebar = sidebar.filter(|line| !seen.sidebar.contains(line));
        let chat = screen.chat.iter().map(|line| (Place::Chat, line));
        let lines = singles
            .chain(sidebar.map(|line| (Place::Sidebar, line)))
            .chain(chat);
        for (place, line) in lines {
            if let Some((meaning, number)) = self.read(own_name, place, line) {
                meaning.tell(number, round);
            }
        }
        self.seen = Some(Screen {
            chat: Vec::new(),
            players: Vec::new(),
            ..screen.clone()
        });
    }
}
