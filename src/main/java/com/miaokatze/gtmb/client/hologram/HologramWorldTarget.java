// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import net.minecraft.util.MovingObjectPosition;
import net.minecraft.util.Vec3;
import net.minecraftforge.common.util.ForgeDirection;

import com.miaokatze.gtmb.hologram.HologramWorldFlow;
import com.miaokatze.miaokatzecore.api.camera.CameraRay;
import com.miaokatze.miaokatzecore.api.camera.HeightSlice;
import com.miaokatze.miaokatzecore.api.camera.RayInterval;
import com.miaokatze.miaokatzecore.api.camera.VoxelRay;

/** Area marks and moving previews share block-first aiming, with Alt forcing the floating view ray. */
final class HologramWorldTarget {

    private HologramWorldTarget() {}

    static int planeLevel(int requested, HeightSlice slice, int height) {
        int bottom = slice.hasLower() ? Math.max(0, slice.minimumY()) : 0;
        int top = slice.hasUpper() ? Math.min(height, slice.maximumY()) : height;
        return bottom >= top ? -1 : Math.max(bottom, Math.min(top - 1, requested));
    }

    /** A fixed layer picks voxel centers in Y. Selection and placement address the exact same cell. */
    static Target horizontal(RayInterval interval, HeightSlice slice, int y, int height, VoxelRay.Loaded loaded) {
        if (y < 0 || y >= height || !slice.containsBlockY(y)) return new Target(null, false);
        RayInterval visible = interval.clip(HeightSlice.between(0, height, 0));
        if (visible != null) visible = visible.clip(slice);
        if (visible == null) return new Target(null, false);
        double distance = visible.horizontalDistance(y + .5);
        if (!Double.isFinite(distance)) return new Target(null, false);
        CameraRay ray = visible.ray();
        int x = (int) Math.floor(ray.originX() + distance * ray.directionX());
        int z = (int) Math.floor(ray.originZ() + distance * ray.directionZ());
        if (!HologramWorldFlow.worldPosition(x, y, z, height) || !loaded.test(x, y, z)) return new Target(null, false);
        // Ignore solid occluders, but never bridge an unloaded gap behind the visible world.
        if (distance > visible.minDistance()
            && !VoxelRay.trace(ray, visible.minDistance(), distance, loaded, (bx, by, bz, from, to) -> null).available)
            return new Target(null, false);
        return new Target(new int[] { x, y, z }, false);
    }

    static final class Target {

        final int[] anchor;
        final boolean atPlayer;

        Target(int[] anchor, boolean atPlayer) {
            this.anchor = anchor;
            this.atPlayer = atPlayer;
        }
    }

    /** Positive offsets float toward the camera; negative offsets enter the space behind the real hit. */
    static Target orthographic(MovingObjectPosition hit, boolean forceFloating, boolean adjacent, int distance,
        int[] feet, double referenceY, CameraRay ray) {
        if (ray == null || hit == null || hit.typeOfHit != MovingObjectPosition.MovingObjectType.BLOCK)
            return new Target(null, false);
        if (!forceFloating || distance == 0) {
            ForgeDirection face = adjacent ? ForgeDirection.getOrientation(hit.sideHit) : ForgeDirection.UNKNOWN;
            return new Target(
                new int[] { hit.blockX + face.offsetX, hit.blockY + face.offsetY, hit.blockZ + face.offsetZ },
                false);
        }
        double base = hitDistance(ray, hit);
        if (!Double.isFinite(base)) return new Target(null, false);
        // Start just inside the actual block face so integer boundaries agree with the direct target.
        double offset = base - distance + 1.0E-7;
        return new Target(
            new int[] { (int) Math.floor(ray.originX() + ray.directionX() * offset),
                (int) Math.floor(ray.originY() + ray.directionY() * offset),
                (int) Math.floor(ray.originZ() + ray.directionZ() * offset) },
            false);
    }

    static double hitDistance(CameraRay ray, MovingObjectPosition hit) {
        if (hit == null || hit.hitVec == null) return Double.NaN;
        return (hit.hitVec.xCoord - ray.originX()) * ray.directionX()
            + (hit.hitVec.yCoord - ray.originY()) * ray.directionY()
            + (hit.hitVec.zCoord - ray.originZ()) * ray.directionZ();
    }

    static Target resolve(MovingObjectPosition hit, boolean forceFloating, boolean adjacent, int distance, int[] feet,
        Vec3 eyes, Vec3 look) {
        if (!forceFloating && hit != null && hit.typeOfHit == MovingObjectPosition.MovingObjectType.BLOCK) {
            ForgeDirection face = adjacent ? ForgeDirection.getOrientation(hit.sideHit) : ForgeDirection.UNKNOWN;
            return new Target(
                new int[] { hit.blockX + face.offsetX, hit.blockY + face.offsetY, hit.blockZ + face.offsetZ },
                false);
        }
        if (distance == 0) return new Target(feet, true);
        return new Target(
            HologramWorldFlow
                .airAnchor(eyes.xCoord, eyes.yCoord, eyes.zCoord, look.xCoord, look.yCoord, look.zCoord, distance),
            false);
    }
}
