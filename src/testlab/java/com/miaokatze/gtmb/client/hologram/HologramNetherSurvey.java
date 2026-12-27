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

/** Two real, unmodified Nether locations in the temporary integrated save. Runs only on the server thread. */
final class HologramNetherSurvey {

    static final int LOW = 6, OPEN = 7, RETURN = 8;

    private int chunks, site;
    private Spot low, open;
    private double x, y, z;
    private float yaw, pitch;
    private ItemStack projector;
    private Runnable release;
    int slot;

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
        if (stage == LOW) {
            require(actor.worldObj == home && !away(), "Lost departure world");
            // Generate a bounded set, one chunk per tick. Search the populated interior only.
            int cx = site % 2 * 7;
            int cz = site / 2 * 7;
            if (chunks < 25) {
                // A provide request can silently give EmptyChunk when no player is in this dimension.
                requirePlatform(hell, (cx + chunks % 5 - 2) * 16 + 8, (cz + chunks / 5 - 2) * 16 + 8);
                chunks++;
                return false;
            }
            for (int a = -20; a <= 20; a += 2)
                for (int b = -20; b <= 20; b += 2) survey(hell, cx * 16 + a, cz * 16 + b);
            if ((low == null || open == null) && ++site < 4) {
                chunks = 0;
                return false;
            }
            require(
                low != null && open != null,
                "No safe native Nether sites, low=" + (low != null) + " open=" + (open != null));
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
        Spot s = spot(stage == OPEN);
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

    private void survey(WorldServer world, int a, int b) {
        for (int foot = 33; foot < 116; foot++) {
            if (world.getBlock(a, foot - 1, b) != Blocks.netherrack || !safe(world, a, foot, b)) continue;
            int roof = foot + 3;
            while (roof < 128 && world.getBlock(a, roof, b) == Blocks.air) roof++;
            if (roof >= 128 || !world.getBlock(a, roof, b)
                .isOpaqueCube()) continue;
            int gap = roof - foot;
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
        if (w.getBlock(x, y - 1, z) != Blocks.netherrack) return false;
        for (int a = x - 1; a <= x + 1; a++) for (int b = z - 1; b <= z + 1; b++)
            for (int c = y; c < y + 3; c++) if (w.getBlock(a, c, b) != Blocks.air) return false;
        return true;
    }
}
