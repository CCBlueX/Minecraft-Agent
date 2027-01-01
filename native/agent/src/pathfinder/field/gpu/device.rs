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

use super::{Flood, GpuError, MAX_ROUNDS, PROGRESS};
use bytemuck::{Pod, Zeroable, bytes_of};
use std::num::NonZeroU64;
use std::ops::Range;
use wgpu::{
    Adapter, Backends, BindGroup, BindGroupDescriptor, BindGroupEntry, BindGroupLayout,
    BindGroupLayoutDescriptor, BindGroupLayoutEntry, BindingResource, BindingType, Buffer,
    BufferBinding, BufferBindingType, BufferDescriptor, BufferUsages, ComputePipeline,
    ComputePipelineDescriptor, Device, DeviceDescriptor, DeviceType, Instance, InstanceDescriptor,
    Limits, PipelineLayoutDescriptor, Queue, ShaderStages, include_wgsl,
};

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct Adapters {
    pub with_software: bool,
    pub with_integrated: bool,
}

impl Adapters {
    fn rank(self, adapter: &Adapter) -> Option<u32> {
        match adapter.get_info().device_type {
            DeviceType::DiscreteGpu => Some(0),
            DeviceType::VirtualGpu => Some(1),
            DeviceType::IntegratedGpu => self.with_integrated.then_some(2),
            DeviceType::Cpu => self.with_software.then_some(3),
            DeviceType::Other => None,
        }
    }
}

/// @agent claude-opus-5-6
pub(super) fn request(adapters: Adapters) -> Result<(String, Device, Queue), GpuError> {
    let instance = Instance::new(InstanceDescriptor::new_without_display_handle());
    let found = pollster::block_on(instance.enumerate_adapters(Backends::PRIMARY));
    let ranked = found
        .into_iter()
        .filter_map(|adapter| Some((adapters.rank(&adapter)?, adapter)));
    let (_, adapter) = ranked
        .min_by_key(|(rank, _)| *rank)
        .ok_or(GpuError::Missing)?;
    let limits = adapter.limits();
    let descriptor = DeviceDescriptor {
        required_limits: Limits {
            max_buffer_size: limits.max_buffer_size,
            max_storage_buffer_binding_size: limits.max_storage_buffer_binding_size,
            ..Limits::defaults()
        },
        ..DeviceDescriptor::default()
    };
    let (device, queue) = pollster::block_on(adapter.request_device(&descriptor))
        .map_err(|error| GpuError::Lost(error.to_string()))?;
    Ok((adapter.get_info().name, device, queue))
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Pod, Zeroable)]
#[repr(C)]
struct Round {
    size: [u32; 3],
    number: u32,
    end_cell: u64,
    end_brick: u32,
    ticket: u32,
}

/// @agent claude-opus-5-6
pub(super) fn rounds(flood: &Flood, numbers: Range<u32>, ticket: u32, stride: u32) -> Vec<u8> {
    let (end_brick, end_cell) = flood.end();
    let mut bytes = vec![0; numbers.len() * stride as usize];
    for (place, number) in bytes.chunks_exact_mut(stride as usize).zip(numbers) {
        let round = Round {
            size: flood.open.size().to_array().map(i32::cast_unsigned),
            number,
            end_cell,
            end_brick: end_brick as u32,
            ticket,
        };
        place[..size_of::<Round>()].copy_from_slice(bytes_of(&round));
    }
    bytes
}

/// @agent claude-opus-5-6
#[derive(Debug)]
pub(super) struct Kernel {
    pub pipeline: ComputePipeline,
    pub stride: u32,
    fixed: BindGroupLayout,
    side: BindGroupLayout,
}

impl Kernel {
    pub fn new(device: &Device) -> Self {
        let storage = |read_only| BindingType::Buffer {
            ty: BufferBindingType::Storage { read_only },
            has_dynamic_offset: false,
            min_binding_size: None,
        };
        let round = BindingType::Buffer {
            ty: BufferBindingType::Uniform,
            has_dynamic_offset: true,
            min_binding_size: NonZeroU64::new(size_of::<Round>() as u64),
        };
        let layout = |types: [BindingType; 4]| {
            let mut binding = 0;
            let entries = types.map(|ty| {
                binding += 1;
                BindGroupLayoutEntry {
                    binding: binding - 1,
                    visibility: ShaderStages::COMPUTE,
                    ty,
                    count: None,
                }
            });
            device.create_bind_group_layout(&BindGroupLayoutDescriptor {
                label: None,
                entries: &entries,
            })
        };
        let fixed = layout([storage(true), storage(false), storage(false), round]);
        let side = layout([storage(true), storage(true), storage(false), storage(false)]);
        let module = device.create_shader_module(include_wgsl!("flood.wgsl"));
        let pipeline = device.create_compute_pipeline(&ComputePipelineDescriptor {
            label: None,
            layout: Some(&device.create_pipeline_layout(&PipelineLayoutDescriptor {
                label: None,
                bind_group_layouts: &[Some(&fixed), Some(&side)],
                immediate_size: 0,
            })),
            module: &module,
            entry_point: Some("main"),
            compilation_options: Default::default(),
            cache: None,
        });
        Self {
            pipeline,
            stride: device.limits().min_uniform_buffer_offset_alignment.max(32),
            fixed,
            side,
        }
    }
}

/// @agent claude-opus-5-6
#[derive(Debug)]
pub(super) struct Buffers {
    pub count: u64,
    pub open: Buffer,
    pub planes: Buffer,
    pub progress: Buffer,
    pub rounds: Buffer,
    pub fronts: [Buffer; 2],
    pub seen: [Buffer; 2],
    pub result: Buffer,
    pub fixed: BindGroup,
    pub sides: [BindGroup; 2],
}

impl Buffers {
    pub fn new(device: &Device, kernel: &Kernel, count: u64) -> Self {
        let buffer = |size: u64, usage: BufferUsages| {
            device.create_buffer(&BufferDescriptor {
                label: None,
                size,
                usage: usage | BufferUsages::COPY_DST,
                mapped_at_creation: false,
            })
        };
        let storage = |size| buffer(size, BufferUsages::STORAGE | BufferUsages::COPY_SRC);
        let group = |layout: &BindGroupLayout, resources: [BindingResource; 4]| {
            let mut binding = 0;
            let entries = resources.map(|resource| {
                binding += 1;
                BindGroupEntry {
                    binding: binding - 1,
                    resource,
                }
            });
            device.create_bind_group(&BindGroupDescriptor {
                label: None,
                layout,
                entries: &entries,
            })
        };
        let open = storage(count * 8);
        let planes = storage(count * 16);
        let progress = storage(PROGRESS);
        let rounds = buffer(u64::from(MAX_ROUNDS * kernel.stride), BufferUsages::UNIFORM);
        let fronts = [storage(count * 8), storage(count * 8)];
        let seen = [storage(count * 8), storage(count * 8)];
        let round = BindingResource::Buffer(BufferBinding {
            buffer: &rounds,
            offset: 0,
            size: NonZeroU64::new(size_of::<Round>() as u64),
        });
        let fixed = group(
            &kernel.fixed,
            [
                open.as_entire_binding(),
                planes.as_entire_binding(),
                progress.as_entire_binding(),
                round,
            ],
        );
        let side = |from: usize| {
            let resources = [
                fronts[from].as_entire_binding(),
                seen[from].as_entire_binding(),
                fronts[1 - from].as_entire_binding(),
                seen[1 - from].as_entire_binding(),
            ];
            group(&kernel.side, resources)
        };
        let sides = [side(0), side(1)];
        Self {
            count,
            open,
            planes,
            progress,
            rounds,
            result: buffer(PROGRESS + count * 16, BufferUsages::MAP_READ),
            fronts,
            seen,
            fixed,
            sides,
        }
    }
}
