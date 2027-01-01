struct Round {
    size: vec3<u32>,
    number: u32,
    end_cell: vec2<u32>,
    end_brick: u32,
    ticket: u32,
}

struct Progress {
    rounds: atomic<u32>,
    ticket: atomic<u32>,
}

@group(0) @binding(0) var<storage, read> open: array<vec2<u32>>;
@group(0) @binding(1) var<storage, read_write> planes: array<vec4<u32>>;
@group(0) @binding(2) var<storage, read_write> progress: Progress;
@group(0) @binding(3) var<uniform> round: Round;
@group(1) @binding(0) var<storage, read> front: array<vec2<u32>>;
@group(1) @binding(1) var<storage, read> seen: array<vec2<u32>>;
@group(1) @binding(2) var<storage, read_write> next_front: array<vec2<u32>>;
@group(1) @binding(3) var<storage, read_write> next_seen: array<vec2<u32>>;

var<workgroup> fronts: array<array<vec2<u32>, 216>, 2>;
var<workgroup> is_active: atomic<u32>;

fn front_at(side: u32, x: u32, y: u32, z: u32) -> vec2<u32> {
    return fronts[side][(y * 6u + z) * 6u + x];
}

@compute @workgroup_size(216)
fn main(
    @builtin(workgroup_id) tile: vec3<u32>,
    @builtin(local_invocation_index) index: u32,
) {
    let at = vec3(index % 6u, index / 36u, index / 6u % 6u);
    let brick = vec3<i32>(tile * 4u + at) - 1;
    let is_inside = all(brick >= vec3(0)) && all(brick < vec3<i32>(round.size));
    let place = vec3<u32>(brick);
    let here = (place.y * round.size.z + place.z) * round.size.x + place.x;
    let is_core = is_inside && all(at >= vec3(1u)) && all(at <= vec3(4u));
    var cells = vec2(0u);
    if is_inside {
        cells = front[here];
        if any(cells != vec2(0u)) && all((seen[round.end_brick] & round.end_cell) == vec2(0u)) {
            atomicStore(&is_active, 1u);
        }
    }
    fronts[0][index] = cells;
    if index == 0u && all(tile == vec3(0u)) {
        atomicStore(&progress.ticket, round.ticket);
    }
    workgroupBarrier();
    if atomicLoad(&is_active) == 0u {
        if is_core {
            next_front[here] = vec2(0u);
            next_seen[here] = seen[here];
        }
        return;
    }
    var room = vec2(0u);
    if is_inside {
        room = open[here] & ~seen[here];
    }
    var added = vec4(0u);
    for (var step = 1u; step <= 4u; step++) {
        let side = (step + 1u) & 1u;
        cells = fronts[side][index];
        var spread = ((cells & vec2(0x77777777u)) << vec2(1u))
            | ((cells & vec2(0xEEEEEEEEu)) >> vec2(1u))
            | ((cells & vec2(0x0FFF0FFFu)) << vec2(4u))
            | ((cells & vec2(0xFFF0FFF0u)) >> vec2(4u))
            | (cells << vec2(16u))
            | (cells >> vec2(16u))
            | vec2(cells.y << 16u, cells.x >> 16u);
        if at.x > 0u {
            spread |= (front_at(side, at.x - 1u, at.y, at.z) & vec2(0x88888888u)) >> vec2(3u);
        }
        if at.x < 5u {
            spread |= (front_at(side, at.x + 1u, at.y, at.z) & vec2(0x11111111u)) << vec2(3u);
        }
        if at.z > 0u {
            spread |= (front_at(side, at.x, at.y, at.z - 1u) & vec2(0xF000F000u)) >> vec2(12u);
        }
        if at.z < 5u {
            spread |= (front_at(side, at.x, at.y, at.z + 1u) & vec2(0x000F000Fu)) << vec2(12u);
        }
        if at.y > 0u {
            spread.x |= front_at(side, at.x, at.y - 1u, at.z).y >> 16u;
        }
        if at.y < 5u {
            spread.y |= front_at(side, at.x, at.y + 1u, at.z).x << 16u;
        }
        spread &= room;
        room &= ~spread;
        let phase = (round.number * 4u + step) % 3u + 1u;
        added |= vec4(
            select(vec2(0u), spread, (phase & 1u) != 0u),
            select(vec2(0u), spread, (phase & 2u) != 0u),
        );
        workgroupBarrier();
        fronts[step & 1u][index] = spread;
        cells = spread;
        workgroupBarrier();
    }
    if is_core {
        next_front[here] = cells;
        next_seen[here] = seen[here] | added.xy | added.zw;
        if any(added != vec4(0u)) {
            planes[here] |= added;
            atomicMax(&progress.rounds, round.number + 1u);
        }
    }
}
