// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import net.minecraft.init.Blocks;

import com.miaokatze.gtmb.hologram.HologramPreviewPose;
import com.miaokatze.miaokatzecore.api.camera.CameraIntersections;
import com.miaokatze.miaokatzecore.api.camera.CameraRay;
import com.miaokatze.miaokatzecore.api.camera.HeightSlice;
import com.miaokatze.miaokatzecore.api.camera.RayInterval;
import com.miaokatze.miaokatzecore.api.camera.VoxelRay;

/** Pick the first drawn projection voxel without scanning its sections or reading the terrain. */
final class HologramAdjustPick {

    private HologramAdjustPick() {}

    private static MiaoVisonLiteRenderer.WorldTransform transform(HologramState state, int[] anchor,
        HologramPreviewPose pose) {
        return new MiaoVisonLiteRenderer.WorldTransform(
            anchor[0] - state.data.getInteger("x"),
            anchor[1] - state.data.getInteger("y"),
            anchor[2] - state.data.getInteger("z"),
            pose,
            HologramLocalPlacement.localPivot(state));
    }

    static double[] bounds(HologramState state, int[] anchor, HologramPreviewPose pose) {
        int[] b = state.worldBounds();
        return HologramWorldMesh.bounds(transform(state, anchor, pose), b[0], b[1], b[2], b[3], b[4], b[5]);
    }

    static double hit(HologramLocalPlacement placement, RayInterval interval, HeightSlice slice) {
        if (!placement.locked()) return Double.NaN;
        return hit(placement.display(), placement.anchor(), placement.previewPose(), interval, slice);
    }

    static double hit(HologramState state, int[] anchor, HologramPreviewPose pose, RayInterval interval,
        HeightSlice slice) {
        Pick picked = pick(state, anchor, pose, interval, slice);
        return picked == null ? Double.NaN : picked.distance;
    }

    static final class Pick {

        final int x, y, z;
        final double distance;

        Pick(int x, int y, int z, double distance) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.distance = distance;
        }
    }

    /** Source-space coordinates of the actual drawn voxel, not the native palette/descriptor ordinal. */
    static Pick pick(HologramState state, int[] anchor, HologramPreviewPose pose, RayInterval interval,
        HeightSlice slice) {
        return pick(state, anchor, pose, interval, slice, HologramProjectionLayers.WORLD.layer(state));
    }

    static Pick pick(HologramState state, int[] anchor, HologramPreviewPose pose, RayInterval interval,
        HeightSlice slice, int layer) {
        if (state == null || anchor == null || pose == null || interval == null) return null;
        var position = transform(state, anchor, pose);
        var geometry = new HologramRenderGeometry(state);
        boolean current = state.data.getInteger("mode") == 2;
        HologramNativeMesh.CellFilter visible = (ordinal, x, y, z, cell) -> {
            if (layer != Integer.MAX_VALUE && y - state.data.getInteger("y") != layer) return false;
            if (cell.anchor && !state.data.getBoolean("virtual")) return false;
            if (HologramJobVisuals.completed(state, ordinal, cell) || !current && cell.status.equals("removed"))
                return false;
            var block = cell.block(HologramNativeDifference.renderActual(cell, current));
            if (block == null || block == Blocks.air || HologramNativeRenderRegistry.invisible(cell, current))
                return false;
            return HologramAssemblyAnimation.projectionRevision() == 0
                || !HologramWorldMesh.overlaps(position, x, y, z, HologramAssemblyAnimation::previewCell);
        };
        return tracePick(
            interval,
            slice,
            position,
            state.worldBounds(),
            (x, y, z) -> geometry.at(x, y, z, visible) != null);
    }

    /** Slice in world Y first. Inverting the rigid cell-center transform preserves ray distances. */
    static double trace(RayInterval interval, HeightSlice slice, MiaoVisonLiteRenderer.WorldTransform position, int[] b,
        HologramAssemblyField.Occupied occupied) {
        Pick picked = tracePick(interval, slice, position, b, occupied);
        return picked == null ? Double.NaN : picked.distance;
    }

    static Pick tracePick(RayInterval interval, HeightSlice slice, MiaoVisonLiteRenderer.WorldTransform position,
        int[] b, HologramAssemblyField.Occupied occupied) {
        RayInterval clipped = interval.clip(slice);
        if (clipped == null) return null;
        CameraRay ray = clipped.ray();
        double[] origin = position.pose
            .inverse(ray.originX() - position.x - .5, ray.originY() - position.y - .5, ray.originZ() - position.z - .5);
        double[] direction = position.pose.inverse(ray.directionX(), ray.directionY(), ray.directionZ());
        CameraRay local = new CameraRay(
            origin[0] + position.pivot[0] + .5,
            origin[1] + position.pivot[1] + .5,
            origin[2] + position.pivot[2] + .5,
            direction[0],
            direction[1],
            direction[2]);
        double start = CameraIntersections
            .aabb(local, b[0], b[1], b[2], b[3], b[4], b[5], clipped.minDistance(), clipped.maxDistance());
        if (Double.isNaN(start)) return null;
        return VoxelRay.trace(
            local,
            start,
            clipped.maxDistance(),
            (x, y, z) -> x >= b[0] && y >= b[1] && z >= b[2] && x < b[3] && y < b[4] && z < b[5],
            (x, y, z, from, to) -> occupied.at(x, y, z) ? new Pick(x, y, z, from) : null).hit;
    }
}
