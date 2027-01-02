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

use super::Scene;

type Value<T> = Box<dyn Fn(&Scene, &T) -> f64 + Send>;

/// @agent claude-opus-5-6
pub struct Score<T> {
    pub name: &'static str,
    pub weight: f64,
    pub value: Value<T>,
}

/// @agent claude-opus-5-6
pub struct Scores<T>(pub Vec<Score<T>>);

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Pick {
    pub index: usize,
    pub score: f64,
}

impl<T> Score<T> {
    pub fn new(
        name: &'static str,
        weight: f64,
        value: impl Fn(&Scene, &T) -> f64 + Send + 'static,
    ) -> Self {
        Self {
            name,
            weight,
            value: Box::new(value),
        }
    }

    pub fn of(&self, scene: &Scene, option: &T) -> f64 {
        if self.weight == 0.0 {
            return 0.0;
        }
        self.weight * (self.value)(scene, option)
    }
}

impl<T> Scores<T> {
    fn position(&self, name: &str) -> Option<usize> {
        self.0.iter().position(|score| score.name == name)
    }

    pub fn get_mut(&mut self, name: &str) -> Option<&mut Score<T>> {
        let index = self.position(name)?;
        self.0.get_mut(index)
    }

    pub fn remove(&mut self, name: &str) -> Option<Score<T>> {
        let index = self.position(name)?;
        Some(self.0.remove(index))
    }

    pub fn move_to(&mut self, name: &str, index: usize) {
        if let Some(score) = self.remove(name) {
            self.0.insert(index.min(self.0.len()), score);
        }
    }

    pub fn of(&self, scene: &Scene, option: &T) -> f64 {
        self.0.iter().map(|score| score.of(scene, option)).sum()
    }

    pub fn best(&self, scene: &Scene, options: &[T]) -> Option<Pick> {
        let mut best: Option<Pick> = None;
        for (index, option) in options.iter().enumerate() {
            let score = self.of(scene, option);
            if best.is_none_or(|best| score > best.score) {
                best = Some(Pick { index, score });
            }
        }
        best
    }

    pub fn reason(&self, scene: &Scene, options: &[T], picked: usize) -> &'static str {
        let ahead = |score: &Score<T>| {
            let all = options.iter().map(|option| score.of(scene, option));
            score.of(scene, &options[picked]) - all.sum::<f64>() / options.len() as f64
        };
        let ahead = self.0.iter().map(|score| (score.name, ahead(score)));
        let most = ahead.max_by(|(_, one), (_, other)| one.total_cmp(other));
        most.map_or("", |(name, _)| name)
    }
}
