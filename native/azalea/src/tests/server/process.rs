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

use super::clicks::follows_seen_click;
use super::edges::follows_edge_stop;
use parking_lot::Mutex;
use std::collections::HashMap;
use std::env;
use std::fs;
use std::io::{BufRead, BufReader, Write};
use std::net::TcpListener;
use std::path::PathBuf;
use std::process::{Child, ChildStdin, Command, Stdio};
use std::sync::Arc;
use std::sync::mpsc;
use std::thread;
use std::time::{Duration, Instant};

const PROPERTIES: &str = "online-mode=false
white-list=false
spawn-protection=0
difficulty=peaceful
gamemode=survival
max-players=500
allow-flight=true
enforce-secure-profile=false
pause-when-empty-seconds=-1
sync-chunk-writes=false
";

const FLAT: &str = "level-type=minecraft:flat
generate-structures=false
view-distance=5
simulation-distance=5
";

const VOID: &str = "level-type=minecraft:flat
generate-structures=false
generator-settings={\"biome\":\"minecraft:the_void\",\"layers\":[{\"block\":\"minecraft:air\",\"height\":1}]}
view-distance=8
simulation-distance=8
";

const JOINING: &str = " (while joining)";

const AT_EDGE: &str = " (after a stop at an edge)";

const SEEN: &str = " (the click was in view)";

const PUNISHMENTS: &str = r#"Punishments:
  All:
    remove-violations-after: 300
    checks: [Simulation, GroundSpoof, Timer, NoFall, Knockback, Explosion, Post, BadPackets,
      PacketOrder, Crash, Reach, Hitboxes, Vehicle, NoSlow, Sprint, MultiActions, Place, Baritone,
      Break, TransactionOrder, Elytra, Chat, Exploit, Interact, Aim, FastStab, Autoclicker]
    commands: ["1:1 [alert]"]
"#;

const STILL: [&str; 6] = [
    "advance_time false",
    "advance_weather false",
    "spawn_mobs false",
    "random_tick_speed 0",
    "fall_damage false",
    "locator_bar false",
];

/// @agent claude-opus-5-6
pub fn anticheat() -> Option<PathBuf> {
    let jar = env::var("MINECRAFT_ANTICHEAT").ok()?;
    Some(fs::canonicalize(jar).expect("the anticheat's jar exists"))
}

/// @agent claude-opus-5-6
fn plain(line: &[u8]) -> String {
    let line = String::from_utf8_lossy(line);
    let mut parts = line.split("\x1b[");
    let start = parts.next().unwrap_or_default().to_owned();
    parts.fold(start, |text, part| {
        text + part.split_once('m').map_or(part, |(_, rest)| rest)
    })
}

/// @agent claude-opus-5-6
fn last_word(text: &str) -> &str {
    text.rsplit(' ').next().unwrap_or_default()
}

/// @agent claude-opus-5-6
#[derive(Clone)]
pub struct Console {
    input: Arc<Mutex<ChildStdin>>,
    lines: Arc<Mutex<Vec<String>>>,
}

impl Console {
    pub fn run(&self, command: &str) {
        let _ = writeln!(self.input.lock(), "{command}");
    }

    pub fn lines(&self) -> Vec<String> {
        self.lines.lock().clone()
    }

    pub fn complaints_after(&self, start: &str) -> Vec<String> {
        self.lines()
            .into_iter()
            .skip_while(|line| !line.contains(start))
            .filter(|line| {
                ["moved ", "was kicked", "ERROR", "<--[HERE]"]
                    .iter()
                    .any(|complaint| line.contains(complaint))
            })
            .filter(|line| !line.ends_with(JOINING))
            .collect()
    }

    fn alerts(&self) -> Vec<String> {
        let mut lines = self.lines();
        lines.retain(|line| line.contains("Grim ") && line.contains(" failed "));
        lines
    }
}

/// @agent claude-opus-5-6
pub struct Server {
    process: Child,
    folder: PathBuf,
    pub console: Console,
    pub port: u16,
}

impl Server {
    pub fn start(name: &str) -> Self {
        let range = if anticheat().is_some() { 100 } else { 10 };
        let world = format!("{FLAT}entity-broadcast-range-percentage={range}\n");
        let server = Self::start_with(name, &world);
        for rule in STILL {
            server.console.run(&format!("gamerule {rule}"));
        }
        server
    }

    pub fn start_in_void(name: &str) -> Self {
        let server = Self::start_with(name, VOID);
        for rule in STILL {
            server.console.run(&format!("gamerule {rule}"));
        }
        server
    }

    pub fn start_natural(name: &str, seed: i64) -> Self {
        let world = format!("level-seed={seed}\nview-distance=8\nsimulation-distance=8\n");
        Self::start_with(name, &world)
    }

    fn start_with(name: &str, world: &str) -> Self {
        static STARTING: Mutex<()> = Mutex::new(());
        let _starting = STARTING.lock();
        let jar = env::var("MINECRAFT_SERVER").expect("MINECRAFT_SERVER names the server's jar");
        let jar = fs::canonicalize(jar).expect("the server's jar exists");
        let port = TcpListener::bind("127.0.0.1:0")
            .and_then(|listener| listener.local_addr())
            .expect("a free port")
            .port();
        let folder = env::temp_dir().join(format!("minecraft-agent-{name}-{port}"));
        fs::create_dir_all(&folder).expect("a folder for the server");
        fs::write(folder.join("eula.txt"), "eula=true\n").expect("a folder for the server");
        let properties = format!("{PROPERTIES}{world}server-port={port}\n");
        fs::write(folder.join("server.properties"), properties).expect("a folder for the server");
        let libraries = jar.with_file_name("bundle");
        let mut command = Command::new("java");
        command
            .arg("-Xmx2g")
            .arg(format!("-DbundlerRepoDir={}", libraries.display()))
            .arg("-Dpaper.disableStartupVersionCheck=true")
            .arg("-jar")
            .arg(&jar)
            .arg("nogui");
        if let Some(plugin) = anticheat() {
            let settings = folder.join("plugins/GrimAC");
            fs::create_dir_all(&settings).expect("a folder for the plugin");
            fs::write(settings.join("punishments.yml"), PUNISHMENTS)
                .expect("a folder for the plugin");
            command.arg("--add-plugin").arg(plugin);
        }
        let mut process = command
            .current_dir(&folder)
            .stdin(Stdio::piped())
            .stdout(Stdio::piped())
            .stderr(Stdio::null())
            .spawn()
            .expect("java runs");
        let input = process.stdin.take().expect("a piped input");
        let output = process.stdout.take().expect("a piped output");
        let lines = Arc::new(Mutex::new(Vec::new()));
        let (is_done, done) = mpsc::channel();
        let all = Arc::clone(&lines);
        thread::spawn(move || {
            let mut joined = HashMap::new();
            for line in BufReader::new(output).split(b'\n').map_while(Result::ok) {
                let mut line = plain(&line);
                if follows_edge_stop(&line) {
                    line += AT_EDGE;
                }
                if follows_seen_click(&line) {
                    line += SEEN;
                }
                if let Some((start, _)) = line.split_once(" joined the game") {
                    joined.insert(last_word(start).to_owned(), Instant::now());
                }
                if let Some((start, _)) = line.split_once(" moved too quickly!") {
                    let since = joined.get(last_word(start));
                    if since.is_some_and(|since| since.elapsed() < Duration::from_secs(1)) {
                        line += JOINING;
                    }
                }
                if line.contains("Done (") {
                    let _ = is_done.send(());
                }
                all.lock().push(line);
            }
        });
        let server = Self {
            process,
            folder,
            console: Console {
                input: Arc::new(Mutex::new(input)),
                lines,
            },
            port,
        };
        if done.recv_timeout(Duration::from_secs(120)).is_err() {
            panic!("the server did not start: {:#?}", server.console.lines());
        }
        server
    }

    pub fn address(&self) -> String {
        format!("127.0.0.1:{}", self.port)
    }
}

impl Drop for Server {
    fn drop(&mut self) {
        self.console.run("stop");
        let since = Instant::now();
        while since.elapsed() < Duration::from_secs(20) {
            if let Ok(Some(_)) = self.process.try_wait() {
                break;
            }
            thread::sleep(Duration::from_millis(100));
        }
        let _ = self.process.kill();
        let _ = self.process.wait();
        let _ = fs::remove_dir_all(&self.folder);
        let alerts = self.console.alerts();
        for alert in &alerts {
            println!("       {alert}");
        }
        let count = alerts
            .iter()
            .filter(|alert| !alert.ends_with(AT_EDGE) && !alert.ends_with(SEEN))
            .count();
        assert!(count == 0 || thread::panicking(), "{count} alerts");
    }
}
