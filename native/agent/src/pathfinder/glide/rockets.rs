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

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct Rockets {
    pub left: u32,
    pub burn_ticks: u32,
    pub boost_ticks: u32,
}

impl Rockets {
    pub fn can_fire(&self) -> bool {
        self.boost_ticks == 0 && self.left > 0
    }

    pub fn fire(&mut self) {
        if self.left > 0 {
            self.left -= 1;
            self.boost_ticks = self.burn_ticks;
        }
    }

    pub fn tick(&mut self) -> bool {
        let is_boosted = self.boost_ticks > 0;
        self.boost_ticks = self.boost_ticks.saturating_sub(1);
        is_boosted
    }
}
