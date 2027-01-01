// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.hologram;

import java.io.IOException;
import java.util.UUID;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.nbt.NBTTagCompound;

/** The projection anchor describes a client preview. Only a server-recorded player position may move the player. */
public final class HologramOrderRecovery {

    private HologramOrderRecovery() {}

    private static boolean uuid(String id) {
        if (id == null || id.length() != 36) return false;
        try {
            return UUID.fromString(id)
                .toString()
                .equals(id);
        } catch (IllegalArgumentException malformed) {
            return false;
        }
    }

    /** No file names, item tags, settings or client-provided teleport destinations on the wire. */
    public static boolean valid(NBTTagCompound snapshot) {
        if (snapshot == null || !uuid(snapshot.getString("id"))
            || !snapshot.hasKey("locked", 1)
            || !snapshot.hasKey("voucher", 1)
            || !snapshot.hasKey("previewOnly", 1)
            || !snapshot.hasKey("previewCopies", 3)
            || snapshot.getInteger("previewCopies") < 1
            || !snapshot.hasKey("x", 3)
            || !snapshot.hasKey("y", 3)
            || !snapshot.hasKey("z", 3)
            || !snapshot.hasKey("sha", 8)
            || !snapshot.hasKey("name", 8)
            || snapshot.getString("name")
                .length() > 96
            || !snapshot.hasKey("icon", 10)
            || snapshot.func_150296_c()
                .size() != 12)
            return false;
        var icon = snapshot.getCompoundTag("icon");
        if (!icon.hasNoTags() && (icon.func_150296_c()
            .size() != 3 || !icon.hasKey("id", 2)
            || !icon.hasKey("Count", 1)
            || icon.getByte("Count") != 1
            || !icon.hasKey("Damage", 2))) return false;
        return switch (snapshot.getString("kind")) {
            case "site" -> snapshot.getBoolean("locked") && snapshot.getString("sha")
                .isEmpty();
            case "blueprint", "structure" -> snapshot.getString("sha")
                .matches("[0-9a-f]{64}");
            default -> false;
        };
    }

    static NBTTagCompound context(EntityPlayerMP player, NBTTagCompound snapshot) {
        var result = new NBTTagCompound();
        result.setInteger("dimension", player.dimension);
        result.setDouble("px", player.posX);
        result.setDouble("py", player.posY);
        result.setDouble("pz", player.posZ);
        result.setFloat("yaw", player.rotationYaw);
        result.setFloat("pitch", player.rotationPitch);
        if (snapshot == null || snapshot.hasNoTags()) return result;
        if (!valid(snapshot)) throw new IllegalArgumentException("Invalid order preview");
        result.setTag("snapshot", snapshot.copy());
        result.setString("kind", snapshot.getString("kind"));
        result.setString("name", snapshot.getString("name"));
        result.setTag(
            "icon",
            snapshot.getCompoundTag("icon")
                .copy());
        result.setInteger("count", snapshot.getInteger("previewCopies"));
        result.setInteger("previewCopies", snapshot.getInteger("previewCopies"));
        result.setBoolean("previewOnly", snapshot.getBoolean("previewOnly"));
        return result;
    }

    static boolean matches(NBTTagCompound context, String token, int dimension) {
        return uuid(token) && token.equals(context.getString("resumeToken"))
            && (!context.getCompoundTag("snapshot")
                .getBoolean("locked") || context.getInteger("dimension") == dimension);
    }

    static boolean hasReturnPoint(NBTTagCompound context) {
        return context.hasKey("dimension", 3) && context.hasKey("px", 6)
            && context.hasKey("py", 6)
            && context.hasKey("pz", 6)
            && context.hasKey("yaw", 5)
            && context.hasKey("pitch", 5);
    }

    /** The owner has already been authenticated by the same projector endpoint as the order centre. */
    static void handle(EntityPlayerMP player, String operation, String orderId, String token, NBTTagCompound reply)
        throws IOException {
        var owner = player.getUniqueID();
        var record = HologramOrderBook.find(owner, orderId);
        if (record == null || record.getBoolean("active") || !"complete".equals(record.getString("state"))) {
            reply.setString("statusKey", "order.snapshot.unavailable");
            return;
        }
        var context = record.getCompoundTag("context");
        var snapshot = context.getCompoundTag("snapshot");
        if (!valid(snapshot) || !hasReturnPoint(context)) {
            reply.setString("statusKey", "order.snapshot.unavailable");
            return;
        }
        if ("resumeAck".equals(operation)) {
            if (matches(context, token, player.dimension) && HologramOrderBook.confirm(owner, orderId)) {
                reply.setTag("discardSnapshot", snapshot.copy());
            } else reply.setString("statusKey", "order.snapshot.unavailable");
            return;
        }
        if (!"resume".equals(operation) || HologramWorkspace.legacyConstructionRefusal(player) != null
            || HologramDemolition.active(player)) {
            reply.setString("statusKey", "order.snapshot.busy");
            return;
        }
        boolean locked = snapshot.getBoolean("locked");
        int dimension = locked ? context.getInteger("dimension") : player.dimension;
        boolean returned = context.hasKey("resumeToken", 8);
        if (locked && (returned || !HologramOrderTeleport.enabled()) && player.dimension != dimension) {
            reply.setString("statusKey", returned ? "order.snapshot.dimension" : "orders.return.disabled");
            return;
        }
        // Persist the attempt before moving. A lost confirmation can replay the preview, never the free trip.
        context.setString(
            "resumeToken",
            UUID.randomUUID()
                .toString());
        HologramOrderBook.save(owner, record);
        if (locked && !returned && HologramOrderTeleport.enabled()) {
            String failure = HologramOrderTeleport.returnTo(
                player,
                dimension,
                context.getDouble("px"),
                context.getDouble("py"),
                context.getDouble("pz"),
                context.getFloat("yaw"),
                context.getFloat("pitch"));
            if (!failure.isEmpty()) {
                context.removeTag("resumeToken");
                HologramOrderBook.save(owner, record);
                reply.setString("statusKey", failure);
                return;
            }
        }
        reply.setTag("resumeSnapshot", snapshot.copy());
        reply.setString("resumeOrder", orderId);
        reply.setString("resumeToken", context.getString("resumeToken"));
        reply.setInteger("resumeDimension", dimension);
    }
}
