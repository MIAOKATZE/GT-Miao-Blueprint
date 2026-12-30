// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.
package com.miaokatze.gtmb.hologram;

import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.Map;
import java.util.Objects;
import java.util.RandomAccess;

import net.minecraft.block.Block;
import net.minecraft.nbt.NBTTagCompound;

import com.github.bsideup.jabel.Desugar;
import com.miaokatze.gtmb.hologram.HologramNativeTargetPlan.Cell;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.longs.Long2ObjectRBTreeMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;

/** Collects the original row order, placement variants and sparse coordinate order in the native pass. */
final class HologramNativeExecutionRows {

    private final ArrayList<Cell> cells = new ArrayList<>();
    private final ArrayList<Cell> placements = new ArrayList<>();
    private final Object2ObjectOpenHashMap<Variant, Cell> variants = new Object2ObjectOpenHashMap<>();
    private final View view = new View(this, Collections.emptyMap(), Collections.emptyMap());
    private Cell lastVariant;
    private final Topology topology = new Topology();

    void add(Cell cell) {
        topology.add(cell.dx(), cell.dy(), cell.dz());
        cells.add(cell);
        placements.add(cell.requiredAir() ? null : intern(cell));
    }

    void clear() {
        cells.clear();
        placements.clear();
        variants.clear();
        lastVariant = null;
        topology.clear();
    }

    int size() {
        return cells.size();
    }

    View view() {
        return view;
    }

    View revised(Map<Integer, Cell> changed) {
        return view.revised(changed);
    }

    private Cell intern(Cell cell) {
        if (lastVariant != null && Variant.same(lastVariant, cell)) return lastVariant;
        var key = Variant.of(cell);
        lastVariant = variants.get(key);
        if (lastVariant == null) {
            lastVariant = cell.execution();
            variants.put(Variant.frozen(lastVariant), lastVariant);
        }
        return lastVariant;
    }

    @Desugar
    private record Variant(Block block, int metadata, int facing, HologramBlueprintResources.ExactKey material,
        NBTTagCompound appearance) {

        static Variant of(Cell cell) {
            return new Variant(
                cell.block(),
                cell.metadata(),
                cell.facing(),
                HologramBlueprintResources.ExactKey.borrowed(cell.executionMaterial()),
                cell.executionTileData());
        }

        static Variant frozen(Cell cell) {
            return new Variant(
                cell.block(),
                cell.metadata(),
                cell.facing(),
                new HologramBlueprintResources.ExactKey(cell.executionMaterial(), null),
                cell.executionTileData());
        }

        static boolean same(Cell a, Cell b) {
            if (a.block() != b.block() || a.metadata() != b.metadata() || a.facing() != b.facing()) return false;
            var first = a.executionMaterial();
            var second = b.executionMaterial();
            return (first == second || first != null && second != null
                && first.getItem() == second.getItem()
                && first.getItemDamage() == second.getItemDamage()
                && Objects.equals(first.getTagCompound(), second.getTagCompound()))
                && Objects.equals(a.executionTileData(), b.executionTileData());
        }
    }

    /** Borrowed immutable rows. Sparse edits replace only data, retaining the original coordinates. */
    static final class View extends AbstractList<Cell> implements RandomAccess {

        private final HologramNativeExecutionRows source;
        private final Map<Integer, Cell> replacements, replacementPlacements;

        private View(HologramNativeExecutionRows source, Map<Integer, Cell> replacements,
            Map<Integer, Cell> replacementPlacements) {
            this.source = source;
            this.replacements = replacements;
            this.replacementPlacements = replacementPlacements;
        }

        @Override
        public int size() {
            return source.size();
        }

        @Override
        public Cell get(int ordinal) {
            if (replacements.isEmpty()) return source.cells.get(ordinal);
            var changed = replacements.get(ordinal);
            return changed == null ? source.cells.get(ordinal) : changed;
        }

        Cell placement(int ordinal) {
            return !replacements.isEmpty() && replacements.containsKey(ordinal) ? replacementPlacements.get(ordinal)
                : source.placements.get(ordinal);
        }

        boolean revised() {
            return !replacements.isEmpty();
        }

        Topology topology() {
            return source.topology;
        }

        View revised(Map<Integer, Cell> changed) {
            if (changed.isEmpty()) return this;
            var rows = new java.util.HashMap<>(replacements);
            var placed = new java.util.HashMap<>(replacementPlacements);
            var newVariants = new Object2ObjectOpenHashMap<Variant, Cell>();
            changed.forEach((ordinal, cell) -> {
                var original = source.cells.get(ordinal);
                if (cell.dx() != original.dx() || cell.dy() != original.dy() || cell.dz() != original.dz())
                    throw new IllegalArgumentException("原生仓室更新改变了已定稿的结构范围。");
                rows.put(ordinal, cell);
                if (cell.requiredAir()) placed.remove(ordinal);
                else {
                    var key = Variant.of(cell);
                    var known = source.variants.get(key);
                    if (known == null) known = newVariants.get(key);
                    if (known == null) {
                        known = cell.execution();
                        newVariants.put(Variant.frozen(known), known);
                    }
                    placed.put(ordinal, known);
                }
            });
            return new View(source, rows, placed);
        }
    }

    /** Relative coordinates in placement order, with bounds independent of the destination world. */
    static final class Topology {

        private static final int HEIGHT_SHIFT = 50;
        private final IntArrayList xs = new IntArrayList(), ys = new IntArrayList(), zs = new IntArrayList();
        private final Long2ObjectRBTreeMap<Row> rows = new Long2ObjectRBTreeMap<>();
        private int anchorOrdinal = -1;
        private int minY = Integer.MAX_VALUE, maxY = Integer.MIN_VALUE;
        private long lastKey = -1;
        private Row lastRow;

        void add(int x, int y, int z) {
            int ordinal = size();
            long key = key(x, y, z);
            if (key != lastKey) {
                lastKey = key;
                lastRow = rows.get(key);
                if (lastRow == null) {
                    lastRow = new Row();
                    rows.put(key, lastRow);
                }
            }
            int local = x & 15;
            int bit = 1 << local;
            if ((lastRow.mask & bit) != 0) throw new IllegalArgumentException("原生施工目标含重复坐标。");
            lastRow.mask |= bit;
            lastRow.ordinals[local] = ordinal;
            xs.add(x);
            ys.add(y);
            zs.add(z);
            if ((x | y | z) == 0) {
                anchorOrdinal = ordinal;
                return;
            }
            minY = Math.min(minY, y);
            maxY = Math.max(maxY, y);
        }

        void clear() {
            xs.clear();
            ys.clear();
            zs.clear();
            rows.clear();
            anchorOrdinal = -1;
            minY = Integer.MAX_VALUE;
            maxY = Integer.MIN_VALUE;
            lastKey = -1;
            lastRow = null;
        }

        int size() {
            return xs.size();
        }

        int workSize() {
            return size() - (anchorOrdinal < 0 ? 0 : 1);
        }

        int ordinalAt(int x, int y, int z) {
            Row row = rows.get(key(x, y, z));
            int local = x & 15;
            return row != null && (row.mask & (1 << local)) != 0 ? row.ordinals[local] : -1;
        }

        int x(int ordinal) {
            return xs.getInt(ordinal);
        }

        int y(int ordinal) {
            return ys.getInt(ordinal);
        }

        int z(int ordinal) {
            return zs.getInt(ordinal);
        }

        boolean fullHeight(int anchorY, int height) {
            return workSize() == 0 || (long) anchorY + minY >= 0 && (long) anchorY + maxY < height;
        }

        Cursor cursor() {
            return new Cursor(
                rows.values()
                    .iterator(),
                anchorOrdinal);
        }

        // A relative coordinate can span any two positions that fit native's signed 26/12/26 bits.
        // Sort descending y, ascending z, then ascending x in sparse horizontal groups of 16.
        private static long key(int x, int y, int z) {
            long column = (x >> 4) + (1L << 22), depth = z + (1L << 26), vertical = (1L << 12) - 1 - y;
            if (column >>> 23 != 0 || depth >>> 27 != 0 || vertical >>> 13 != 0)
                throw new IllegalArgumentException("原生施工坐标超出范围。");
            return vertical << HEIGHT_SHIFT | depth << 23 | column;
        }
    }

    private static final class Row {

        final int[] ordinals = new int[16];
        int mask;
    }

    static final class Cursor {

        private final Iterator<Row> rows;
        private final int anchorOrdinal;
        private Row row;
        private int remaining;

        private Cursor(Iterator<Row> rows, int anchorOrdinal) {
            this.rows = rows;
            this.anchorOrdinal = anchorOrdinal;
        }

        int next() {
            while (remaining != 0 || rows.hasNext()) {
                if (remaining == 0) {
                    row = rows.next();
                    remaining = row.mask;
                }
                int ordinal = row.ordinals[Integer.numberOfTrailingZeros(remaining)];
                remaining &= remaining - 1;
                if (ordinal != anchorOrdinal) return ordinal;
            }
            return -1;
        }
    }
}
