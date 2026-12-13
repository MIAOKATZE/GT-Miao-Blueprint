// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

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
import net.minecraftforge.common.util.ForgeDirection;

import com.miaokatze.gtmb.hologram.HologramAssemblyLayout.Change;
import com.miaokatze.gtmb.hologram.HologramAssemblyWire.Cell;
import com.miaokatze.gtmb.hologram.HologramAssemblyWire.Operation;

class BlueprintAssemblyPropertyTest {

    private static Cell cell(int index, int block) {
        return new Cell(index * 16 - 1, 64, -17, block, 0, 0, -1, -1, -1);
    }

    @Property(tries = 48)
    void splitKeepsLocalAxisThenHeightAcrossChunkBoundaries(@ForAll @IntRange(min = 2, max = 5) int side,
        @ForAll @IntRange(min = 2, max = 8) int height, @ForAll @IntRange(min = 1, max = 12) int stride,
        @ForAll @IntRange(min = 1, max = 65) int excess, @ForAll long shuffle) {
        int width = HologramAssemblyWire.CAPACITY / height + excess;
        int size = width * height;
        var geometry = new ArrayList<Change>(size);
        for (int x = 0; x < width; x++) for (int y = 0; y < height; y++) {
            var cell = new Cell(x * stride - 4567, 64 + y, -17, 1, 0, 0, -1, -1, -1);
            geometry.add(new Change(cell.air(), cell));
        }
        java.util.Collections.shuffle(geometry, new java.util.Random(shuffle));
        ForgeDirection facing = ForgeDirection.values()[side];
        boolean reverse = facing == ForgeDirection.WEST || facing == ForgeDirection.NORTH;
        var pages = HologramAssemblyLayout.build(new UUID(1, 2), -3, Operation.BLUEPRINT, facing, geometry);
        var seen = new java.util.BitSet(size);
        for (var page : pages) for (var value : page.cells()) {
            int x = (value.x() + 4567) / stride;
            int rank = (reverse ? width - 1 - x : x) * height + value.y() - 64;
            assertEquals(rank < (size + 1) / 2 ? 0 : 1, page.group());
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
}
