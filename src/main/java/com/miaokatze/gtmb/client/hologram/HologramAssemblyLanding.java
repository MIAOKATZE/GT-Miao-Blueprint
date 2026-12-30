// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.
package com.miaokatze.gtmb.client.hologram;

import java.util.BitSet;
import java.util.List;

import net.minecraft.block.Block;
import net.minecraft.world.World;

import com.miaokatze.gtmb.hologram.HologramAssemblyWire.Cell;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;

/** One ticket per released packet. A build that captured its terrain before release cannot acknowledge it. */
public final class HologramAssemblyLanding implements AutoCloseable {

    public interface Receipt {

        void gtmb$assemblyBuild(long serial, int x, int y, int z);
    }

    public interface EmptyReceipt {

        long gtmb$emptyAssemblyBuild();
    }

    /** Do not copy and rehash the surviving tickets on every step of a single render-thread drain. */
    private static final class Waiting extends Long2ObjectOpenHashMap<Section> {

        @Override
        protected void rehash(int size) {
            // Grow normally; shrink very large bursts, keeping at most 16K reusable buckets per world.
            if (size >= n || size >= 16384) super.rehash(size);
        }

        void releaseIdleTable() {
            if (isEmpty() && n > 32) super.rehash(32);
        }
    }

    private static final Waiting waiting = new Waiting();

    static void worldClosed() {
        waiting.releaseIdleTable();
    }

    private static volatile long serial;
    private static long installed, frame;
    private long observed = -1;

    static int waitingSections() {
        return waiting.size();
    }

    static long uploads() {
        return installed;
    }

    private static final class Section {

        final long key;
        int users;
        long uploaded;
        BitSet drawnTiles;
        long tileFrame;

        Section(long key) {
            this.key = key;
        }
    }

    private final long released = ++serial;
    private final Section[] sections = new Section[16];
    private int pending;

    HologramAssemblyLanding(List<Cell> cells) {
        for (Cell cell : cells) {
            int y = cell.y() >> 4;
            if (sections[y] != null) continue;
            long key = HologramAssemblyMask.section(cell.x(), cell.y(), cell.z());
            sections[y] = waiting.computeIfAbsent(key, Section::new);
            sections[y].users++;
            pending |= 1 << y;
        }
    }

    /** Called when the renderer takes its section snapshot, before its worker reads masked blocks. */
    public static long buildSerial() {
        return serial;
    }

    /** Render thread only, after installing the mesh which carries this build's own serial. */
    public static void uploaded(long built, int x, int y, int z) {
        if (waiting.isEmpty()) return;
        Section section = waiting.get(HologramAssemblyMask.section(x, y, z));
        if (section != null && built > section.uploaded) {
            section.uploaded = built;
            installed++;
        }
    }

    public static void realTile(int x, int y, int z) {
        if (waiting.isEmpty()) return;
        Section section = waiting.get(HologramAssemblyMask.section(x, y, z));
        if (section == null) return;
        if (section.drawnTiles == null) section.drawnTiles = new BitSet();
        else if (section.tileFrame != frame) section.drawnTiles.clear();
        section.tileFrame = frame;
        section.drawnTiles.set(HologramAssemblyMask.index(x, y, z));
    }

    static void beginRenderTick() {
        // An untouched section incurs no clear. Its marker expires before this frame's native TESRs.
        if (!waiting.isEmpty()) frame++;
    }

    boolean needsTile(int x, int y, int z) {
        Section section = sections[y >> 4];
        return section != null && (section.tileFrame != frame || section.drawnTiles == null
            || !section.drawnTiles.get(HologramAssemblyMask.index(x, y, z)));
    }

    int pending() {
        if (observed == installed) return pending;
        observed = installed;
        for (int bits = pending; bits != 0; bits &= bits - 1) {
            int y = Integer.numberOfTrailingZeros(bits);
            if (sections[y].uploaded >= released) release(y);
        }
        return pending;
    }

    /** Respect another edit at the same location while this section waits in the renderer's queue. */
    int drawable(World world, List<Cell> cells, int bits) {
        for (Cell c : cells) {
            int flag = 1 << (c.y() >> 4);
            if ((bits & flag) != 0 && (HologramAssemblyMask.hidden(c.x(), c.y(), c.z())
                || world.getBlock(c.x(), c.y(), c.z()) != Block.getBlockById(c.blockId())
                || world.getBlockMetadata(c.x(), c.y(), c.z()) != c.meta())) bits &= ~flag;
        }
        return bits;
    }

    private void release(int y) {
        Section section = sections[y];
        if (--section.users == 0) waiting.remove(section.key);
        sections[y] = null;
        pending &= ~(1 << y);
    }

    @Override
    public void close() {
        for (int bits = pending; bits != 0; bits &= bits - 1) release(Integer.numberOfTrailingZeros(bits));
    }
}
