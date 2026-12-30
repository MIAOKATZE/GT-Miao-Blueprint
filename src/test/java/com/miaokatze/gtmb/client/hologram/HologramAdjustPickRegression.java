// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import com.miaokatze.gtmb.hologram.HologramPreviewPose;
import com.miaokatze.gtmb.testutil.SimpleAssert;
import com.miaokatze.miaokatzecore.api.camera.CameraRay;
import com.miaokatze.miaokatzecore.api.camera.HeightSlice;
import com.miaokatze.miaokatzecore.api.camera.RayInterval;

public final class HologramAdjustPickRegression {

    private HologramAdjustPickRegression() {}

    public static void main(String[] args) {
        run();
    }

    public static void run() {
        HologramPreviewPose pose = new HologramPreviewPose();
        for (int a = 0; a < 4; a++, pose = pose.turn(false)) {
            HologramPreviewPose pitch = pose;
            for (int b = 0; b < 4; b++, pitch = pitch.turn(true)) {
                HologramPreviewPose yaw = pitch;
                for (int c = 0; c < 4; c++, yaw = yaw.turn(false)) verify(yaw);
            }
        }
    }

    private static void verify(HologramPreviewPose pose) {
        var transform = new MiaoVisonLiteRenderer.WorldTransform(-21, 64, -7, pose, new int[] { 3, 5, -2 });
        int[] bounds = { 2, 5, -2, 5, 6, 3 };
        int[] d = pose.apply(0, 0, 1);
        CameraRay ray = new CameraRay(-20.5 - 3 * d[0], 64.5 - 3 * d[1], -6.5 - 3 * d[2], d[0], d[1], d[2]);
        var interval = new RayInterval(ray, 0, 20);
        HologramAssemblyField.Occupied door = (x, y, z) -> x != 3 || z >= 1;
        SimpleAssert.eq(
            5.5,
            HologramAdjustPick.trace(interval, HeightSlice.disabled(), transform, bounds, door),
            "the open doorway exposes the nearest occupied voxel behind it");
        SimpleAssert.eq(
            Double.NaN,
            HologramAdjustPick.trace(new RayInterval(ray, 0, 5), HeightSlice.disabled(), transform, bounds, door),
            "the bounding box alone cannot grab a projection");
        SimpleAssert.eq(
            d[1] == 0 ? 5.5 : Double.NaN,
            HologramAdjustPick.trace(interval, HeightSlice.between(64, 65, 0), transform, bounds, door),
            "slicing follows world height even for vertical turns");
        if (d[1] != 0) {
            int y = 64 + 4 * d[1];
            SimpleAssert.eq(
                6.5,
                HologramAdjustPick.trace(interval, HeightSlice.between(y, y + 1, 0), transform, bounds, door),
                "cutting the nearest voxel reveals the next one");
        }
    }
}
