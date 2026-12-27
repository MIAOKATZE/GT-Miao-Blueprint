// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.testutil.SimpleAssert.eq;
import static com.miaokatze.gtmb.testutil.SimpleAssert.that;

import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.resources.LanguageManager;
import net.minecraft.client.settings.GameSettings;
import net.minecraft.init.Blocks;
import net.minecraft.world.IWorldAccess;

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

        var auto = new HologramAutoSlice();
        level.roof = true;
        eq(-1, auto.update(frame, level, 0, 0), "wait for entry debounce");
        eq(141, auto.update(frame, level, 0, 200_000_000L), "roof above camera target");
        int reads = level.reads;
        level.access.markBlockForUpdate(4096, 141, 4096);
        for (int i = 0; i < 500; i++)
            eq(-1, auto.update(frame, level, 141, 300_000_000L + i * 50_000_000L), "no repeated cut");
        eq(reads, level.reads, "unchanged scene and distant updates perform no terrain reads");
        level.roof = false;
        level.access.markBlockForUpdate(0, 141, 0);
        eq(-1, auto.update(frame, level, 141, 30_000_000_000L), "debounce removal");
        eq(0, auto.update(frame, level, 141, 30_500_000_000L), "restore open sky");
        auto.detach();
        that(level.access == null, "no world listener after exit");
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

        int reads;
        IWorldAccess access;
        boolean roof;

        private Level() {
            super(null, null, 0, null, null);
        }

        @Override
        public int getHeight() {
            return 256;
        }

        @Override
        public void addWorldAccess(IWorldAccess listener) {
            that(access == null, "one listener per lease");
            access = listener;
        }

        @Override
        public void removeWorldAccess(IWorldAccess listener) {
            that(access == listener, "release only own listener");
            access = null;
        }

        @Override
        public boolean blockExists(int x, int y, int z) {
            return y >= 0 && y < 256;
        }

        @Override
        public Block getBlock(int x, int y, int z) {
            reads++;
            return y == 141 && roof ? Blocks.stone : Blocks.air;
        }
    }
}
