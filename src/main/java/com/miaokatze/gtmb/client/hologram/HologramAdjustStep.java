// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import java.util.function.Function;

import com.miaokatze.gtmb.client.hologram.HologramPlacementQueue.Spot;
import com.miaokatze.gtmb.hologram.HologramWorldFlow;
import com.miaokatze.miaokatzecore.api.camera.GridAlignment;

/** Distances are in world blocks; building steps use the complete posed selection, not its active pivot. */
enum HologramAdjustStep {

    ONE("1", 1),
    TEN("10", 10),
    CHUNK("16", 16),
    BUILDING("×1", 0),
    BUILDING_GAP("+2", 0);

    private static final HologramAdjustStep[] ORDER = values();

    final String label;
    private final int blocks;

    HologramAdjustStep(String label, int blocks) {
        this.label = label;
        this.blocks = blocks;
    }

    HologramAdjustStep next() {
        return ORDER[(ordinal() + 1) % ORDER.length];
    }

    boolean needsBounds(boolean fine) {
        return !fine && blocks == 0;
    }

    HologramGroupLayout nudged(HologramGroupLayout layout, int[] direction, double[] box, boolean fine) {
        int mask = layout.groups().picked;
        if (mask == 0 || !HologramWorldFlow.unitNudge(direction[0], direction[1], direction[2])) return layout;
        // A group may cross a chunk face or contain gaps. Its pitch is its half-open width, not its chunk count.
        int distance = fine ? 1 : blocks;
        if (needsBounds(fine)) {
            if (box == null) return layout;
            int axis = direction[0] != 0 ? 0 : direction[1] != 0 ? 1 : 2;
            distance = (int) (box[axis + 3] - box[axis]) + (this == BUILDING_GAP ? 2 : 0);
        }
        return layout
            .transform(mask, distance * direction[0], distance * direction[1], distance * direction[2], 0, false);
    }

    /** The caller provides a fresh, world-space, half-open box for each requested member. */
    static double[] bounds(HologramGroupLayout layout, int mask, Function<Spot, double[]> worldBox) {
        double[] result = null;
        for (int slot = 0; slot <= layout.others()
            .size(); slot++) {
            if ((mask & 1 << slot) == 0) continue;
            double[] member = worldBox.apply(layout.spot(slot));
            if (result == null) result = member;
            else for (int axis = 0; axis < 3; axis++) {
                result[axis] = Math.min(result[axis], member[axis]);
                result[axis + 3] = Math.max(result[axis + 3], member[axis + 3]);
            }
        }
        return result;
    }

    static HologramGroupLayout centered(HologramGroupLayout layout, double[] box, boolean intersection) {
        if (layout.groups().picked == 0 || box == null) return layout;
        int dx = GridAlignment.centerDelta((int) box[0], (int) box[3], 16, intersection);
        int dz = GridAlignment.centerDelta((int) box[2], (int) box[5], 16, intersection);
        return layout.transform(layout.groups().picked, dx, 0, dz, 0, false);
    }
}
