// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.hologram;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.constraints.Size;

import com.miaokatze.gtmb.hologram.HologramAssemblyLayout.Change;
import com.miaokatze.gtmb.hologram.HologramAssemblyWire.Cell;
import com.miaokatze.gtmb.hologram.HologramAssemblyWire.Operation;

class BlueprintAssemblyPropertyTest {

    private static Cell cell(int index, int block) {
        return new Cell(index * 16 - 1, 64, -17, block, 0, 0, -1, -1, -1);
    }

    @Property(tries = 200)
    void earlyClockRequiresNetChangesAndStillWaitsForContact(@ForAll @IntRange(min = 0, max = 300) int elapsed,
        @ForAll boolean demolish) {
        var motion = demolish ? HologramAssemblyWire.Motion.CRUSH : HologramAssemblyWire.Motion.DROP;
        int lead = demolish ? 47 : 28;
        long now = 100 + elapsed;
        long normal = now + 8;
        assertEquals(0L, HologramAssemblyLayout.launch(0, 100, 1, motion));
        for (int n : new int[] { 0, 16385, 160544 })
            assertEquals(normal, HologramAssemblyLayout.launch(normal, 100, n, motion));
        for (int n : new int[] { 1, 4612, 16384 }) {
            long launch = HologramAssemblyLayout.launch(normal, 100, n, motion);
            assertEquals(Math.max(100, normal - lead), launch);
            assertTrue(launch + lead >= now + 8);
        }
    }

    @Property(tries = 48)
    void oneContactAcrossColumnsAndWirePages(@ForAll boolean reverse, @ForAll @IntRange(min = 2, max = 8) int height,
        @ForAll @IntRange(min = 1, max = 12) int stride, @ForAll @IntRange(min = 1, max = 65) int excess,
        @ForAll long shuffle) {
        int width = 4612 / height + excess;
        int size = width * height;
        var geometry = new ArrayList<Change>(size);
        for (int x = 0; x < width; x++) for (int y = 0; y < height; y++) {
            var cell = new Cell((reverse ? -x : x) * stride - 4567, 64 + y, -17, 1, 0, 0, -1, -1, -1);
            geometry.add(new Change(cell.air(), cell));
        }
        java.util.Collections.shuffle(geometry, new java.util.Random(shuffle));
        var pages = HologramAssemblyLayout.build(new UUID(1, 2), -3, Operation.BLUEPRINT, geometry);
        var seen = new java.util.BitSet(size);
        for (var page : pages) for (var value : page.cells()) {
            int x = Math.abs(value.x() + 4567) / stride;
            int rank = (reverse ? width - 1 - x : x) * height + value.y() - 64;
            assertEquals(0, page.group());
            assertEquals(1, page.groups());
            assertEquals(28, page.contactTick());
            assertEquals(page.overall(), page.bounds());
            seen.set(rank);
        }
        assertEquals(size, seen.cardinality());
        assertEquals(
            size,
            pages.stream()
                .mapToInt(
                    p -> p.cells()
                        .size())
                .sum());
    }

    @Property(tries = 300)
    void onlyNetChangesReachLayoutAndEachNeutralMaskReturnsOnce(
        @ForAll @Size(max = 90) List<@IntRange(min = 0, max = 15) Integer> writes) {
        var held = new ArrayList<Cell>();
        var released = new ArrayList<Cell>();
        var pending = new HologramAssemblyLayout.Changes(held::add);
        Map<Integer, Integer> values = new HashMap<>();
        var touched = new HashSet<Integer>();
        for (int command : writes) {
            int index = command / 4, next = command % 4, current = values.getOrDefault(index, index);
            pending.changed(cell(index, current), cell(index, next));
            if (current != next) touched.add(index);
            values.put(index, next);
        }
        var expected = new HashSet<Change>();
        var neutral = new HashSet<Cell>();
        for (int index : touched) {
            var initial = cell(index, index);
            var last = cell(index, values.get(index));
            if (initial.equals(last)) neutral.add(initial);
            else expected.add(new Change(initial, last));
        }
        var frozen = pending.freeze(released::add);
        assertEquals(touched.size(), held.size());
        for (int index : touched) assertTrue(held.contains(cell(index, index)));
        assertEquals(neutral.size(), released.size());
        assertEquals(neutral, new HashSet<>(released));
        assertEquals(expected.size(), frozen.size());
        assertEquals(expected, new HashSet<>(frozen));
    }

    @Property(tries = 256)
    void lateWatchKeepsOnlyUnreleasedPreimagesAcrossChunks(
        @ForAll @Size(min = 1, max = 90) List<@IntRange(min = 0, max = 255) Integer> order,
        @ForAll @IntRange(min = 0, max = 25) int quota) {
        var accepted = new HashSet<Cell>();
        var pending = new HologramAssemblyLayout.Changes(c -> accepted.size() < quota && accepted.add(c));
        var initial = new HashSet<Cell>();
        for (int n : order) {
            var before = new Cell((n & 3) * 16 - 17, (n >> 4) * 16 + 15, ((n >> 2) & 3) * 16 - 17, 0, 0, 0, -1, -1, -1);
            var after = new Cell(before.x(), before.y(), before.z(), 1, 0, 0, -1, -1, -1);
            if (initial.size() < quota) initial.add(before);
            pending.changed(before, after);
            pending.changed(before, after);
        }
        var detached = pending.freeze(c -> { throw new AssertionError("non-neutral"); });
        assertEquals(initial, accepted);
        var untouched = new HashSet<>(initial);
        var replay = new HologramAssemblyLayout.Changes(c -> untouched.remove(c));
        for (var row : detached) {
            var c = row.before();
            assertTrue(replay.replay(c));
            assertTrue(replay.replay(c));
            var key = HologramAssemblyLayout.chunk(c);
            var group = new HashSet<Cell>();
            for (var n : initial) if (HologramAssemblyLayout.chunk(n) == key) group.add(n);
            var seen = new HashSet<Cell>();
            var slots = pending.hidden(key);
            while (slots.hasNext()) assertTrue(seen.add(pending.before(slots.nextInt())));
            assertEquals(group, seen);
            pending.release(c);
            pending.release(c);
            assertTrue(initial.remove(c));
        }
        assertTrue(
            initial.isEmpty() && untouched.isEmpty()
                && pending.chunks()
                    .isEmpty());
        assertEquals(accepted.size(), detached.size());
        for (var row : detached) assertTrue(accepted.contains(row.before()));
    }

    @Property(tries = 250)
    void aWrongPeerTickNeverDelaysOrAdvancesTheOperatorsClock(@ForAll @IntRange(min = 1, max = 600) int ready,
        @ForAll @IntRange(min = -1, max = 600) int observer, @ForAll @IntRange(min = 0, max = 121) int wait) {
        long now = 100 + wait;
        var peers = Arrays.asList((long) ready, (long) observer);
        assertEquals(
            now + 8 + Math.min(20, Math.max(0, ready - now)),
            HologramAssemblyLayout.origin(now, 100, (long) ready, peers));
        long fallback = HologramAssemblyLayout.origin(now, 100, null, peers);
        if (observer == -1 && wait < 120) assertEquals(0, fallback);
        else assertTrue(fallback >= now + 8 && fallback <= now + 28);
    }

    @Property(tries = 250)
    void repeatedNonceCannotAdmitAnotherGeneration(@ForAll long nonce, @ForAll int dimension,
        @ForAll @Size(min = 1, max = 72) List<@IntRange(min = 1, max = 12) Integer> attempts) {
        var actor = new UUID(9, 8);
        var request = new UUID(7, nonce);
        var ids = new HashMap<UUID, Integer>();
        var generations = new HashSet<Integer>();
        for (int generation : attempts) {
            var key = HologramAssemblyWire.visualJob(actor, request, generation, dimension, Operation.BLUEPRINT);
            generations.add(generation);
            ids.put(key, generation);
            assertEquals(generations.size(), ids.size());
        }
    }

    @net.jqwik.api.Property(tries = 216)
    void captureKeysKeepTheFullSignedTuple(@net.jqwik.api.ForAll int x, @net.jqwik.api.ForAll int y,
        @net.jqwik.api.ForAll int z) {
        var table = new HologramCapture.Positions();
        var expected = new java.util.HashMap<String, HologramCapture.Cell>();
        int[] xs = { 0, x, x ^ (1 << 26), -1, 1, Integer.MAX_VALUE, Integer.MIN_VALUE };
        int[] ys = { 0, y, y ^ (1 << 12), -1, 255, 4096 };
        int[] zs = { 0, z, z ^ (1 << 26), -1, 1 };
        for (int i : xs) for (int j : ys) for (int k : zs) {
            var cell = new HologramCapture.Cell(null, i, j, k);
            String key = i + "," + j + "," + k;
            var old = expected.putIfAbsent(key, cell);
            org.junit.jupiter.api.Assertions.assertSame(old, table.putIfAbsent(cell));
            org.junit.jupiter.api.Assertions.assertSame(expected.get(key), table.get(i, j, k));
            org.junit.jupiter.api.Assertions.assertSame(expected.get(key), table.get(key));
            org.junit.jupiter.api.Assertions.assertSame(expected.put(key, cell), table.put(cell));
        }
        org.junit.jupiter.api.Assertions.assertEquals(expected.size(), table.size());
        for (var entry : expected.entrySet())
            org.junit.jupiter.api.Assertions.assertSame(entry.getValue(), table.get(entry.getKey()));
        org.junit.jupiter.api.Assertions.assertNull(table.get("00,0,0"));
        org.junit.jupiter.api.Assertions.assertNull(table.get("0,0,0,1"));
        org.junit.jupiter.api.Assertions.assertNull(table.get("+,0,0"));
        org.junit.jupiter.api.Assertions.assertNull(table.get("-0,0,0"));
        var copy = new HologramCapture.Positions();
        copy.putAll(expected);
        org.junit.jupiter.api.Assertions.assertTrue(copy.sameKeys(table));
        org.junit.jupiter.api.Assertions.assertTrue(table.sameKeys(copy));
        var a = new HologramCapture.Positions();
        var b = new HologramCapture.Positions();
        a.put(new HologramCapture.Cell(null, 0, 0, 0));
        b.put(new HologramCapture.Cell(null, 0, 0, 0));
        a.put(new HologramCapture.Cell(null, Integer.MAX_VALUE, y, z));
        b.put(new HologramCapture.Cell(null, Integer.MIN_VALUE, y, z));
        org.junit.jupiter.api.Assertions.assertFalse(a.sameKeys(b));
        table.clear();
        org.junit.jupiter.api.Assertions.assertEquals(0, table.size());
        for (String key : expected.keySet()) org.junit.jupiter.api.Assertions.assertNull(table.get(key));
    }

}
