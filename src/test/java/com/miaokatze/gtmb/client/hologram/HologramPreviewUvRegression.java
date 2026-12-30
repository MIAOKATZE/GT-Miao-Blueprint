// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.
package com.miaokatze.gtmb.client.hologram;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.util.Arrays;

import net.minecraft.client.renderer.RenderBlocks;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.init.Blocks;
import net.minecraft.util.IIcon;

import com.miaokatze.gtmb.testutil.MinecraftTestBootstrap;
import com.miaokatze.gtmb.testutil.SimpleAssert;

import appeng.client.texture.FlippableIcon;

/** Actual native RenderBlocks vertex numerics; headless tests consume CPU vertices and never claim GL replay. */
public final class HologramPreviewUvRegression {

    private HologramPreviewUvRegression() {}

    public static void main(String[] args) throws Exception {
        if (!MinecraftTestBootstrap.enter(HologramPreviewUvRegression.class, args)) return;
        run();
        System.out
            .println("NATIVE_RENDERBLOCKS_UV_PASS six sides, partial shapes, live native icon wrappers; no GL claim");
    }

    public static void run() {
        try {
            var base = sprite(-21);
            var wrapper = new FlippableIcon(base);
            for (boolean partial : new boolean[] { false, true }) for (int side = 0; side < 6; side++) {
                int[] original = vertices(base, side, partial);
                assertEndpoints(original, base, side, partial);
                for (int flip = 0; flip < 4; flip++) {
                    wrapper.setFlip((flip & 1) != 0, (flip & 2) != 0);
                    int[] current = vertices(wrapper, side, partial);
                    for (int vertex = 0; vertex < 4; vertex++) {
                        int at = vertex * 8;
                        for (int axis = 0; axis < 3; axis++) SimpleAssert.eq(
                            original[at + axis],
                            current[at + axis],
                            "native UV wrappers cannot move shape vertices");
                        double u = Float.intBitsToFloat(original[at + 3]);
                        double v = Float.intBitsToFloat(original[at + 4]);
                        if ((flip & 1) != 0) u = base.getMinU() + base.getMaxU() - u;
                        if ((flip & 2) != 0) v = base.getMinV() + base.getMaxV() - v;
                        close(u, Float.intBitsToFloat(current[at + 3]), "native U flip side=" + side);
                        close(v, Float.intBitsToFloat(current[at + 4]), "native V flip side=" + side);
                    }
                }
                wrapper.setFlip(false, false);
                var replacement = sprite(47);
                wrapper.setOriginal(replacement);
                SimpleAssert.that(
                    Arrays.equals(vertices(replacement, side, partial), vertices(wrapper, side, partial)),
                    "native rebuild consumes replacement endpoint immediately");
                wrapper.setOriginal(base);
                var nested = new FlippableIcon(new FlippableIcon(base));
                SimpleAssert.that(
                    Arrays.equals(original, vertices(nested, side, partial)),
                    "native RenderBlocks preserves nested wrappers without a secondary Face engine");
            }
            base.setFramesTextureData(Arrays.asList(new int[1][], new int[1][]));
            SimpleAssert.eq(
                32,
                vertices(base, 2, false).length,
                "animated atlas sprite retains complete native shape submission");
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError("native RenderBlocks UV numerics", failure);
        }
    }

    private static TextureAtlasSprite sprite(int x) throws ReflectiveOperationException {
        Constructor<TextureAtlasSprite> constructor = TextureAtlasSprite.class.getDeclaredConstructor(String.class);
        constructor.setAccessible(true);
        var icon = constructor.newInstance("fixture:native-uv");
        icon.setIconWidth(17);
        icon.setIconHeight(11);
        icon.initSprite(128, 64, x, -13, false);
        return icon;
    }

    private static int[] vertices(IIcon icon, int side, boolean partial) throws ReflectiveOperationException {
        var tess = Tessellator.instance;
        Field drawing = field("isDrawing", "field_78415_z");
        SimpleAssert.that(!drawing.getBoolean(tess), "native UV fixture does not interrupt another tessellation");
        var renderer = new RenderBlocks();
        // Face emission consumes these public bounds directly; setRenderBounds also queries absent client settings.
        renderer.renderMinX = partial ? .125 : 0;
        renderer.renderMaxX = partial ? .875 : 1;
        renderer.renderMinY = partial ? .25 : 0;
        renderer.renderMaxY = partial ? .75 : 1;
        renderer.renderMinZ = partial ? .375 : 0;
        renderer.renderMaxZ = partial ? .625 : 1;
        try {
            tess.startDrawingQuads();
            switch (side) {
                case 0 -> renderer.renderFaceYNeg(Blocks.stone, 0, 0, 0, icon);
                case 1 -> renderer.renderFaceYPos(Blocks.stone, 0, 0, 0, icon);
                case 2 -> renderer.renderFaceZNeg(Blocks.stone, 0, 0, 0, icon);
                case 3 -> renderer.renderFaceZPos(Blocks.stone, 0, 0, 0, icon);
                case 4 -> renderer.renderFaceXNeg(Blocks.stone, 0, 0, 0, icon);
                case 5 -> renderer.renderFaceXPos(Blocks.stone, 0, 0, 0, icon);
                default -> throw new AssertionError("invalid face");
            }
            int used = field("rawBufferIndex", "field_147569_p").getInt(tess);
            SimpleAssert.eq(32, used, "actual native face emits one complete four-vertex primitive");
            return Arrays.copyOf((int[]) field("rawBuffer", "field_78405_h").get(tess), used);
        } finally {
            drawing.setBoolean(tess, false);
            var reset = Tessellator.class.getDeclaredMethod("reset");
            reset.setAccessible(true);
            reset.invoke(tess);
        }
    }

    private static void assertEndpoints(int[] raw, IIcon icon, int side, boolean partial) {
        double lowU = partial ? side < 4 ? .125 : .375 : 0;
        double highU = partial ? side < 4 ? .875 : .625 : 1;
        double lowV = partial ? side < 2 ? .375 : .25 : 0;
        double highV = partial ? side < 2 ? .625 : .75 : 1;
        double[] expectedU = { icon.getInterpolatedU(lowU * 16), icon.getInterpolatedU(highU * 16) };
        double[] expectedV = { icon.getInterpolatedV(lowV * 16), icon.getInterpolatedV(highV * 16) };
        for (int vertex = 0; vertex < 4; vertex++) {
            double u = Float.intBitsToFloat(raw[vertex * 8 + 3]), v = Float.intBitsToFloat(raw[vertex * 8 + 4]);
            SimpleAssert
                .that(near(u, expectedU[0]) || near(u, expectedU[1]), "native partial face retains atlas U endpoints");
            SimpleAssert
                .that(near(v, expectedV[0]) || near(v, expectedV[1]), "native partial face retains atlas V endpoints");
        }
    }

    private static boolean near(double expected, double actual) {
        return Math.abs(expected - actual) < 0.000002;
    }

    private static void close(double expected, double actual, String message) {
        SimpleAssert.that(near(expected, actual), message + " expected=" + expected + " actual=" + actual);
    }

    private static Field field(String... names) {
        return cpw.mods.fml.relauncher.ReflectionHelper.findField(Tessellator.class, names);
    }
}
