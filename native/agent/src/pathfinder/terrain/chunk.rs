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
use super::edges::Edges;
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
    slots: [u16; COLUMNS],
    columns: Vec<(Special, u16)>,
    raises: Vec<f32>,
}

impl Specials {
    #[inline(always)]
    fn column(&self, index: usize) -> &(Special, u16) {
        &self.columns[usize::from(self.slots[index])]
    }

    fn raises(&self, index: usize) -> &[f32] {
        let (special, first) = self.column(index);
        let first = usize::from(*first);
        &self.raises[first..first + special.raised.count_ones() as usize]
    }

    fn put(&mut self, index: usize, special: Special, raises: &[f32]) {
        let beside = [index.saturating_sub(1), index.saturating_sub(WIDTH)];
        let same = beside
            .into_iter()
            .find(|beside| self.column(*beside).0 == special && self.raises(*beside) == raises);
        self.slots[index] = same.map_or(self.columns.len() as u16, |beside| self.slots[beside]);
        if same.is_none() {
            self.columns.push((special, self.raises.len() as u16));
            self.raises.extend_from_slice(raises);
        }
    }
}

/// @agent claude-opus-5-6
#[derive(Debug)]
pub(crate) struct Page {
    columns: [Column; COLUMNS],
    harmful: u64,
    specials: Option<Box<Specials>>,
    edges: OnceLock<Box<Edges>>,
}

static NOTHING: Page = Page::empty();

static AIR: LazyLock<Arc<Page>> = LazyLock::new(|| {
    Arc::new(Page {
        columns: [Column {
            clear: u64::MAX,
            ..Column::default()
        }; COLUMNS],
        harmful: 0,
        specials: None,
        edges: OnceLock::new(),
    })
});

impl Page {
    const fn empty() -> Self {
        let column = Column {
            clear: 0,
            solid: 0,
            stand: 0,
            node: 0,
        };
        Self {
            columns: [column; COLUMNS],
            harmful: u64::MAX,
            specials: None,
            edges: OnceLock::new(),
        }
    }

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
            Some(specials) => class(&specials.column(index).0),
            None => 0,
        }
    }

    #[inline(always)]
    pub fn harmless(&self, index: usize) -> u64 {
        let column = self.column(index);
        column.clear | column.solid | self.special(index, |special| special.shaped)
    }

    #[inline(always)]
    pub fn harmful_rows(&self) -> u64 {
        self.harmful
    }

    #[inline(always)]
    pub fn has_specials(&self) -> bool {
        self.specials.is_some()
    }

    pub fn raise(&self, index: usize, row: u32) -> f32 {
        let Some(specials) = &self.specials else {
            return 0.0;
        };
        let raised = specials.column(index).0.raised;
        if raised >> row & 1 == 0 {
            return 0.0;
        }
        let rank = (raised & ((1 << row) - 1)).count_ones();
        specials.raises(index)[rank as usize]
    }

    pub fn edges(&self) -> &Edges {
        self.edges.get_or_init(|| Edges::new(self))
    }

    fn raises(&self, index: usize) -> &[f32] {
        let specials = self.specials.as_ref();
        specials.map_or(&[], |specials| specials.raises(index))
    }

    fn bytes(&self) -> usize {
        let specials = self.specials.as_ref().map_or(0, |specials| {
            let columns = specials.columns.capacity() * size_of::<(Special, u16)>();
            size_of::<Specials>() + columns + specials.raises.capacity() * size_of::<f32>()
        });
        let edges = self.edges.get().map_or(0, |_| size_of::<Edges>());
        size_of::<Self>() + specials + edges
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
        let mut pages: Vec<Page> = (0..words).map(|_| Page::empty()).collect();
        let mut column = vec![Cells::default(); words];
        let mut harmful = vec![0; words];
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
                for ((page, old), harmful) in pages.iter_mut().zip(&old.pages).zip(&mut harmful) {
                    *harmful |= !old.harmless(index);
                    page.columns[index] = old.columns[index];
                    let special = old.special_at(index);
                    page.put(index, special, old.raises(index));
                }
                continue;
            }
            let at = corner + IVec3::new(x, 0, z);
            let border = terrain.region.border();
            if !border.contains(f64::from(at.x) + 0.5, f64::from(at.z) + 0.5) {
                harmful.fill(u64::MAX);
                continue;
            }
            column.fill_with(Cells::default);
            classify(terrain, here, &classes[range], at, &mut column);
            derive(terrain, at, &mut column);
            for ((page, cells), harmful) in pages.iter_mut().zip(&column).zip(&mut harmful) {
                *harmful |= !cells.harmless();
                page.columns[index] = cells.column;
                page.put(index, cells.special, &cells.raises);
            }
        }
        let air = AIR.columns[0];
        let pages = pages.into_iter().zip(harmful).map(|(mut page, harmful)| {
            page.harmful = harmful;
            page.shrink();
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
    pub fn special_at(&self, index: usize) -> Special {
        self.specials
            .as_ref()
            .map_or(Special::default(), |specials| specials.column(index).0)
    }

    fn put(&mut self, index: usize, special: Special, raises: &[f32]) {
        if special == Special::default() {
            return;
        }
        let specials = self.specials.get_or_insert_with(|| {
            Box::new(Specials {
                slots: [0; COLUMNS],
                columns: vec![Default::default()],
                raises: Vec::new(),
            })
        });
        specials.put(index, special, raises);
    }

    fn shrink(&mut self) {
        if let Some(specials) = &mut self.specials {
            specials.columns.shrink_to_fit();
            specials.raises.shrink_to_fit();
        }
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
