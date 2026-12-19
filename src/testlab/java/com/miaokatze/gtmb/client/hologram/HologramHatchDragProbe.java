// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.hologram.TestLabCommonOps.require;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import javax.imageio.ImageIO;

import net.minecraft.item.ItemStack;
import net.minecraftforge.common.util.ForgeDirection;

import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;

import com.gtnewhorizon.structurelib.alignment.enumerable.ExtendedFacing;
import com.miaokatze.gtmb.hologram.HologramCarriedController;
import com.miaokatze.gtmb.hologram.HologramControllerTarget;
import com.miaokatze.gtmb.hologram.HologramLocalControllerCapture;
import com.miaokatze.miaokatzecore.client.miaovisonlite.MiaoVisonLiteRenderScope;
import com.miaokatze.miaokatzecore.client.miaovisonlite.MiaoVisonLiteTarget;

import gregtech.api.enums.ItemList;

/** Native EBF preview, screen-space picking, the real drag overlay and a second native construction simulation. */
final class HologramHatchDragProbe {

    private static final double YAW = Math.PI / 4, PITCH = Math.atan(1 / Math.sqrt(2));
    private static final int SIZE = 512;

    private HologramHatchDragProbe() {}

    static void verify(Path out) throws Exception {
        ItemStack ebf = ItemList.Machine_Multi_BlastFurnace.get(1);
        var settings = HologramLocalControllerCapture.toolSettings(null);
        try (var capture = HologramCarriedController.openLocal(ebf, null, settings, ExtendedFacing.DEFAULT);
            var scope = MiaoVisonLiteRenderScope.enter();
            var target = new MiaoVisonLiteTarget(SIZE, SIZE);
            var renderer = new MiaoVisonLiteRenderer(
                new HologramPreviewAssets(),
                MiaoVisonLiteRenderer.View.INTERACTIVE)) {
            var state = prepare(capture);
            var draft = new HologramHatchPlacementDraft(state);
            renderer.hatchPlacement = draft;
            renderer.hatchCompatibility = new java.util.BitSet();
            HologramHatchPlacementDraft.Acceptance proof = new HologramHatchPlacementDraft.Acceptance() {

                public boolean accepts(HologramState.Cell cell, ItemStack stack) throws IOException {
                    return capture.acceptsHatchChoice(cell.index, cell.dx, cell.dy, cell.dz, stack);
                }

                public int[] facings(HologramState.Cell cell, ItemStack stack) throws IOException {
                    return capture.hatchPlacementFacings(cell.dx, cell.dy, cell.dz, stack);
                }
            };
            target.bind(true);
            require(target.complete(), "Hatch preview framebuffer incomplete");
            scope.useProgram(0);
            scope.cleanTextureUnits();
            GL11.glEnable(GL11.GL_SCISSOR_TEST);
            GL11.glScissor(0, 0, SIZE, SIZE);
            GL11.glColorMask(true, true, true, true);
            GL11.glDisable(GL11.GL_FOG);
            GL11.glDisable(GL11.GL_LIGHTING);
            GL11.glMatrixMode(GL11.GL_PROJECTION);
            GL11.glLoadIdentity();
            GL11.glOrtho(0, SIZE, SIZE, 0, -1000, 1000);
            GL11.glMatrixMode(GL11.GL_MODELVIEW);
            GL11.glLoadIdentity();
            Path images = Files.createDirectories(out.resolve("screenshots"));
            for (var type : new ItemList[] { ItemList.Hatch_Energy_LV, ItemList.Hatch_Input_LV,
                ItemList.Hatch_Maintenance, ItemList.Hatch_Output_Bus_LV, ItemList.Hatch_Input_Bus_LV }) {
                var model = type.get(1);
                renderer.hatchCompatibility = draft.compatible(model, capture.hatchPlacementCandidates(model));
                int accepted = 0, directed = 0;
                for (var cell : state.cells) {
                    if (!draft.casings()
                        .get(cell.index) || !proof.accepts(cell, model)) continue;
                    accepted++;
                    int[] legal = proof.facings(cell, model);
                    if (legal.length == 0) continue;
                    directed++;
                    // Isolate the working layer, as in the editor, before projecting a base hidden by upper coils.
                    render(renderer, state, cell.dy);
                    double[] center = renderer.project(cell.dx, cell.dy, cell.dz);
                    int x = (int) Math.round(center[0]), y = (int) Math.round(center[1]);
                    if (renderer.pick(x, y) != cell.index) continue;
                    var drag = new HologramHatchDrag(cell.index, x, y, YAW, PITCH, legal);
                    ForgeDirection direction = ForgeDirection.getOrientation(legal[legal.length - 1]);
                    double[] end = renderer
                        .project(cell.dx + direction.offsetX, cell.dy + direction.offsetY, cell.dz + direction.offsetZ);
                    int facing = drag.update((int) Math.round(end[0]), (int) Math.round(end[1]));
                    require(
                        facing == direction.ordinal(),
                        "Pointer drag on a native face selected a different direction");
                    drag.draw();
                    save(images.resolve("hatch-drag.png"), target, scope);
                    draft.pick(drag.index, model, facing, proof);
                    draft.pick(drag.index, model, proof);
                    require(
                        draft.preview().cells.get(cell.index).targetFacing == facing,
                        "Click lost the staged direction");
                    HologramLocalControllerEdits
                        .mergeNativeChoices(settings, draft.checkedChoices(state, proof), false);
                    try (
                        var replay = HologramCarriedController.openLocal(ebf, null, settings, ExtendedFacing.DEFAULT)) {
                        var placed = prepare(replay);
                        var result = placed.cells.stream()
                            .filter(c -> c.dx == cell.dx && c.dy == cell.dy && c.dz == cell.dz)
                            .findFirst()
                            .orElseThrow(() -> new AssertionError("EBF replay lost the chosen slot"));
                        require(
                            model.isItemEqual(result.targetStack) && result.targetFacing == facing,
                            "EBF replay lost the chosen hatch or direction");
                        renderer.hatchPlacement = null;
                        render(renderer, placed, cell.dy);
                        save(images.resolve("hatch-applied.png"), target, scope);
                        System.out.println(
                            "GTMB_HATCH_DRAG slot=" + cell.index
                                + " model="
                                + type
                                + " facing="
                                + direction
                                + " replay=ok");
                    }
                    return;
                }
                System.out.println(
                    "GTMB_HATCH_SCAN " + type
                        + " casings="
                        + draft.casings()
                            .cardinality()
                        + " highlight="
                        + renderer.hatchCompatibility.cardinality()
                        + " accepted="
                        + accepted
                        + " directed="
                        + directed);
            }
            throw new AssertionError("No visible EBF hatch slot with native facing evidence");
        }
    }

    private static HologramState prepare(HologramLocalControllerCapture capture) throws Exception {
        var viewport = HologramCompactViewport.collect(capture);
        HologramControllerTarget.Projection projection = null;
        for (int i = 0; i < 1000 && projection == null; i++) projection = capture.stepTarget(512, 10_000_000L);
        require(projection != null, "EBF native capture stalled");
        var prepare = new HologramState.Preparation(projection, viewport);
        require(prepare.step(Integer.MAX_VALUE, 5_000_000_000L), "EBF preparation stalled");
        return prepare.result();
    }

    private static void render(MiaoVisonLiteRenderer renderer, HologramState state, int layer) {
        for (int i = 0; i < 64; i++) {
            GL11.glClearColor(.055f, .09f, .12f, 1);
            GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
            renderer.preview(state, 0, 0, SIZE, SIZE, YAW, PITCH, 1, 0, 0, 0, layer, 0, -1, -1, -1, -1, false);
            if (renderer.previewMeshReady(state)) break;
        }
        require(renderer.previewMeshReady(state), renderer.captureFailure(state));
    }

    private static void save(Path path, MiaoVisonLiteTarget target, MiaoVisonLiteRenderScope scope) throws IOException {
        var pixels = BufferUtils.createByteBuffer(SIZE * SIZE * 4);
        target.readRgba(scope, pixels);
        var image = new BufferedImage(SIZE, SIZE, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < SIZE; y++) for (int x = 0; x < SIZE; x++) {
            int n = (y * SIZE + x) * 4;
            image.setRGB(
                x,
                SIZE - y - 1,
                (pixels.get(n) & 255) << 16 | (pixels.get(n + 1) & 255) << 8 | (pixels.get(n + 2) & 255));
        }
        ImageIO.write(image, "png", path.toFile());
    }
}
