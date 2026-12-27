// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import net.minecraft.block.material.Material;
import net.minecraft.world.ChunkPosition;
import net.minecraft.world.World;

import com.miaokatze.miaokatzecore.api.camera.CameraBasis;
import com.miaokatze.miaokatzecore.api.camera.CameraRay;
import com.miaokatze.miaokatzecore.api.camera.OrthographicProjection;
import com.miaokatze.miaokatzecore.client.camera.CameraFrame;

/** Survey the unsliced foreground. A cut must preserve the entire target, including its highest block. */
final class HologramOcclusion {

    static final int RANGE = 96;

    private HologramOcclusion() {}

    /** Exclusive upper Y for HeightSlice.below, zero for no cut, or -1 when unloaded terrain could change the vote. */
    static int ceiling(CameraFrame frame, World world, double[] bounds, boolean sliced) {
        return ceiling(
            frame.basis(),
            frame.projection(),
            bounds,
            sliced,
            world.getHeight(),
            world::blockExists,
            (x, y, z) -> {
                var block = world.getBlock(x, y, z);
                // Fast graphics can make leaves opaque. Do not let graphics settings turn a tree into a roof.
                return block.isOpaqueCube() && block.getMaterial() != Material.leaves;
            });
    }

    static int ceiling(CameraBasis basis, OrthographicProjection projection, double[] bounds, boolean sliced,
        int height, HologramLoadedRayTrace.Loaded loaded, HologramAssemblyField.Occupied opaque) {
        var pose = basis.pose();
        int top = bounds == null ? (int) Math.floor(pose.anchorY()) + 1 : (int) Math.ceil(bounds[4]);
        if (top <= 0 || top >= height || basis.forwardY() >= 0) return 0;
        int cx = (int) Math.floor(bounds == null ? pose.anchorX() : (bounds[0] + bounds[3]) * .5);
        int cz = (int) Math.floor(bounds == null ? pose.anchorZ() : (bounds[2] + bounds[5]) * .5);
        // Keep nine distinct columns even for a one-block target. At high zoom keep the survey near the subject.
        double span = Math.min(projection.halfWidth(), projection.halfHeight()) * .5;
        int dx = bounds == null ? 1 : Math.max(1, (int) Math.min(span, (bounds[3] - bounds[0]) / 3));
        int dz = bounds == null ? 1 : Math.max(1, (int) Math.min(span, (bounds[5] - bounds[2]) / 3));
        int hits = 0, unknown = 0, lowest = height;
        ChunkPosition first = null;
        boolean spread = false;
        for (int i = -1; i <= 1; i++) for (int j = -1; j <= 1; j++) {
            int x = cx + i * dx, z = cz + j * dz;
            var point = basis.project(projection, x + .5, top - .5, z + .5);
            if (Math.abs(point.ndcX()) > 1 || Math.abs(point.ndcY()) > 1 || Math.abs(point.ndcZ()) > 1) continue;
            // LoadedRayTrace permits leading void from a camera near plane. Here we start inside the target.
            if (!loaded.test(x, top - 1, z)) {
                unknown++;
                continue;
            }
            CameraRay ray = new CameraRay(
                x + .5,
                top - .5,
                z + .5,
                -basis.forwardX(),
                -basis.forwardY(),
                -basis.forwardZ());
            double near = (point.ndcZ() + 1) * .5 * (projection.far() - projection.near());
            double end = Math.min(RANGE, Math.min(near, (height - ray.originY()) / ray.directionY()));
            if (end <= 0) continue;
            var result = HologramLoadedRayTrace.trace(
                ray,
                0,
                end,
                loaded,
                (bx, by, bz, from, to) -> by >= top && to - from > 1e-7 && opaque.at(bx, by, bz)
                    ? new ChunkPosition(bx, by, bz)
                    : null);
            if (!result.available) unknown++;
            else if (result.hit != null) {
                hits++;
                lowest = Math.min(lowest, result.hit.chunkPosY);
                // At a shallow pitch several diagonal rays can all graze the same one-block post.
                if (first == null) first = result.hit;
                else if (first.chunkPosX != result.hit.chunkPosX || first.chunkPosZ != result.hit.chunkPosZ)
                    spread = true;
            }
        }
        // A narrow post or a grazing edge cannot initiate a cut. Retain it while a third is still obstructed.
        int threshold = sliced ? 3 : 5;
        if (spread && hits >= threshold) return lowest;
        return unknown > 0 && hits + unknown >= threshold ? -1 : 0;
    }
}
