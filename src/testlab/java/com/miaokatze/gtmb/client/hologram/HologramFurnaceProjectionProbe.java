// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.hologram.TestLabCommonOps.require;

import java.nio.file.Files;
import java.util.UUID;

import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;

import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;

import com.gtnewhorizon.structurelib.alignment.enumerable.ExtendedFacing;
import com.miaokatze.gtmb.hologram.HologramCarriedController;
import com.miaokatze.gtmb.hologram.HologramControllerTarget;
import com.miaokatze.gtmb.hologram.HologramLocalBlueprintInputs;
import com.miaokatze.gtmb.hologram.TestLabCommonOps;
import com.miaokatze.gtmb.hologram.gtnb.NativeBlueprintPairStore;
import com.miaokatze.gtmb.hologram.gtnb.NativeBlueprintPng;
import com.miaokatze.miaokatzecore.client.miaovisonlite.MiaoVisonLiteRenderScope;
import com.miaokatze.miaokatzecore.client.miaovisonlite.MiaoVisonLiteTarget;

import cpw.mods.fml.client.registry.ISimpleBlockRenderingHandler;
import gregtech.api.GregTechAPI;

/** Real carried SMF declaration, temporary native pair and the world renderer's actual cell filter. */
public final class HologramFurnaceProjectionProbe {

    private HologramFurnaceProjectionProbe() {}

    public static void verify() throws Exception {
        Class<?> revisions = Class.forName("com.miaokatze.gtsr.common.api.enums.ControllerRevision");
        Object furnace = revisions.getField("SIEMENS_MARTIN_FURNACE")
            .get(null);
        int meta = (int) revisions.getMethod("newId")
            .invoke(furnace);
        ItemStack stack = new ItemStack(GregTechAPI.sBlockMachines, 1, meta);
        HologramState target;
        try (var capture = HologramCarriedController.openLocal(stack, null, null, ExtendedFacing.DEFAULT)) {
            var viewport = HologramCompactViewport.collect(capture);
            HologramControllerTarget.Projection projection = null;
            for (int i = 0; i < 1000 && projection == null; i++) projection = capture.stepTarget(512, 10_000_000L);
            require(projection != null, "SMF native capture stalled");
            var prepare = new HologramState.Preparation(projection, viewport);
            require(prepare.step(Integer.MAX_VALUE, 5_000_000_000L), "SMF preparation stalled");
            target = prepare.result();
        }
        var encoded = HologramLocalBlueprintInputs.encodeCarriedController(
            target.data,
            target.cells.size(),
            i -> target.cells.get(i)
                .tag(),
            stack,
            () -> true);
        String id = "local_" + UUID.randomUUID();
        var dir = Files.createTempDirectory("gtmb-smf-");
        try {
            var pair = NativeBlueprintPairStore
                .writeTemporary(dir, id, encoded.bytes, NativeBlueprintPng.blankPreview());
            try (var definition = NativeBlueprintPairStore
                .openExact(pair.source, pair.png, pair.physicalHash, pair.pngHash)) {
                var state = HologramLocalPlacement
                    .displayForPlacement(HologramLibraryClient.nativeDisplayModel(definition, id, pair, () -> true), 0);
                require(state.cells.size() == 1640, "Unexpected SMF geometry: " + state.cells.size());
                verifyMesh(state, false);
                var fault = new ControllerFault();
                HologramNativeRenderRegistry.register(fault);
                try {
                    verifyMesh(state, true);
                } finally {
                    HologramNativeRenderRegistry.unregister(fault);
                }
            }
        } finally {
            Files.deleteIfExists(dir.resolve(id + ".gtnb"));
            Files.deleteIfExists(dir.resolve(id + ".png"));
            Files.deleteIfExists(dir);
        }
    }

    private static void verifyMesh(HologramState state, boolean fault) throws Exception {
        var assets = new HologramPreviewAssets();
        try (var ignored = assets.enter();
            var scope = MiaoVisonLiteRenderScope.enter();
            var target = new MiaoVisonLiteTarget(256, 256);
            var world = new HologramWorldMesh()) {
            target.bind(true);
            world.prepare(
                state,
                Minecraft.getMinecraft().theWorld,
                Integer.MAX_VALUE,
                new MiaoVisonLiteRenderer.WorldTransform(0, 0, 0, null, new int[3]));
            var mesh = (HologramNativeMesh) TestLabCommonOps.get(world, "mesh");
            // (0,-1,0) leaves a 13-cell tail, followed by the controller's 243-cell batch in (0,0,0).
            mesh.prioritize(12, -1, 8);
            for (int i = 0; i < 32 && !mesh.complete(); i++) mesh.advance(Long.MAX_VALUE, 256);
            require(mesh.complete() && target.complete(), "SMF mesh or render target unavailable");
            // The original missing band includes the casing next to the controller and two cells above it.
            // Crop to the front face so that an intact back wall cannot satisfy the raster check.
            GL11.glDisable(GL11.GL_SCISSOR_TEST);
            GL11.glColorMask(true, true, true, true);
            GL11.glClearColor(0, 0, 0, 0);
            GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
            GL11.glMatrixMode(GL11.GL_PROJECTION);
            GL11.glLoadIdentity();
            GL11.glOrtho(0, 4, 0, 4, -.5, .5);
            GL11.glMatrixMode(GL11.GL_MODELVIEW);
            GL11.glLoadIdentity();
            GL11.glDisable(GL11.GL_LIGHTING);
            GL11.glDisable(GL11.GL_FOG);
            GL11.glDisable(GL11.GL_STENCIL_TEST);
            GL11.glDisable(GL11.GL_DEPTH_TEST);
            GL11.glDisable(GL11.GL_CULL_FACE);
            GL11.glDisable(GL11.GL_BLEND);
            int lists = 0;
            for (int pass = 0; pass < 2; pass++) {
                lists += mesh.draw(pass, 0, 0, 0);
                mesh.drawDynamic(pass, 0);
            }
            System.out.println(
                "GTMB_SMF_MESH fault=" + fault
                    + " cells="
                    + mesh.compiledVisibleCells()
                    + " lists="
                    + lists
                    + " problems="
                    + world.problemCells()
                    + " failures="
                    + mesh.failures());
            require(
                lists > 0 && mesh.compiledVisibleCells() == 1640 && world.problemCells() == 0,
                "SMF world projection incomplete");
            require(
                fault ? mesh.failures()
                    .size() == 1 && mesh.failure(0, 0, 0)
                        .contains("SMF fault")
                    : mesh.failures()
                        .isEmpty(),
                "Unexpected SMF render failures: " + mesh.failures());
            var pixels = BufferUtils.createByteBuffer(256 * 256 * 4);
            target.readRgba(scope, pixels);
            require(visible(pixels, 1, 0) && visible(pixels, 0, 3), "Lost SMF neighbors in controller batch");
            require(visible(pixels, 0, 0) != fault, "SMF controller raster mismatch");
        } finally {
            assets.clear();
        }
    }

    private static boolean visible(java.nio.ByteBuffer pixels, int x, int y) {
        int count = 0;
        for (int u = 8; u < 56; u++) for (int v = 8; v < 56; v++) {
            int offset = ((64 * y + v) * 256 + 64 * x + u) * 4;
            if (pixels.get(offset + 3) != 0) count++;
        }
        return count > 100;
    }

    private static final class ControllerFault implements HologramNativeRenderRegistry.Adapter {

        @Override
        public boolean supports(Block block) {
            return block == GregTechAPI.sBlockMachines;
        }

        @Override
        public HologramNativeRenderRegistry.RenderScope renderScope(Block block, TileEntity tile,
            ISimpleBlockRenderingHandler renderer) {
            if (tile.xCoord == 0 && tile.yCoord == 0 && tile.zCoord == 0) throw new IllegalStateException("SMF fault");
            return null;
        }
    }
}
