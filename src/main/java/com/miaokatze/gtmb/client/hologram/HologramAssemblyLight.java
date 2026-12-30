// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.
package com.miaokatze.gtmb.client.hologram;

import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.NibbleArray;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;

/** Before-image of the native light arrays in the worksite and its one-chunk light propagation margin. */
final class HologramAssemblyLight {

    private static final int MAX_CHUNKS = 256;
    private static final Long2ObjectOpenHashMap<long[]> owners = new Long2ObjectOpenHashMap<>();
    private static final it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap relight = new it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap();
    private static volatile Long2ObjectOpenHashMap<Saved> published = new Long2ObjectOpenHashMap<>();

    private static long key(int cx, int cz) {
        return (long) cx << 32 | (cz & 0xffffffffL);
    }

    private static final class Saved {

        final int[] height;
        final byte[][] sky = new byte[16][], block = new byte[16][];
        final boolean hasSky;
        int users;
        volatile boolean changed;
        final java.util.concurrent.atomic.AtomicInteger touched = new java.util.concurrent.atomic.AtomicInteger();

        Saved(Chunk chunk, boolean hasSky) {
            this.hasSky = hasSky;
            height = chunk.heightMap.clone();
            var storage = chunk.getBlockStorageArray();
            for (int y = 0; y < storage.length; y++) {
                if (storage[y] == null) continue;
                block[y] = copy(storage[y].getBlocklightArray());
                if (hasSky) sky[y] = copy(storage[y].getSkylightArray());
            }
        }

        int light(int packed, int x, int y, int z, int minimum) {
            int local = (z & 15) << 4 | (x & 15), index = (y & 15) << 8 | local;
            int skylight = hasSky ? nibble(sky[y >> 4], index, y >= height[local] ? 15 : 0) : 0;
            int blocklight = nibble(block[y >> 4], index, 0);
            // Respect the native minimum and neighbor-brightness path of stairs/slabs.
            int source = Math.max(minimum, blocklight);
            int result = skylight << 20 | source << 4;
            int bit = 1 << (y >> 4);
            if (result != packed && (touched.get() & bit) == 0) touched.getAndUpdate(bits -> bits | bit);
            return result;
        }
    }

    private static byte[] copy(NibbleArray array) {
        return array == null ? null : array.data.clone();
    }

    static int nibble(byte[] array, int index, int absent) {
        return array == null ? absent : (array[index >> 1] >>> ((index & 1) << 2)) & 15;
    }

    static void retain(World world, int cx, int cz) {
        long owner = key(cx, cz);
        if (owners.containsKey(owner)) return;
        var next = published.clone();
        var used = new LongArrayList(9);
        for (int x = cx - 1; x <= cx + 1; x++) for (int z = cz - 1; z <= cz + 1; z++) {
            long k = key(x, z);
            Saved saved = next.get(k);
            if (saved == null) {
                if (next.size() >= MAX_CHUNKS || !world.blockExists(x << 4, 0, z << 4)) continue;
                Chunk chunk = world.getChunkFromChunkCoords(x, z);
                if (chunk.isEmpty()) continue;
                saved = new Saved(chunk, !world.provider.hasNoSky);
                next.put(k, saved);
            }
            saved.users++;
            used.add(k);
        }
        owners.put(owner, used.toLongArray());
        published = next;
    }

    static void release(int cx, int cz) {
        long[] used = owners.remove(key(cx, cz));
        if (used == null) return;
        var next = published.clone();
        for (long key : used) {
            Saved light = next.get(key);
            if (light != null && --light.users == 0) {
                next.remove(key);
                schedule(key, light);
            }
        }
        published = next;
    }

    static int sample(int packed, int x, int y, int z, int minimum) {
        var snapshot = published;
        if (snapshot.isEmpty() || y < 0 || y >= 256) return packed;
        Saved saved = snapshot.get(key(x >> 4, z >> 4));
        return saved == null || saved.changed ? packed : saved.light(packed, x, y, z, minimum);
    }

    static int sample(int packed, int x, int y, int z, int minimum, boolean neighbors) {
        if (!neighbors || published.isEmpty()) return sample(packed, x, y, z, minimum);
        int light = sample(packed, x, y + 1, z, minimum);
        light = max(light, sample(packed, x + 1, y, z, minimum));
        light = max(light, sample(packed, x - 1, y, z, minimum));
        light = max(light, sample(packed, x, y, z + 1, minimum));
        return max(light, sample(packed, x, y, z - 1, minimum));
    }

    private static int max(int a, int b) {
        return Math.max(a & 0xf00000, b & 0xf00000) | Math.max(a & 0xf0, b & 0xf0);
    }

    static boolean active() {
        return !published.isEmpty();
    }

    static void external(int x, int z) {
        var next = published;
        if (next.isEmpty()) return;
        int cx = x >> 4, cz = z >> 4;
        // No structural edits here. A volatile flag on the shared image invalidates even older readers.
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
            Saved saved = next.get(key(cx + dx, cz + dz));
            if (saved != null && !saved.changed) {
                saved.changed = true;
                schedule(key(cx + dx, cz + dz), saved);
            }
        }
    }

    private static void schedule(long key, Saved saved) {
        int bits = saved.touched.get();
        if (bits != 0) relight.put(key, relight.get(key) | bits);
    }

    static void publish(World world) {
        if (relight.isEmpty()) return;
        for (var e : relight.long2IntEntrySet()) {
            long k = e.getLongKey();
            int x = (int) (k >> 32) << 4, z = (int) k << 4;
            for (int b = e.getIntValue(); b != 0; b &= b - 1) {
                int y = Integer.numberOfTrailingZeros(b) << 4;
                world.markBlockRangeForRenderUpdate(x, y, z, x + 15, y + 15, z + 15);
            }
        }
        relight.clear();
    }

    static void clear() {
        owners.clear();
        relight.clear();
        published = new Long2ObjectOpenHashMap<>();
    }
}
