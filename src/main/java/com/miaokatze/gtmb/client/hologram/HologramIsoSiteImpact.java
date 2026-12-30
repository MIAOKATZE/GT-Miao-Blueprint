// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import java.util.Objects;

/** A plan-to-plan comparison. Never queries the world, accesses payment or constructs a second target. */
final class HologramIsoSiteImpact {

    private HologramState before, after;
    private HologramRenderGeometry oldGeometry, newGeometry;
    private int offset;
    final Bounds bounds = new Bounds();
    private boolean complete;

    static final class Bounds {

        int count, x0, y0, z0, x1, y1, z1;

        void add(int x, int y, int z) {
            if (count++ == 0) {
                x0 = x1 = x;
                y0 = y1 = y;
                z0 = z1 = z;
                return;
            }
            x0 = Math.min(x0, x);
            x1 = Math.max(x1, x);
            y0 = Math.min(y0, y);
            y1 = Math.max(y1, y);
            z0 = Math.min(z0, z);
            z1 = Math.max(z1, z);
        }
    }

    void begin(HologramState previous) {
        before = previous;
        after = null;
        oldGeometry = newGeometry = null;
        offset = bounds.count = 0;
        complete = false;
    }

    void step(HologramState updated) {
        if (before == null || updated == null || before == updated || complete) return;
        if (updated.follows(before) && !updated.topologyChanged) {
            for (int rank : updated.changedIndices) {
                var c = updated.cells.get(rank);
                if (!c.anchor) bounds.add(c.x, c.y, c.z);
            }
            complete = true;
            before = null;
            return;
        }
        if (after == null) {
            after = updated;
            oldGeometry = new HologramRenderGeometry(before);
            newGeometry = new HologramRenderGeometry(after);
        }
        int size = before.cells.size() + after.cells.size();
        int stop = Math.min(size, offset + 128);
        long until = System.nanoTime() + 1_500_000L;
        while (offset < stop && System.nanoTime() < until) {
            int i = offset++;
            boolean old = i < before.cells.size();
            var src = old ? before : after;
            var other = old ? after : before;
            var c = src.cells.get(old ? i : i - before.cells.size());
            if (c.anchor) continue;
            int at = (old ? newGeometry : oldGeometry).ordinalAt(c.x, c.y, c.z);
            var peer = at < 0 || at >= other.cells.size() ? null : other.cells.get(at);
            if (peer == null || old && (c.block(false) != peer.block(false) || c.wantMeta != peer.wantMeta
                || c.targetFacing != peer.targetFacing
                || c.excluded != peer.excluded
                || c.targetStack == null != (peer.targetStack == null)
                || c.targetStack != null && peer.targetStack != null
                    && (!c.targetStack.isItemEqual(peer.targetStack)
                        || !Objects.equals(c.targetStack.getTagCompound(), peer.targetStack.getTagCompound()))))
                bounds.add(c.x, c.y, c.z);
        }
        if (offset == size) {
            complete = true;
            before = after = null;
            oldGeometry = newGeometry = null;
        }
    }

    String caption() {
        if (!complete) return null;
        return bounds.count == 1 ? HologramIsoSite.tr("planOne", "本次调整：1 格")
            : HologramIsoSite.tr("planCount", "本次调整：%1$s 格", bounds.count);
    }

    String extent() {
        if (!complete || bounds.count == 0) return null;
        if (bounds.count == 1)
            return HologramIsoSite.tr("oneCell", "单格：%1$s,%2$s,%3$s", bounds.x0, bounds.y0, bounds.z0);
        return HologramIsoSite.tr(
            "extent",
            "影响范围：%1$s,%2$s,%3$s 至 %4$s,%5$s,%6$s",
            bounds.x0,
            bounds.y0,
            bounds.z0,
            bounds.x1,
            bounds.y1,
            bounds.z1);
    }
}
