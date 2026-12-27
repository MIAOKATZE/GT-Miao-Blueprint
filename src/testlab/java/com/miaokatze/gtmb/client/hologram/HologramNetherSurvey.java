// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.hologram.TestLabCommonOps.require;
import static com.miaokatze.gtmb.hologram.TestLabCommonOps.requirePlatform;
import static com.miaokatze.gtmb.hologram.TestLabCommonOps.transfer;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.network.play.server.S09PacketHeldItemChange;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.WorldServer;

import com.miaokatze.gtmb.testlab.TestLabLease;
import com.miaokatze.miaokatzecore.testlab.LabWorldPolicy;

/** Unmodified Nether viewpoints and a walkable cave mouth. Runs only on the private integrated server thread. */
final class HologramNetherSurvey {

    static final int LOW = 6, OPEN = 7, RETURN = 8, WALK = 9;
    private static final int WIDTH = 48, MAX_WALK = 20;
    private static final int[] CENTERS = { 0, 7, -7 };

    private int chunks, site;
    private Spot low, open;
    private double x, y, z;
    private float yaw, pitch;
    private ItemStack projector;
    private Runnable release;
    int slot;
    int walkX, walkY, walkZ, walkDX, walkDZ, walkLength, walkLow, walkHigh;
    private final int[] gaps = new int[WIDTH];
    private int walkLine, walkScore = Integer.MIN_VALUE;

    static final class Spot {

        final int x, y, z, clearance, score;

        Spot(int x, int y, int z, int clearance, int score) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.clearance = clearance;
            this.score = score;
        }
    }

    Spot spot(boolean second) {
        return second ? open : low;
    }

    boolean away() {
        return projector != null;
    }

    boolean visit(int stage, EntityPlayerMP actor, WorldServer home) {
        WorldServer hell = MinecraftServer.getServer()
            .worldServerForDimension(-1);
        require(
            LabWorldPolicy.owns(hell) && hell.provider.dimensionId == -1 && hell.provider.isHellWorld,
            "Expected the registered Nether");
        if (stage == LOW || stage == WALK) {
            require(actor.worldObj == home && !away(), "Lost departure world");
            // Generate a bounded set, one chunk per tick. Search the populated interior only.
            int columns = stage == WALK ? CENTERS.length : 2;
            int cx = CENTERS[site % columns], cz = CENTERS[site / columns];
            if (chunks < 25) {
                // A provide request can silently give EmptyChunk when no player is in this dimension.
                requirePlatform(hell, (cx + chunks % 5 - 2) * 16 + 8, (cz + chunks / 5 - 2) * 16 + 8);
                chunks++;
                return false;
            }
            if (stage == WALK) {
                if (!walkSite(hell, cx * 16, cz * 16)) return false;
            } else {
                for (int a = -20; a <= 20; a += 2)
                    for (int b = -20; b <= 20; b += 2) survey(hell, cx * 16 + a, cz * 16 + b);
                if ((low == null || open == null) && ++site < 4) {
                    chunks = 0;
                    return false;
                }
                require(
                    low != null && open != null,
                    "No safe native Nether sites, low=" + (low != null) + " open=" + (open != null));
            }
            x = actor.posX;
            y = actor.posY;
            z = actor.posZ;
            yaw = actor.rotationYaw;
            pitch = actor.rotationPitch;
            slot = actor.inventory.currentItem;
            projector = actor.getHeldItem();
            require(away(), "Missing projector");
            release = TestLabLease.pinReturn(home, (int) Math.floor(x), (int) Math.floor(z));
        } else {
            require(stage == OPEN && actor.worldObj == hell && away(), "Unexpected Nether transition");
        }
        Spot s = stage == WALK ? new Spot(walkX, walkY, walkZ, walkLow, walkScore) : spot(stage == OPEN);
        requirePlatform(hell, s.x, s.z);
        require(safe(hell, s.x, s.y, s.z), "Nether footing changed");
        transfer(actor, hell, s.x + .5, s.y, s.z + .5);
        equip(actor);
        require(actor.worldObj == hell, "Nether transfer rejected");
        return true;
    }

    void back(EntityPlayerMP actor, WorldServer home) {
        if (!away()) return;
        try {
            require(
                actor.worldObj == home || actor.dimension == -1 && LabWorldPolicy.owns(actor.worldObj),
                "Unexpected return world");
            actor.rotationYaw = yaw;
            actor.rotationPitch = pitch;
            requirePlatform(home, (int) Math.floor(x), (int) Math.floor(z));
            transfer(actor, home, x, y, z);
            equip(actor);
            require(actor.worldObj == home, "Failed to return from Nether");
            projector = null;
        } finally {
            if (release != null) release.run();
            release = null;
        }
    }

    private void equip(EntityPlayerMP actor) {
        require(actor.inventory.getStackInSlot(slot) == projector, "Projector changed during visit");
        actor.inventory.currentItem = slot;
        actor.playerNetServerHandler.sendPacket(new S09PacketHeldItemChange(slot));
    }

    private boolean walkSite(WorldServer hell, int cx, int cz) {
        // Scan both axes, eight lines per tick. No writes, tunnelling or terrain replacement.
        for (int line = 0; line < 8 && walkLine < 2 * WIDTH; line++, walkLine++) {
            int at = walkLine % WIDTH - WIDTH / 2;
            if (walkLine < WIDTH) scanLine(hell, cx - WIDTH / 2, cz + at, 1, 0);
            else scanLine(hell, cx + at, cz - WIDTH / 2, 0, 1);
        }
        if (walkLine < 2 * WIDTH) return false;
        if (walkScore < 1000 && ++site < CENTERS.length * CENTERS.length) {
            walkLine = chunks = 0;
            return false;
        }
        require(walkLength != 0, "No continuous safe native Nether passage");
        // A shorter fallback may have come from an earlier site. Reload and recheck the whole route.
        for (int i = 0; i <= walkLength; i++) {
            int a = walkX + i * walkDX, b = walkZ + i * walkDZ;
            requirePlatform(hell, a, b);
            int height = clearance(hell, a, walkY, b);
            require(
                height >= 3 && (i != 0 || height == walkLow) && (i != walkLength || height == walkHigh),
                "Nether route changed at " + i);
        }
        return true;
    }

    private void scanLine(WorldServer hell, int a, int b, int dx, int dz) {
        for (int foot = 33; foot < 116; foot++) {
            int start = 0;
            for (int i = 0; i < WIDTH; i++) {
                gaps[i] = clearance(hell, a + dx * i, foot, b + dz * i);
                if (gaps[i] == 0) {
                    start = i + 1;
                    continue;
                }
                for (int j = Math.max(start, i - MAX_WALK); j <= i - 7; j++) {
                    int sign = gaps[i] > gaps[j] ? 1 : -1;
                    int from = sign > 0 ? j : i, to = sign > 0 ? i : j;
                    // Require a sustained change on both sides, not a single low stalactite or skylight.
                    int lowSide = Math.max(gaps[from], Math.max(gaps[from + sign], gaps[from + 2 * sign]));
                    int highSide = Math.min(gaps[to], Math.min(gaps[to - sign], gaps[to - 2 * sign]));
                    if (highSide < lowSide + 4) continue;
                    boolean mouth = lowSide <= 9 && highSide >= 15 && highSide - lowSide >= 9 && i - j >= 12;
                    int score = (mouth ? 1000 : 0) + 6 * (i - j)
                        + 4 * Math.min(highSide - lowSide, 25)
                        - 3 * Math.abs(lowSide - 5);
                    if (score <= walkScore) continue;
                    walkScore = score;
                    walkX = a + from * dx;
                    walkY = foot;
                    walkZ = b + from * dz;
                    walkDX = sign * dx;
                    walkDZ = sign * dz;
                    walkLength = i - j;
                    walkLow = gaps[from];
                    walkHigh = gaps[to];
                }
            }
        }
    }

    private static int clearance(WorldServer world, int x, int foot, int z) {
        if (!safe(world, x, foot, z)) return 0;
        int roof = foot + 3;
        while (roof < 128 && world.getBlock(x, roof, z) == Blocks.air) roof++;
        return roof < 128 && world.getBlock(x, roof, z)
            .isOpaqueCube() ? roof - foot : 0;
    }

    private void survey(WorldServer world, int a, int b) {
        for (int foot = 33; foot < 116; foot++) {
            int gap = clearance(world, a, foot, b);
            if (gap == 0) continue;
            int space = 0, lava = 0;
            for (int i = a - 10; i <= a + 10; i += 2) for (int j = b - 10; j <= b + 10; j += 2) {
                if (world.getBlock(i, foot + 1, j) != Blocks.air) continue;
                space++;
                if (world.getBlock(i, 31, j) == Blocks.lava && world.getBlock(i, 32, j) == Blocks.air) lava++;
            }
            if (gap <= 7) {
                int score = space - Math.abs(gap - 5) * 6 - Math.abs(foot - 70) / 2;
                if (low == null || score > low.score) low = new Spot(a, foot, b, gap, score);
            } else if (gap >= 14) {
                int score = space + lava * 3 - Math.abs(foot - 40) - Math.abs(gap - 30) / 2;
                if (open == null || score > open.score) open = new Spot(a, foot, b, gap, score);
            }
        }
    }

    private static boolean safe(WorldServer w, int x, int y, int z) {
        if (w.getBlock(x, y - 1, z) != Blocks.netherrack || w.getBlock(x, y, z) != Blocks.air) return false;
        for (int a = x - 1; a <= x + 1; a++) for (int b = z - 1; b <= z + 1; b++)
            for (int c = y; c < y + 3; c++) if (w.getBlock(a, c, b) != Blocks.air) return false;
        return true;
    }
}
