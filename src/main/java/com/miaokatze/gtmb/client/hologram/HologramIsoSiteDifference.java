// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import java.util.HashSet;
import java.util.Set;

import net.minecraft.init.Blocks;
import net.minecraft.world.World;

import com.miaokatze.gtmb.hologram.HologramBlockIdentity;

import gregtech.api.interfaces.tileentity.IGregTechTileEntity;
import gregtech.common.blocks.ItemMachines;

/** Small, read-only slices; client-visible geometry is not a server construction quote. */
final class HologramIsoSiteDifference {

    enum Kind {

        MATCH(0),
        MISSING(0),
        CONFLICT(0xff2e21),
        UNKNOWN(0xab80ff);

        final int outline;

        Kind(int outline) {
            this.outline = outline;
        }
    }

    private HologramState target;
    private int at, cycle;
    private boolean complete;
    Pins shown = new Pins();
    private Pins staging = new Pins();
    private final Set<HologramRegionCache.Key> staged = new HashSet<>(), changed = new HashSet<>();

    // One world mesh consumes the published census for both cameras. Never expose a half-scanned replacement.
    boolean covers(HologramState state) {
        return complete && target == state;
    }

    void drainChanges(Set<HologramRegionCache.Key> sections) {
        if (changed.isEmpty()) return;
        sections.addAll(changed);
        changed.clear();
    }

    static final class Pins {

        private static final Kind[] VALUES = Kind.values();
        final int[][][] xyz = new int[3][8][3];
        final int[] count = new int[3];

        final int[] totals = new int[3];
        private byte[] kinds = new byte[0];
        int[] sample;

        void clear(int size) {
            java.util.Arrays.fill(count, 0);
            java.util.Arrays.fill(totals, 0);
            sample = null;
            if (kinds.length != size) kinds = new byte[size];
        }

        Kind kind(int ordinal) {
            return VALUES[kinds[ordinal]];
        }

        void observe(World world, HologramState.Cell cell, boolean replace) {
            var kind = cell.anchor || cell.excluded ? Kind.MATCH : HologramIsoSiteDifference.observe(world, cell);
            if (replace) {
                int old = kinds[cell.index] - 1;
                if (old == kind.ordinal() - 1) return;
                if (old >= 0) remove(old, cell);
            }
            kinds[cell.index] = (byte) kind.ordinal();
            if (kind != Kind.MATCH) {
                totals[kind.ordinal() - 1]++;
                add(kind, cell.x, cell.y, cell.z);
            }
        }

        private void remove(int k, HologramState.Cell cell) {
            totals[k]--;
            for (int i = 0; i < count[k]; i++) {
                var point = xyz[k][i];
                if (point[0] != cell.x || point[1] != cell.y || point[2] != cell.z) continue;
                xyz[k][i] = xyz[k][--count[k]];
                xyz[k][count[k]] = point;
                if (sample == point) sample = first();
                break;
            }
        }

        private int[] first() {
            for (int k = 0; k < count.length; k++) if (count[k] > 0) return xyz[k][0];
            return null;
        }

        void add(Kind kind, int x, int y, int z) {
            int k = kind.ordinal() - 1;
            if (k < 0 || count[k] >= xyz[k].length) return;
            int[] point = xyz[k][count[k]++];
            if (sample == null) sample = point;
            point[0] = x;
            point[1] = y;
            point[2] = z;
        }
    }

    void step(World world, HologramState next) {
        if (target != next) {
            if (world != null && next != null && next.follows(target) && !next.topologyChanged) {
                for (int index : next.changedIndices) {
                    var cell = next.cells.get(index);
                    if (complete) {
                        var previous = shown.kind(index);
                        shown.observe(world, cell, true);
                        if (previous != shown.kind(index)) changed.add(HologramRegionCache.key(cell));
                    }
                    if (index < at) staging.observe(world, cell, true);
                }
            } else {
                at = cycle = 0;
                complete = false;
                staged.clear();
                changed.clear();
                int size = next == null ? 0 : next.cells.size();
                shown.clear(size);
                staging.clear(size);
            }
            target = next;
        }
        if (next == null || world == null) return;
        // Keep the last complete census until the next one is ready; never publish partial totals.
        if (cycle > 0) {
            cycle--;
            return;
        }
        int end = Math.min(at + 128, target.cells.size());
        long until = System.nanoTime() + 1_500_000;
        while (at < end && System.nanoTime() < until) {
            var cell = target.cells.get(at++);
            staging.observe(world, cell, false);
            if (complete && shown.kind(cell.index) != staging.kind(cell.index))
                staged.add(HologramRegionCache.key(cell));
        }
        if (at == next.cells.size()) {
            changed.addAll(staged);
            staged.clear();
            complete = true;
            var reusable = shown;
            shown = staging;
            staging = reusable;
            staging.clear(at);
            at = 0;
            cycle = 20;
        }
    }

    static Kind observe(World w, HologramState.Cell c) {
        if (!w.blockExists(c.x, c.y, c.z) || c.missingBlock || c.sourceMissing || c.iconOnly || c.block(false) == null)
            return Kind.UNKNOWN;
        var actual = w.getBlock(c.x, c.y, c.z);
        var expected = c.block(false);
        if (actual == Blocks.air) return expected == Blocks.air ? Kind.MATCH : Kind.MISSING;
        if (expected == Blocks.air || actual != expected) return Kind.CONFLICT;
        if (c.targetStack != null && c.targetStack.getItem() instanceof ItemMachines) {
            if (!(w.getTileEntity(c.x, c.y, c.z) instanceof IGregTechTileEntity gt)) return Kind.UNKNOWN;
            if (gt.getMetaTileID() != c.targetStack.getItemDamage()) return Kind.CONFLICT;
            return c.targetFacing < 0 || HologramBlockIdentity.front(gt) == c.targetFacing ? Kind.MATCH : Kind.CONFLICT;
        }
        return HologramBlockIdentity.same(actual, w.getBlockMetadata(c.x, c.y, c.z), expected, c.wantMeta) ? Kind.MATCH
            : Kind.CONFLICT;
    }

    String caption() {
        return !complete ? HologramIsoSite.tr("scanning", "正在对照可见现场…")
            : HologramIsoSite
                .tr("counts", "缺 %1$s · 冲突 %2$s · 未知 %3$s", shown.totals[0], shown.totals[1], shown.totals[2]);
    }

    int[] focusPoint() {
        return shown.sample == null ? null : shown.sample.clone();
    }

    String sample() {
        var samplePoint = shown.sample;
        return samplePoint == null ? HologramIsoSite.tr("clientOnly", "视野内的现场差异。")
            : HologramIsoSite.tr("example", "首个差异：%1$s, %2$s, %3$s", samplePoint[0], samplePoint[1], samplePoint[2]);
    }
}
