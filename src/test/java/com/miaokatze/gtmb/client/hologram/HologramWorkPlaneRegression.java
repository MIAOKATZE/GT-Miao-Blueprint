// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import java.util.Arrays;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import com.miaokatze.gtmb.testutil.SimpleAssert;
import com.miaokatze.miaokatzecore.api.camera.CameraRay;
import com.miaokatze.miaokatzecore.api.camera.HeightSlice;
import com.miaokatze.miaokatzecore.api.camera.RayInterval;
import com.miaokatze.miaokatzecore.api.camera.VoxelRay;

public final class HologramWorkPlaneRegression {

    private static final VoxelRay.Loaded LOADED = (x, y, z) -> true;

    private HologramWorkPlaneRegression() {}

    public static void run() {
        var all = HeightSlice.disabled();
        var band = HeightSlice.between(55, 75, 0);
        var top = new RayInterval(new CameraRay(-.25, 400, -16, 0, -1, 0), 0, 512);
        for (int y = -1; y <= 256; y++) {
            int[] at = HologramWorldTarget.horizontal(top, all, y, 256, LOADED).anchor;
            int[] expected = y < 0 || y > 255 ? null : new int[] { -1, y, -16 };
            SimpleAssert.that(Arrays.equals(expected, at), "overhead work plane at " + y);
            int[] sliced = HologramWorldTarget.horizontal(top, band, y, 256, LOADED).anchor;
            SimpleAssert.that(Arrays.equals(band.containsBlockY(y) ? expected : null, sliced), "slice at " + y);
            SimpleAssert.eq(Math.max(55, Math.min(74, y)), HologramWorldTarget.planeLevel(y, band, 256), "Y clamp");
        }
        SimpleAssert.eq(-1, HologramWorldTarget.planeLevel(80, HeightSlice.above(128, 0), 128), "empty slice");
        var side = new RayInterval(new CameraRay(0, 60.5, 0, 1, 0, 0), 0, 128);
        SimpleAssert.that(HologramWorldTarget.horizontal(side, all, 60, 256, LOADED).anchor == null, "parallel ray");
        var outside = new RayInterval(new CameraRay(30000000, 90, 0, 0, -1, 0), 0, 128);
        SimpleAssert.that(HologramWorldTarget.horizontal(outside, all, 60, 256, LOADED).anchor == null, "world border");
        var diagonal = new RayInterval(new CameraRay(.25, 100.5, .75, 1, -1, -1), 0, 128);
        var at = HologramWorldTarget.horizontal(diagonal, all, 60, 256, (x, y, z) -> x >= 16);
        SimpleAssert.that(Arrays.equals(new int[] { 40, 60, -40 }, at.anchor), "skip unloaded near-plane void");
        SimpleAssert.that(
            HologramWorldTarget.horizontal(diagonal, all, 60, 256, (x, y, z) -> x < 16 || x >= 32).anchor == null,
            "no jumping over a missing chunk");
        SimpleAssert.that(
            HologramWorldTarget.horizontal(diagonal, all, 60, 256, (x, y, z) -> x < 40).anchor == null,
            "reject an unloaded endpoint");
        SimpleAssert.that(
            HologramWorldTarget.horizontal(diagonal, all, 0, 256, LOADED).anchor == null,
            "no extrapolation past the far plane");
        focus();
    }

    private static void focus() {
        var selection = new NBTTagCompound();
        SimpleAssert.that(HologramCameraFocus.selection(selection) == null, "empty selection returns to player");
        selection.setIntArray("areaPoints", new int[] { 3, 7, -9 });
        SimpleAssert.that(
            Arrays.equals(new double[] { 3, 7, -9, 4, 8, -8 }, HologramCameraFocus.selection(selection)),
            "one selected corner occupies one block");
        var region = new NBTTagCompound();
        region.setInteger("minX", -40);
        region.setInteger("maxY", 22);
        var regions = new NBTTagList();
        regions.appendTag(region);
        selection.setTag("areaRegions", regions);
        selection.setIntArray("areaPolygon", new int[] { 1, 2, 3, 6, 2, 3, 6, 5, 3 });
        selection.setBoolean("areaPolygonHeightChosen", true);
        selection.setInteger("areaPolygonHeightAxis", 2);
        selection.setInteger("areaPolygonHeight", 30);
        SimpleAssert.that(
            Arrays.equals(new double[] { -40, 0, -9, 7, 23, 31 }, HologramCameraFocus.selection(selection)),
            "frame the selection, multiple regions and a polygon extruded along Z");
        SimpleAssert.that(
            Arrays.equals(
                new double[] { -2, 1, -7, 11, 4, 42 },
                HologramCameraFocus.box(new int[] { 10, 3, 41, -2, 1, -7 })),
            "normalize inclusive cut bounds");
    }
}
