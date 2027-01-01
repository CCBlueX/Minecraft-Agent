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

mod device;

pub use device::Adapters;

use super::{Flood, Levels};
use crate::pathfinder::space::Bricks;
use device::{Buffers, Kernel};
use std::sync::Arc;
use std::sync::atomic::{AtomicBool, Ordering::Relaxed};
use std::time::{Duration, Instant};
use wgpu::{
    BufferAsyncError, CommandEncoder, ComputePassDescriptor, Device, MapMode, PollType, Queue,
};

const MAX_ROUNDS: u32 = 128;
const PROGRESS: u64 = 8;

/// @agent claude-opus-5-6
#[derive(Clone, Debug, PartialEq, Eq, thiserror::Error)]
pub enum GpuError {
    #[error("no adapter fits")]
    Missing,
    #[error("the device was lost: {0}")]
    Lost(String),
    #[error("the flood took too long")]
    Late,
    #[error("the flood was cancelled")]
    Cancelled,
}

/// @agent claude-opus-5-6
#[derive(Debug)]
pub struct Gpu {
    name: String,
    device: Device,
    queue: Queue,
    kernel: Kernel,
    buffers: Option<Buffers>,
    open: Option<Arc<Bricks>>,
    is_lost: Arc<AtomicBool>,
    ticket: u32,
    round_time: Duration,
}

impl Gpu {
    pub fn open(adapters: Adapters) -> Result<Self, GpuError> {
        let (name, device, queue) = device::request(adapters)?;
        let is_lost = Arc::new(AtomicBool::new(false));
        let lost = Arc::clone(&is_lost);
        device.on_uncaptured_error(Arc::new(move |_| lost.store(true, Relaxed)));
        let lost = Arc::clone(&is_lost);
        device.set_device_lost_callback(move |_, _| lost.store(true, Relaxed));
        let kernel = Kernel::new(&device);
        let gpu = Self {
            name,
            device,
            queue,
            kernel,
            buffers: None,
            open: None,
            is_lost,
            ticket: 0,
            round_time: Duration::from_micros(60),
        };
        gpu.check()?;
        Ok(gpu)
    }

    pub fn name(&self) -> &str {
        &self.name
    }

    #[cfg(test)]
    pub fn lose(&self) {
        self.device.destroy();
    }

    fn check(&self) -> Result<(), GpuError> {
        if self.is_lost.load(Relaxed) {
            Err(GpuError::Lost("it reported an error".into()))
        } else {
            Ok(())
        }
    }

    pub fn fill(&mut self, flood: &Flood, limit: Duration) -> Result<Levels, GpuError> {
        self.check()?;
        let began = Instant::now();
        let count = flood.open.cells().len() as u64;
        let limits = self.device.limits();
        if count * 16
            > limits
                .max_storage_buffer_binding_size
                .min(limits.max_buffer_size)
        {
            return Err(GpuError::Missing);
        }
        if self.buffers.as_ref().is_none_or(|old| old.count != count) {
            self.buffers = Some(Buffers::new(&self.device, &self.kernel, count));
            self.open = None;
        }
        self.upload(flood);
        let mut done = 0;
        let rounds = loop {
            if flood.is_cancelled() {
                return Err(GpuError::Cancelled);
            }
            let batch = Duration::from_millis(1).as_secs_f64() / self.round_time.as_secs_f64();
            let batch = (batch as u32).clamp(4, MAX_ROUNDS).next_multiple_of(2);
            let submitted = Instant::now();
            let rounds = self.run(flood, done, batch)?;
            done += batch;
            self.round_time = (self.round_time * 3 + submitted.elapsed() / batch) / 4;
            if rounds < done {
                break rounds;
            }
            if began.elapsed() > limit {
                return Err(GpuError::Late);
            }
        };
        let planes = self.download()?;
        Ok(Levels::new(&flood.open, planes, rounds * 4))
    }

    fn upload(&mut self, flood: &Flood) {
        let Some(buffers) = &self.buffers else {
            return;
        };
        let is_same = |open: &Arc<Bricks>| Arc::ptr_eq(open, &flood.open);
        if !self.open.as_ref().is_some_and(is_same) {
            let open = bytemuck::cast_slice(flood.open.cells());
            self.queue.write_buffer(&buffers.open, 0, open);
            self.open = Some(Arc::clone(&flood.open));
        }
        let first = flood.first();
        let planes: Vec<[u64; 2]> = first.iter().map(|cells| [*cells, 0]).collect();
        let write = |buffer, data: &[u8]| self.queue.write_buffer(buffer, 0, data);
        write(&buffers.fronts[0], bytemuck::cast_slice(&first));
        write(&buffers.seen[0], bytemuck::cast_slice(&first));
        write(&buffers.planes, bytemuck::cast_slice(&planes));
        write(&buffers.progress, &[0; PROGRESS as usize]);
    }

    fn run(&mut self, flood: &Flood, done: u32, batch: u32) -> Result<u32, GpuError> {
        self.ticket = self.ticket.wrapping_add(1).max(1);
        let Some(buffers) = &self.buffers else {
            return Err(GpuError::Missing);
        };
        let rounds = device::rounds(flood, done..done + batch, self.ticket, self.kernel.stride);
        self.queue.write_buffer(&buffers.rounds, 0, &rounds);
        let mut encoder = self.device.create_command_encoder(&Default::default());
        {
            let mut pass = encoder.begin_compute_pass(&ComputePassDescriptor::default());
            pass.set_pipeline(&self.kernel.pipeline);
            let tiles = (flood.open.size() + 3) / 4;
            let tiles = tiles.to_array().map(i32::cast_unsigned);
            for round in 0..batch {
                pass.set_bind_group(0, &buffers.fixed, &[round * self.kernel.stride]);
                pass.set_bind_group(1, &buffers.sides[(round % 2) as usize], &[]);
                pass.dispatch_workgroups(tiles[0], tiles[1], tiles[2]);
            }
        }
        encoder.copy_buffer_to_buffer(&buffers.progress, 0, &buffers.result, 0, PROGRESS);
        self.read(encoder, PROGRESS, |bytes| {
            bytemuck::pod_read_unaligned(&bytes[..4])
        })
    }

    fn download(&self) -> Result<Box<[[u64; 2]]>, GpuError> {
        let Some(buffers) = &self.buffers else {
            return Err(GpuError::Missing);
        };
        let mut encoder = self.device.create_command_encoder(&Default::default());
        let (size, result) = (buffers.count * 16, &buffers.result);
        encoder.copy_buffer_to_buffer(&buffers.progress, 0, result, 0, PROGRESS);
        encoder.copy_buffer_to_buffer(&buffers.planes, 0, result, PROGRESS, size);
        self.read(encoder, PROGRESS + size, |bytes| {
            bytemuck::pod_collect_to_vec(&bytes[PROGRESS as usize..]).into()
        })
    }

    fn read<T>(
        &self,
        encoder: CommandEncoder,
        size: u64,
        read: impl FnOnce(&[u8]) -> T,
    ) -> Result<T, GpuError> {
        let Some(buffers) = &self.buffers else {
            return Err(GpuError::Missing);
        };
        let lost = |error: &dyn std::fmt::Display| {
            self.is_lost.store(true, Relaxed);
            GpuError::Lost(error.to_string())
        };
        let submission = self.queue.submit([encoder.finish()]);
        let (sender, receiver) = std::sync::mpsc::channel::<Result<(), BufferAsyncError>>();
        let result = buffers.result.slice(..size);
        result.map_async(MapMode::Read, move |mapped| {
            let _ = sender.send(mapped);
        });
        let wait = PollType::Wait {
            submission_index: submission,
            timeout: Some(Duration::from_secs(2)),
        };
        self.device.poll(wait).map_err(|error| lost(&error))?;
        let mapped = receiver.try_recv().map_err(|error| lost(&error))?;
        mapped.map_err(|error| lost(&error))?;
        self.check()?;
        let bytes = result.get_mapped_range().map_err(|error| lost(&error))?;
        let ticket: u32 = bytemuck::pod_read_unaligned(&bytes[4..8]);
        let value = (ticket == self.ticket).then(|| read(&bytes));
        drop(bytes);
        buffers.result.unmap();
        value.ok_or_else(|| lost(&"it returned an old result"))
    }
}
