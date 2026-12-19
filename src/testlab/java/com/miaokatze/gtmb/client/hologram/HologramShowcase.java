// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.client.hologram.HologramShowcaseBlocks.part;

import net.minecraft.nbt.NBTTagList;

/** Tidal Eye. A walkable canal crossing and a segmented induction ring, centered at (16,14,6). */
final class HologramShowcase {

    private static final String WHITE = "chisel:laboratoryblock", ARMOR = "chisel:tyrian", LIGHT = "chisel:futura",
        GOLD = "chisel:gold_block", QUARTZ = "minecraft:quartz_block", DARK = "minecraft:stained_hardened_clay",
        GLASS = "minecraft:stained_glass", LAMP = "minecraft:glowstone";
    private final HologramShowcaseBlocks blocks = new HologramShowcaseBlocks();

    private HologramShowcase() {}

    static NBTTagList build() {
        var eye = new HologramShowcase();
        eye.crossing();
        eye.rotor();
        for (int sign : new int[] { -1, 1 }) eye.fin(sign);
        return eye.blocks.rows();
    }

    // Local coordinates relative to the centerline. Both banks have a continuous path around the core.
    private void put(int x, int y, int z, String id, int meta) {
        blocks.put(16 + x, y, 6 + z, id, meta);
    }

    private void crossing() {
        for (int x = -16; x <= 16; x++) {
            int d = Math.abs(x);
            int width = d >= 12 || d <= 3 ? 6 : 5;
            for (int z = -width; z <= width; z++) {
                int r = Math.abs(z);
                if (r == width) put(x, 4, z, WHITE, 2);
                else if (r == 3) put(x, 4, z, LIGHT, 2);
                else if (r == 4 && d % 4 == 0) put(x, 4, z, LAMP, 0);
                else put(x, 4, z, ARMOR, r < 3 ? 12 : 13);
                if (r == width || r == 2) {
                    put(x, 3, z, ARMOR, d % 4 == 0 ? 14 : 12);
                    if (r == 2 && d >= 6) put(x, 2, z, WHITE, 0);
                }
            }
            for (int side : new int[] { -1, 1 }) {
                int edge = width * side;
                if (d % 4 == 0) {
                    blocks.frame(16 + x, 5, 6 + edge, QUARTZ, 0);
                    put(x, 6, edge, LIGHT, 1);
                } else {
                    // A thin double safety rail with a luminous strip at the base.
                    blocks.micro(
                        16 + x,
                        5,
                        6 + edge,
                        part(DARK, 15, 0, 0, 5, 16, 3, 11),
                        part(LAMP, 0, 0, 3, 6, 16, 5, 10),
                        part(QUARTZ, 0, 0, 13, 5, 16, 16, 11));
                }
            }
        }
        for (int side : new int[] { -1, 1 }) {
            for (int x = 11; x <= 15; x++) for (int y = 0; y <= 3; y++) {
                for (int z = -4; z <= 4; z++) {
                    if (Math.abs(z) == 4 && (x == 11 || x == 15)) continue;
                    if (y != 0 && x != 11 && x != 15 && Math.abs(z) != 4) continue;
                    put(x * side, y, z, y == 1 ? LIGHT : ARMOR, y == 1 ? 2 : 12);
                }
            }
            for (int j = 0; j < 4; j++) for (int z : new int[] { -4, 4 }) {
                put((10 - j) * side, j, z, WHITE, 2);
                put((10 - j) * side, j + 1, z, ARMOR, 14);
            }
        }
    }

    private void rotor() {
        for (int x = -9; x <= 9; x++) for (int dy = -9; dy <= 9; dy++) {
            int y = 14 + dy;
            double radius = Math.hypot(x, dy);
            if (radius > 9.5) continue;
            double angle = Math.atan2(dy, x);
            double lug = Math.cos(8 * angle);
            if (radius >= 6.4) {
                // Four layers read as distinct concentric bands, with eight stepped locking shoes.
                for (int z = -1; z <= 1; z++) {
                    if (radius > 8.65 && (lug < .15 || z != 0)) continue;
                    if (radius < 7.25) put(x, y, z, LIGHT, 1);
                    else if (z == 0) put(x, y, z, ARMOR, 14);
                    else if (lug > .81) put(x, y, z, GOLD, 9);
                    else if (lug < -.88) put(x, y, z, ARMOR, 12);
                    else put(x, y, z, WHITE, 2);
                }
                if (lug > .78 && radius > 7 && radius < 8.7) {
                    for (int z : new int[] { -2, 2 }) put(x, y, z, radius < 7.9 ? LAMP : ARMOR, radius < 7.9 ? 0 : 13);
                }
            } else if (radius < 2.9) {
                for (int z = -2; z <= 2; z++) {
                    double r = Math.hypot(radius, z);
                    if (r <= 1.55) put(x, y, z, LAMP, 0);
                    else if (r < 2.9) put(x, y, z, GLASS, 3);
                }
                if (radius < 1.5) for (int z : new int[] { -3, 3 }) put(x, y, z, "chisel:diamond_block", 13);
            } else {
                // Six swept vanes separated by genuine openings, with a narrow brass inner race.
                if (radius < 3.65) put(x, y, 0, GOLD, 15);
                else if (Math.cos(6 * angle - radius * 1.3) > .25) {
                    put(x, y, 0, ARMOR, 12);
                    put(x, y, 1, GLASS, 9);
                }
            }
        }
        for (int x = -3; x <= 3; x++) for (int z = -2; z <= 2; z++) {
            put(x, 5, z, ARMOR, 14);
            if (Math.abs(x) < 3) put(x, 6, z, LIGHT, 2);
        }
    }

    private void fin(int side) {
        int inward = side > 0 ? 4 : 5, outward = side > 0 ? 5 : 4;
        for (int y = 5; y <= 20; y++) {
            // Swept stabilizers with a lit vertical slot. The high tips are separate from the rotor.
            int x = 11 + (y - 5) / 4;
            for (int z = -2; z <= 2; z++) {
                int r = Math.abs(z);
                if (y > 17 && r == 2) continue;
                put(side * x, y, z, ARMOR, r == 2 ? 14 : 12);
                if (y < 19) put(side * (x + 1), y, z, WHITE, r == 1 ? 4 : 2);
                if (y < 16 && r == 2) put(side * (x - 1), y, z, LIGHT, 1);
                if (y < 12 && r < 2) put(side * (x - 1), y, z, ARMOR, 13);
            }
            if (y == 8 || y == 12 || y == 16) {
                for (int z = -2; z <= 2; z++) {
                    put(side * x, y, z, WHITE, 0);
                    blocks.slope(16 + side * (x - 1), y, 6 + z, outward, QUARTZ, 0);
                }
            }
            if (y > 6 && y < 17) {
                for (int z : new int[] { -3, 3 }) {
                    put(side * x, y, z, y == 7 || y == 16 ? GOLD : WHITE, y == 7 || y == 16 ? 14 : 2);
                    blocks.slope(16 + side * (x + 1), y, 6 + z, inward, QUARTZ, 0);
                }
            }
        }
        for (int z = -1; z <= 1; z++) {
            blocks.slope(16 + side * 15, 19, 6 + z, inward, QUARTZ, 0);
            blocks.slope(16 + side * 14, 21, 6 + z, inward, QUARTZ, 0);
            for (int d = 8; d <= 11; d++) {
                put(d * side, 12, z, ARMOR, 12);
                put(d * side, 13, z, z == 0 ? LAMP : LIGHT, z == 0 ? 0 : 2);
                put(d * side, 14, z, WHITE, 2);
            }
        }
        for (int d = 5; d <= 10; d++) {
            int y = d + 1;
            for (int z : new int[] { -3, 3 }) {
                put(side * d, y, z, ARMOR, 12);
                blocks.slope(16 + side * d, y + 1, 6 + z, outward, QUARTZ, 0);
                if (d > 5) put(side * d, y - 1, z, WHITE, 2);
            }
        }
    }
}
