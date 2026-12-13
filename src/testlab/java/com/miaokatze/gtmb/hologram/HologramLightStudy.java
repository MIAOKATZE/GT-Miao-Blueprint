// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.hologram;

import static com.miaokatze.gtmb.hologram.HologramDedicatedConstructionProbe.require;

import java.util.ArrayList;
import java.util.Arrays;

import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.world.EnumSkyBlock;
import net.minecraft.world.WorldServer;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.miaokatze.gtmb.testlab.world.WorldLightCost;

/** Diagnostic after normal replay on the disposable server save. One write batch and three settle ticks per arm. */
final class HologramLightStudy implements AutoCloseable {

    final JsonArray rows = new JsonArray();
    private final WorldServer world;
    private final int base, z;
    private final ArrayList<int[]> owned = new ArrayList<>();
    private int trial, phase, x, y;
    private int[] before;
    private JsonObject row;
    private boolean roof, glow;

    HologramLightStudy(WorldServer world, int x, int z) {
        this.world = world;
        this.base = x & ~15;
        this.z = z;
        require(!world.provider.hasNoSky, "Lighting study needs sky");
    }

    boolean step() {
        if (trial == 32) return true;
        switch (phase++) {
            case 0 -> prepare();
            case 3 -> measure();
            case 6 -> inspect();
            case 9 -> {
                require(Arrays.equals(before, fingerprint()), "Light or height witness changed after trial " + trial);
                row.addProperty("restored", true);
                rows.add(row);
                trial++;
                phase = 0;
            }
        }
        return trial == 32;
    }

    private void prepare() {
        int cycle = trial / 8, arm = (cycle & 1) == 0 ? trial % 8 : 7 - trial % 8;
        glow = (arm & 1) != 0;
        roof = (arm & 2) != 0;
        boolean crossing = (arm & 4) != 0;
        x = base + (crossing ? 14 : 8);
        // Cross the roof boundary only outside the measured write. Keep repeat arms at the same height.
        y = cycle == 0 ? 104 + 16 * arm : 120;
        row = new JsonObject();
        row.addProperty("cycle", cycle);
        row.addProperty("cross", crossing);
        row.addProperty("roof", roof);
        row.addProperty("glow", glow);
        row.addProperty("y", y);
        for (int dx = -1; dx <= 4; dx++) for (int dz = -1; dz <= 4; dz++)
            require(world.getHeightValue(x + dx, z + dz) < y - 2, "Diagnostic headroom occupied");
        before = fingerprint();
        // Pin the skylight path length; world height would otherwise also vary with the target section.
        for (int dx = -1; dx <= 4; dx++) for (int dz = -1; dz <= 4; dz++) place(x + dx, y - 16, z + dz, Blocks.stone);
        if (roof) for (int dx = -1; dx <= 4; dx++)
            for (int dz = -1; dz <= 4; dz++) place(x + dx, y + 16, z + dz, Blocks.stone);
    }

    private void place(int x, int y, int z, Block block) {
        require(world.isAirBlock(x, y, z) && world.getTileEntity(x, y, z) == null, "Occupied diagnostic cell");
        require(world.setBlock(x, y, z, block, 0, 3), "Native light fixture did not change");
        owned.add(new int[] { x, y, z });
    }

    private void measure() {
        int fresh = 0;
        for (int cx = x >> 4; cx <= (x + 3) >> 4; cx++) if (world.getChunkFromChunkCoords(cx, z >> 4)
            .getBlockStorageArray()[y >> 4] == null) fresh++;
        row.addProperty("newSections", fresh);
        row.addProperty("skyBefore", world.getSavedLightValue(EnumSkyBlock.Sky, x + 1, y + 1, z + 1));
        int n = owned.size();
        var block = glow ? Blocks.glowstone : Blocks.stone;
        WorldLightCost.begin(world);
        try {
            for (int dx = 0; dx < 4; dx++)
                for (int dz = 0; dz < 4; dz++) for (int dy = 0; dy < 2; dy++) place(x + dx, y + dy, z + dz, block);
        } finally {
            row.add("write", WorldLightCost.finish());
        }
        row.addProperty("changes", owned.size() - n);
        WorldLightCost.begin(world);
    }

    private void inspect() {
        row.add("settle", WorldLightCost.finish());
        int n = 0;
        for (int dx = 0; dx < 4; dx++) for (int dz = 0; dz < 4; dz++) {
            require(world.getHeightValue(x + dx, z + dz) == y + (roof ? 17 : 2), "Height differs at light witness");
            for (int dy = 0; dy < 2; dy++) {
                require(
                    world.getBlock(x + dx, y + dy, z + dz) == (glow ? Blocks.glowstone : Blocks.stone),
                    "Wrong trial block");
                n++;
            }
        }
        row.addProperty("checked", n);
        int adjacent = world.getSavedLightValue(EnumSkyBlock.Block, x + 4, y + 1, z + 1);
        row.addProperty("adjacentLight", adjacent);
        row.addProperty("skyAbove", world.getSavedLightValue(EnumSkyBlock.Sky, x + 1, y + 2, z + 1));
        require(glow ? adjacent >= 14 : adjacent == 0, "Adjacent light differs");
        close();
    }

    private int[] fingerprint() {
        int[] result = new int[36 * 11];
        int i = 0;
        for (int dx = -1; dx <= 4; dx++) for (int dz = -1; dz <= 4; dz++) {
            result[i++] = world.getHeightValue(x + dx, z + dz);
            for (int dy = -1; dy <= 3; dy++) {
                result[i++] = world.getSavedLightValue(EnumSkyBlock.Sky, x + dx, y + dy, z + dz);
                result[i++] = world.getSavedLightValue(EnumSkyBlock.Block, x + dx, y + dy, z + dz);
            }
        }
        return result;
    }

    @Override
    public void close() {
        while (!owned.isEmpty()) {
            var p = owned.remove(owned.size() - 1);
            require(world.setBlockToAir(p[0], p[1], p[2]), "Could not clear measured diagnostic cell");
        }
    }
}
