// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.client.hologram;

import java.awt.image.BufferedImage;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.file.Path;

import javax.imageio.ImageIO;

import net.minecraft.nbt.NBTTagCompound;

import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;

import com.miaokatze.miaokatzecore.client.miaovisonlite.MiaoVisonLiteRenderScope;
import com.miaokatze.miaokatzecore.client.miaovisonlite.MiaoVisonLiteTarget;

import cpw.mods.fml.relauncher.ReflectionHelper;

/** Opt-in raster control compares the actual resident editor mesh against independently supplied raw source data. */
public final class HologramSourcePreviewReference {

    private static final FloatBuffer model = BufferUtils.createFloatBuffer(16);
    private static final FloatBuffer projection = BufferUtils.createFloatBuffer(16);
    private static final IntBuffer viewport = BufferUtils.createIntBuffer(16);
    private static final IntBuffer scissor = BufferUtils.createIntBuffer(16);
    private static double depthScale;
    private static boolean captured;

    private HologramSourcePreviewReference() {}

    static void captureCamera(double scale) {
        if (!Boolean.getBoolean("gtmb.hologram.extendedCompatibilitySmoke")) return;
        GL11.glGetFloat(GL11.GL_MODELVIEW_MATRIX, model);
        GL11.glGetFloat(GL11.GL_PROJECTION_MATRIX, projection);
        GL11.glGetInteger(GL11.GL_VIEWPORT, viewport);
        GL11.glGetInteger(GL11.GL_SCISSOR_BOX, scissor);
        depthScale = scale;
        captured = true;
    }

    public static NBTTagCompound renderReference(NBTTagCompound sourceSnapshot, NBTTagCompound previewSnapshot,
        boolean current, Path image) throws ReflectiveOperationException, java.io.IOException {
        require(
            captured && Boolean.getBoolean("gtmb.hologram.extendedCompatibilitySmoke"),
            "Source comparison requires the captured actual editor camera");
        HologramState preview = (HologramState) read("previewState");
        require(
            preview != null && preview.data.equals(previewSnapshot),
            "Source comparison belongs to another snapshot");
        int view = ((Number) read("visibleView")).intValue(), mode = ((Number) read("visibleMode")).intValue();
        require((view == 1 || mode == 2) == current, "Source comparison belongs to another displayed view");
        HologramNativeMesh actual = (HologramNativeMesh) read("nativeMesh");
        require(
            actual != null && actual.complete()
                && actual.failures()
                    .isEmpty(),
            "Actual resident native mesh incomplete");
        HologramEditorCameraFrame camera = (HologramEditorCameraFrame) read("projectedFrame");
        require(camera != null, "Actual native camera unavailable");
        HologramState source = new HologramState(sourceSnapshot);
        long before = actual.compilations();
        int width = viewport.get(2), height = viewport.get(3);
        ByteBuffer referencePixels = BufferUtils
            .createByteBuffer(Math.multiplyExact(Math.multiplyExact(width, height), 4));
        ByteBuffer actualPixels = BufferUtils.createByteBuffer(referencePixels.capacity());
        MiaoVisonLiteRenderScope.StateWitness witness = new MiaoVisonLiteRenderScope.StateWitness();
        NBTTagCompound receipt = new NBTTagCompound();
        try (MiaoVisonLiteRenderScope scope = MiaoVisonLiteRenderScope.enter();
            MiaoVisonLiteTarget target = new MiaoVisonLiteTarget(width, height);
            HologramNativeMesh reference = new HologramNativeMesh(
                new HologramRenderGeometry(source),
                current,
                actual.visibility(),
                false)) {
            target.bind(true);
            require(target.complete(), "Source reference FBO incomplete");
            for (int slice = 0; slice < 128 && !reference.complete(); slice++)
                reference.advance(System.nanoTime() + 3_000_000L, 256);
            require(
                reference.complete() && reference.failures()
                    .isEmpty(),
                "Raw source native mesh failed: " + reference.failures());
            render(actual, preview, camera);
            target.readRgba(scope, actualPixels);
            render(reference, preview, camera);
            target.readRgba(scope, referencePixels);
            int colored = 0, differing = 0;
            for (int at = 0; at < actualPixels.capacity(); at += 4) {
                boolean occupied = false, different = false;
                for (int channel = 0; channel < 4; channel++) {
                    int a = actualPixels.get(at + channel) & 255, b = referencePixels.get(at + channel) & 255;
                    if (channel < 3 && (a > 2 || b > 2)) occupied = true;
                    if (Math.abs(a - b) > 2) different = true;
                }
                if (occupied) colored++;
                if (different) differing++;
            }
            require(colored > 0, "Both native raster controls are empty");
            require(differing == 0, "Actual resident native raster differs from raw source: " + differing + " pixels");
            if (image != null) save(referencePixels, width, height, image);
            receipt.setString("proof", "resident-native-raster-vs-raw-source");
            receipt.setInteger("coloredPixels", colored);
            receipt.setInteger("differingPixels", differing);
            receipt.setInteger("sourceCells", source.cells.size());
            receipt.setBoolean("actualResidentMesh", true);
            receipt.setBoolean("rawSourceTilesDetached", true);
        }
        require(actual.compilations() == before, "Source comparison rebuilt actual opaque geometry");
        require(witness.matches(), "Source comparison changed caller GL state");
        receipt.setBoolean("actualOpaqueGeometryUnchanged", true);
        receipt.setBoolean("stateRestored", true);
        return receipt;
    }

    private static void render(HologramNativeMesh mesh, HologramState state, HologramEditorCameraFrame camera)
        throws ReflectiveOperationException {
        GL11.glViewport(viewport.get(0), viewport.get(1), viewport.get(2), viewport.get(3));
        GL11.glDisable(GL11.GL_SCISSOR_TEST);
        GL11.glDepthMask(true);
        GL11.glColorMask(true, true, true, true);
        GL11.glClearDepth(1);
        GL11.glClearColor(0, 0, 0, 0);
        GL11.glClear(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT);
        GL11.glEnable(GL11.GL_SCISSOR_TEST);
        GL11.glScissor(scissor.get(0), scissor.get(1), scissor.get(2), scissor.get(3));
        GL11.glEnable(GL11.GL_DEPTH_TEST);
        GL11.glDepthFunc(GL11.GL_LEQUAL);
        GL11.glDisable(GL11.GL_LIGHTING);
        GL11.glDisable(GL11.GL_FOG);
        GL11.glDisable(GL11.GL_STENCIL_TEST);
        GL11.glDisable(GL11.GL_CULL_FACE);
        GL11.glEnable(GL11.GL_ALPHA_TEST);
        GL11.glAlphaFunc(GL11.GL_GREATER, .01f);
        GL11.glEnable(GL11.GL_BLEND);
        GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
        GL11.glMatrixMode(GL11.GL_PROJECTION);
        GL11.glLoadMatrix(projection);
        GL11.glMatrixMode(GL11.GL_MODELVIEW);
        GL11.glLoadMatrix(model);
        Method matrix = MiaoVisonLiteRenderer.class.getDeclaredMethod(
            "nativeCameraMatrix",
            HologramState.class,
            HologramEditorCameraFrame.class,
            double.class,
            double.class);
        matrix.setAccessible(true);
        matrix.invoke(
            HologramRenderer.editor(),
            state,
            camera,
            camera.coordinates.screenX(0),
            camera.coordinates.screenY(0));
        double extent = 128 / depthScale;
        double x = state.data.getInteger("x") + camera.pose.anchorX() - camera.basis.forwardX() * extent * 4;
        double y = state.data.getInteger("y") + camera.pose.anchorY() - camera.basis.forwardY() * extent * 4;
        double z = state.data.getInteger("z") + camera.pose.anchorZ() - camera.basis.forwardZ() * extent * 4;
        mesh.draw(0, x, y, z);
        mesh.drawDynamic(0, 0);
        GL11.glDepthMask(false);
        mesh.draw(1, x, y, z);
        mesh.drawDynamic(1, 0);
    }

    private static void save(ByteBuffer pixels, int width, int height, Path path) throws java.io.IOException {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < height; y++) for (int x = 0; x < width; x++) {
            int at = (y * width + x) * 4;
            image.setRGB(
                x,
                height - 1 - y,
                (pixels.get(at + 3) & 255) << 24 | (pixels.get(at) & 255) << 16
                    | (pixels.get(at + 1) & 255) << 8
                    | pixels.get(at + 2) & 255);
        }
        if (!ImageIO.write(image, "png", path.toFile())) throw new java.io.IOException("PNG writer unavailable");
    }

    private static Object read(String name) throws IllegalAccessException {
        Field field = ReflectionHelper.findField(MiaoVisonLiteRenderer.class, name);
        return field.get(HologramRenderer.editor());
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }
}
