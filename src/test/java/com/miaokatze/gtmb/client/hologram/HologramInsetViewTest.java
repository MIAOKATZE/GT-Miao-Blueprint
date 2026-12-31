// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.hologram.TestSupport.*;
import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import org.lwjgl.input.Keyboard;

import com.miaokatze.miaokatzecore.api.camera.CameraBasis;
import com.miaokatze.miaokatzecore.api.camera.RayInterval;
import com.miaokatze.miaokatzecore.client.camera.hud.InsetFrustum;

class HologramInsetViewTest {

    private static final int W = 320, H = 180;
    private static final double[] BOX = { -30, 18, -5, 50, 36, 13 };
    private static final double EPS = 1e-8;

    @Test
    void firstFrameUsesHalfTheIsoFitAndOnlySamplesPlayerHeadingOnce() {
        for (float heading : new float[] { -100, 0, 135 }) {
            var camera = new HologramInsetView();
            var pose = HologramIsometricCamera.entryPose(heading, BOX);
            var ray = camera.frame(heading, BOX, W, H, 0)
                .textureRay(W / 2, H / 2, W, H)
                .ray();
            var iso = new CameraBasis(pose);
            assertArrayEquals(
                new double[] { iso.forwardX(), iso.forwardY(), iso.forwardZ() },
                new double[] { ray.directionX(), ray.directionY(), ray.directionZ() },
                EPS);
            assertEquals(.5 * HologramIsometricCamera.fitScale(pose, BOX, W, H, H / 7.5), camera.scale, EPS);
            assertEquals(-Math.toRadians(pose.yawDegrees()), camera.yaw, EPS);
            assertEquals(Math.toRadians(pose.pitchDegrees()), camera.pitch, EPS);
            assertArrayEquals(new double[] { 10, 27, 4 }, center(camera), EPS);
            camera.rotate(36, -12);
            double yaw = camera.yaw, pitch = camera.pitch;
            camera.frame(heading + 150, BOX, W, H, 30_000_000);
            assertEquals(yaw, camera.yaw, EPS);
            assertEquals(pitch, camera.pitch, EPS);
            assertNotEquals(-Math.toRadians(pose.yawDegrees()), yaw, EPS);
        }
    }

    private static double[] center(HologramInsetView v) {
        return new double[] { v.x, v.y, v.z };
    }

    // Intersect a real pick ray with a fixed world plane, independently of the pan implementation.
    private static double[] onPlane(RayInterval interval) {
        var r = interval.ray();
        double t = (27 - r.originY()) / r.directionY();
        return new double[] { r.originX() + t * r.directionX(), r.originZ() + t * r.directionZ() };
    }

    @Test
    void wheelKeepsThePickedWorldPointAtThePointer() {
        var camera = new HologramInsetView();
        var frame = camera.frame(75, BOX, W, H, 0);
        for (int step : new int[] { 1, 1, -1, 30, -30 }) {
            var hit = onPlane(frame.textureRay(253.5, 32.5, W, H));
            camera.scrollAt(frame, 253, 32, W, H, step, false);
            frame = camera.frame(-10, BOX, W, H, 50_000_000);
            assertArrayEquals(hit, onPlane(frame.textureRay(253.5, 32.5, W, H)), EPS);
        }
    }

    @Test
    void middleDragFollowsThePointerSmoothlyAndSurvivesEnlargement() throws Exception {
        var hud = new HologramMiniature();
        var camera = (HologramInsetView) get(hud, "camera");
        InsetFrustum first = camera.frame(0, BOX, W, H, 0);
        double[] original = onPlane(first.textureRay(W / 2, H / 2, W, H));
        set(hud, "width", W);
        set(hud, "height", H);
        set(hud, "image", first);
        hud.press(14 + W / 2, 30 + H / 2, 2);
        hud.drag(14 + W / 2 + 28, 30 + H / 2 - 15);
        hud.release(14 + W / 2 + 28, 30 + H / 2 - 15, 2);
        camera.frame(90, BOX, W, H, 65_000_000);
        double[] half = center(camera);
        camera.frame(170, BOX, W, H, 2_000_000_000L);
        var settled = camera.frame(-90, BOX, W, H, 2_100_000_000L);
        assertArrayEquals(original, onPlane(settled.textureRay(W / 2 + 28, H / 2 - 15, W, H)), EPS);
        double[] end = center(camera);
        assertNotEquals(10, end[0], EPS);
        assertArrayEquals(new double[] { (10 + end[0]) / 2, (27 + end[1]) / 2, (4 + end[2]) / 2 }, half, EPS);

        hud.press(8 + W - 22, 20, 0); // title's enlarge button
        hud.release(8 + W - 22, 20, 0);
        assertEquals(Boolean.TRUE, get(hud, "enlarged"));
        var big = camera.frame(180, BOX, 640, 300, 2_200_000_000L);
        assertArrayEquals(end, center(camera)); // no jitter or pan reset after layout changes
        assertArrayEquals(
            onPlane(settled.textureRay(W / 2, H / 2, W, H)),
            onPlane(big.textureRay(320, 150, 640, 300)),
            EPS);
        assertEquals(
            .5 * HologramIsometricCamera.fitScale(HologramIsometricCamera.entryPose(0, BOX), BOX, 640, 300, 40),
            camera.scale,
            EPS);
        camera.frame(0, BOX, 640, 300, 9_000_000_000L);
        assertArrayEquals(end, center(camera));
    }

    @Test
    void losingTheProjectionRetiresItsLastFrameEvenBeforeTheNextSample() throws Exception {
        var owner = HologramFieldScreen.class;
        Object previous = get(owner, null, "mini");
        Object world = get(owner, null, "insetWorld");
        try {
            for (int mode = 0; mode < 3; mode++) {
                var hud = new HologramMiniature();
                set(owner, null, "mini", hud);
                set(hud, "width", W);
                set(hud, "height", H);
                set(hud, "folded", mode == 1);
                set(hud, "large", mode == 2);
                set(hud, "over", true);
                set(hud, "gesture", 1);
                set(hud, "dimensions", "3×4×3");
                set(hud, "compiled", 32);
                set(hud, "image", new HologramInsetView().frame(0, BOX, W, H, 0));
                set(hud, "nextSample", Long.MAX_VALUE);
                assertTrue(hud.contains(15, 17));
                assertTrue(HologramFieldScreen.hasInset());

                // A completed site has no retained display, even while the field panel stays open.
                HologramFieldScreen.drawInset(null, W, H, 15, 17, 1, 0);
                HologramFieldScreen.drawInset(null, W, H, 15, 17, 2, 0);
                assertFalse(HologramFieldScreen.hasInset());
                assertEquals(0, HologramFieldScreen.insetRight());
                assertEquals("", hud.dimensions());
                assertFalse(hud.contains(15, 17));
                assertFalse(hud.overImage());
                assertFalse(hud.key(Keyboard.KEY_ESCAPE));
                assertFalse(hud.key(Keyboard.KEY_X));
                assertNull(get(hud, "image"));
                assertEquals(-1, get(hud, "compiled"));
                assertEquals(-1, get(hud, "gesture"));
            }
        } finally {
            set(owner, null, "mini", previous);
            set(owner, null, "insetWorld", world);
        }
    }

    @Test
    void xClipsPickRaysOnlyWhenTheImageOwnsTheKey() throws Exception {
        var hud = new HologramMiniature();
        var camera = (HologramInsetView) get(hud, "camera");
        var first = camera.frame(0, BOX, W, H, 0)
            .textureRay(W / 2, H / 2, W, H);
        assertFalse(hud.key(Keyboard.KEY_X));
        assertEquals(0, first.minDistance());
        set(hud, "over", true);
        assertTrue(hud.key(Keyboard.KEY_X));
        var sliced = camera.frame(90, BOX, W, H, 1)
            .textureRay(W / 2, H / 2, W, H);
        assertTrue(sliced.minDistance() > 0);
        var projection = camera.frame(90, BOX, W, H, 1, true)
            .textureRay(W / 2, H / 2, W, H);
        assertEquals(0, projection.minDistance(), "Projection keeps the full ray behind the manual world ceiling");
        assertEquals(sliced.maxDistance(), projection.maxDistance(), EPS);
        assertEquals(28, camera.ceiling, EPS);
        assertEquals(
            28,
            sliced.ray()
                .originY()
                + sliced.minDistance() * sliced.ray()
                    .directionY(),
            EPS);
        camera.scroll(-3, true);
        camera.frame(180, BOX, W, H, 2);
        assertEquals(25, camera.ceiling, EPS);
        assertTrue(hud.key(Keyboard.KEY_X));
        var open = camera.frame(10, BOX, W, H, 3)
            .textureRay(W / 2, H / 2, W, H);
        assertEquals(first.minDistance(), open.minDistance());
        assertEquals(first.maxDistance(), open.maxDistance());
    }
}
