// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.client.hologram;

import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;

/** Copy-on-write section visibility. Chunk compilation workers see one immutable version with no locking. */
public final class HologramAssemblyMask {

    /** Vanilla also uses ChunkCache for pathfinding. Only the cache passed to RenderBlocks is a terrain view. */
    public interface TerrainView {

        void gtmb$assemblyTerrainView();
    }

    interface Invalidate {

        void region(int x1, int y1, int z1, int x2, int y2, int z2);
    }

    private static final Map<Long, Section> sections = new HashMap<>();
    private static final Set<Long> dirty = new HashSet<>();
    private static volatile Long2ObjectOpenHashMap<BitSet> published = new Long2ObjectOpenHashMap<>();

    private HologramAssemblyMask() {}

    static long section(int x, int y, int z) {
        return ((long) (x >> 4) & 0x3fffff) << 30 | ((long) (z >> 4) & 0x3fffff) << 8 | (y >> 4 & 255);
    }

    static int index(int x, int y, int z) {
        return (y & 15) << 8 | (z & 15) << 4 | x & 15;
    }

    public static boolean hidden(int x, int y, int z) {
        var snapshot = published;
        if (snapshot.isEmpty()) return false;
        BitSet bits = snapshot.get(section(x, y, z));
        return bits != null && bits.get(index(x, y, z));
    }

    static void change(int x, int y, int z, int delta) {
        long key = section(x, y, z);
        Section part = sections.computeIfAbsent(key, unused -> new Section(x >> 4, y >> 4, z >> 4));
        int index = index(x, y, z);
        int count = part.count[index] += delta;
        if (count < 0) throw new IllegalStateException("Unbalanced assembly render mask");
        if (part.bits.get(index) == (count > 0)) return;
        part.bits.set(index, count > 0);
        dirty.add(key);
    }

    static void publish(Invalidate invalidate) {
        if (dirty.isEmpty()) return;
        var next = published.clone();
        Set<Section> invalid = new HashSet<>();
        for (long key : dirty) {
            Section s = sections.get(key);
            if (s.bits.isEmpty()) {
                sections.remove(key);
                if (next.remove(key) == null) continue;
            } else {
                if (s.bits.equals(next.get(key))) continue;
                next.put(key, (BitSet) s.bits.clone());
            }
            invalid.add(s);
        }
        published = next;
        dirty.clear();
        for (Section s : invalid) {
            int x = s.x << 4, y = s.y << 4, z = s.z << 4;
            invalidate.region(x - 1, y - 1, z - 1, x + 16, y + 16, z + 16);
        }
    }

    static void clear() {
        sections.clear();
        dirty.clear();
        published = new Long2ObjectOpenHashMap<>();
    }

    private static final class Section {

        final int x, y, z;
        final short[] count = new short[4096];
        final BitSet bits = new BitSet(4096);

        Section(int x, int y, int z) {
            this.x = x;
            this.y = y;
            this.z = z;
        }
    }
}
