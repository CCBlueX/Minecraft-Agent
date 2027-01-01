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

use super::derive::{Cells, classify, derive};
use super::{Terrain, rules::class};
use crate::math::{BlockPos, IVec3};
use crate::world::Section;
use std::sync::{Arc, LazyLock, OnceLock};

pub(crate) const WIDTH: usize = 18;
const COLUMNS: usize = WIDTH * WIDTH;

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
#[repr(align(32))]
pub(crate) struct Column {
    pub clear: u64,
    pub solid: u64,
    pub stand: u64,
    pub node: u64,
}

/// @agent claude-opus-5-6
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub(crate) struct Special {
    pub shaped: u64,
    pub hazard: u64,
    pub water: u64,
    pub swim: u64,
    pub climb: u64,
    pub hang: u64,
    pub crouch: u64,
    pub raised: u64,
    pub odd: u64,
    pub closed: u64,
    pub bowl: u64,
    pub costly: u64,
}

/// @agent claude-opus-5-6
#[derive(Clone, Debug)]
pub(crate) struct Specials {
    columns: [Special; COLUMNS],
    firsts: [u16; COLUMNS],
    raises: Vec<f32>,
}

/// @agent claude-opus-5-6
#[derive(Clone, Debug)]
pub(crate) struct Page {
    columns: [Column; COLUMNS],
    specials: Option<Box<Specials>>,
    edges: OnceLock<Option<Box<Edges>>>,
}

/// @agent claude-opus-5-6
#[derive(Clone, Debug)]
struct Edges {
    columns: [u64; 256],
    any: u64,
}

/// @agent claude-opus-5-6
pub(crate) struct NearEdges<'a> {
    pages: [Option<&'a Edges>; 2],
    shift: u32,
}

impl<'a> NearEdges<'a> {
    pub fn new(pages: [&'a Page; 2], shift: u32) -> Self {
        Self {
            pages: pages.map(Page::edges),
            shift,
        }
    }

    #[inline(always)]
    fn rows_of(&self, rows: impl Fn(&Edges) -> u64) -> u64 {
        let [low, high] = self.pages.map(|page| page.map_or(0, &rows));
        low >> self.shift | high << 1 << (63 - self.shift)
    }

    pub fn has(&self, wanted: u64) -> bool {
        self.rows_of(|edges| edges.any) & wanted != 0
    }

    #[inline(always)]
    pub fn rows(&self, x: i32, z: i32) -> u64 {
        self.rows_of(|edges| edges.columns[((x & 15) << 4 | z & 15) as usize])
    }
}

static NOTHING: Page = Page {
    columns: [Column {
        clear: 0,
        solid: 0,
        stand: 0,
        node: 0,
    }; COLUMNS],
    specials: None,
    edges: OnceLock::new(),
};

static AIR: LazyLock<Arc<Page>> = LazyLock::new(|| {
    Arc::new(Page {
        columns: [Column {
            clear: u64::MAX,
            ..Column::default()
        }; COLUMNS],
        specials: None,
        edges: OnceLock::new(),
    })
});

impl Page {
    pub fn nothing() -> &'static Self {
        &NOTHING
    }

    #[inline(always)]
    pub fn column(&self, index: usize) -> &Column {
        &self.columns[index]
    }

    #[inline(always)]
    pub fn special(&self, index: usize, class: impl Fn(&Special) -> u64) -> u64 {
        match &self.specials {
            Some(specials) => class(&specials.columns[index]),
            None => 0,
        }
    }

    #[inline(always)]
    pub fn has_specials(&self) -> bool {
        self.specials.is_some()
    }

    pub fn raise(&self, index: usize, row: u32) -> f32 {
        let Some(specials) = &self.specials else {
            return 0.0;
        };
        let raised = specials.columns[index].raised;
        if raised >> row & 1 == 0 {
            return 0.0;
        }
        let rank = (raised & ((1 << row) - 1)).count_ones();
        specials.raises[usize::from(specials.firsts[index]) + rank as usize]
    }

    fn edges(&self) -> Option<&Edges> {
        let edges = self.edges.get_or_init(|| {
            let mut edges = Box::new(Edges {
                columns: [0; 256],
                any: 0,
            });
            for (place, rows) in edges.columns.iter_mut().enumerate() {
                *rows = self.edges_at(column_index((place >> 4) as i32, (place & 15) as i32));
            }
            edges.any = edges.columns.iter().fold(0, |any, rows| any | rows);
            (edges.any != 0).then_some(edges)
        });
        edges.as_deref()
    }

    fn edges_at(&self, index: usize) -> u64 {
        let water = self.special(index, |special| special.water);
        let raised = self.special(index, |special| special.raised);
        let stands = self.columns[index].stand & !water;
        let first = index - WIDTH - 1;
        let beside = (0..9).map(|side| &self.columns[first + side / 3 * WIDTH + side % 3]);
        let dips = beside.fold(0, |dips, beside| {
            let open = beside.clear & (beside.clear >> 1 | 1 << 63);
            dips | open & (!beside.stand | raised)
        });
        stands & dips
    }

    fn raises(&self, index: usize) -> &[f32] {
        self.specials.as_ref().map_or(&[], |specials| {
            let first = usize::from(specials.firsts[index]);
            let count = specials.columns[index].raised.count_ones() as usize;
            &specials.raises[first..first + count]
        })
    }

    fn bytes(&self) -> usize {
        let specials = self.specials.as_ref().map_or(0, |specials| {
            size_of::<Specials>() + specials.raises.capacity() * size_of::<f32>()
        });
        let edges = self.edges.get().and_then(Option::as_ref);
        size_of::<Self>() + specials + edges.map_or(0, |_| size_of::<Edges>())
    }
}

/// @agent claude-opus-5-6
#[derive(Clone, Debug)]
pub(super) struct Chunk {
    sections: Box<[Arc<Section>]>,
    pages: Box<[Arc<Page>]>,
}

/// @agent claude-opus-5-6
pub(crate) fn column_index(x: i32, z: i32) -> usize {
    (((x & 15) + 1) * WIDTH as i32 + (z & 15) + 1) as usize
}

impl Chunk {
    pub fn new(terrain: &Terrain, corner: BlockPos) -> Self {
        Self::build(terrain, sections_at(terrain, corner), corner, None)
    }

    pub fn update(self: &Arc<Self>, terrain: &Terrain, corner: BlockPos) -> Arc<Self> {
        let sections = sections_at(terrain, corner);
        let is_same = |(new, old): (&Arc<Section>, &Arc<Section>)| Arc::ptr_eq(new, old);
        if sections.iter().zip(&self.sections).all(is_same) {
            return Arc::clone(self);
        }
        Arc::new(Self::build(terrain, sections, corner, Some(self)))
    }

    fn build(
        terrain: &Terrain,
        sections: Box<[Arc<Section>]>,
        corner: BlockPos,
        old: Option<&Self>,
    ) -> Self {
        let height = (terrain.size.y >> 4) as usize;
        let classes: Vec<Option<u16>> = sections
            .iter()
            .map(|section| {
                let class = section
                    .uniform_state()
                    .map(|state| terrain.rules.class(state));
                class.filter(|class| class & (class::CLOSED | class::TRAPDOOR) == 0)
            })
            .collect();
        let words = height.div_ceil(4);
        let mut pages: Vec<Page> = vec![NOTHING.clone(); words];
        let mut column = vec![Cells::default(); words];
        for index in 0..COLUMNS {
            let (x, z) = ((index / WIDTH) as i32 - 1, (index % WIDTH) as i32 - 1);
            let chunk = (((x >> 4) + 1) * 3 + (z >> 4) + 1) as usize;
            let range = chunk * height..(chunk + 1) * height;
            let here = &sections[range.clone()];
            let kept = old.filter(|old| {
                let mut pairs = here.iter().zip(&old.sections[range.clone()]);
                pairs.all(|(new, old)| is_alike(new, old, x, z))
            });
            if let Some(old) = kept {
                for (page, old) in pages.iter_mut().zip(&old.pages) {
                    page.columns[index] = old.columns[index];
                    let special = old.special_at(index);
                    page.put(index, special, old.raises(index));
                }
                continue;
            }
            let at = corner + IVec3::new(x, 0, z);
            let border = terrain.region.border();
            if !border.contains(f64::from(at.x) + 0.5, f64::from(at.z) + 0.5) {
                continue;
            }
            column.fill_with(Cells::default);
            classify(terrain, here, &classes[range], at, &mut column);
            derive(terrain, at, &mut column);
            for (page, cells) in pages.iter_mut().zip(&column) {
                page.columns[index] = cells.column;
                page.put(index, cells.special, &cells.raises);
            }
        }
        let air = AIR.columns[0];
        let pages = pages.into_iter().map(|page| {
            let is_air = page.specials.is_none() && page.columns.iter().all(|cells| *cells == air);
            if is_air {
                Arc::clone(&AIR)
            } else {
                Arc::new(page)
            }
        });
        Self {
            pages: pages.collect(),
            sections,
        }
    }

    #[inline(always)]
    pub fn page(&self, word: i32) -> &Page {
        self.pages
            .get(word as usize)
            .map_or(&NOTHING, |page| &**page)
    }

    pub fn bytes(&self) -> usize {
        let own = self.pages.iter().filter(|page| !Arc::ptr_eq(page, &AIR));
        own.map(|page| page.bytes()).sum::<usize>()
            + size_of_val(&*self.pages)
            + size_of_val(&*self.sections)
    }
}

impl Page {
    fn special_at(&self, index: usize) -> Special {
        self.specials
            .as_ref()
            .map_or(Special::default(), |specials| specials.columns[index])
    }

    fn put(&mut self, index: usize, special: Special, raises: &[f32]) {
        if special == Special::default() {
            return;
        }
        let specials = self.specials.get_or_insert_with(|| {
            Box::new(Specials {
                columns: [Special::default(); COLUMNS],
                firsts: [0; COLUMNS],
                raises: Vec::new(),
            })
        });
        specials.columns[index] = special;
        specials.firsts[index] = specials.raises.len() as u16;
        specials.raises.extend_from_slice(raises);
    }
}

/// @agent claude-opus-5-6
fn sections_at(terrain: &Terrain, corner: BlockPos) -> Box<[Arc<Section>]> {
    (0..9 * (terrain.size.y >> 4))
        .map(|index| {
            let (chunk, y) = (index / (terrain.size.y >> 4), index % (terrain.size.y >> 4));
            let at = IVec3::new(chunk / 3 - 1, y, chunk % 3 - 1) << 4;
            Arc::clone(terrain.region.shared(corner + at))
        })
        .collect()
}

/// @agent claude-opus-5-6
fn is_alike(new: &Arc<Section>, old: &Arc<Section>, x: i32, z: i32) -> bool {
    Arc::ptr_eq(new, old)
        || new.placed().is_empty()
            && old.placed().is_empty()
            && new.is_known() == old.is_known()
            && new.column_states(x, z) == old.column_states(x, z)
}
