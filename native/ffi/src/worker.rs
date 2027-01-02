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

use minecraft_agent::navigation::Draft;
use std::panic::{AssertUnwindSafe, catch_unwind};
use std::sync::mpsc::{Receiver, Sender, channel};
use std::sync::{Arc, LazyLock};
use std::thread::Builder;

/// @agent claude-opus-5-6
static WORKER: LazyLock<Option<Sender<Arc<Draft>>>> = LazyLock::new(|| {
    let (sender, receiver) = channel();
    let started = Builder::new()
        .name("Agent drafts".into())
        .spawn(move || work(&receiver));
    started.ok().map(|_| sender)
});

/// @agent claude-opus-5-6
fn work(drafts: &Receiver<Arc<Draft>>) {
    for draft in drafts {
        let _ = catch_unwind(AssertUnwindSafe(|| draft.run()));
    }
}

/// @agent claude-opus-5-6
pub fn has_worker() -> bool {
    WORKER.is_some()
}

/// @agent claude-opus-5-6
pub fn hand_over(draft: Arc<Draft>) {
    if let Some(worker) = &*WORKER {
        let _ = worker.send(draft);
    }
}
