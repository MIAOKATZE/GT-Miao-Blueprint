// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;

import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraftforge.common.util.ForgeDirection;

import com.github.bsideup.jabel.Desugar;
import com.miaokatze.gtmb.hologram.HologramNativePlacement;

/** Shared source for the projected structure and its portable blueprint. Later placements replace earlier ones. */
final class HologramShowcaseBlocks {

    @Desugar
    private record Position(int x, int y, int z) {}

    @Desugar
    private record Material(Block block, int meta, NBTTagCompound tile) {}

    @Desugar
    record Part(String id, int meta, int x0, int y0, int z0, int x1, int y1, int z1) {}

    private final Map<Position, Material> cells = new LinkedHashMap<>();
    private final Block wedge = HologramDecorationPreviewSmoke.find("com.carpentersblocks.block.BlockCarpentersSlope");
    private final Block frame = HologramDecorationPreviewSmoke.find("com.carpentersblocks.block.BlockCarpentersBlock");
    private final Block little = HologramDecorationPreviewSmoke
        .find("com.creativemd.littletiles.common.blocks.BlockTile");

    private static Block block(String id) {
        Block block = Block.getBlockFromName(id);
        if (block == null || block == Blocks.air) throw new IllegalArgumentException("Missing showcase block " + id);
        return block;
    }

    void put(int x, int y, int z, String id, int meta) {
        cells.put(new Position(x, y, z), new Material(block(id), meta, null));
    }

    void remove(int x, int y, int z) {
        cells.remove(new Position(x, y, z));
    }

    // Carpenter's positive wedges 8..11 face down the slope, opposite the requested full-height face.
    void slope(int x, int y, int z, int highSide, String id, int meta) {
        if (highSide < 2 || highSide > 5) throw new IllegalArgumentException("Expected a horizontal side");
        cells.put(new Position(x, y, z), covered(wedge, 6 + (highSide ^ 1), id, meta));
    }

    void frame(int x, int y, int z, String id, int meta) {
        cells.put(new Position(x, y, z), covered(frame, 0, id, meta));
    }

    private static Material covered(Block host, int shape, String id, int meta) {
        NBTTagCompound tile = new NBTTagCompound();
        tile.setInteger("cbMetadata", shape);
        NBTTagList attributes = new NBTTagList();
        attributes.appendTag(HologramDecorationPreviewSmoke.attribute(new ItemStack(block(id), 1, meta), 6));
        tile.setTag("cbAttrList", attributes);
        // TEBase.addAttribute mirrors the central cover's damage into the host block metadata.
        return new Material(host, meta, tile);
    }

    static Part part(String id, int meta, int x0, int y0, int z0, int x1, int y1, int z1) {
        block(id);
        if (x0 < 0 || y0 < 0 || z0 < 0 || x1 > 16 || y1 > 16 || z1 > 16 || x0 >= x1 || y0 >= y1 || z0 >= z1)
            throw new IllegalArgumentException("Invalid LittleTiles box for " + id);
        return new Part(id, meta, x0, y0, z0, x1, y1, z1);
    }

    void micro(int x, int y, int z, Part... parts) {
        NBTTagCompound tile = new NBTTagCompound();
        tile.setInteger("tilesCount", parts.length);
        for (int i = 0; i < parts.length; i++) {
            Part p = parts[i];
            NBTTagCompound box = HologramDecorationPreviewSmoke
                .little(p.id, p.meta, p.x0, p.y0, p.z0, p.x1, p.y1, p.z1);
            box.setInteger("cVecx", p.x0);
            box.setInteger("cVecy", p.y0);
            box.setInteger("cVecz", p.z0);
            tile.setTag("t" + i, box);
        }
        cells.put(new Position(x, y, z), new Material(little, 0, tile));
    }

    NBTTagList rows() {
        // Require a single face-connected structure, including the lanterns, arches and spire.
        var detached = new HashSet<>(cells.keySet());
        var pending = new ArrayDeque<Position>();
        Position first = detached.iterator()
            .next();
        detached.remove(first);
        pending.add(first);
        while (!pending.isEmpty()) {
            Position p = pending.remove();
            for (ForgeDirection d : ForgeDirection.VALID_DIRECTIONS) {
                var adjacent = new Position(p.x + d.offsetX, p.y + d.offsetY, p.z + d.offsetZ);
                if (detached.remove(adjacent)) pending.add(adjacent);
            }
        }
        if (!detached.isEmpty()) throw new IllegalStateException(
            "Detached detail at " + detached.iterator()
                .next());
        NBTTagList result = new NBTTagList();
        Map<Material, NBTTagCompound> templates = new HashMap<>();
        cells.forEach((pos, material) -> {
            NBTTagCompound row = (NBTTagCompound) templates.computeIfAbsent(material, HologramShowcaseBlocks::template)
                .copy();
            row.setInteger("x", pos.x);
            row.setInteger("y", pos.y);
            row.setInteger("z", pos.z);
            row.setInteger("dx", pos.x);
            row.setInteger("dy", pos.y);
            row.setInteger("dz", pos.z);
            result.appendTag(row);
        });
        return result;
    }

    private static NBTTagCompound template(Material material) {
        String id = Block.blockRegistry.getNameForObject(material.block);
        NBTTagCompound cell = new NBTTagCompound();
        cell.setString("id", id);
        cell.setString("wantId", id);
        cell.setInteger("meta", material.meta);
        cell.setInteger("wantMeta", material.meta);
        cell.setString("status", "pending");
        try {
            ItemStack stack;
            if (material.tile == null) {
                stack = new ItemStack(material.block, 1, material.meta);
            } else {
                NBTTagCompound display = HologramDecorationPreviewSmoke
                    .nativeDisplay(material.block, material.meta, material.tile);
                cell.setTag("targetDisplay", display);
                cell.setTag("actualDisplay", display.copy());
                stack = HologramNativePlacement
                    .sample(material.block, material.meta, display.getCompoundTag("nativeTile"));
            }
            if (stack == null || stack.getItem() == null) throw new IllegalStateException("Missing item for " + id);
            NBTTagCompound item = stack.writeToNBT(new NBTTagCompound());
            cell.setTag("targetStack", item);
            cell.setTag("actualStack", item.copy());
            return cell;
        } catch (IOException | ReflectiveOperationException failure) {
            throw new IllegalStateException("Cannot capture native showcase material " + id, failure);
        }
    }
}
