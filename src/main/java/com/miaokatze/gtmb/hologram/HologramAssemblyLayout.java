// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.hologram;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.minecraft.world.ChunkCoordIntPair;
import net.minecraftforge.common.util.ForgeDirection;

import com.github.bsideup.jabel.Desugar;
import com.miaokatze.gtmb.hologram.HologramAssemblyWire.Bounds;
import com.miaokatze.gtmb.hologram.HologramAssemblyWire.Cell;
import com.miaokatze.gtmb.hologram.HologramAssemblyWire.Frame;
import com.miaokatze.gtmb.hologram.HologramAssemblyWire.Motion;
import com.miaokatze.gtmb.hologram.HologramAssemblyWire.Operation;

/** The workshop's partitionImpactGeometry, applied to distinct committed world cells, before chunk paging. */
final class HologramAssemblyLayout {

    @Desugar
    record Change(Cell before, Cell after) {}

    private final UUID id;
    private final int dimension, count, base, extra;
    private final ForgeDirection front;
    private final Operation operation;
    private final Bounds overall;
    private final List<HologramAssemblyWire.Contact> contacts;
    private final List<Frame> frames = new ArrayList<>();
    private long next;

    static long origin(long now, long sealed, Long operator, Collection<Long> peers) {
        // Positive means the operator actually prepared; zero is a disabled client, -1 is still waiting.
        if (operator != null && operator > 0) return Math.max(now, Math.min(now + 20, operator)) + 8;
        if (now - sealed < 120 && peers.contains(-1L)) return 0;
        long latest = now;
        for (long peer : peers) latest = Math.max(latest, Math.min(now + 20, peer));
        return latest + 8;
    }

    static List<Frame> build(UUID id, int dimension, Operation operation, ForgeDirection front,
        Collection<Change> changes) {
        List<Change> ordered = new ArrayList<>(changes);
        if (ordered.isEmpty()) return new ArrayList<>();
        var layout = new HologramAssemblyLayout(id, dimension, operation, front, ordered);
        layout.divide(ordered, 0, layout.count);
        return layout.frames;
    }

    private HologramAssemblyLayout(UUID id, int dimension, Operation operation, ForgeDirection front,
        List<Change> cells) {
        this.id = id;
        this.dimension = dimension;
        this.operation = operation;
        this.front = front;
        count = (cells.size() + HologramAssemblyWire.CAPACITY - 1) / HologramAssemblyWire.CAPACITY;
        base = cells.size() / count;
        extra = cells.size() % count;
        overall = bounds(cells);
        contacts = HologramAssemblyContacts.select(
            () -> cells.stream()
                .map(Change::before)
                .iterator(),
            overall);
    }

    private static Bounds bounds(List<Change> cells) {
        int x = Integer.MAX_VALUE, y = Integer.MAX_VALUE, z = Integer.MAX_VALUE;
        int ex = Integer.MIN_VALUE, ey = Integer.MIN_VALUE, ez = Integer.MIN_VALUE;
        for (Change row : cells) {
            Cell cell = row.before;
            x = Math.min(x, cell.x());
            y = Math.min(y, cell.y());
            z = Math.min(z, cell.z());
            ex = Math.max(ex, cell.x());
            ey = Math.max(ey, cell.y());
            ez = Math.max(ez, cell.z());
        }
        return new Bounds(x, y, z, ex, ey, ez);
    }

    private int localX(Change c) {
        return switch (front) {
            case EAST -> -c.before.z();
            case WEST -> c.before.z();
            case NORTH -> -c.before.x();
            default -> c.before.x();
        };
    }

    private int localZ(Change c) {
        return switch (front) {
            case EAST -> c.before.x();
            case WEST -> -c.before.x();
            case NORTH -> -c.before.z();
            default -> c.before.z();
        };
    }

    private void divide(List<Change> rows, int group, int groups) {
        Bounds bounds = bounds(rows);
        if (groups == 1) {
            boolean old = emit(rows, group, bounds, Motion.CRUSH, next);
            boolean placed = emit(rows, group, bounds, Motion.DROP, old ? next + 50 : next);
            if (old && placed) next += 100;
            else next += old ? 58 : 33;
            return;
        }
        boolean rotated = front == ForgeDirection.EAST || front == ForgeDirection.WEST;
        int spanX = bounds.maxX() - bounds.minX(), spanZ = bounds.maxZ() - bounds.minZ();
        boolean firstX = rotated ? spanZ >= spanX : spanX >= spanZ;
        Comparator<Change> x = Comparator.comparingInt(this::localX), z = Comparator.comparingInt(this::localZ);
        rows.sort((firstX ? x.thenComparing(z) : z.thenComparing(x)).thenComparingInt(c -> c.before.y()));
        int left = groups / 2, cut = base * left + Math.min(left, Math.max(0, extra - group));
        divide(rows.subList(0, cut), group, left);
        divide(rows.subList(cut, rows.size()), group + left, groups - left);
    }

    private boolean emit(List<Change> rows, int group, Bounds bounds, Motion motion, long start) {
        Map<Long, List<Cell>> chunks = new LinkedHashMap<>();
        boolean crush = motion == Motion.CRUSH;
        for (Change row : rows) {
            Cell cell = crush ? row.before : row.after;
            if (cell.blockId() != 0) chunks.computeIfAbsent(chunk(cell), ignored -> new ArrayList<>())
                .add(cell);
        }
        long contact = start + (crush ? 47 : 28), end = contact + (crush ? 40 : 56);
        for (List<Cell> chunk : chunks.values()) {
            // Sorting here also makes the page identity independent of hash-map order for single-module jobs.
            chunk.sort(
                Comparator.comparingInt(Cell::y)
                    .thenComparingInt(Cell::z)
                    .thenComparingInt(Cell::x));
            Cell at = chunk.get(0);
            for (int i = 0; i < chunk.size(); i += HologramAssemblyWire.PAGE) {
                List<Cell> cells = chunk.subList(i, Math.min(i + HologramAssemblyWire.PAGE, chunk.size()));
                frames.add(
                    new Frame(
                        id,
                        dimension,
                        operation,
                        group,
                        count,
                        motion,
                        start,
                        contact,
                        end,
                        bounds,
                        overall,
                        at.x() >> 4,
                        at.z() >> 4,
                        i / HologramAssemblyWire.PAGE,
                        cells,
                        i == 0 ? contacts : java.util.Collections.emptyList()));
            }
        }
        return !chunks.isEmpty();
    }

    static long chunk(Cell cell) {
        return ChunkCoordIntPair.chunkXZ2Int(cell.x() >> 4, cell.z() >> 4);
    }
}
