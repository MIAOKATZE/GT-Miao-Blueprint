// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.hologram;

import java.io.File;

import net.minecraft.block.material.Material;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.util.MathHelper;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.common.config.Configuration;

import com.github.bsideup.jabel.Desugar;
import com.miaokatze.gtmb.main.GTMiaoBlueprint;

import gregtech.api.util.GTUtility;

/** Server-side return to the player's recorded position, independent of the projection anchor. */
public final class HologramOrderTeleport {

    private static final int RADIUS = 3;
    private static boolean allowed = true;

    private HologramOrderTeleport() {}

    public static void configure(File file) {
        try {
            Configuration config = new Configuration(file);
            allowed = config
                .get(
                    "orders",
                    "allowTeleport",
                    true,
                    "Allow free return to completed blueprint orders, including across dimensions. Restart to apply.")
                .getBoolean(true);
            if (config.hasChanged()) config.save();
        } catch (RuntimeException failure) {
            allowed = false;
            GTMiaoBlueprint.LOG.warn("Could not read blueprint order settings. Return teleport disabled", failure);
        }
    }

    static boolean enabled() {
        return allowed;
    }

    /** Only the owner of an accepted, completed order can request this. All coordinates come from its server record. */
    static String returnTo(EntityPlayerMP player, int dimension, double x, double y, double z, float yaw, float pitch) {
        if (!enabled()) return "orders.return.disabled";
        if (player == null || player.playerNetServerHandler == null
            || !player.isEntityAlive()
            || player.isPlayerSleeping()
            || player.ridingEntity != null
            || player.riddenByEntity != null) return "orders.return.busy";
        try {
            if (!DimensionManager.isDimensionRegistered(dimension)) return "orders.return.dimension";
            WorldServer world = player.mcServer.worldServerForDimension(dimension);
            if (world == null || world.provider.dimensionId != dimension) return "orders.return.dimension";
            if (!Float.isFinite(yaw) || !Float.isFinite(pitch) || !inside(world, x, y, z))
                return "orders.return.unsafe";

            // Only the recorded chunk is requested. The search must not generate neighboring terrain.
            world.theChunkProviderServer.loadChunk(MathHelper.floor_double(x) >> 4, MathHelper.floor_double(z) >> 4);
            Spot spot = landing(world, player, x, y, z);
            if (spot == null) return "orders.return.unsafe";
            if (player.dimension != dimension) {
                if (!GTUtility.moveEntityToDimensionAtCoords(player, dimension, spot.x, spot.y, spot.z))
                    return "orders.return.failed";
            } else player.closeScreen();
            if (player.worldObj != world || player.dimension != dimension) return "orders.return.failed";
            player.playerNetServerHandler.setPlayerLocation(spot.x, spot.y, spot.z, yaw, pitch);
            player.motionX = player.motionY = player.motionZ = 0;
            player.fallDistance = 0;
            world.getPlayerManager()
                .updatePlayerPertinentChunks(player);
            return "";
        } catch (RuntimeException | LinkageError failure) {
            GTMiaoBlueprint.LOG.warn("Could not return to the blueprint order location", failure);
            return "orders.return.failed";
        }
    }

    @Desugar
    record Spot(double x, double y, double z) {}

    private static boolean inside(WorldServer world, double x, double y, double z) {
        return Double.isFinite(x) && Double.isFinite(y)
            && Double.isFinite(z)
            && HologramWorldFlow.worldPosition(
                MathHelper.floor_double(x),
                MathHelper.floor_double(y),
                MathHelper.floor_double(z),
                world.getHeight());
    }

    /** Preserve fractional standing positions. If blocked, choose the nearest safe block center in a small sphere. */
    static Spot landing(WorldServer world, EntityPlayerMP player, double x, double y, double z) {
        if (!inside(world, x, y, z)) return null;
        if (safe(world, player, x, y, z)) return new Spot(x, y, z);
        Spot best = null;
        double distance = RADIUS * RADIUS;
        int bx = MathHelper.floor_double(x), by = MathHelper.floor_double(y), bz = MathHelper.floor_double(z);
        for (int dy = -RADIUS; dy <= RADIUS; dy++) {
            for (int dx = -RADIUS; dx <= RADIUS; dx++) {
                for (int dz = -RADIUS; dz <= RADIUS; dz++) {
                    double px = bx + dx + .5, py = by + dy, pz = bz + dz + .5;
                    double d = (px - x) * (px - x) + (py - y) * (py - y) + (pz - z) * (pz - z);
                    if (d <= distance && safe(world, player, px, py, pz)) {
                        best = new Spot(px, py, pz);
                        distance = d;
                    }
                }
            }
        }
        return best;
    }

    private static boolean safe(WorldServer world, EntityPlayerMP player, double x, double y, double z) {
        double radius = player.width * .5;
        AxisAlignedBB box = AxisAlignedBB
            .getBoundingBox(x - radius, y, z - radius, x + radius, y + player.height, z + radius);
        if (!inside(world, box.minX, y - .05, box.minZ) || !inside(world, box.maxX, box.maxY, box.maxZ)) return false;
        for (int ix = MathHelper.floor_double(box.minX); ix <= MathHelper.floor_double(box.maxX); ix++) {
            for (int iz = MathHelper.floor_double(box.minZ); iz <= MathHelper.floor_double(box.maxZ); iz++) {
                if (!world.blockExists(ix, MathHelper.floor_double(y), iz)) return false;
                for (int iy = MathHelper.floor_double(y - .05); iy <= MathHelper.floor_double(box.maxY); iy++) {
                    var block = world.getBlock(ix, iy, iz);
                    Material material = block.getMaterial();
                    if (material.isLiquid() || material == Material.fire
                        || material == Material.cactus
                        || material == Material.portal
                        || material == Material.web
                        || block.isBurning(world, ix, iy, iz)) return false;
                }
            }
        }
        // The lower probe only accepts block support. An entity underfoot is not a safe floor.
        return !world.func_147461_a(box.getOffsetBoundingBox(0, -.05, 0))
            .isEmpty() && world.getCollidingBoundingBoxes(player, box)
                .isEmpty()
            && world.checkNoEntityCollision(box, player);
    }
}
