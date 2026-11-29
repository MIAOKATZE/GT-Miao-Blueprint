// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import java.lang.reflect.Field;

import net.minecraft.block.Block;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagDouble;
import net.minecraft.nbt.NBTTagList;

import cpw.mods.fml.relauncher.ReflectionHelper;

/** Checks complete native source/model residency and sample locations below cable/workbench/slope models. */
public final class HologramAdjacentPreviewVerification {

    private HologramAdjacentPreviewVerification() {}

    public static NBTTagCompound verify(NBTTagCompound snapshot, boolean current) throws ReflectiveOperationException {
        HologramState rendered = (HologramState) field(MiaoVisonLiteRenderer.class, "previewState")
            .get(HologramRenderer.editor());
        require(
            rendered != null && rendered.data.equals(snapshot),
            "adjacency witness requires this actual editor snapshot");
        int renderedView = field(MiaoVisonLiteRenderer.class, "visibleView").getInt(HologramRenderer.editor());
        int renderedMode = field(MiaoVisonLiteRenderer.class, "visibleMode").getInt(HologramRenderer.editor());
        require(
            (renderedView == 1 || renderedMode == 2) == current,
            "adjacency witness requires the actual displayed target/current view");
        var renderer = HologramRenderer.editor();
        var mesh = (HologramNativeMesh) field(MiaoVisonLiteRenderer.class, "nativeMesh").get(renderer);
        var geometry = (HologramRenderGeometry) field(MiaoVisonLiteRenderer.class, "nativeGeometry").get(renderer);
        var camera = (HologramEditorCameraFrame) field(MiaoVisonLiteRenderer.class, "presentedFrame").get(renderer);
        var presentation = renderer.materialPresentation();
        require(
            mesh != null && geometry != null
                && geometry.state == rendered
                && camera != null
                && mesh.ready()
                && mesh.complete()
                && mesh.failures()
                    .isEmpty()
                && mesh.compiledCells() == geometry.size(),
            "adjacency witness requires the complete actual native model with no hidden native failures");
        require(
            presentation != null && presentation.state() == rendered && presentation.complete(),
            "adjacency witness requires this source's naturally presented material frame");
        NBTTagList rows = new NBTTagList();
        int floors = 0;
        for (HologramState.Cell floor : rendered.cells) {
            Block block = floor.block(current || floor.anchor);
            if (block == null || !block.isOpaqueCube()
                || !block.renderAsNormalBlock()
                || HologramNativeTiles.supported(block)
                || floor.iconOnly) continue;
            HologramState.Cell above = geometry.at(floor.x, floor.y + 1, floor.z);
            if (above == null || !HologramNativeTiles.supported(above.block(current || above.anchor))) continue;
            require(
                geometry.ordinalAt(floor.x, floor.y, floor.z) >= 0
                    && geometry.ordinalAt(floor.x, floor.y + 1, floor.z) >= 0,
                "opaque floor and native neighbor must both belong to the actual native source");
            double[][] top = new double[][] { camera.project(floor.dx - .5, floor.dy + .5, floor.dz - .5),
                camera.project(floor.dx - .5, floor.dy + .5, floor.dz + .5),
                camera.project(floor.dx + .5, floor.dy + .5, floor.dz + .5),
                camera.project(floor.dx + .5, floor.dy + .5, floor.dz - .5) };
            NBTTagCompound row = new NBTTagCompound();
            row.setString("floor", current ? floor.id : floor.wantId);
            row.setString("above", current ? above.id : above.wantId);
            row.setInteger("x", floor.x);
            row.setInteger("y", floor.y);
            row.setInteger("z", floor.z);
            row.setBoolean("nativeSourceMembershipVerified", true);
            // These are expected sample coordinates. Actual surface visibility is verified by the captured image.
            row.setTag("expectedFloorTopProjectedVertices", vectors(top));
            rows.appendTag(row);
            floors++;
        }
        require(floors >= 2, "adjacency fixture must include at least two opaque floors below native models");
        NBTTagCompound receipt = new NBTTagCompound();
        receipt.setBoolean("current", current);
        receipt.setBoolean("nativeModelComplete", mesh.complete());
        receipt.setInteger("nativeCompiledCells", mesh.compiledCells());
        receipt.setInteger("nativeVisibleCells", mesh.compiledVisibleCells());
        receipt.setInteger(
            "nativeFailures",
            mesh.failures()
                .size());
        receipt.setLong("naturalMaterialSerial", presentation.serial());
        receipt.setInteger("nativeAdjacentFloors", floors);
        receipt.setTag("floors", rows);
        return receipt;
    }

    private static NBTTagList vectors(double[][] vectors) {
        NBTTagList result = new NBTTagList();
        for (double[] vector : vectors) {
            NBTTagList point = new NBTTagList();
            for (double value : vector) point.appendTag(new NBTTagDouble(value));
            result.appendTag(point);
        }
        return result;
    }

    private static Field field(Class<?> type, String name) {
        return ReflectionHelper.findField(type, name);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }
}
