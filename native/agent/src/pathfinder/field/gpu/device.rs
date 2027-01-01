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

use super::GpuError;
use wgpu::{
    Adapter, Backends, Device, DeviceDescriptor, DeviceType, DownlevelFlags, Features, Instance,
    InstanceDescriptor, InstanceFlags, Limits, Queue,
};

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct Adapters {
    pub with_software: bool,
    pub with_integrated: bool,
}

impl Adapters {
    fn rank(self, adapter: &Adapter) -> Option<u32> {
        let flags = adapter.get_downlevel_capabilities().flags;
        if !flags.contains(DownlevelFlags::COMPUTE_SHADERS | DownlevelFlags::INDIRECT_EXECUTION) {
            return None;
        }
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
    let mut descriptor = InstanceDescriptor::new_without_display_handle();
    descriptor.flags -= InstanceFlags::VALIDATION_INDIRECT_CALL;
    let instance = Instance::new(descriptor);
    let found = pollster::block_on(instance.enumerate_adapters(Backends::PRIMARY));
    let ranked = found
        .into_iter()
        .filter_map(|adapter| Some((adapters.rank(&adapter)?, adapter)));
    let (_, adapter) = ranked
        .min_by_key(|(rank, _)| *rank)
        .ok_or(GpuError::Missing)?;
    let limits = adapter.limits();
    let descriptor = DeviceDescriptor {
        required_features: adapter.features() & Features::TIMESTAMP_QUERY,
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
