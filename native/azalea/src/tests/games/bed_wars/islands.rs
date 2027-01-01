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

use super::super::super::server::{Console, bot_name};
use super::super::arena::{clear, give};
use minecraft_agent::skills::shop::{Catalogue, Currency, Offer, Shelf};

pub const FLOOR: i32 = -30;
const FAR: i32 = 27;
pub const COLORS: [&str; 4] = ["red", "blue", "green", "yellow"];
const KIT: [&str; 4] = [
    "hotbar.0 with wooden_sword",
    "armor.chest with leather_chestplate",
    "armor.legs with leather_leggings",
    "armor.feet with leather_boots",
];
const ITEMS: [(&str, u32, Currency, u32); 12] = [
    ("white_wool", 16, Currency::Iron, 4),
    ("oak_planks", 16, Currency::Gold, 4),
    ("end_stone", 12, Currency::Iron, 24),
    ("stone_sword", 1, Currency::Iron, 10),
    ("iron_sword", 1, Currency::Gold, 7),
    ("diamond_sword", 1, Currency::Emerald, 4),
    ("chainmail_boots", 1, Currency::Iron, 30),
    ("iron_boots", 1, Currency::Gold, 12),
    ("wooden_pickaxe", 1, Currency::Iron, 10),
    ("iron_pickaxe", 1, Currency::Gold, 3),
    ("shears", 1, Currency::Iron, 20),
    ("golden_apple", 1, Currency::Gold, 3),
];
const UPGRADES: [(&str, &str, u32); 4] = [
    ("upgrade-swords", "paper", 4),
    ("upgrade-armor", "book", 2),
    ("upgrade-armor", "book", 4),
    ("upgrade-forge", "brick", 2),
];

/// @agent claude-opus-5-6
pub struct Islands {
    pub console: Console,
    pub teams: usize,
    pub size: usize,
}

/// @agent claude-opus-5-6
pub fn catalogue() -> Catalogue {
    let items = ITEMS.iter().enumerate();
    let items = items.map(|(index, (name, count, currency, price))| {
        Offer::item(name, *count, *currency, *price).on(Shelf::Trade(index))
    });
    let upgrades = UPGRADES.iter().enumerate();
    let upgrades = upgrades.map(|(index, (name, _, price))| {
        Offer::upgrade(name, Currency::Diamond, *price).on(Shelf::Trade(index))
    });
    Catalogue {
        items: items.collect(),
        upgrades: upgrades.collect(),
        ..Catalogue::default()
    }
}

/// @agent claude-opus-5-6
fn recipe(buy: &str, price: u32, sell: &str, count: u32) -> String {
    format!(
        "{{buy:{{id:\"{buy}\",count:{price}}},sell:{{id:\"{sell}\",count:{count}}},\
         maxUses:999999,rewardExp:0b,xp:0,priceMultiplier:0.0f}}"
    )
}

/// @agent claude-opus-5-6
fn keeper(kind: &str, (x, z): (i32, i32), recipes: &[String]) -> String {
    let (y, recipes) = (FLOOR + 1, recipes.join(","));
    format!(
        "summon {kind} {x}.5 {y} {z}.5 {{NoAI:1b,Invulnerable:1b,Silent:1b,PersistenceRequired:1b,\
         VillagerData:{{type:\"plains\",profession:\"armorer\",level:5}},\
         Offers:{{Recipes:[{recipes}]}}}}"
    )
}

/// @agent claude-opus-5-6
fn at(island: usize, out: i32, side: i32) -> (i32, i32) {
    let along = FAR + out;
    [
        (-along, side),
        (0 - side, -along),
        (along, -side),
        (side, along),
    ][island]
}

impl Islands {
    pub fn run(&self, commands: impl IntoIterator<Item = String>) {
        for command in commands {
            self.console.run(&command);
        }
    }

    pub fn island(&self, team: usize, round: usize) -> usize {
        let step = if self.teams == 2 { 2 } else { 1 };
        (team * step + round) % 4
    }

    pub fn members(&self, team: usize) -> impl Iterator<Item = usize> + use<> {
        team * self.size..(team + 1) * self.size
    }

    pub fn return_home(&self, bot: usize, round: usize) -> Vec<String> {
        let name = bot_name(bot);
        let (x, z) = at(
            self.island(bot / self.size, round),
            2,
            (bot % self.size) as i32,
        );
        let y = FLOOR + 1;
        let mut commands = give(bot, &KIT);
        commands.push(format!("tp {name} {x}.5 {y} {z}.5"));
        commands.push(format!("gamemode survival {name}"));
        commands.push(format!("effect give {name} instant_health 1 10 true"));
        commands.push(format!("effect give {name} saturation 1 20 true"));
        commands
    }

    pub fn bed(&self, team: usize, round: usize) -> (i32, i32) {
        at(self.island(team, round), -2, 0)
    }

    pub fn prepare(&self, round: usize) -> Vec<String> {
        let mut commands = vec!["kill @e[type=!player]".to_owned()];
        commands.extend(clear(FLOOR));
        let all = (0..4).map(|island| at(island, 0, 0));
        for (radius, (x, z)) in all.map(|pos| (6, pos)).chain([(5, (0, 0))]) {
            let (west, north, east, south) = (x - radius, z - radius, x + radius, z + radius);
            for (block, low, high) in [("stone", 3, 1), ("grass_block", 0, 0)] {
                let (low, high) = (FLOOR - low, FLOOR - high);
                let fill = format!("fill {west} {low} {north} {east} {high} {south} {block}");
                commands.push(fill);
            }
        }
        for (team, color) in COLORS.iter().enumerate().take(self.teams) {
            let (island, y) = (self.island(team, round), FLOOR + 1);
            let facing = ["west", "north", "east", "south"][island];
            let bed = [(-3, "foot"), (-2, "head")].map(|(out, part)| {
                let (x, z) = at(island, out, 0);
                format!("setblock {x} {y} {z} {color}_bed[facing={facing},part={part}]")
            });
            commands.extend(bed);
            let items = ITEMS
                .map(|(name, count, currency, price)| recipe(currency.into(), price, name, count));
            let upgrades = UPGRADES.map(|(_, token, price)| recipe("diamond", price, token, 1));
            commands.push(keeper("villager", at(island, 2, 5), &items));
            commands.push(keeper("wandering_trader", at(island, 2, -5), &upgrades));
            commands.push(format!(
                "scoreboard players display name {color} beds \"{color} bed stands\""
            ));
            commands.push(format!("scoreboard players set {color} beds 1"));
            commands.push(format!("team empty {color}"));
            for bot in self.members(team) {
                commands.push(format!("team join {color} {}", bot_name(bot)));
                commands.extend(self.return_home(bot, round));
            }
        }
        commands.push("scoreboard players reset * wool".into());
        commands.push("scoreboard players reset * planks".into());
        commands.push("scoreboard players reset * stone".into());
        commands
    }

    pub fn generate(&self, seconds: u32, round: usize, forges: &[u32]) -> Vec<String> {
        let drop = |name: &str, count: u32, (x, z): (i32, i32)| {
            let y = FLOOR + 1;
            format!(
                "summon item {x}.5 {y} {z}.5 {{Motion:[0.0,0.0,0.0],\
                 Item:{{id:\"{name}\",count:{count}}}}}"
            )
        };
        let mut drops = Vec::new();
        for (team, forge) in forges.iter().enumerate() {
            let island = self.island(team, round);
            drops.push(drop("iron_ingot", 1 + forge, at(island, 5, -1)));
            if seconds.is_multiple_of(6) {
                drops.push(drop("gold_ingot", 1 + forge, at(island, 5, 1)));
            }
        }
        if seconds % 25 == 1 {
            drops.extend([(-4, 0), (4, 0)].map(|pos| drop("diamond", 1, pos)));
        }
        if seconds % 40 == 30 {
            drops.extend([(0, -4), (0, 4)].map(|pos| drop("emerald", 1, pos)));
        }
        drops
    }

    pub fn watch(&self, beds: &[bool], round: usize) -> Vec<String> {
        let standing = (0..self.teams).filter(|team| beds[*team]);
        let mut commands: Vec<String> = standing
            .map(|team| {
                let ((x, z), y) = (self.bed(team, round), FLOOR + 1);
                let color = COLORS[team];
                format!("execute unless block {x} {y} {z} {color}_bed run say {color} bed is gone")
            })
            .collect();
        for (_, token, _) in &UPGRADES[1..] {
            commands.push(format!(
                "execute as @a if items entity @s container.* {token} run say bought {token}"
            ));
        }
        commands
            .push("execute as @a if items entity @s container.* paper run say bought paper".into());
        commands
    }

    pub fn enhance(&self, tiers: &[[u32; 3]]) -> Vec<String> {
        let mut commands = Vec::new();
        for ([swords, armor, _], color) in tiers.iter().zip(COLORS) {
            if *swords > 0 {
                commands.push(format!("enchant @a[team={color}] sharpness 1"));
            }
            if *armor > 0 {
                for slot in ["chest", "legs", "feet"] {
                    commands.push(format!(
                        "item modify entity @a[team={color}] armor.{slot} {{function:\
                         \"set_enchantments\",enchantments:{{protection:{armor}}}}}"
                    ));
                }
            }
        }
        commands
    }
}
