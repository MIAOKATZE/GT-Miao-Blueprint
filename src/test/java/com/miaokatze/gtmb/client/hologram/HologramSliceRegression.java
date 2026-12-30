// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.testutil.SimpleAssert.eq;
import static com.miaokatze.gtmb.testutil.SimpleAssert.that;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.resources.LanguageManager;
import net.minecraft.client.settings.GameSettings;

import com.miaokatze.miaokatzecore.api.camera.CameraPose;
import com.miaokatze.miaokatzecore.api.camera.HeightSlice;
import com.miaokatze.miaokatzecore.api.camera.OrthographicProjection;
import com.miaokatze.miaokatzecore.client.camera.CameraFrame;
import com.miaokatze.miaokatzecore.client.camera.SliceState;
import com.miaokatze.miaokatzecore.client.camera.hud.CameraHud;

/** Core's real pointer handler and GTMB controls without an OpenGL window or physical input. */
final class HologramSliceRegression {

    private HologramSliceRegression() {}

    static void run() {
        try {
            var field = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
            field.setAccessible(true);
            var unsafe = (sun.misc.Unsafe) field.get(null);
            var mc = (Minecraft) unsafe.allocateInstance(Minecraft.class);
            mc.gameSettings = (GameSettings) unsafe.allocateInstance(GameSettings.class);
            var language = Minecraft.class.getDeclaredField("mcLanguageManager");
            language.setAccessible(true);
            language.set(mc, unsafe.allocateInstance(LanguageManager.class));
            mc.displayWidth = 1920;
            mc.displayHeight = 1080;
            var level = (Level) unsafe.allocateInstance(Level.class);
            mc.theWorld = level;
            var singleton = Minecraft.class.getDeclaredField("theMinecraft");
            singleton.setAccessible(true);
            Object old = singleton.get(null);
            try {
                singleton.set(null, mc);
                for (int scale = 1; scale <= 4; scale++) {
                    mc.gameSettings.guiScale = scale;
                    exercise(level, scale);
                }
            } finally {
                CameraHud.cancel();
                HologramIsometricCamera.INSTANCE.close();
                singleton.set(null, old);
            }
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static void exercise(Level level, int scale) throws ReflectiveOperationException {
        var constructor = CameraFrame.class.getDeclaredConstructor(
            String.class,
            long.class,
            CameraPose.class,
            OrthographicProjection.class,
            int.class,
            int.class,
            int.class,
            int.class,
            long.class,
            long.class,
            HeightSlice.class,
            HeightSlice.class,
            HeightSlice.class,
            SliceState.class,
            boolean.class);
        constructor.setAccessible(true);
        var slice = HeightSlice.below(130, 1);
        var frame = constructor.newInstance(
            HologramIsometricCamera.OWNER,
            (long) scale,
            new CameraPose(.5, 129, .5, 45, 35),
            OrthographicProjection.scaled(1920 / scale, 1080 / scale, 12, 256),
            1920,
            1080,
            1920 / scale,
            1080 / scale,
            1L,
            1L,
            slice,
            slice,
            slice,
            SliceState.READY,
            true);
        var camera = HologramIsometricCamera.INSTANCE;
        camera.controls()
            .requestSlice(slice);
        eq(130, pointer(frame, scale, 145, 0, true).maximumY(), "height press");
        eq(190, pointer(frame, scale, 112, -1, false).maximumY(), "height drag");
        eq(252, pointer(frame, scale, 78, 0, false).maximumY(), "release samples its final coordinates");
        pointer(frame, scale, 42, 0, true);
        var flipped = pointer(frame, scale, 42, 0, false);
        that(flipped.hasLower() && flipped.minimumY() == 251, "direction preserves the displayed layer");

        var terrain = com.miaokatze.miaokatzecore.client.camera.CameraSettings.Automatic.TERRAIN;
        camera.applyVisibility(terrain, true);
        that(
            camera.settings()
                .slice()
                .equals(flipped),
            "automatic preference never moves manual layer");
        camera.applyVisibility(terrain, false);
        that(
            camera.automaticSlice() && !camera.settings()
                .slice()
                .enabled(),
            "resume without persisting an automatic height");
        camera.applyVisibility(HologramIsometricCamera.nextAutomatic(terrain), false);
        that(!camera.automaticSlice(), "both policies can be disabled");
        camera.applyVisibility(terrain, true);
        that(
            camera.settings()
                .slice()
                .equals(flipped),
            "manual height survives changing automatic preference");
    }

    private static HeightSlice pointer(CameraFrame frame, int scale, int y, int button, boolean down) {
        var camera = HologramIsometricCamera.INSTANCE;
        that(
            CameraHud
                .pointer(frame, camera.settings(), camera.controls(), 48 * scale, 1079 - y * scale, button, down, 0),
            "height bar consumes its input");
        return camera.settings()
            .slice();
    }

    private static final class Level extends WorldClient {

        private Level() {
            super(null, null, 0, null, null);
        }

        @Override
        public int getHeight() {
            return 256;
        }

    }
}
