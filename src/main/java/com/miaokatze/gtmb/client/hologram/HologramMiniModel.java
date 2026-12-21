// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import net.minecraft.init.Blocks;

import com.miaokatze.gtmb.hologram.HologramPreviewPose;
import com.miaokatze.miaokatzecore.client.camera.hud.VoxelInset;

/** Bounds and pick IDs only. Visible geometry always comes from the live world and native projection lists. */
final class HologramMiniModel {

    final HologramState source;
    final HologramPreviewPose pose;
    final int[] bounds = new int[6];
    final int[] pivot;
    boolean ready;
    private HologramRenderGeometry geometry;

    HologramMiniModel(HologramState state, HologramPreviewPose orientation) {
        source = state;
        pose = orientation;
        pivot = HologramLocalPlacement.localPivot(state);
        int[] b = state.worldBounds();
        for (int i = 0; i < 3; i++) {
            b[i] -= pivot[i];
            b[i + 3] -= pivot[i] + 1;
        }
        int[] a = pose.apply(b[0], b[1], b[2]), end = pose.apply(b[3], b[4], b[5]);
        for (int i = 0; i < 3; i++) {
            bounds[i] = Math.min(a[i], end[i]);
            bounds[i + 3] = Math.max(a[i], end[i]);
        }
    }

    // Only installed machines have editable cells. Their coordinates are already in world axes.
    void pickIds(VoxelInset view, int layer) {
        if (geometry == null) geometry = new HologramRenderGeometry(source);
        for (var section : geometry.sections())
            geometry.visit(section, 0, geometry.sectionSize(section), (ordinal, x, y, z, cell) -> {
                if (y - pivot[1] > layer || cell == null || cell.excluded || "removed".equals(cell.status)) return;
                var block = cell.block(false);
                if (!cell.anchor
                    && (block == null || block == Blocks.air || HologramNativeRenderRegistry.invisible(cell, false)))
                    return;
                view.cube(ordinal, x - pivot[0], y - pivot[1], z - pivot[2], 0);
            });
    }
}
