struct Round {
    size: vec3<u32>,
    number: u32,
    end_cell: vec2<u32>,
    end_brick: u32,
    ticket: u32,
    slot: u32,
    first_start: u32,
    end_start: u32,
}

struct State {
    front: vec2<u32>,
    low: vec2<u32>,
    high: vec2<u32>,
}

@group(0) @binding(0) var<storage, read> touched: array<u32>;
@group(0) @binding(1) var<storage, read> states: array<State>;
@group(0) @binding(2) var<storage, read_write> planes: array<vec4<u32>>;
@group(0) @binding(3) var<uniform> round: Round;

@compute @workgroup_size(64)
fn gather(
    @builtin(workgroup_id) group: vec3<u32>,
    @builtin(local_invocation_index) index: u32,
) {
    let size = (round.size + 3u) / 4u;
    let number = touched[8u + size.x * size.y * size.z + group.x];
    let tile = vec3(number % size.x, number / size.x / size.z, number / size.x % size.z);
    let brick = tile * 4u + vec3(index % 4u, index / 16u, index / 4u % 4u);
    var found = vec4(0u);
    if all(brick < round.size) {
        let here = states[(brick.y * round.size.z + brick.z) * round.size.x + brick.x];
        found = vec4(here.low, here.high);
    }
    planes[group.x * 64u + index] = found;
}
