// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.
package com.miaokatze.gtmb.client.hologram;

import java.util.Collection;
import java.util.Iterator;

import net.minecraft.block.Block;
import net.minecraft.client.renderer.culling.Frustrum;
import net.minecraft.init.Blocks;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.util.AxisAlignedBB;

import org.lwjgl.opengl.GL11;

import com.miaokatze.gtmb.hologram.HologramAssemblyWire.Cell;

/** A fragment has its own detached block access. The native terrain and tile renderers consume the wire appearance. */
final class HologramAssemblyMesh implements AutoCloseable {

    private Iterator<Cell> pending;
    private NBTTagList rows = new NBTTagList();
    private HologramState.Preparation preparation;
    private HologramNativeMesh mesh;
    private final int ox, oz;
    private final HologramAssemblyCasing casing;
    private final HologramBlockAccess.AssemblyCells neighbors;
    private final boolean stationary;
    private final AxisAlignedBB bounds;

    HologramAssemblyMesh(Collection<Cell> cells) {
        this(cells, null, null, true);
    }

    HologramAssemblyMesh(Collection<Cell> cells, HologramAssemblyCasing casing,
        HologramBlockAccess.AssemblyCells neighbors, boolean stationary) {
        this.stationary = stationary;
        this.neighbors = neighbors;
        this.casing = casing;
        pending = cells.iterator();
        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        for (Cell cell : cells) {
            minX = Math.min(minX, cell.x());
            minY = Math.min(minY, cell.y());
            minZ = Math.min(minZ, cell.z());
            maxX = Math.max(maxX, cell.x());
            maxY = Math.max(maxY, cell.y());
            maxZ = Math.max(maxZ, cell.z());
        }
        ox = minX >> 4 << 4;
        oz = minZ >> 4 << 4;
        bounds = AxisAlignedBB.getBoundingBox(minX, minY, minZ, maxX + 1, maxY + 1, maxZ + 1);
    }

    boolean visible(Frustrum frustum, double dy) {
        return frustum
            .isBoxInFrustum(bounds.minX, bounds.minY + dy, bounds.minZ, bounds.maxX, bounds.maxY + dy, bounds.maxZ);
    }

    boolean complete() {
        return pending == null && preparation == null && (mesh == null || mesh.complete());
    }

    void prepare(long deadline) {
        if (System.nanoTime() >= deadline) return;
        if (pending != null) {
            while (pending.hasNext()) {
                if (System.nanoTime() >= deadline) return;
                Cell cell = pending.next();
                Block block = Block.getBlockById(cell.blockId());
                if (block == null || block == Blocks.air) continue;
                String name = Block.blockRegistry.getNameForObject(block);
                NBTTagCompound row = new NBTTagCompound();
                row.setInteger("x", cell.x() - ox);
                row.setInteger("y", cell.y());
                row.setInteger("z", cell.z() - oz);
                row.setString("id", name);
                row.setInteger("meta", cell.meta());
                if (cell.machine() > 0 && Item.getItemFromBlock(block) != null) {
                    row.setTag("actualStack", new ItemStack(block, 1, cell.machine()).writeToNBT(new NBTTagCompound()));
                    row.setInteger("actualFacing", cell.facing());
                    NBTTagCompound display = new NBTTagCompound();
                    if (cell.color() >= 0) display.setInteger("color", cell.color());
                    if (cell.connections() >= 0) display.setInteger("connections", cell.connections());
                    if (cell.texture() >= 0) {
                        display.setInteger("texturePage", cell.texture() >>> 7);
                        display.setInteger("textureIndex", cell.texture() & 127);
                    }
                    row.setTag("actualDisplay", display);
                }
                rows.appendTag(row);
            }
            pending = null;
            if (rows.tagCount() == 0) return;
            NBTTagCompound snapshot = new NBTTagCompound();
            snapshot.setTag("cells", rows);
            rows = null;
            preparation = new HologramState.Preparation(snapshot);
        }
        if (preparation != null) {
            long budget = deadline - System.nanoTime();
            if (budget <= 0 || !preparation.step(512, budget)) return;
            mesh = new HologramNativeMesh(
                new HologramRenderGeometry(preparation.result()),
                true,
                (index, x, y, z, descriptor) -> true,
                true,
                1,
                false);
            mesh.access()
                .assemblyEnvironment(
                    net.minecraft.client.Minecraft.getMinecraft().theWorld,
                    ox,
                    oz,
                    neighbors,
                    stationary);
            if (casing != null) mesh.captureCasing((vertices, count) -> casing.add(vertices, count, ox, oz));
            preparation = null;
        }
        if (mesh != null && !mesh.complete()) mesh.advance(deadline, 256);
    }

    int draw(double x, double y, double z, float partialTicks) {
        return draw(x, y, z, partialTicks, -1, null);
    }

    int draw(double x, double y, double z, float partialTicks, int sections, HologramAssemblyLanding landing) {
        if (mesh == null) return 0;
        GL11.glPushMatrix();
        if (landing != null) GL11.glPushAttrib(GL11.GL_DEPTH_BUFFER_BIT | GL11.GL_POLYGON_BIT);
        try {
            if (landing != null) {
                // If a real face is already in this frame's depth buffer, leave its material and lighting intact.
                boolean reversed = GL11.glGetInteger(GL11.GL_DEPTH_FUNC) == GL11.GL_GEQUAL
                    || GL11.glGetInteger(GL11.GL_DEPTH_FUNC) == GL11.GL_GREATER;
                GL11.glDepthFunc(reversed ? GL11.GL_GREATER : GL11.GL_LESS);
                GL11.glEnable(GL11.GL_POLYGON_OFFSET_FILL);
                GL11.glPolygonOffset(0, reversed ? -4 : 4);
            }
            GL11.glTranslated(ox - x, -y, oz - z);
            return drawLocal(x - ox, y, z - oz, partialTicks, sections, landing);
        } finally {
            if (landing != null) GL11.glPopAttrib();
            GL11.glPopMatrix();
        }
    }

    private int drawLocal(double x, double y, double z, float partialTicks, int sections,
        HologramAssemblyLanding landing) {
        HologramNativeMesh.SectionFilter visible = key -> (sections & 1 << key.y) != 0;
        java.util.function.Predicate<net.minecraft.tileentity.TileEntity> tile = t -> landing == null
            || landing.needsTile(t.xCoord + ox, t.yCoord, t.zCoord + oz);
        GL11.glDepthMask(true);
        GL11.glDisable(GL11.GL_BLEND);
        int count = mesh.draw(0, x, y, z, visible);
        mesh.drawDynamic(0, partialTicks, visible, tile);
        GL11.glDepthMask(false);
        GL11.glEnable(GL11.GL_BLEND);
        GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
        count += mesh.draw(1, x, y, z, visible);
        mesh.drawDynamic(1, partialTicks, visible, tile);
        GL11.glDepthMask(true);
        return count;
    }

    @Override
    public void close() {
        if (mesh != null) mesh.close();
        mesh = null;
        pending = null;
        preparation = null;
        rows = null;
    }
}
