// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.hologram;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import com.github.bsideup.jabel.Desugar;
import com.miaokatze.gtmb.hologram.HologramAssemblyWire.Bounds;
import com.miaokatze.gtmb.hologram.HologramAssemblyWire.Cell;
import com.miaokatze.gtmb.hologram.HologramAssemblyWire.Contact;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;

/** Freeze the whole job's roof and sole samples before its spatial groups or network pages are split. */
public final class HologramAssemblyContacts {

    private static final int[] DX = { -1, 1, 0, 0 }, DZ = { 0, 0, -1, 1 };

    @Desugar
    private record Port(Cell cell, int side, double score) {}

    private HologramAssemblyContacts() {}

    public static List<Contact> select(Iterable<Cell> cells, Bounds bounds) {
        Long2ObjectOpenHashMap<Cell> tops = new Long2ObjectOpenHashMap<>();
        List<Cell> feet = new ArrayList<>();
        LongOpenHashSet occupied = new LongOpenHashSet();
        long sx = 0, sz = 0;
        for (Cell cell : cells) {
            long column = (long) cell.x() << 32 | (cell.z() & 0xffffffffL);
            if (!occupied.add(key(cell.x(), cell.y(), cell.z()))) continue;
            Cell old = tops.get(column);
            if (old == null || old.y() < cell.y()) tops.put(column, cell);
            if (cell.y() == bounds.minY()) {
                feet.add(cell);
                sx += cell.x();
                sz += cell.z();
            }
        }
        if (feet.isEmpty()) return Collections.emptyList();
        double cx = (double) sx / feet.size(), cz = (double) sz / feet.size();
        int count = Math.min(12, Math.max(4, (int) Math.ceil(Math.sqrt(tops.size()) * .48)));
        Port[] poles = spread(tops.values(), cx, cz, occupied, count), soles = spread(feet, cx, cz, occupied, count);
        List<Contact> result = new ArrayList<>();
        for (Port pole : poles) if (pole != null) {
            Port nearest = null;
            double best = Double.POSITIVE_INFINITY;
            for (Port sole : soles) if (sole != null) {
                double d = Math.hypot(pole.cell.x() - sole.cell.x(), pole.cell.z() - sole.cell.z());
                if (nearest == null || sole.side == pole.side && nearest.side != pole.side
                    || (sole.side == pole.side) == (nearest.side == pole.side) && d < best) {
                    nearest = sole;
                    best = d;
                }
            }
            if (nearest != null) result.add(
                new Contact(
                    pole.cell.x(),
                    pole.cell.y(),
                    pole.cell.z(),
                    pole.side,
                    nearest.cell.x(),
                    nearest.cell.z(),
                    nearest.side));
        }
        return Collections.unmodifiableList(result);
    }

    private static Port[] spread(Iterable<Cell> cells, double cx, double cz, LongOpenHashSet occupied, int count) {
        Port[] result = new Port[count];
        for (Cell c : cells) {
            double dx = c.x() - cx, dz = c.z() - cz;
            int bin = (int) Math.floor((Math.atan2(dz, dx) + Math.PI) / (2 * Math.PI) * count) % count;
            int xSide = dx < 0 ? 0 : 1, zSide = dz < 0 ? 2 : 3;
            int side = Math.abs(dx) >= Math.abs(dz) ? xSide : zSide;
            if (occupied.contains(key(c.x() + DX[side], c.y(), c.z() + DZ[side]))) {
                side = side == xSide ? zSide : xSide;
                if (occupied.contains(key(c.x() + DX[side], c.y(), c.z() + DZ[side]))) continue;
            }
            double score = dx * dx + dz * dz + .0001 * c.y();
            Port prior = result[bin];
            if (prior == null || score > prior.score
                || score == prior.score
                    && (c.x() < prior.cell.x() || c.x() == prior.cell.x() && c.z() < prior.cell.z()))
                result[bin] = new Port(c, side, score);
        }
        return result;
    }

    private static long key(int x, int y, int z) {
        return ((long) x & 0x3ffffffL) << 34 | ((long) z & 0x3ffffffL) << 8 | y & 255;
    }
}
