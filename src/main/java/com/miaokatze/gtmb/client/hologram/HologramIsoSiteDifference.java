// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import net.minecraft.init.Blocks;
import net.minecraft.world.World;

import com.miaokatze.gtmb.hologram.HologramBlockIdentity;

import gregtech.api.interfaces.tileentity.IGregTechTileEntity;
import gregtech.common.blocks.ItemMachines;

/** Small, read-only slices; client-visible geometry is not a server construction quote. */
final class HologramIsoSiteDifference {

    enum Kind {
        MATCH,
        MISSING,
        CONFLICT,
        UNKNOWN
    }

    private HologramState target;
    private int at, missing, conflict, unknown, cycle;
    private int[] result;
    private int[] sample, samplePoint;
    Pins shown = new Pins();
    private Pins staging = new Pins();

    /** At most eight visible examples per kind; unlimited complete totals are kept separately. */
    static final class Pins {

        final int[][][] xyz = new int[3][8][3];
        final int[] count = new int[3];

        void clear() {
            java.util.Arrays.fill(count, 0);
        }

        void add(Kind kind, int x, int y, int z) {
            int k = kind.ordinal() - 1;
            if (k < 0 || count[k] >= xyz[k].length) return;
            int[] point = xyz[k][count[k]++];
            point[0] = x;
            point[1] = y;
            point[2] = z;
        }
    }

    void step(World world, HologramState next) {
        if (target != next) {
            at = missing = conflict = unknown = cycle = 0;
            target = next;
            sample = samplePoint = result = null;
            staging.clear();
            shown.clear();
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
            if (cell.anchor || cell.excluded) continue;
            var kind = observe(world, cell);
            switch (kind) {
                case MISSING -> missing++;
                case CONFLICT -> conflict++;
                case UNKNOWN -> unknown++;
                default -> {}
            }
            staging.add(kind, cell.x, cell.y, cell.z);
            if (kind != Kind.MATCH && sample == null) sample = new int[] { cell.x, cell.y, cell.z };
        }
        if (at == next.cells.size()) {
            result = new int[] { missing, conflict, unknown };
            var reusable = shown;
            shown = staging;
            staging = reusable;
            staging.clear();
            samplePoint = sample;
            sample = null;
            at = missing = conflict = unknown = 0;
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
        return result == null ? HologramIsoSite.tr("scanning", "正在对照可见现场…")
            : HologramIsoSite.tr("counts", "缺 %1$s · 冲突 %2$s · 未知 %3$s", result[0], result[1], result[2]);
    }

    int[] focusPoint() {
        return samplePoint;
    }

    String sample() {
        return samplePoint == null ? HologramIsoSite.tr("clientOnly", "视野内的方块；付款以服务端为准。")
            : HologramIsoSite.tr("example", "首个差异：%1$s, %2$s, %3$s", samplePoint[0], samplePoint[1], samplePoint[2]);
    }
}
