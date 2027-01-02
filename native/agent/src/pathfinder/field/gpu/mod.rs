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
mod kernel;
mod starts;

pub use device::Adapters;

use super::{Flood, Levels, Stages};
use crate::math::IVec3;
use crate::pathfinder::space::Bricks;
use bytemuck::{cast_slice, pod_read_unaligned};
use kernel::{Buffers, DISPATCH, HEADER, Kernel, MAX_ROUNDS};
use starts::Starts;
use std::sync::Arc;
use std::sync::atomic::{AtomicBool, Ordering::Relaxed};
use std::time::{Duration, Instant};
use wgpu::{
    AdapterInfo, BufferAsyncError, CommandEncoder, ComputePassDescriptor,
    ComputePassTimestampWrites, Device, MapMode, PollType, Queue,
};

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
#[derive(Clone, Copy, Debug)]
struct Done {
    rounds: u32,
    visits: u32,
    touched: u32,
    is_over: bool,
    work: Option<Duration>,
}

/// @agent claude-opus-5-6
#[derive(Debug)]
pub struct Gpu {
    info: AdapterInfo,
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
        let (info, device, queue) = device::request(adapters)?;
        let is_lost = Arc::new(AtomicBool::new(false));
        let lost = Arc::clone(&is_lost);
        device.on_uncaptured_error(Arc::new(move |_| lost.store(true, Relaxed)));
        let lost = Arc::clone(&is_lost);
        device.set_device_lost_callback(move |_, _| lost.store(true, Relaxed));
        let kernel = Kernel::new(&device);
        let mut gpu = Self {
            info,
            device,
            queue,
            kernel,
            buffers: None,
            open: None,
            is_lost,
            ticket: 0,
            round_time: Duration::from_micros(60),
        };
        gpu.warm_up()?;
        Ok(gpu)
    }

    fn warm_up(&mut self) -> Result<(), GpuError> {
        let size = IVec3::splat(64);
        let mut open = Bricks::empty(IVec3::ZERO, size);
        for cell in 0..size.element_product() {
            open.set(IVec3::new(cell & 63, cell >> 6 & 63, cell >> 12));
        }
        let mut goals = Bricks::empty(IVec3::ZERO, size);
        goals.set(IVec3::ZERO);
        let flood = Flood {
            open: Arc::new(open),
            goals: goals.into(),
            until: None,
            cancel: None,
        };
        for _ in 0..3 {
            match self.fill(&flood, Duration::from_secs(1)) {
                Ok(_) | Err(GpuError::Late) => {}
                Err(error) => return Err(error),
            }
        }
        self.check()
    }

    pub fn name(&self) -> &str {
        &self.info.name
    }

    pub fn fits(&self, adapters: Adapters) -> bool {
        adapters.rank(self.info.device_type).is_some()
    }

    #[cfg(test)]
    pub fn device(&self) -> Device {
        self.device.clone()
    }

    fn check(&self) -> Result<(), GpuError> {
        if self.is_lost.load(Relaxed) {
            Err(GpuError::Lost("it reported an error".into()))
        } else {
            Ok(())
        }
    }

    pub fn fill(&mut self, flood: &Flood, limit: Duration) -> Result<(Levels, Stages), GpuError> {
        self.check()?;
        let began = Instant::now();
        let starts = Starts::new(flood);
        let count = flood.open.cells().len() as u64;
        let tiles = ((flood.open.size() + 3) / 4).element_product() as u64;
        let limits = self.device.limits();
        let largest = limits
            .max_storage_buffer_binding_size
            .min(limits.max_buffer_size);
        let most = u64::from(limits.max_compute_workgroups_per_dimension);
        let Some(last_round) = starts.last_round() else {
            return Ok((scatter(flood, 0, &[], &[]), Stages::default()));
        };
        let room = starts.len().next_power_of_two();
        if tiles > most || Buffers::largest(count, tiles, room) > largest {
            return Err(GpuError::Missing);
        }
        if self
            .buffers
            .as_ref()
            .is_none_or(|old| old.count != count || old.tiles != tiles || old.room < room)
        {
            self.buffers = Some(Buffers::new(&self.device, &self.kernel, count, tiles, room));
            self.open = None;
        }
        self.upload(flood, &starts);
        let mut stages = Stages {
            upload: began.elapsed(),
            work: self.kernel.times.as_ref().map(|_| Duration::ZERO),
            ..Stages::default()
        };
        let mut start = 0;
        let done = loop {
            if flood.is_cancelled() {
                return Err(GpuError::Cancelled);
            }
            let batch = Duration::from_millis(1).as_secs_f64() / self.round_time.as_secs_f64();
            let batch = (batch as u32).clamp(4, MAX_ROUNDS).next_multiple_of(2);
            let submitted = Instant::now();
            let done = self.run(flood, &starts, start, batch)?;
            start += batch;
            stages.work = stages.work.zip(done.work).map(|(all, work)| all + work);
            let has_ended = done.is_over || done.rounds.max(last_round + 1) < start;
            let rounds = if has_ended {
                (done.rounds + batch).saturating_sub(start).max(1)
            } else {
                batch
            };
            self.round_time = (self.round_time * 3 + submitted.elapsed() / rounds) / 4;
            if has_ended {
                break done;
            }
            if began.elapsed() > limit {
                return Err(GpuError::Late);
            }
        };
        stages.rounds = done.rounds;
        stages.visits = done.visits;
        stages.flooding = began.elapsed() - stages.upload;
        let levels = self.download(flood, done)?;
        stages.readback = began.elapsed() - stages.upload - stages.flooding;
        Ok((levels, stages))
    }

    fn upload(&mut self, flood: &Flood, starts: &Starts) {
        let Some(buffers) = &self.buffers else {
            return;
        };
        let is_same = |open: &Arc<Bricks>| Arc::ptr_eq(open, &flood.open);
        if !self.open.as_ref().is_some_and(is_same) {
            let open = cast_slice(flood.open.cells());
            self.queue.write_buffer(&buffers.open, 0, open);
            self.open = Some(Arc::clone(&flood.open));
        }
        let mut encoder = self.device.create_command_encoder(&Default::default());
        let zeroed = [&buffers.states[0], &buffers.states[1], &buffers.notes];
        for buffer in zeroed {
            encoder.clear_buffer(buffer, 0, None);
        }
        encoder.copy_buffer_to_buffer(&self.kernel.empty, 0, &buffers.dispatch, 0, DISPATCH);
        self.queue.submit([encoder.finish()]);
        self.queue.write_buffer(&buffers.starts, 0, starts.bytes());
    }

    fn run(
        &mut self,
        flood: &Flood,
        starts: &Starts,
        start: u32,
        batch: u32,
    ) -> Result<Done, GpuError> {
        self.ticket = self.ticket.wrapping_add(1).max(1);
        let Some(buffers) = &self.buffers else {
            return Err(GpuError::Missing);
        };
        let numbers = start..start + batch;
        let stride = self.kernel.stride;
        let rounds = kernel::rounds(flood, starts, numbers, self.ticket, stride);
        self.queue.write_buffer(&buffers.rounds, 0, &rounds);
        let mut encoder = self.device.create_command_encoder(&Default::default());
        let empty = &self.kernel.empty;
        for dispatches in &buffers.dispatches {
            encoder.copy_buffer_to_buffer(empty, 0, dispatches, 0, empty.size());
        }
        let (one, all) = (&buffers.dispatch, &buffers.dispatches[0]);
        encoder.copy_buffer_to_buffer(one, 0, all, 0, DISPATCH);
        {
            let times = self.kernel.times.as_ref();
            let mut pass = encoder.begin_compute_pass(&ComputePassDescriptor {
                label: None,
                timestamp_writes: times.map(|(times, _)| ComputePassTimestampWrites {
                    query_set: times,
                    beginning_of_pass_write_index: Some(0),
                    end_of_pass_write_index: Some(1),
                }),
            });
            for slot in 0..batch {
                let side = (slot % 2) as usize;
                pass.set_bind_group(0, &buffers.fixed, &[slot * stride]);
                let joining = starts.of(start + slot).len() as u32;
                if slot == 0 || joining > 0 {
                    pass.set_pipeline(&self.kernel.join);
                    pass.set_bind_group(1, &buffers.sides[1 - side], &[]);
                    pass.dispatch_workgroups(joining.div_ceil(64).max(1), 1, 1);
                }
                pass.set_pipeline(&self.kernel.flood);
                pass.set_bind_group(1, &buffers.sides[side], &[]);
                let at = u64::from(slot) * DISPATCH;
                pass.dispatch_workgroups_indirect(&buffers.dispatches[side], at);
            }
        }
        encoder.copy_buffer_to_buffer(all, u64::from(batch) * DISPATCH, one, 0, DISPATCH);
        encoder.copy_buffer_to_buffer(&buffers.notes, 0, &buffers.result, 0, HEADER);
        if let Some((times, resolved)) = &self.kernel.times {
            encoder.resolve_query_set(times, 0..2, resolved, 0);
            encoder.copy_buffer_to_buffer(resolved, 0, &buffers.result, HEADER, 16);
        }
        let period = f64::from(self.queue.get_timestamp_period());
        let has_times = self.kernel.times.is_some();
        self.read(encoder, 2 * HEADER, |bytes| {
            let [rounds, _, visits, touched, is_over]: [u32; 5] = pod_read_unaligned(&bytes[..20]);
            let times = &bytes[HEADER as usize..][..16];
            let [from, to]: [u64; 2] = pod_read_unaligned(times);
            let work = to.saturating_sub(from) as f64 * period;
            Done {
                rounds,
                visits,
                touched,
                is_over: is_over != 0,
                work: has_times.then(|| Duration::from_nanos(work as u64)),
            }
        })
    }

    fn download(&self, flood: &Flood, done: Done) -> Result<Levels, GpuError> {
        let Some(buffers) = &self.buffers else {
            return Err(GpuError::Missing);
        };
        let touched = u64::from(done.touched);
        let mut encoder = self.device.create_command_encoder(&Default::default());
        {
            let mut pass = encoder.begin_compute_pass(&ComputePassDescriptor::default());
            pass.set_pipeline(&self.kernel.gather);
            let side = (done.rounds % 2) as usize;
            pass.set_bind_group(0, &buffers.gathered[side], &[0]);
            pass.dispatch_workgroups(done.touched, 1, 1);
        }
        let (notes, result) = (&buffers.notes, &buffers.result);
        encoder.copy_buffer_to_buffer(notes, 0, result, 0, HEADER);
        let list = HEADER + buffers.tiles * 4;
        encoder.copy_buffer_to_buffer(notes, list, result, HEADER, touched * 4);
        let planes = HEADER + (touched * 4).next_multiple_of(16);
        encoder.copy_buffer_to_buffer(&buffers.planes, 0, result, planes, touched * 1024);
        self.read(encoder, planes + touched * 1024, |bytes| {
            let tiles: &[u32] = cast_slice(&bytes[HEADER as usize..][..4 * done.touched as usize]);
            let planes: &[[u64; 2]] = cast_slice(&bytes[planes as usize..]);
            scatter(flood, done.rounds * 4, tiles, planes)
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

/// @agent claude-opus-5-6
fn scatter(flood: &Flood, levels: u32, tiles: &[u32], gathered: &[[u64; 2]]) -> Levels {
    let size = flood.open.size();
    let count: IVec3 = (size + 3) / 4;
    let mut planes = vec![[0; 2]; flood.open.cells().len()];
    let mut reached = 0;
    for (tile, gathered) in tiles.iter().zip(gathered.as_chunks::<64>().0) {
        let tile = tile.cast_signed();
        let (layer, width) = (
            tile % (count.x * count.z),
            4.min(size.x - tile % count.x * 4),
        );
        let corner = IVec3::new(layer % count.x, tile / (count.x * count.z), layer / count.x) * 4;
        for (row, gathered) in gathered.as_chunks::<4>().0.iter().enumerate() {
            let (y, z) = (corner.y + row as i32 / 4, corner.z + row as i32 % 4);
            if y < size.y && z < size.z {
                let place = ((y * size.z + z) * size.x + corner.x) as usize;
                let gathered = &gathered[..width as usize];
                planes[place..place + width as usize].copy_from_slice(gathered);
                let cells = gathered.iter().map(|[low, high]| (low | high).count_ones());
                reached += cells.sum::<u32>() as usize;
            }
        }
    }
    Levels::new(&flood.open, planes.into(), levels, reached).with_least(flood.goals.least)
}
