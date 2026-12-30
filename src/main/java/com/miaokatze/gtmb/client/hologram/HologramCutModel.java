// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

import net.minecraft.block.Block;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import com.github.bsideup.jabel.Desugar;
import com.miaokatze.gtmb.api.CutTransforms.Transform;
import com.miaokatze.gtmb.hologram.HologramCutProtocol;

/** Immutable block appearance shared by the storage and placement cameras. */
final class HologramCutModel {

    private static final Pattern BLOCK_NAME = Pattern.compile("[A-Za-z0-9_.-]+:[A-Za-z0-9_./-]+");
    private static final String[] MACHINE_FIELDS = { "mId", "facing", "color", "connections" };

    final int sx, sy, sz;
    private final List<Appearance> palette;
    private final int[] positions, materials;

    private HologramCutModel(int sx, int sy, int sz, List<Appearance> palette, int[] positions, int[] materials) {
        this.sx = sx;
        this.sy = sy;
        this.sz = sz;
        this.palette = Collections.unmodifiableList(palette);
        this.positions = positions.clone();
        this.materials = materials.clone();
    }

    static HologramCutModel decode(NBTTagCompound reply) {
        if (reply.func_150296_c()
            .size() != 9 || !reply.hasKey("requestId", 8)
            || !canonicalId(reply.getString("requestId"))
            || !reply.hasKey("id", 8)
            || !canonicalId(reply.getString("id"))
            || !reply.hasKey("entrySequence", 4)
            || reply.getLong("entrySequence") <= 0
            || !reply.hasKey("sizeX", 3)
            || !reply.hasKey("sizeY", 3)
            || !reply.hasKey("sizeZ", 3)
            || !reply.hasKey("palette", 9)
            || !reply.hasKey("positions", 11)
            || !reply.hasKey("materials", 11)) return null;
        int sx = reply.getInteger("sizeX"), sy = reply.getInteger("sizeY"), sz = reply.getInteger("sizeZ");
        if (!side(sx) || !side(sy) || !side(sz)) return null;
        int volume = sx * sy * sz;
        int[] positions = reply.getIntArray("positions"), materials = reply.getIntArray("materials");
        NBTTagList rows = reply.getTagList("palette", 10);
        if (positions.length != materials.length || positions.length > Math.min(volume, HologramCutProtocol.MAX_CELLS)
            || rows.tagCount() > positions.length
            || (positions.length == 0) != (rows.tagCount() == 0)
            || ((NBTTagList) reply.getTag("palette")).tagCount() != rows.tagCount()) return null;

        List<Appearance> palette = new ArrayList<>(rows.tagCount());
        for (int i = 0; i < rows.tagCount(); i++) {
            Appearance appearance = Appearance.read(rows.getCompoundTagAt(i));
            if (appearance == null) return null;
            palette.add(appearance);
        }
        BitSet occupied = new BitSet();
        for (int i = 0; i < positions.length; i++) {
            int position = positions[i], material = materials[i];
            if (position < 0 || position >= volume
                || occupied.get(position)
                || material < 0
                || material >= palette.size()) return null;
            occupied.set(position);
        }
        return new HologramCutModel(sx, sy, sz, palette, positions, materials);
    }

    private static boolean side(int value) {
        return value > 0 && value <= HologramCutProtocol.MAX_SIDE;
    }

    private static boolean canonicalId(String value) {
        try {
            return value.length() == 36 && UUID.fromString(value)
                .toString()
                .equals(value);
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    int cellCount() {
        return positions.length;
    }

    int position(int index) {
        return positions[index];
    }

    Appearance appearance(int index) {
        return palette.get(materials[index]);
    }

    /** Translation for continuous block corners after the existing discrete cut transform. */
    int[] cornerOffset(Transform pose) {
        int[] extent = pose.vector(sx, sy, sz);
        return new int[] { Math.max(0, -extent[0]), Math.max(0, -extent[1]), Math.max(0, -extent[2]) };
    }

    @Desugar
    record Appearance(String key, Block block, int meta, int machineId, int facing, int color, int connections) {

        private static Appearance read(NBTTagCompound tag) {
            if (!tag.hasKey("block", 8) || !tag.hasKey("meta", 3)) return null;
            String key = tag.getString("block");
            int meta = tag.getInteger("meta");
            if (key.length() > 128 || !BLOCK_NAME.matcher(key)
                .matches() || meta < 0 || meta > 65535) return null;
            int fields = 2;
            for (String name : MACHINE_FIELDS) {
                if (!tag.hasKey(name)) continue;
                if (!tag.hasKey(name, 3)) return null;
                fields++;
            }
            if (tag.func_150296_c()
                .size() != fields || fields > 2 && !tag.hasKey("mId", 3)) return null;
            int machineId = tag.hasKey("mId") ? tag.getInteger("mId") : -1;
            int facing = tag.hasKey("facing") ? tag.getInteger("facing") : 2;
            int color = tag.hasKey("color") ? tag.getInteger("color") : -1;
            int connections = tag.getInteger("connections");
            if (tag.hasKey("mId") && (machineId <= 0 || machineId > Short.MAX_VALUE) || facing < 0
                || facing >= 6
                || color < -1
                || color > 15
                || connections < 0
                || connections > 63) return null;
            Block block = Block.getBlockFromName(key);
            if (block != null && !key.equals(Block.blockRegistry.getNameForObject(block))) block = null;
            return new Appearance(key, block, meta, machineId, facing, color, connections);
        }
    }
}
