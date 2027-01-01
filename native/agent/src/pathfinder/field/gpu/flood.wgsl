struct Round {
    size: vec3<u32>,
    number: u32,
    end_cell: vec2<u32>,
    end_brick: u32,
    ticket: u32,
    slot: u32,
}

struct State {
    front: vec2<u32>,
    low: vec2<u32>,
    high: vec2<u32>,
}

struct Notes {
    rounds: atomic<u32>,
    ticket: atomic<u32>,
    visits: atomic<u32>,
    touched: atomic<u32>,
    marks: array<atomic<u32>>,
}

struct Dispatch {
    x: atomic<u32>,
    y: u32,
    z: u32,
}

@group(0) @binding(0) var<storage, read> open: array<vec2<u32>>;
@group(0) @binding(1) var<storage, read_write> notes: Notes;
@group(0) @binding(2) var<uniform> round: Round;
@group(1) @binding(0) var<storage, read> states: array<State>;
@group(1) @binding(1) var<storage, read> tiles: array<u32>;
@group(1) @binding(2) var<storage, read_write> next_states: array<State>;
@group(1) @binding(3) var<storage, read_write> next_tiles: array<u32>;
@group(1) @binding(4) var<storage, read_write> dispatches: array<Dispatch, 129>;

var<workgroup> fronts: array<array<vec2<u32>, 216>, 2>;
var<workgroup> is_active: atomic<u32>;
var<workgroup> beside: atomic<u32>;

fn front_at(side: u32, x: u32, y: u32, z: u32) -> vec2<u32> {
    return fronts[side][(y * 6u + z) * 6u + x];
}

fn is_over() -> bool {
    let end = states[round.end_brick];
    return any(((end.low | end.high) & round.end_cell) != vec2(0u));
}

@compute @workgroup_size(216)
fn main(
    @builtin(workgroup_id) group: vec3<u32>,
    @builtin(local_invocation_index) index: u32,
) {
    let size = (round.size + 3u) / 4u;
    let number = tiles[group.x];
    let tile = vec3(number % size.x, number / size.x / size.z, number / size.x % size.z);
    let at = vec3(index % 6u, index / 36u, index / 6u % 6u);
    let brick = vec3<i32>(tile * 4u + at) - 1;
    let is_inside = all(brick >= vec3(0)) && all(brick < vec3<i32>(round.size));
    let place = vec3<u32>(brick);
    let here = (place.y * round.size.z + place.z) * round.size.x + place.x;
    let is_core = is_inside && all(at >= vec3(1u)) && all(at <= vec3(4u));
    var old: State;
    if is_inside {
        old = states[here];
        if any(old.front != vec2(0u)) {
            atomicStore(&is_active, 1u);
        }
    }
    fronts[0][index] = old.front;
    if index == 0u {
        atomicStore(&notes.ticket, round.ticket);
        atomicAdd(&notes.visits, 1u);
        if is_over() {
            atomicStore(&beside, 1u << 31u);
        }
    }
    workgroupBarrier();
    if atomicLoad(&beside) != 0u {
        return;
    }
    if atomicLoad(&is_active) == 0u {
        if is_core {
            next_states[here] = old;
        }
        return;
    }
    var room = vec2(0u);
    if is_inside {
        room = open[here] & ~(old.low | old.high);
    }
    var cells = vec2(0u);
    var next = old;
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
        next.low |= select(vec2(0u), spread, (phase & 1u) != 0u);
        next.high |= select(vec2(0u), spread, (phase & 2u) != 0u);
        workgroupBarrier();
        fronts[step & 1u][index] = spread;
        cells = spread;
        workgroupBarrier();
    }
    if is_core {
        next.front = cells;
        next_states[here] = next;
        let has_grown = any((next.low | next.high) != (old.low | old.high));
        if has_grown {
            atomicMax(&notes.rounds, round.number + 1u);
        }
        if has_grown || any(old.front != vec2(0u)) {
            atomicOr(&beside, 1u << 13u);
        }
        if any(cells != vec2(0u)) {
            atomicOr(&beside, sides(at));
        }
    }
    workgroupBarrier();
    if index < 27u && (atomicLoad(&beside) >> index & 1u) != 0u {
        let other = vec3<i32>(tile) + vec3<i32>(vec3(index % 3u, index / 9u, index / 3u % 3u)) - 1;
        if all(other >= vec3(0)) && all(other < vec3<i32>(size)) {
            let place = vec3<u32>(other);
            enter((place.y * size.z + place.z) * size.x + place.x, size.x * size.y * size.z);
        }
    }
}

fn sides(at: vec3<u32>) -> u32 {
    let low = at == vec3(1u);
    let high = at == vec3(4u);
    let x = 2u | select(0u, 1u, low.x) | select(0u, 4u, high.x);
    let z = x << 3u | select(0u, x, low.z) | select(0u, x << 6u, high.z);
    return z << 9u | select(0u, z, low.y) | select(0u, z << 18u, high.y);
}

fn enter(tile: u32, count: u32) {
    let mark = round.number + 2u;
    let old = atomicExchange(&notes.marks[tile], mark);
    if old == mark {
        return;
    }
    next_tiles[atomicAdd(&dispatches[round.slot + 1u].x, 1u)] = tile;
    if old == 0u {
        atomicStore(&notes.marks[count + atomicAdd(&notes.touched, 1u)], tile);
    }
}
