// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import net.minecraft.block.Block;
import net.minecraft.init.Blocks;

/** Temporary structures on the owned empty plot. The caller checks and journals each individual placement. */
final class HologramMotionFixture {

    interface Placer {

        void place(int dx, int dy, int dz, Block block, int meta);
    }

    private HologramMotionFixture() {}

    static void build(boolean stairs, Placer p) {
        for (int x = -7; x <= 7; x++) {
            if (stairs) bridge(p, x);
            else adjoiningRooms(p, x);
        }
    }

    // Four full rises each way. Vanilla stair collision supplies both half-steps, including on the return leg.
    private static void bridge(Placer p, int x) {
        int end = Math.abs(x);
        int rise = Math.min(4, 7 - end);
        int roof = end >= 5 ? 6 : end >= 3 ? 8 : 9;
        for (int z = -3; z <= 3; z++) {
            int side = Math.abs(z);
            if (side <= 2) {
                for (int y = 0; y < rise - 1; y++) p.place(x, y, z, Blocks.stonebrick, 0);
                if (rise > 0) {
                    if (end <= 2) p.place(x, rise - 1, z, side == 2 ? Blocks.stonebrick : Blocks.quartz_block, 0);
                    else p.place(x, rise - 1, z, Blocks.quartz_stairs, x < 0 ? 0 : 1);
                }
                if (side == 2) {
                    if (end == 7 || end == 4 || end == 2) post(p, x, z, rise, roof);
                    else p.place(x, rise, z, Blocks.stone_slab, 5);
                }
            }
            if (side == 3) p.place(x, roof, z, Blocks.spruce_stairs, z < 0 ? 2 : 3);
            else p.place(x, roof, z, Blocks.planks, end <= 2 ? 1 : 0);
        }
    }

    private static void adjoiningRooms(Placer p, int x) {
        for (int z = -4; z <= 4; z++) {
            int side = Math.abs(z);
            if (x == 0) {
                // Leave a three-wide, four-high opening through the common wall.
                for (int y = side < 2 ? 4 : 0; y <= 7 - Math.max(0, side - 1); y++)
                    p.place(x, y, z, side == 2 && y == 2 ? Blocks.glowstone : Blocks.stonebrick, 0);
            } else if (x < 0) {
                if (side == 3 && (x == -7 || x == -2)) post(p, x, z, 0, 4);
                boolean skylight = x >= -5 && x <= -3 && side <= 1;
                if (skylight) p.place(x, 4, z, Blocks.stained_glass, 3);
                else p.place(x, 4, z, Blocks.planks, side == 4 ? 1 : 0);
                // Narrow upper course stops short of the glass and the adjoining room.
                if (x >= -2 && side <= 2) p.place(x, 5, z, Blocks.planks, 1);
            } else {
                if (side == 3 && (x == 2 || x == 7)) post(p, x, z, 0, 5);
                if (side <= 1) p.place(x, 7, z, Blocks.brick_block, 0);
                else p.place(x, 8 - side, z, Blocks.brick_stairs, z < 0 ? 2 : 3);
            }
        }
    }

    private static void post(Placer p, int x, int z, int base, int roof) {
        for (int y = base; y < roof; y++) {
            if (y == roof - 2) p.place(x, y, z, Blocks.glowstone, 0);
            else p.place(x, y, z, Blocks.log, 1);
        }
    }
}
