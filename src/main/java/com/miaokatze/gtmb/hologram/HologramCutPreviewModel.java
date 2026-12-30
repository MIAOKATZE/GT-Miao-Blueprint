// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.hologram;

import java.io.IOException;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.regex.Pattern;

import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import com.github.bsideup.jabel.Desugar;
import com.google.common.collect.ImmutableSet;

import gregtech.api.GregTechAPI;

/** Position-only clipboard geometry and a closed set of visual block attributes. */
final class HologramCutPreviewModel {

    static final int MAX_BYTES = 8 * 1024 * 1024;
    private static final int RAW_BYTES = 32 * 1024 * 1024;
    private static final int ABSENT = Integer.MIN_VALUE;
    private static final Pattern BLOCK_ID = Pattern.compile("[A-Za-z0-9_.-]+:[A-Za-z0-9_./-]+");
    private static final Set<String> PALETTE_KEYS = ImmutableSet
        .of("block", "meta", "mId", "facing", "color", "connections");

    private HologramCutPreviewModel() {}

    static HologramAssemblyWire.Cell appearance(int x, int y, int z, NBTTagCompound cell) {
        String name = cell.getString("block");
        Block block = Block.getBlockFromName(name);
        VisualBlock v = VisualBlock.from(name, block, cell.getInteger("meta"), cell);
        boolean hatch = v.id > 0 && v.id < GregTechAPI.METATILEENTITIES.length
            && GregTechAPI.METATILEENTITIES[v.id] instanceof gregtech.api.metatileentity.implementations.MTEHatch;
        return new HologramAssemblyWire.Cell(
            x,
            y,
            z,
            Math.max(0, Block.getIdFromBlock(block)),
            v.meta,
            v.id == ABSENT ? 0 : v.id,
            v.facing == ABSENT ? -1 : v.facing,
            v.color == ABSENT ? -1 : v.color,
            v.connections == ABSENT ? -1 : v.connections,
            hatch ? HologramAssemblyEffects.hatchTexture(cell.getCompoundTag("tile")) : -1);
    }

    static NBTTagCompound create(String requestId, NBTTagCompound entry) throws IOException {
        HologramCutEntry.validate(entry);
        int sx = entry.getInteger("sizeX"), sy = entry.getInteger("sizeY"), sz = entry.getInteger("sizeZ");
        NBTTagList cells = entry.getTagList("cells", 10), palette = new NBTTagList();
        int[] positions = new int[cells.tagCount()], materials = new int[cells.tagCount()];
        Map<VisualBlock, Integer> indices = new HashMap<>();
        int visible = 0;
        for (int i = 0; i < cells.tagCount(); i++) {
            NBTTagCompound cell = cells.getCompoundTagAt(i);
            String name = cell.getString("block");
            if (!validBlockName(name) || !cell.hasKey("meta", 3)) throw invalid();
            Block block = Block.getBlockFromName(name);
            if (block == null || block == Blocks.air) continue;
            int meta = cell.getInteger("meta");
            if (meta < 0 || meta > 65535) throw invalid();
            VisualBlock visual = VisualBlock.from(name, block, meta, cell);
            Integer material = indices.get(visual);
            if (material == null) {
                material = indices.size();
                indices.put(visual, material);
                palette.appendTag(visual.toNbt());
            }
            positions[visible] = (cell.getInteger("y") * sz + cell.getInteger("z")) * sx + cell.getInteger("x");
            materials[visible] = material;
            visible++;
        }
        NBTTagCompound model = new NBTTagCompound();
        model.setString("requestId", requestId);
        model.setString("id", entry.getString("id"));
        model.setLong("entrySequence", entry.getLong("sequence"));
        model.setInteger("sizeX", sx);
        model.setInteger("sizeY", sy);
        model.setInteger("sizeZ", sz);
        model.setTag("palette", palette);
        model.setIntArray("positions", Arrays.copyOf(positions, visible));
        model.setIntArray("materials", Arrays.copyOf(materials, visible));
        return model;
    }

    static byte[] encode(NBTTagCompound model, BooleanSupplier current) throws IOException {
        validate(model);
        return HologramSnapshotCodec.compress(model, RAW_BYTES, MAX_BYTES, current);
    }

    static NBTTagCompound decode(byte[] bytes) throws IOException {
        if (bytes.length < 18 || bytes.length > MAX_BYTES || (bytes[0] & 255) != 0x1f || (bytes[1] & 255) != 0x8b)
            throw invalid();
        NBTTagCompound model = HologramSnapshotCodec.decode(bytes, RAW_BYTES, 64L * 1024 * 1024);
        validate(model);
        return model;
    }

    private static void validate(NBTTagCompound model) throws IOException {
        if (model.func_150296_c()
            .size() != 9 || !HologramCutEntry.canonicalId(model.getString("requestId"))
            || !HologramCutEntry.canonicalId(model.getString("id"))
            || !model.hasKey("entrySequence", 4)
            || model.getLong("entrySequence") <= 0
            || !model.hasKey("sizeX", 3)
            || !model.hasKey("sizeY", 3)
            || !model.hasKey("sizeZ", 3)
            || !(model.getTag("palette") instanceof NBTTagList palette)
            || palette.tagCount() != 0 && palette.func_150303_d() != 10
            || !model.hasKey("positions", 11)
            || !model.hasKey("materials", 11)) throw invalid();
        int volume = HologramCutEntry
            .volume(model.getInteger("sizeX"), model.getInteger("sizeY"), model.getInteger("sizeZ"));
        int[] positions = model.getIntArray("positions"), materials = model.getIntArray("materials");
        if (positions.length > volume || positions.length != materials.length || palette.tagCount() > positions.length)
            throw invalid();
        for (int i = 0; i < palette.tagCount(); i++) validatePalette(palette.getCompoundTagAt(i));
        BitSet seen = new BitSet(volume);
        for (int i = 0; i < positions.length; i++) {
            int position = positions[i], material = materials[i];
            if (position < 0 || position >= volume
                || seen.get(position)
                || material < 0
                || material >= palette.tagCount()) throw invalid();
            seen.set(position);
        }
    }

    private static void validatePalette(NBTTagCompound row) throws IOException {
        String block = row.getString("block");
        if (!validBlockName(block) || "minecraft:air".equals(block)
            || !inRange(row, "meta", 0, 65535)
            || !PALETTE_KEYS.containsAll(row.func_150296_c())) throw invalid();
        if (row.func_150296_c()
            .size() == 2) return;
        if (GregTechAPI.sBlockMachines == null
            || !block.equals(Block.blockRegistry.getNameForObject(GregTechAPI.sBlockMachines))
            || !inRange(row, "mId", 1, Short.MAX_VALUE)
            || !optionalRange(row, "facing", 0, 5)
            || !optionalRange(row, "color", -1, 15)
            || !optionalRange(row, "connections", 0, 63)) throw invalid();
    }

    private static boolean validBlockName(String value) {
        return value.length() <= 128 && BLOCK_ID.matcher(value)
            .matches();
    }

    private static boolean inRange(NBTTagCompound tag, String key, int lower, int upper) {
        return tag.hasKey(key, 3) && tag.getInteger(key) >= lower && tag.getInteger(key) <= upper;
    }

    private static boolean optionalRange(NBTTagCompound tag, String key, int lower, int upper) {
        return !tag.hasKey(key) || inRange(tag, key, lower, upper);
    }

    private static int nativeNumber(NBTTagCompound tag, String key, int lower, int upper) {
        if (!tag.hasKey(key, 1) && !tag.hasKey(key, 2) && !tag.hasKey(key, 3)) return ABSENT;
        int value = tag.getInteger(key);
        return value >= lower && value <= upper ? value : ABSENT;
    }

    private static IOException invalid() {
        return new IOException("Invalid Cut model preview");
    }

    @Desugar
    private record VisualBlock(String block, int meta, int id, int facing, int color, int connections) {

        static VisualBlock from(String name, Block block, int meta, NBTTagCompound cell) {
            if (block == GregTechAPI.sBlockMachines && cell.hasKey("tile", 10)) {
                NBTTagCompound tile = cell.getCompoundTag("tile");
                String type = tile.getString("id");
                int id = nativeNumber(tile, "mID", 1, Short.MAX_VALUE);
                if (id != ABSENT && ("BaseMetaTileEntity".equals(type) || "BaseMetaPipeEntity".equals(type))) {
                    int color = nativeNumber(tile, "mColor", 0, 16);
                    int connections = nativeNumber(tile, "mConnections", Byte.MIN_VALUE, 255);
                    return new VisualBlock(
                        name,
                        meta,
                        id,
                        nativeNumber(tile, "mFacing", 0, 5),
                        color == ABSENT ? ABSENT : color - 1,
                        connections == ABSENT ? ABSENT : connections & 63);
                }
            }
            return new VisualBlock(name, meta, ABSENT, ABSENT, ABSENT, ABSENT);
        }

        NBTTagCompound toNbt() {
            NBTTagCompound row = new NBTTagCompound();
            row.setString("block", block);
            row.setInteger("meta", meta);
            if (id != ABSENT) row.setInteger("mId", id);
            if (facing != ABSENT) row.setInteger("facing", facing);
            if (color != ABSENT) row.setInteger("color", color);
            if (connections != ABSENT) row.setInteger("connections", connections);
            return row;
        }
    }
}
