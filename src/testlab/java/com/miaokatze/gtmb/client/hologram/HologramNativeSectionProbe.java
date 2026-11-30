// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.client.hologram;

import java.nio.ByteBuffer;

import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.tileentity.TileEntity;
import net.minecraftforge.client.ForgeHooksClient;
import net.minecraftforge.client.MinecraftForgeClient;
import net.minecraftforge.common.util.ForgeDirection;

import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;

import com.miaokatze.miaokatzecore.client.miaovisonlite.MiaoVisonLiteRenderScope;
import com.miaokatze.miaokatzecore.client.miaovisonlite.MiaoVisonLiteTarget;

import gregtech.api.GregTechAPI;
import gregtech.api.covers.CoverRegistry;
import gregtech.api.enums.ItemList;
import gregtech.api.interfaces.tileentity.IGregTechTileEntity;
import gregtech.common.covers.Cover;

/** Opt-in native backend vertical slice. It owns its FBO/tiles and never places or reads machine business NBT. */
final class HologramNativeSectionProbe {

    static final String FLAG = "gtmb.testlab.nativeSectionMesh";
    private static final int WIDTH = 512, HEIGHT = 128;

    private HologramNativeSectionProbe() {}

    static NBTTagCompound verify(HologramState source) throws ReflectiveOperationException {
        require(Boolean.getBoolean(FLAG), "Explicit native section probe flag required");
        NBTTagCompound fixture = fixture(source);
        NBTTagCompound before = (NBTTagCompound) fixture.copy();
        HologramState state = new HologramState(fixture);
        HologramRenderGeometry geometry = new HologramRenderGeometry(state);
        NBTTagCompound report = new NBTTagCompound();
        MiaoVisonLiteRenderScope.StateWitness witness = new MiaoVisonLiteRenderScope.StateWitness();
        int oldPass = MinecraftForgeClient.getRenderPass(), oldWorldPass = ForgeHooksClient.getWorldRenderPass();
        try (MiaoVisonLiteRenderScope scope = MiaoVisonLiteRenderScope.enter();
            MiaoVisonLiteTarget target = new MiaoVisonLiteTarget(WIDTH, HEIGHT);
            HologramNativeMesh mesh = new HologramNativeMesh(geometry, false)) {
            target.bind(true);
            require(target.complete(), "Native probe FBO incomplete");
            for (int slice = 0; slice < 16 && mesh.compiledCells() == 0; slice++)
                mesh.advance(System.nanoTime() + 3_000_000L, 2);
            long prefix = mesh.compilations();
            require(
                mesh.compiledCells() > 0 && mesh.compiledCells() < geometry.size(),
                "First slice requires no full model");
            for (int slice = 0; slice < 32 && !mesh.complete(); slice++)
                mesh.advance(System.nanoTime() + 3_000_000L, 2);
            require(
                mesh.complete() && mesh.failures()
                    .isEmpty(),
                "Native model failures: " + mesh.failures());
            require(
                mesh.compiledVisibleCells() == 6 && mesh.compilations() == 3,
                "Every fixture coordinate has resident native geometry");
            verifyHatch(mesh.access());
            require(draw(mesh, 0) > 0, "Native glass must retain a translucent render pass");
            report.setBoolean("translucentListPresent", true);
            ByteBuffer pixels = BufferUtils.createByteBuffer(WIDTH * HEIGHT * 4);
            target.readRgba(scope, pixels);
            for (int cell = 0; cell < 6; cell++) {
                int count = pixels(pixels, cell * 2, 64, 65);
                require(count > 8, "Native fixture cell has no rasterized geometry: " + cell);
                report.setInteger("pixels" + cell, count);
            }
            require(
                pixels(pixels, 6, 64.05, 64.45) > 8 && pixels(pixels, 6, 64.56, 64.95) == 0,
                "Native lower slab must retain its half-height raster footprint");
            long compiled = mesh.compilations();
            draw(mesh, 1);
            mesh.advance(System.nanoTime() + 3_000_000L, 64);
            draw(mesh, 2);
            require(mesh.compilations() == compiled, "Camera changes recompiled opaque native geometry");
            report.setLong("prefixCompilations", prefix);
            report.setLong("completeCompilations", compiled);
            report.setInteger("nativeCells", mesh.compiledNativeCells());
            report.setInteger("gtCells", mesh.compiledGTCells());
            report.setBoolean("cameraOpaqueCompileUnchanged", true);
        }
        require(witness.matches(), "Native section probe changed caller GL state");
        require(
            oldPass == MinecraftForgeClient.getRenderPass() && oldWorldPass == ForgeHooksClient.getWorldRenderPass(),
            "Native section probe changed caller Forge pass");
        require(before.equals(fixture), "Native section hydration mutated the frozen input");
        report.setBoolean("stateRestored", true);
        report.setBoolean("inputUnchanged", true);
        report.setBoolean("passed", true);
        return report;
    }

    private static NBTTagCompound fixture(HologramState source) throws ReflectiveOperationException {
        HologramRenderGeometry input = new HologramRenderGeometry(source);
        HologramState.Cell controller = input
            .at(source.data.getInteger("x"), source.data.getInteger("y"), source.data.getInteger("z"));
        require(
            controller != null && (controller.actualStack != null || controller.targetStack != null),
            "Native controller descriptor required");
        NBTTagCompound scene = new NBTTagCompound();
        scene.setString("session", "native-section-vertical-slice");
        scene.setBoolean("virtual", true);
        scene.setInteger("y", 64);
        NBTTagList rows = new NBTTagList();
        ItemStack controllerStack = controller.actualStack == null ? controller.targetStack : controller.actualStack;
        rows.appendTag(row(GregTechAPI.sBlockMachines, 0, controllerStack, 0));
        NBTTagCompound controllerDisplay = (NBTTagCompound) controller.display(controller.actualStack != null)
            .copy();
        controllerDisplay.removeTag("nativeTile");
        controllerDisplay.setInteger("facing", 3);
        rows.getCompoundTagAt(0)
            .setTag("targetDisplay", controllerDisplay);
        rows.getCompoundTagAt(0)
            .setInteger("targetFacing", 3);
        NBTTagCompound hatch = row(GregTechAPI.sBlockMachines, 0, ItemList.Hatch_Input_LV.get(1), 2);
        NBTTagCompound display = new NBTTagCompound();
        display.setInteger("facing", 3);
        display.setInteger("color", 5);
        display.setInteger("texturePage", 0);
        display.setInteger("textureIndex", 11);
        Cover cover = CoverRegistry.buildCover(ItemList.Cover_Screen.get(1), ForgeDirection.EAST, null);
        require(cover != null && cover.isValid(), "Native cover fixture unavailable");
        NBTTagCompound coverTag = new NBTTagCompound();
        CoverRegistry.writeCoverToNbt(cover, coverTag);
        coverTag.setByte("s", (byte) ForgeDirection.EAST.ordinal());
        NBTTagList covers = new NBTTagList();
        covers.appendTag(coverTag);
        display.setTag("gt.covers", covers);
        hatch.setTag("targetDisplay", display);
        hatch.setInteger("targetFacing", 3);
        rows.appendTag(hatch);
        rows.appendTag(row(Blocks.stained_glass, 0, new ItemStack(Blocks.stained_glass), 4));
        rows.appendTag(row(Blocks.stone_slab, 0, new ItemStack(Blocks.stone_slab), 6));
        NBTTagCompound ae = (NBTTagCompound) HologramAeNativePreviewSmoke.fixture(false)
            .getTagList("cells", 10)
            .getCompoundTagAt(0)
            .copy();
        position(ae, 8);
        rows.appendTag(ae);
        rows.appendTag(row(Blocks.stone, 0, new ItemStack(Blocks.stone), 10));
        scene.setTag("cells", rows);
        return scene;
    }

    private static NBTTagCompound row(Block block, int metadata, ItemStack stack, int x) {
        NBTTagCompound row = new NBTTagCompound();
        row.setString("id", Block.blockRegistry.getNameForObject(block));
        row.setString("wantId", Block.blockRegistry.getNameForObject(block));
        row.setInteger("meta", metadata);
        row.setInteger("wantMeta", metadata);
        row.setString("status", "pending");
        row.setTag("actualStack", stack.writeToNBT(new NBTTagCompound()));
        row.setTag("targetStack", stack.writeToNBT(new NBTTagCompound()));
        position(row, x);
        return row;
    }

    private static void position(NBTTagCompound row, int x) {
        row.setInteger("x", x);
        row.setInteger("y", 64);
        row.setInteger("z", 0);
        row.setInteger("dx", x);
        row.setInteger("dy", 0);
        row.setInteger("dz", 0);
    }

    private static void verifyHatch(HologramBlockAccess access) {
        TileEntity tile = access.getTileEntity(2, 64, 0);
        require(tile instanceof IGregTechTileEntity, "Native hatch base tile absent");
        IGregTechTileEntity gt = (IGregTechTileEntity) tile;
        require(
            tile.getWorldObj() != Minecraft.getMinecraft().theWorld && gt.getTimer() == 0,
            "Preview machine must remain isolated and unticked");
        require(
            gt.getFrontFacing() == ForgeDirection.SOUTH && gt.getColorization() == 5,
            "Native machine facing/color differs from descriptor");
        require(
            gt.getCoverAtSide(ForgeDirection.EAST)
                .isValid(),
            "Native cover reader lost the captured cover");
        NBTTagCompound saved = new NBTTagCompound();
        tile.writeToNBT(saved);
        require(
            saved.getInteger("texturePage") == 0 && saved.getInteger("textureIndex") == 11,
            "Native hatch casing skin differs from descriptor");
    }

    private static int draw(HologramNativeMesh mesh, int camera) {
        GL11.glDisable(GL11.GL_SCISSOR_TEST);
        GL11.glViewport(0, 0, WIDTH, HEIGHT);
        GL11.glClearColor(0, 0, 0, 0);
        GL11.glClearDepth(1);
        GL11.glDepthMask(true);
        GL11.glClear(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT);
        GL11.glMatrixMode(GL11.GL_PROJECTION);
        GL11.glLoadIdentity();
        GL11.glOrtho(-1, 12, 63, 66, -32, 32);
        GL11.glMatrixMode(GL11.GL_MODELVIEW);
        GL11.glLoadIdentity();
        if (camera != 0) {
            GL11.glTranslated(5.5, 64.5, .5);
            GL11.glRotatef(camera * 25, 0, 1, 0);
            GL11.glTranslated(-5.5, -64.5, -.5);
        }
        GL11.glDisable(GL11.GL_LIGHTING);
        GL11.glDisable(GL11.GL_FOG);
        GL11.glDisable(GL11.GL_STENCIL_TEST);
        GL11.glColorMask(true, true, true, true);
        GL11.glDisable(GL11.GL_CULL_FACE);
        GL11.glEnable(GL11.GL_DEPTH_TEST);
        GL11.glDepthFunc(GL11.GL_LEQUAL);
        GL11.glEnable(GL11.GL_BLEND);
        GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
        GL11.glEnable(GL11.GL_ALPHA_TEST);
        GL11.glAlphaFunc(GL11.GL_GREATER, .01f);
        mesh.draw(0, 5.5 + camera, 64.5, 12);
        mesh.drawDynamic(0, 0);
        GL11.glDepthMask(false);
        int alpha = mesh.draw(1, 5.5 + camera, 64.5, 12);
        mesh.drawDynamic(1, 0);
        return alpha;
    }

    private static int pixels(ByteBuffer pixels, int x, double minY, double maxY) {
        int count = 0;
        for (int px = (int) ((x + 1.05) / 13 * WIDTH); px < (x + 1.95) / 13 * WIDTH; px++)
            for (int py = (int) ((minY - 63) / 3 * HEIGHT); py < (maxY - 63) / 3 * HEIGHT; py++) {
                int at = (py * WIDTH + px) * 4;
                if ((pixels.get(at) & 255) + (pixels.get(at + 1) & 255) + (pixels.get(at + 2) & 255) > 12) count++;
            }
        return count;
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }
}
