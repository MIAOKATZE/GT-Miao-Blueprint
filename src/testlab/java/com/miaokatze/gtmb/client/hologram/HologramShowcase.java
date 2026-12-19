// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.client.hologram.HologramShowcaseBlocks.part;

import net.minecraft.nbt.NBTTagList;

/** Notre-Dame de Paris. Local x=0 is the nave axis, +Z leads out to the parvis. */
final class HologramShowcase {

    private static final String LIMESTONE = "chisel:limestone", MARBLE = "chisel:marble",
        SLATE = "minecraft:stained_hardened_clay", GLASS = "minecraft:stained_glass", IRON = "minecraft:iron_bars",
        GOLD = "minecraft:gold_block", WOOD = "minecraft:planks", LIGHT = "minecraft:glowstone",
        STONE = "minecraft:stonebrick", IVORY = "minecraft:quartz_block";
    private static final int CROSS = 35, CHOIR = 17;

    private final HologramShowcaseBlocks blocks = new HologramShowcaseBlocks();

    static NBTTagList build() {
        var church = new HologramShowcase();
        church.nave();
        church.chevet();
        church.transept();
        church.front();
        church.fleche();
        return church.blocks.rows();
    }

    private void put(int x, int y, int z, String id, int meta) {
        if (Math.abs(x) > 20 || y < 0 || y > 56 || z < 0 || z > 78)
            throw new IllegalArgumentException("Outside parvis");
        blocks.put(20 + x, y, z, id, meta);
    }

    private void wall(int x, int y, int z) {
        put(x, y, z, LIMESTONE, (x * 31 + y * 17 + z * 13) % 9 == 0 ? 3 : 5);
    }

    private void trim(int x, int y, int z) {
        put(x, y, z, MARBLE, 5);
    }

    private void finial(int x, int y, int z) {
        put(x, y, z, MARBLE, 8);
        put(x, y + 1, z, "minecraft:cobblestone_wall", 0);
        put(x, y + 2, z, IRON, 0);
    }

    private void floor(int x, int z) {
        int stripe = Math.abs(x);
        if (stripe < 3 && z > 15 && z < 74) put(x, 0, z, SLATE, stripe == 2 ? 1 : 14);
        else if (stripe == 3 || z % 6 == 0) put(x, 0, z, MARBLE, 3);
        else put(x, 0, z, (x + z) % 2 == 0 ? STONE : MARBLE, 0);
    }

    private void roof(int x, int y, int z, int highSide) {
        blocks.slope(20 + x, y, z, highSide, SLATE, 9);
    }

    private void lancet(int x, int y, int z, int phase) {
        put(x, y, z, GLASS, switch (Math.floorMod(y + phase, 8)) {
            case 0, 4 -> 14;
            case 1, 3 -> 3;
            case 6 -> 4;
            default -> 11;
        });
    }

    private void nave() {
        for (int z = CHOIR; z <= 74; z++) {
            boolean crossing = Math.abs(z - CROSS) <= 6;
            int bay = Math.floorMod(z - CHOIR, 6);
            int panel = Math.abs(bay - 3);
            for (int x = -14; x <= 14; x++) floor(x, z);
            for (int s : new int[] { -1, 1 }) {
                if (!crossing) {
                    // Side chapels, twin aisles and clerestory use the same six-block bay rhythm.
                    for (int y = 1; y <= 10; y++) {
                        if (panel < 2 && y >= 3 && y <= 9 - panel && (panel == 1 || y >= 7)) lancet(14 * s, y, z, bay);
                        else wall(14 * s, y, z);
                    }
                    for (int a = 7; a <= 14; a++) {
                        int h = 10 + (14 - a) / 2;
                        put(a * s, h, z, SLATE, 9);
                        if (a % 2 == 0) roof(a * s, h + 1, z, s > 0 ? 4 : 5);
                    }
                    for (int y = 13; y <= 22; y++) {
                        if (panel < 2 && y >= 15 && y <= 20 - panel && (panel == 1 || y >= 19))
                            lancet(6 * s, y, z, bay);
                        else wall(6 * s, y, z);
                    }
                    trim(6 * s, 21, z);
                    trim(14 * s, 10, z);
                    for (int a = 1; a <= 6; a++) roof(s * a, 29 - a, z, s > 0 ? 4 : 5);
                    // Arches between piers are hollow below their spring line.
                    for (int a : new int[] { 6, 10 }) {
                        int top = a == 6 ? 13 : 11;
                        int base = bay == 0 ? 1 : top - 1 - panel;
                        for (int y = base; y <= top; y++)
                            put(s * a, y, z, y == top - 4 ? MARBLE : LIMESTONE, y == top - 4 ? 8 : 2);
                    }
                    if (bay == 0) {
                        for (int a = 1; a <= 6; a++) {
                            trim(a * s, 22 - a, z);
                            trim(a * s, 23 - a, z);
                        }
                        buttress(s, z);
                        put(5 * s, 8, z, LIGHT, 0);
                    }
                }
            }
            if (!crossing) put(0, 29, z, SLATE, 9);
            if (bay == 0 && !crossing) {
                for (int y = 16; y <= 22; y++) put(0, y, z, IRON, 0);
                for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++)
                    if (Math.abs(dx) + Math.abs(dz) == 1) put(dx, 16, z + dz, LIGHT, 0);
            }
        }
        // Altar, choir steps and pews leave a continuous processional aisle.
        for (int x = -4; x <= 4; x++) for (int z = 12; z <= 19; z++) trim(x, 1, z);
        for (int x = -2; x <= 2; x++) put(x, 2, 16, MARBLE, 3);
        trim(0, 2, 15);
        for (int y = 3; y <= 8; y++) put(0, y, 15, GOLD, 0);
        for (int x = -1; x <= 1; x++) put(x, 7, 15, GOLD, 0);
        for (int s : new int[] { -1, 1 }) for (int z = 44; z <= 65; z += 3)
            for (int x = 3; x <= 5; x++) put(x * s, 1, z, "minecraft:spruce_stairs", 2);
    }

    private void buttress(int s, int z) {
        for (int y = 1; y <= 14; y++) {
            wall(16 * s, y, z);
            if (y < 9) wall(15 * s, y, z);
            if (y == 4 || y == 10) trim(17 * s, y, z);
        }
        finial(16 * s, 15, z);
        for (int a = 7; a <= 15; a++) {
            int y = 20 - (a - 6) * 2 / 3;
            wall(s * a, y, z);
            if (a % 3 != 0) trim(s * a, y - 1, z);
            if (a >= 12) wall(s * a, 12, z);
        }
        for (int y = 14; y <= 22; y++) wall(7 * s, y, z);
        finial(7 * s, 23, z);
    }

    private void chevet() {
        // Two semi-circular ambulatories enclosing a narrower, taller choir.
        for (int x = -16; x <= 16; x++) for (int z = 1; z < CHOIR; z++) {
            double radius = Math.hypot(x, CHOIR - z);
            int d = (int) Math.round(radius);
            int ray = (int) Math.round(8 * Math.atan2(x, CHOIR - z) / Math.PI);
            if (d <= 14) floor(x, z);
            if (d == 14 || d == 6 || d == 10) {
                int h = d == 6 ? 22 : 10;
                for (int y = 1; y <= h; y++) {
                    if (d == 10 && y < 8 && (x + z) % 4 != 0 || d == 6 && y < 12 && (x + z) % 3 != 0) continue;
                    if (y > h - 7 && y < h - 1 && (x + z) % 3 != 0) lancet(x, y, z, ray);
                    else wall(x, y, z);
                }
            }
            if (d <= 14) {
                int roofHeight = d <= 6 ? 29 - d : 10 + (14 - d) / 2;
                put(x, roofHeight, z, SLATE, 9);
                put(x, roofHeight - 1, z, SLATE, 9);
            }
            if (d == 14) trim(x, 10, z);
        }
        for (int i = -3; i <= 3; i++) {
            double angle = i * Math.PI / 8;
            int previousX = 0;
            for (int r = 6; r <= 17; r++) {
                int x = (int) Math.round(r * Math.sin(angle)), z = CHOIR - (int) Math.round(r * Math.cos(angle));
                int y = 21 - (r - 6) * 2 / 3;
                wall(x, y, z);
                trim(x, y - 1, z);
                if (r > 6 && previousX != x) wall(previousX, y, z);
                previousX = x;
                if (r == 17) {
                    for (int h = 1; h <= 14; h++) wall(x, h, z);
                    finial(x, 15, z);
                }
            }
        }
    }

    // face=0 west facade, +/-1 the two transept gables. u runs across the face.
    private void face(int side, int u, int y, int depth, String id, int meta) {
        if (side == 0) put(u, y, depth, id, meta);
        else put(side * depth, y, CROSS + u, id, meta);
    }

    private void rose(int side, int height, int depth) {
        for (int u = -5; u <= 5; u++) for (int v = -5; v <= 5; v++) {
            double r = Math.hypot(u, v), phase = 12 * Math.atan2(v, u);
            if (r > 5.6) continue;
            int y = height + v;
            if (r > 4.65) face(side, u, y, depth + 1, MARBLE, 8);
            else {
                boolean spoke = r < .6 || Math.cos(phase) > .78;
                int color = r < 1.6 ? 4 : r < 3.4 ? 14 : (Math.sin(phase) > .0 ? 3 : 11);
                face(side, u, y, depth, GLASS, color);
                if (spoke) face(side, u, y, depth + 1, r < .6 ? GOLD : IRON, 0);
                if (r < 1.4 || r > 3.6 && r < 4.2) face(side, u, y, depth - 1, LIGHT, 0);
            }
        }
    }

    private void transept() {
        for (int s : new int[] { -1, 1 }) {
            for (int a = 0; a <= 17; a++) for (int u = -6; u <= 6; u++) {
                int x = a * s, z = CROSS + u;
                int roofHeight = 29 - Math.abs(u);
                if (a > 14) floor(x, z);
                if (a >= 6 && Math.abs(u) == 6) for (int y = 1; y <= 22; y++) {
                    if (a % 4 != 0 && ((y > 3 && y < 10) || (y > 13 && y < 20))) lancet(x, y, z, a);
                    else wall(x, y, z);
                }
                if (a >= Math.abs(u)) {
                    if (u == 0) put(x, 29, z, SLATE, 9);
                    else roof(x, roofHeight, z, u > 0 ? 2 : 3);
                } else roof(x, 29 - a, z, s > 0 ? 4 : 5);
                if (a == 17) {
                    for (int y = 1; y < roofHeight; y++) {
                        if (Math.abs(u) < 2 && y < 8 - Math.abs(u)) continue;
                        if (y == 9 || y == 21 || y == roofHeight - 1) trim(x, y, z);
                        else if (y >= 22 && Math.abs(u) < 2 && y < 27) lancet(x, y, z, u);
                        else wall(x, y, z);
                    }
                }
            }
            rose(s, 15, 17);
            for (int u : new int[] { -6, 6 }) {
                for (int y = 1; y <= 24; y++) {
                    wall(18 * s, y, CROSS + u);
                    if (y < 7 || y == 10 || y == 21) trim(19 * s, y, CROSS + u);
                }
                finial(18 * s, 25, CROSS + u);
                put(20 * s, 6, CROSS + u, MARBLE, 8);
            }
            for (int u = -4; u <= 4; u++) {
                trim(18 * s, 10 - Math.abs(u), CROSS + u);
                if (Math.abs(u) == 4) for (int y = 1; y <= 5; y++) wall(18 * s, y, CROSS + u);
            }
        }
    }

    private void portal(int c) {
        for (int dx = -4; dx <= 4; dx++) {
            int x = c + dx, d = Math.abs(dx);
            for (int y = 1; y <= 10; y++) {
                if (d <= 1 && y < 7 - d) {
                    for (int z = 74; z <= 78; z++) blocks.remove(x + 20, y, z);
                    continue;
                }
                if (d == 2 && y <= 5) put(x, y, 74, WOOD, 5);
                else if (y == 7 - d) put(x, y, 74, MARBLE, 3);
                else if (y >= 7 - d && y <= 10 - d && d < 3) lancet(x, y, 74, d);
                else wall(x, y, 74);
            }
            for (int j = 0; j < 3; j++) {
                int height = 8 + j - d;
                if (d <= 2 + j) {
                    put(x, height, 75 + j, MARBLE, j == 1 ? 8 : 5);
                    put(x, height - 1, 75 + j, LIMESTONE, 2);
                }
                if (d == 2 + j)
                    for (int y = 1; y < height; y++) put(x, y, 75 + j, y == 5 ? MARBLE : LIMESTONE, y == 5 ? 3 : 2);
            }
        }
    }

    private void front() {
        for (int x = -15; x <= 15; x++) {
            int d = Math.abs(x);
            for (int z = 74; z <= 78; z++) floor(x, z);
            for (int y = 1; y <= 28; y++) {
                if (y == 10 || y == 14 || y == 25 || y == 28) {
                    trim(x, y, 75);
                    trim(x, y, 74);
                } else if (y >= 26) {
                    if (x % 2 == 0) wall(x, y, 74);
                    else put(x, y, 74, IRON, 0);
                } else wall(x, y, 74);
            }
            // Gallery of Kings: recessed fine mullions and gilded caps between stone belt courses.
            for (int y = 11; y <= 13; y++) {
                if (x % 2 == 0) put(x, y, 76, MARBLE, y == 13 ? 8 : 5);
                else if (y == 11) blocks
                    .micro(20 + x, y, 76, part(IVORY, 0, 3, 0, 4, 13, 3, 13), part(IVORY, 0, 5, 3, 6, 11, 16, 11));
                else if (y == 12)
                    blocks.micro(20 + x, y, 76, part(IVORY, 0, 4, 0, 5, 12, 7, 12), part(GOLD, 0, 5, 7, 6, 11, 10, 11));
                else put(x, y, 75, MARBLE, 3);
            }
            if (d >= 7 && d <= 13) {
                int delta = Math.abs(d - 10);
                for (int y = 16; y <= 23; y++) {
                    if (delta > 0 && y <= 23 - Math.abs(delta - 2)) lancet(x, y, 74, d);
                    else trim(x, y, 75);
                }
            }
            if (x % 2 == 0) put(x, 29, 75, MARBLE, 8);
        }
        for (int c : new int[] { -10, 0, 10 }) portal(c);
        rose(0, 20, 74);
        for (int s : new int[] { -1, 1 }) {
            for (int d : new int[] { 5, 15 }) {
                for (int y = 1; y <= 28; y++) {
                    for (int z = 75; z <= (y < 10 ? 78 : y < 15 ? 77 : 76); z++)
                        put(s * d, y, z, y % 5 == 0 ? MARBLE : LIMESTONE, y % 5 == 0 ? 8 : 2);
                }
                finial(s * d, 29, 76);
            }
            tower(s);
        }
    }

    private void tower(int side) {
        int c = side * 10;
        for (int dx = -5; dx <= 5; dx++) for (int dz = -5; dz <= 5; dz++) {
            int x = c + dx, z = 70 + dz, d = Math.max(Math.abs(dx), Math.abs(dz)),
                u = Math.min(Math.abs(dx), Math.abs(dz));
            if (d <= 4) {
                put(x, 28, z, STONE, 0);
                put(x, 40, z, SLATE, 9);
                if (d == 4 && u >= 1 && u <= 3) for (int y = 30; y <= 38; y++) put(x, y, z, WOOD, 5);
            }
            if (d != 5) continue;
            if (dx * side == 5 || dz == -5 && Math.abs(x) > 6) for (int y = 1; y <= 28; y++) {
                if (u > 0 && u < 4 && y > 15 && y < 23) lancet(x, y, z, u);
                else wall(x, y, z);
            }
            for (int y = 29; y <= 40; y++) {
                if (u >= 1 && u <= 3 && y >= 30 && y <= 39 - Math.abs(u - 2)) {
                    if ((y & 1) == 0) put(x, y, z, IRON, 0);
                } else if (y == 29 || y == 40 || u == 0) trim(x, y, z);
                else wall(x, y, z);
            }
            put(x, 41, z, MARBLE, 3);
            if (u % 2 == 1) put(x, 42, z, MARBLE, 5);
            else put(x, 42, z, IRON, 0);
            if (u == 5) {
                for (int y = 29; y <= 40; y++) trim(x, y, z + Integer.signum(dz));
                put(x, 43, z, MARBLE, 8);
            }
        }
    }

    private void fleche() {
        for (int y = 28; y <= 52; y++) {
            int radius = y < 32 ? 4 : y < 35 ? 3 : y < 40 ? 2 : y < 46 ? 1 : 0;
            for (int x = -radius; x <= radius; x++) for (int z = -radius; z <= radius; z++) {
                long ring = Math.round(Math.hypot(x, z));
                if (ring != radius && !(ring == radius - 1 && (y == 31 || y == 34 || y == 39 || y == 45))) continue;
                if (y == 31 || y == 35 || y == 40) put(x, y, CROSS + z, MARBLE, 3);
                else if (y >= 32 && y <= 39 && x != 0 && z != 0) put(x, y, CROSS + z, IRON, 0);
                else put(x, y, CROSS + z, SLATE, 9);
            }
        }
        for (int s : new int[] { -1, 1 }) {
            for (int a = 3; a <= 5; a++) for (int y = 30 - a; y <= 42 - a * 2; y++) {
                put(a * s, y, CROSS, IRON, 0);
                put(0, y, CROSS + a * s, IRON, 0);
            }
            put(s, 54, CROSS, GOLD, 0);
        }
        for (int y = 53; y <= 56; y++) put(0, y, CROSS, GOLD, 0);
    }
}
