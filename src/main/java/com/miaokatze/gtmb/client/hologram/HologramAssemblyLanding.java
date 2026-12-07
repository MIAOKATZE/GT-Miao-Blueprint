// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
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

    private static final Long2ObjectOpenHashMap<Section> waiting = new Long2ObjectOpenHashMap<>();
    private static volatile long serial;

    private static final class Section {

        final long key;
        int users;
        long uploaded;
        final BitSet drawnTiles = new BitSet();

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
        if (section != null) section.uploaded = Math.max(section.uploaded, built);
    }

    public static void realTile(int x, int y, int z) {
        if (waiting.isEmpty()) return;
        Section section = waiting.get(HologramAssemblyMask.section(x, y, z));
        if (section != null) section.drawnTiles.set(HologramAssemblyMask.index(x, y, z));
    }

    static void beginRenderTick() {
        for (Section section : waiting.values()) section.drawnTiles.clear();
    }

    boolean needsTile(int x, int y, int z) {
        Section section = sections[y >> 4];
        return section != null && !section.drawnTiles.get(HologramAssemblyMask.index(x, y, z));
    }

    int pending() {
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
