// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

import net.minecraft.nbt.NBTTagCompound;

import com.github.bsideup.jabel.Desugar;
import com.miaokatze.gtmb.hologram.HologramPreviewPose;
import com.miaokatze.gtmb.hologram.HologramRecovery;

/** The active placement owns the only source lease. Siblings carry no material or execution state. */
final class HologramPlacementQueue {

    static final int MAX = 8;

    @Desugar
    record Spot(int x, int y, int z, HologramPreviewPose pose) {

        int[] anchor() {
            return new int[] { x, y, z };
        }
    }

    private final Runnable changed;
    private HologramPlacementGroups groups = HologramPlacementGroups.SINGLE;

    private List<Spot> others = Collections.emptyList();

    HologramPlacementGroups groups() {
        return groups;
    }

    HologramPlacementQueue(Runnable changed) {
        this.changed = changed;
    }

    List<Spot> others() {
        return others;
    }

    void setOthers(List<Spot> spots) {
        setLayout(spots, HologramPlacementGroups.SINGLE);
    }

    void setLayout(List<Spot> spots, HologramPlacementGroups membership) {
        if (spots.size() >= MAX) throw new IllegalArgumentException("Too many placements");
        Objects.requireNonNull(membership);
        if (others.equals(spots)) {
            groups = membership;
            return;
        }
        for (Spot spot : spots) Objects.requireNonNull(spot.pose());
        others = Collections.unmodifiableList(new ArrayList<>(spots));
        groups = membership;
        changed.run();
    }

    Spot advance() {
        Spot next = others.get(0);
        setLayout(others.subList(1, others.size()), groups.advance());
        return next;
    }

    static boolean copyable(NBTTagCompound row) {
        return !row.getBoolean("missingBlock") && !row.getBoolean("sourceMissing")
            && !sealed(row, "previewItemTag")
            && !sealed(row, "previewTile");
    }

    private static boolean sealed(NBTTagCompound row, String key) {
        return row.hasKey(key) && (!row.hasKey(key, 10) || row.getCompoundTag(key)
            .hasKey(HologramRecovery.TAG));
    }
}
