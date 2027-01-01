// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.hologram;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import net.minecraft.nbt.NBTTagCompound;

import com.github.bsideup.jabel.Desugar;
import com.miaokatze.gtmb.hologram.HologramNativeLocalConstruction.Prepared;
import com.miaokatze.gtmb.hologram.HologramWorkspace.ActionEndpoint;
import com.miaokatze.gtmb.hologram.gtnb.NativeBlueprintDefinition;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;

/** A read-only borrow of the exact prepared projection. No construction intent, payment or workflow session. */
public final class HologramProjectionRequests {

    private static final Map<ActionEndpoint, HologramProjectionRequests> pending = new LinkedHashMap<>();
    private static volatile Local integrated;

    @Desugar
    private record Local(ActionEndpoint owner, UUID id, String sha, Prepared source) {}

    /** Integrated placement has no upload. Only the local host can supply its own verified viewport. */
    @SideOnly(Side.CLIENT)
    public static UUID offer(Prepared source, String sha) {
        var client = net.minecraft.client.Minecraft.getMinecraft();
        var server = client.getIntegratedServer();
        if (server == null || server != net.minecraft.server.MinecraftServer.getServer()
            || !client.isIntegratedServerRunning()
            || client.thePlayer == null
            || source == null) return null;
        var owner = HologramWorkspace.integratedActionEndpoint(client.thePlayer.getUniqueID(), server.getServerOwner());
        if (owner == null) return null;
        var id = UUID.randomUUID();
        integrated = new Local(owner, id, sha, source);
        return id;
    }

    @SideOnly(Side.CLIENT)
    public static void release(UUID id) {
        var local = integrated;
        if (local != null && local.id.equals(id)) integrated = null;
    }

    static boolean valid(NBTTagCompound tag) {
        boolean order = "order".equals(tag.getString("operation"));
        if ((!order && !"stock".equals(tag.getString("operation"))) || order != tag.hasKey("snapshot", 10)
            || tag.getTagList("items", 10)
                .tagCount() != 0
            || !tag.getString("order")
                .isEmpty())
            return false;
        var p = tag.getCompoundTag("projection");
        if (p.func_150296_c()
            .size() != 8 || !p.hasKey("anchor", 11)
            || !p.hasKey("pose", 11)
            || !p.hasKey("bindings", 11)
            || !p.hasKey("voucher", 1)
            || !p.hasKey("preview", 1)
            || !p.hasKey("copies", 3)
            || p.getInteger("copies") < 1
            || !p.getString("sha")
                .matches("[0-9a-f]{64}")
            || !HologramSavedBindingChoices.valid(p.getIntArray("bindings"))) return false;
        try {
            if (!UUID.fromString(p.getString("source"))
                .toString()
                .equals(p.getString("source"))) return false;
        } catch (IllegalArgumentException invalid) {
            return false;
        }
        int[] anchor = p.getIntArray("anchor"), pose = p.getIntArray("pose");
        if (pose.length > HologramPreviewPose.MAX_RECIPE_LENGTH || anchor.length != 0 && anchor.length != 3)
            return false;
        for (int axis : pose) if (axis != 0 && axis != 1) return false;
        if (!p.getBoolean("preview") && (p.getInteger("copies") != 1 || anchor.length != 3)) return false;
        if (!order) return true;
        var s = tag.getCompoundTag("snapshot");
        return s.getBoolean("previewOnly") == p.getBoolean("preview")
            && s.getInteger("previewCopies") == p.getInteger("copies")
            && s.getBoolean("voucher") == p.getBoolean("voucher")
            && s.getString("sha")
                .equals(p.getString("sha"))
            && s.getBoolean("locked") == (anchor.length == 3)
            && (anchor.length == 0
                || anchor[0] == s.getInteger("x") && anchor[1] == s.getInteger("y") && anchor[2] == s.getInteger("z"));
    }

    private final ActionEndpoint endpoint;
    private final NBTTagCompound tag;
    private final UUID source;
    private final String sha;
    private final Prepared prepared;
    private final HologramMaterials.Settings settings;
    private final NativeBlueprintDefinition.Lease lease;
    private HologramProjectionQuote calculation;

    private HologramProjectionRequests(ActionEndpoint endpoint, NBTTagCompound tag) {
        this.endpoint = endpoint;
        this.tag = tag;
        var p = tag.getCompoundTag("projection");
        source = UUID.fromString(p.getString("source"));
        sha = p.getString("sha");
        prepared = currentSource();
        settings = HologramMaterialStockWire.decode(tag.getInteger("sources"));
        lease = prepared == null ? null
            : prepared.source.definition()
                .retain();
    }

    private Prepared currentSource() {
        if (!HologramWorkspace.currentActionEndpoint(endpoint) || !HologramMaterialStockWire.ownsTool(endpoint, tag)
            || !endpoint.player.capabilities.allowEdit
            || tag.getInteger("sources") != HologramProjectedMainPolicy
                .structurePlacementKey(HologramMaterials.read(endpoint.player.getHeldItem()), true))
            return null;
        var local = integrated;
        if (local != null && local.owner == endpoint && local.id.equals(source) && local.sha.equals(sha))
            return local.source;
        return HologramPrivateNativeServer.preview(endpoint, source, sha);
    }

    static void enqueue(ActionEndpoint endpoint, NBTTagCompound tag) {
        var previous = pending.get(endpoint);
        if (previous != null && previous.tag.hasKey("snapshot", 10) || previous == null && pending.size() >= 32) {
            reject(endpoint, tag, "stock.request_busy");
            return;
        }
        var next = new HologramProjectionRequests(endpoint, tag);
        if (next.prepared == null) {
            reject(endpoint, tag, "stock.owner_changed");
            return;
        }
        pending.put(endpoint, next);
        if (previous != null) previous.lease.close();
    }

    static void tick(long deadline) {
        if (pending.isEmpty()) return;
        var iterator = pending.entrySet()
            .iterator();
        while (iterator.hasNext() && System.nanoTime() < deadline) {
            var work = iterator.next()
                .getValue();
            try {
                if (!work.advance(Math.min(deadline, System.nanoTime() + 1_000_000L))) continue;
            } catch (IOException | RuntimeException | LinkageError failure) {
                com.miaokatze.gtmb.main.GTMiaoBlueprint.LOG.warn("Could not review projection materials", failure);
                reject(work.endpoint, work.tag, "stock.sources_unavailable");
            }
            iterator.remove();
            work.lease.close();
        }
    }

    private static void reject(ActionEndpoint endpoint, NBTTagCompound tag, String key) {
        var reply = HologramMaterialStockWire.reply(tag);
        reply.setString("statusKey", key);
        HologramNetwork.sendPresetQuote(endpoint, reply);
    }

    private boolean advance(long deadline) throws IOException {
        if (currentSource() != prepared) {
            reject(endpoint, tag, "stock.owner_changed");
            return true;
        }
        var p = tag.getCompoundTag("projection");
        if (calculation == null) {
            var anchor = p.getIntArray("anchor");
            if (anchor.length != 0
                && !HologramWorldFlow.worldPosition(anchor[0], anchor[1], anchor[2], endpoint.world.getHeight()))
                throw new IOException("Projection outside build limits");
            calculation = new HologramProjectionQuote(
                endpoint.player,
                prepared,
                settings,
                anchor.length == 0 ? null : anchor,
                p.getIntArray("pose"),
                p.getIntArray("bindings"),
                p.getInteger("copies"),
                p.getBoolean("voucher"),
                tag.hasKey("snapshot", 10));
        }
        if (!calculation.advance(deadline)) return false;
        var quote = calculation.result();
        var rows = quote.getTagList("rows", 10);
        if (rows.tagCount() > HologramMaterialStockWire.MAX_ROWS) {
            reject(endpoint, tag, "stock.too_many");
            return true;
        }
        if (currentSource() != prepared) {
            reject(endpoint, tag, "stock.owner_changed");
            return true;
        }
        var reply = HologramMaterialStockWire.reply(tag);
        reply.setTag("quote", quote);
        reply.setBoolean("stockKnown", true);
        if (tag.hasKey("snapshot", 10)) {
            if (!settings.me) reply.setString("statusKey", "stock.enable_ae");
            else if (!calculation.orderSourceCurrent()) reply.setString("statusKey", "stock.sources_unavailable");
            else if (p.getBoolean("voucher") && !quote.getBoolean("voucherEnabled"))
                reply.setString("statusKey", "library.review.disabled");
            else {
                var context = HologramOrderRecovery.context(endpoint.player, tag.getCompoundTag("snapshot"));
                HologramMaterialStockWire
                    .orderResult(reply, HologramAeCraftingOrders.submit(endpoint.player, settings, quote, context));
            }
        }
        HologramNetwork.sendPresetQuote(endpoint, reply);
        return true;
    }

    static void reset() {
        integrated = null;
        for (var work : pending.values()) work.lease.close();
        pending.clear();
    }
}
