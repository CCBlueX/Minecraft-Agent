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

use super::Flood;
use super::starts::{Start, Starts};
use bytemuck::{Pod, Zeroable, bytes_of, cast_slice};
use std::num::NonZeroU64;
use std::ops::Range;
use wgpu::{
    BindGroup, BindGroupDescriptor, BindGroupEntry, BindGroupLayout, BindGroupLayoutDescriptor,
    BindGroupLayoutEntry, BindingResource, BindingType, Buffer, BufferBinding, BufferBindingType,
    BufferDescriptor, BufferUsages, ComputePipeline, ComputePipelineDescriptor, Device, Features,
    PipelineLayoutDescriptor, QuerySet, QuerySetDescriptor, QueryType, ShaderModule, ShaderStages,
    include_wgsl,
    util::{BufferInitDescriptor, DeviceExt},
};

pub(super) const MAX_ROUNDS: u32 = 128;
pub(super) const HEADER: u64 = 32;
pub(super) const DISPATCH: u64 = 12;
const STATE: u64 = 24;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Pod, Zeroable)]
#[repr(C)]
struct Round {
    size: [u32; 3],
    number: u32,
    end_cell: u64,
    end_brick: u32,
    ticket: u32,
    slot: u32,
    first_start: u32,
    end_start: u32,
    rest: u32,
}

/// @agent claude-opus-5-6
pub(super) fn rounds(
    flood: &Flood,
    starts: &Starts,
    numbers: Range<u32>,
    ticket: u32,
    stride: u32,
) -> Vec<u8> {
    let (end_brick, end_cell) = flood.end();
    let mut bytes = vec![0; numbers.len() * stride as usize];
    for (slot, number) in numbers.enumerate() {
        let joining = starts.of(number);
        let round = Round {
            size: flood.open.size().to_array().map(i32::cast_unsigned),
            number,
            end_cell,
            end_brick: end_brick as u32,
            ticket,
            slot: slot as u32,
            first_start: joining.start,
            end_start: joining.end,
            rest: 0,
        };
        let place = slot * stride as usize;
        bytes[place..place + size_of::<Round>()].copy_from_slice(bytes_of(&round));
    }
    bytes
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug)]
enum Access {
    Read,
    Write,
    Round,
}

/// @agent claude-opus-5-6
fn layout(device: &Device, accesses: &[Access]) -> BindGroupLayout {
    let entries: Vec<_> = (0..)
        .zip(accesses)
        .map(|(binding, access)| {
            let (ty, size) = match access {
                Access::Read => (BufferBindingType::Storage { read_only: true }, None),
                Access::Write => (BufferBindingType::Storage { read_only: false }, None),
                Access::Round => (BufferBindingType::Uniform, round_size()),
            };
            BindGroupLayoutEntry {
                binding,
                visibility: ShaderStages::COMPUTE,
                ty: BindingType::Buffer {
                    ty,
                    has_dynamic_offset: size.is_some(),
                    min_binding_size: size,
                },
                count: None,
            }
        })
        .collect();
    device.create_bind_group_layout(&BindGroupLayoutDescriptor {
        label: None,
        entries: &entries,
    })
}

/// @agent claude-opus-5-6
fn round_size() -> Option<NonZeroU64> {
    NonZeroU64::new(size_of::<Round>() as u64)
}

/// @agent claude-opus-5-6
fn pipeline(
    device: &Device,
    module: &ShaderModule,
    entry_point: &str,
    layouts: &[Option<&BindGroupLayout>],
) -> ComputePipeline {
    device.create_compute_pipeline(&ComputePipelineDescriptor {
        label: None,
        layout: Some(&device.create_pipeline_layout(&PipelineLayoutDescriptor {
            label: None,
            bind_group_layouts: layouts,
            immediate_size: 0,
        })),
        module,
        entry_point: Some(entry_point),
        compilation_options: Default::default(),
        cache: None,
    })
}

/// @agent claude-opus-5-6
#[derive(Debug)]
pub(super) struct Kernel {
    pub join: ComputePipeline,
    pub flood: ComputePipeline,
    pub gather: ComputePipeline,
    pub stride: u32,
    pub empty: Buffer,
    pub times: Option<(QuerySet, Buffer)>,
    fixed: BindGroupLayout,
    side: BindGroupLayout,
    gathered: BindGroupLayout,
}

impl Kernel {
    pub fn new(device: &Device) -> Self {
        use Access::{Read, Write};
        let fixed = layout(device, &[Read, Write, Access::Round, Read]);
        let side = layout(device, &[Read, Read, Write, Write, Write]);
        let gathered = layout(device, &[Read, Read, Write, Access::Round]);
        let has_times = device.features().contains(Features::TIMESTAMP_QUERY);
        let flood = device.create_shader_module(include_wgsl!("flood.wgsl"));
        let gather = device.create_shader_module(include_wgsl!("gather.wgsl"));
        let sides = [Some(&fixed), Some(&side)];
        Self {
            join: pipeline(device, &flood, "join", &sides),
            flood: pipeline(device, &flood, "flood", &sides),
            gather: pipeline(device, &gather, "gather", &[Some(&gathered)]),
            stride: device
                .limits()
                .min_uniform_buffer_offset_alignment
                .max(size_of::<Round>() as u32),
            empty: device.create_buffer_init(&BufferInitDescriptor {
                label: None,
                contents: cast_slice(&[[0u32, 1, 1]; MAX_ROUNDS as usize + 1]),
                usage: BufferUsages::COPY_SRC,
            }),
            times: has_times.then(|| {
                let times = device.create_query_set(&QuerySetDescriptor {
                    label: None,
                    ty: QueryType::Timestamp,
                    count: 2,
                });
                let usage = BufferUsages::QUERY_RESOLVE | BufferUsages::COPY_SRC;
                (times, buffer(device, 16, usage))
            }),
            fixed,
            side,
            gathered,
        }
    }
}

/// @agent claude-opus-5-6
fn buffer(device: &Device, size: u64, usage: BufferUsages) -> Buffer {
    device.create_buffer(&BufferDescriptor {
        label: None,
        size,
        usage: usage | BufferUsages::COPY_DST,
        mapped_at_creation: false,
    })
}

/// @agent claude-opus-5-6
#[derive(Debug)]
pub(super) struct Buffers {
    pub count: u64,
    pub tiles: u64,
    pub room: u64,
    pub open: Buffer,
    pub starts: Buffer,
    pub notes: Buffer,
    pub rounds: Buffer,
    pub states: [Buffer; 2],
    pub dispatches: [Buffer; 2],
    pub dispatch: Buffer,
    pub planes: Buffer,
    pub result: Buffer,
    pub fixed: BindGroup,
    pub sides: [BindGroup; 2],
    pub gathered: [BindGroup; 2],
}

impl Buffers {
    pub fn largest(count: u64, tiles: u64, room: u64) -> u64 {
        let starts = room * size_of::<Start>() as u64;
        let notes = HEADER + tiles * 8 + count * 4;
        let result = HEADER * 2 + tiles * 1028;
        (count * STATE).max(notes).max(result).max(starts)
    }

    pub fn new(device: &Device, kernel: &Kernel, count: u64, tiles: u64, room: u64) -> Self {
        let storage = |size| {
            let usage = BufferUsages::STORAGE | BufferUsages::COPY_SRC;
            buffer(device, size, usage)
        };
        let pair = |size| [storage(size), storage(size)];
        let group = |layout: &BindGroupLayout, resources: &[BindingResource]| {
            let entries: Vec<_> = (0..)
                .zip(resources)
                .map(|(binding, resource)| BindGroupEntry {
                    binding,
                    resource: resource.clone(),
                })
                .collect();
            device.create_bind_group(&BindGroupDescriptor {
                label: None,
                layout,
                entries: &entries,
            })
        };
        let open = storage(count * 8);
        let starts = storage(room * size_of::<Start>() as u64);
        let notes = storage(HEADER + tiles * 8 + count * 4);
        let planes = storage(tiles * 1024);
        let rounds = buffer(
            device,
            u64::from(MAX_ROUNDS * kernel.stride),
            BufferUsages::UNIFORM,
        );
        let (states, lists) = (pair(count * STATE), pair(tiles * 4));
        let dispatches = [0, 1].map(|_| {
            let usage = BufferUsages::STORAGE | BufferUsages::INDIRECT | BufferUsages::COPY_SRC;
            buffer(device, kernel.empty.size(), usage)
        });
        let round = BindingResource::Buffer(BufferBinding {
            buffer: &rounds,
            offset: 0,
            size: round_size(),
        });
        let fixed = [
            open.as_entire_binding(),
            notes.as_entire_binding(),
            round.clone(),
            starts.as_entire_binding(),
        ];
        let fixed = group(&kernel.fixed, &fixed);
        let sides = [0, 1].map(|from| {
            let resources = [
                states[from].as_entire_binding(),
                lists[from].as_entire_binding(),
                states[1 - from].as_entire_binding(),
                lists[1 - from].as_entire_binding(),
                dispatches[1 - from].as_entire_binding(),
            ];
            group(&kernel.side, &resources)
        });
        let gathered = [0, 1].map(|from: usize| {
            let resources = [
                notes.as_entire_binding(),
                states[from].as_entire_binding(),
                planes.as_entire_binding(),
                round.clone(),
            ];
            group(&kernel.gathered, &resources)
        });
        Self {
            count,
            tiles,
            room,
            starts,
            result: buffer(device, 2 * HEADER + tiles * 1028, BufferUsages::MAP_READ),
            dispatch: buffer(device, DISPATCH, BufferUsages::COPY_SRC),
            open,
            notes,
            rounds,
            states,
            dispatches,
            planes,
            fixed,
            sides,
            gathered,
        }
    }
}
