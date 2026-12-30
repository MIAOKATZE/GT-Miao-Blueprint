// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.hologram;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Predicate;

import net.minecraft.world.ChunkCoordIntPair;

import com.github.bsideup.jabel.Desugar;
import com.miaokatze.gtmb.hologram.HologramAssemblyWire.Bounds;
import com.miaokatze.gtmb.hologram.HologramAssemblyWire.Cell;
import com.miaokatze.gtmb.hologram.HologramAssemblyWire.Frame;
import com.miaokatze.gtmb.hologram.HologramAssemblyWire.Motion;
import com.miaokatze.gtmb.hologram.HologramAssemblyWire.Operation;

import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntIterator;
import it.unimi.dsi.fastutil.ints.IntIterators;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongSet;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;

/** One shared impact per motion. Chunk pages constrain visibility and packet size only. */
final class HologramAssemblyLayout {

    @Desugar
    record Change(Cell before, Cell after) {}

    /** One index serves coalescing, replay admission and late watchers. Workers get detached immutable rows only. */
    static final class Changes {

        // One-based slot; zero means absent, even at world cell (0,0,0).
        private final Long2ObjectOpenHashMap<Int2IntOpenHashMap> hidden = new Long2ObjectOpenHashMap<>();
        private final ArrayList<Change> rows = new ArrayList<>();
        private final ObjectOpenHashSet<Cell> neutral = new ObjectOpenHashSet<>();
        private final Predicate<Cell> hold;
        private boolean frozen;

        Changes(Predicate<Cell> hold) {
            this.hold = hold;
        }

        private static int local(Cell c) {
            return c.y() << 8 | (c.z() & 15) << 4 | (c.x() & 15);
        }

        void changed(Cell before, Cell after) {
            if (!frozen && before != null && after != null && !before.equals(after)) admit(before, after, false);
        }

        boolean replay(Cell before) {
            return admit(before, before, true);
        }

        private boolean admit(Cell before, Cell after, boolean replay) {
            long key = chunk(before);
            int pos = local(before);
            var slots = hidden.get(key);
            int id = slots == null ? 0 : slots.get(pos);
            if (id == 0) {
                if (!hold.test(before)) return false;
                if (slots == null) hidden.put(key, slots = new Int2IntOpenHashMap());
                rows.add(new Change(before, after));
                slots.put(pos, rows.size());
            } else if (!replay) {
                var first = before(id);
                rows.set(id - 1, new Change(first, after));
                if (first.equals(after)) neutral.add(first);
                else neutral.remove(first);
            }
            return true;
        }

        // Splice only net-zero rows. Each swap also moves the chunk's slot, including a later neutral.
        List<Change> freeze(Consumer<Cell> release) {
            frozen = true;
            for (var cell : neutral) {
                int slot = remove(cell) - 1;
                var tail = rows.remove(rows.size() - 1);
                if (slot < rows.size()) {
                    rows.set(slot, tail);
                    var moved = tail.before();
                    hidden.get(chunk(moved))
                        .put(local(moved), slot + 1);
                }
                release.accept(cell);
            }
            neutral.clear();
            return new ArrayList<>(rows);
        }

        private int remove(Cell cell) {
            long key = chunk(cell);
            var slots = hidden.get(key);
            if (slots == null) return 0;
            int id = slots.remove(local(cell));
            if (slots.isEmpty()) hidden.remove(key);
            return id;
        }

        void release(Cell cell) {
            int id = remove(cell);
            if (id != 0) rows.set(id - 1, null);
        }

        Cell before(int id) {
            return rows.get(id - 1)
                .before();
        }

        IntIterator hidden(long key) {
            var slots = hidden.get(key);
            return slots == null ? IntIterators.EMPTY_ITERATOR
                : slots.values()
                    .iterator();
        }

        LongSet chunks() {
            return hidden.keySet();
        }
    }

    private final UUID id;
    private final int dimension;
    private final Operation operation;
    private final Bounds overall;
    private final List<HologramAssemblyWire.Contact> contacts;
    private final List<Frame> frames = new ArrayList<>();

    static long origin(long now, long sealed, Long operator, Collection<Long> peers) {
        // Positive means the operator actually prepared; zero is a disabled client, -1 is still waiting.
        if (operator != null && operator > 0) return Math.max(now, Math.min(now + 20, operator)) + 8;
        if (now - sealed < 120 && peers.contains(-1L)) return 0;
        long latest = now;
        for (long peer : peers) latest = Math.max(latest, Math.min(now + 20, peer));
        return latest + 8;
    }

    // Reuse the elapsed flight only after the ordinary ACK fence. Even a very slow client still
    // gets eight ticks from the synchronized launch base to contact. Zero is reserved for waiting.
    static long launch(long readyOrigin, long firstChange, int changes, Motion first) {
        if (readyOrigin == 0 || firstChange <= 0 || !HologramAnimationConfig.direct(changes)) return readyOrigin;
        long lead = first == Motion.CRUSH ? 47 : 28;
        return Math.min(readyOrigin, Math.max(firstChange, readyOrigin - lead));
    }

    static List<Frame> build(UUID id, int dimension, Operation operation, Collection<Change> changes) {
        if (changes.isEmpty()) return new ArrayList<>();
        var layout = new HologramAssemblyLayout(id, dimension, operation, changes);
        boolean old = layout.emit(changes, Motion.CRUSH, 0);
        layout.emit(changes, Motion.DROP, old ? 50 : 0);
        return layout.frames;
    }

    private HologramAssemblyLayout(UUID id, int dimension, Operation operation, Collection<Change> cells) {
        this.id = id;
        this.dimension = dimension;
        this.operation = operation;
        overall = bounds(cells);
        contacts = HologramAssemblyContacts.select(
            () -> cells.stream()
                .map(Change::before)
                .iterator(),
            overall);
    }

    private static Bounds bounds(Collection<Change> cells) {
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

    private boolean emit(Collection<Change> rows, Motion motion, long start) {
        Map<Long, List<Cell>> chunks = new LinkedHashMap<>();
        boolean crush = motion == Motion.CRUSH;
        for (Change row : rows) {
            Cell cell = crush ? row.before : row.after;
            if (cell.blockId() != 0) chunks.computeIfAbsent(chunk(cell), ignored -> new ArrayList<>())
                .add(cell);
        }
        long contact = start + (crush ? 47 : 28), end = contact + (crush ? 40 : 56);
        for (List<Cell> chunk : chunks.values()) {
            // Sorting here also makes the page identity independent of hash-map order within a chunk.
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
                        0,
                        1,
                        motion,
                        start,
                        contact,
                        end,
                        overall,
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
