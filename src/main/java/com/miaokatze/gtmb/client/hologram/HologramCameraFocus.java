// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import net.minecraft.nbt.NBTTagCompound;

/** Translate the visible selection geometry to the same half-open world bounds as a projection. */
final class HologramCameraFocus {

    private HologramCameraFocus() {}

    static double[] box(int[] corners) {
        return corners == null ? null : include(null, corners);
    }

    static double[] selection(NBTTagCompound selection) {
        if (selection == null) return null;
        var bounds = box(selection.getIntArray("areaPoints"));
        var regions = selection.getTagList("areaRegions", 10);
        for (int i = 0; i < regions.tagCount(); i++) {
            var region = regions.getCompoundTagAt(i);
            bounds = include(
                bounds,
                region.getInteger("minX"),
                region.getInteger("minY"),
                region.getInteger("minZ"),
                region.getInteger("maxX"),
                region.getInteger("maxY"),
                region.getInteger("maxZ"));
        }
        int[] polygon = selection.getIntArray("areaPolygon");
        bounds = include(bounds, polygon);
        if (polygon.length >= 3 && selection.getBoolean("areaPolygonHeightChosen")) {
            int axis = selection.hasKey("areaPolygonHeightAxis", 3) ? selection.getInteger("areaPolygonHeightAxis") : 1;
            if (axis >= 0 && axis < 3) {
                int level = selection.getInteger("areaPolygonHeight");
                bounds[axis] = Math.min(bounds[axis], level);
                bounds[axis + 3] = Math.max(bounds[axis + 3], level + 1.0);
            }
        }
        return bounds;
    }

    private static double[] include(double[] bounds, int... points) {
        for (int i = 0; i + 2 < points.length; i += 3) {
            if (bounds == null) bounds = new double[] { points[i], points[i + 1], points[i + 2], points[i],
                points[i + 1], points[i + 2] };
            for (int axis = 0; axis < 3; axis++) {
                bounds[axis] = Math.min(bounds[axis], points[i + axis]);
                bounds[axis + 3] = Math.max(bounds[axis + 3], points[i + axis] + 1.0);
            }
        }
        return bounds;
    }
}
