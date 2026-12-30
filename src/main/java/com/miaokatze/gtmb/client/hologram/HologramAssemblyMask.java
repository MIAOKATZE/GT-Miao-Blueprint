// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.
package com.miaokatze.gtmb.client.hologram;

import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import net.minecraft.world.World;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;

/** Copy-on-write section visibility. Chunk compilation workers see one immutable version with no locking. */
public final class HologramAssemblyMask {

    /** Vanilla also uses ChunkCache for pathfinding. Only the cache passed to RenderBlocks is a terrain view. */
    public interface TerrainView {

        void gtmb$assemblyTerrainView();
    }

    interface Invalidate {

        void region(int x1, int y1, int z1, int x2, int y2, int z2);
    }

    private static final int CLOSED = 257;
    private static final Long2ObjectOpenHashMap<Columns> columnMasks = new Long2ObjectOpenHashMap<>();
    private static final LongOpenHashSet changedChunks = new LongOpenHashSet();

    private static final class Columns {

        final int[] depth = new int[256];
        final BitSet dirty = new BitSet(256);
        final short[][] old = new short[256][];
        final int[] oldTop = new int[256];
        int blocks;
        boolean captured;
    }

    private static volatile Long2ObjectOpenHashMap<short[]> openSky = new Long2ObjectOpenHashMap<>();

    private static long chunk(int x, int z) {
        return ((long) (x >> 4) << 32) | ((z >> 4) & 0xffffffffL);
    }

    public static int terrainLight(int light, int x, int y, int z) {
        return terrainLight(light, x, y, z, 0);
    }

    public static int terrainLight(int light, int x, int y, int z, int minimum) {
        return terrainLight(light, x, y, z, minimum, false);
    }

    public static boolean lightActive() {
        return HologramAssemblyLight.active() || !openSky.isEmpty();
    }

    public static int terrainLight(int light, int x, int y, int z, int minimum, boolean neighbors) {
        light = HologramAssemblyLight.sample(light, x, y, z, minimum, neighbors);
        if ((light & 0xf00000) == 0xf00000) return light;
        var snapshot = openSky;
        if (snapshot.isEmpty()) return light;
        short[] floor = snapshot.get(chunk(x, z));
        return floor != null && y >= floor[(z & 15) << 4 | (x & 15)] ? light | 0xf00000 : light;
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
        change(x, y, z, delta, null);
    }

    static void change(int x, int y, int z, int delta, World world) {
        long key = section(x, y, z);
        Section part = sections.computeIfAbsent(key, unused -> new Section(x >> 4, y >> 4, z >> 4));
        int index = index(x, y, z);
        int count = part.count[index] += delta;
        if (count < 0) throw new IllegalStateException("Unbalanced assembly render mask");
        if (part.bits.get(index) == (count > 0)) return;
        part.bits.set(index, count > 0);
        dirty.add(key);
        long chunk = chunk(x, z);
        int column = (z & 15) << 4 | (x & 15);
        Columns columns = columnMasks.computeIfAbsent(chunk, unused -> new Columns());
        int change = count > 0 ? 1 : -1;
        if (!columns.captured && world != null && change > 0) {
            HologramAssemblyLight.retain(world, x >> 4, z >> 4);
            columns.captured = true;
        }
        columns.blocks += change;
        columns.depth[column] += change;
        columns.dirty.set(column);
        changedChunks.add(chunk);
    }

    static void oldSurface(com.miaokatze.gtmb.hologram.HologramAssemblyWire.Cell c, int delta) {
        net.minecraft.block.Block oldBlock = net.minecraft.block.Block.getBlockById(c.blockId());
        if (oldBlock == null || oldBlock.getLightOpacity() == 0) return;
        long key = chunk(c.x(), c.z());
        Columns columns = columnMasks.get(key);
        if (columns == null) return;
        int col = (c.z() & 15) << 4 | (c.x() & 15), y = c.y();
        short[] levels = columns.old[col];
        if (levels == null) columns.old[col] = levels = new short[256];
        int previous = columns.oldTop[col];
        int owners = levels[y] += delta;
        if (owners > 0) columns.oldTop[col] = Math.max(previous, y + 1);
        else if (previous == y + 1) {
            while (y >= 0 && levels[y] == 0) y--;
            columns.oldTop[col] = y + 1;
            if (y < 0) columns.old[col] = null;
        }
        if (previous != columns.oldTop[col]) {
            columns.dirty.set(col);
            changedChunks.add(key);
        }
    }

    public static boolean hasLightSnapshots() {
        return !columnMasks.isEmpty();
    }

    public static void terrainChanged(int x, int y, int z) {
        if (columnMasks.isEmpty()) return;
        Section section = sections.get(section(x, y, z));
        if (section != null && section.bits.get(index(x, y, z))) return;
        HologramAssemblyLight.external(x, z);
        long key = chunk(x, z);
        Columns changed = columnMasks.get(key);
        int at = (z & 15) << 4 | (x & 15);
        if (changed != null && changed.depth[at] > 0) {
            changed.dirty.set(at);
            changedChunks.add(key);
        }
    }

    static void publish(World world) {
        publish(world::markBlockRangeForRenderUpdate, world);
    }

    static void publish(Invalidate invalidate) {
        publish(invalidate, null);
    }

    private static void publish(Invalidate invalidate, World world) {
        if (dirty.isEmpty() && changedChunks.isEmpty()) {
            if (world != null) HologramAssemblyLight.publish(world);
            return;
        }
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
        if (world != null && !world.provider.hasNoSky) updateSky(world);
        for (long key : changedChunks) {
            Columns c = columnMasks.get(key);
            c.dirty.clear();
            if (c.blocks == 0) {
                if (c.captured) HologramAssemblyLight.release((int) (key >> 32), (int) key);
                columnMasks.remove(key);
            }
        }
        changedChunks.clear();
        if (world != null) HologramAssemblyLight.publish(world);
        for (Section s : invalid) {
            int x = s.x << 4, y = s.y << 4, z = s.z << 4;
            invalidate.region(x - 1, y - 1, z - 1, x + 16, y + 16, z + 16);
        }
    }

    // Heightmap light already includes the paid blocks while the terrain renderer is still drawing the before-image.
    // Find the true sky-facing surface below masked blocks in changed columns only, ahead of the section workers.
    private static void updateSky(World world) {
        var next = openSky.clone();
        for (long key : changedChunks) {
            Columns changed = columnMasks.get(key);
            int ox = (int) (key >> 32) << 4, oz = (int) key << 4;
            short[] previous = next.get(key);
            short[] heights = previous == null ? new short[256] : previous.clone();
            if (previous == null) java.util.Arrays.fill(heights, (short) CLOSED);
            BitSet columns = changed.dirty;
            int refreshFloor = CLOSED, refreshTop = -1;
            for (int i = columns.nextSetBit(0); i >= 0; i = columns.nextSetBit(i + 1)) {
                int x = ox + (i & 15), z = oz + (i >> 4);
                int height = CLOSED;
                if (changed.depth[i] != 0 && world.blockExists(x, 0, z)) {
                    height = Math.min(256, world.getHeightValue(x, z));
                    while (height > 0) {
                        int y = height - 1;
                        if (!hidden(x, y, z) && world.getBlock(x, y, z)
                            .getLightOpacity(world, x, y, z) != 0) break;
                        height--;
                    }
                    height = Math.max(height, changed.oldTop[i]);
                }
                if (height != heights[i]) {
                    if (height != CLOSED) {
                        refreshFloor = Math.min(refreshFloor, height);
                        refreshTop = Math.max(refreshTop, height);
                    }
                    if (heights[i] != CLOSED) {
                        refreshFloor = Math.min(refreshFloor, heights[i]);
                        refreshTop = Math.max(refreshTop, heights[i]);
                    }
                }
                heights[i] = (short) height;
            }
            if (refreshFloor == CLOSED) continue;
            if (changed.blocks != 0) next.put(key, heights);
            else next.remove(key);
            // Only the terrain around the exposed surface needs a separate relight; masked sections already invalidate.
            world.markBlockRangeForRenderUpdate(
                ox - 1,
                Math.max(0, refreshFloor - 1),
                oz - 1,
                ox + 16,
                Math.min(255, refreshTop + 1),
                oz + 16);
        }
        openSky = next;
    }

    static void clear() {
        HologramAssemblyLight.clear();
        sections.clear();
        columnMasks.clear();
        changedChunks.clear();
        openSky = new Long2ObjectOpenHashMap<>();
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
