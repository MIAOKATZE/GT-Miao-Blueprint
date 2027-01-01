// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.hologram;

import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import com.miaokatze.gtmb.common.items.hologram.ItemNekoHologramProjector;
import com.miaokatze.gtmb.util.ServerTaskScheduler;

/** Read carried stock and explicitly request ordinary AE crafting. This grants no build/quote authority. */
public final class HologramMaterialStockWire {

    static final String MARKER = "carriedMaterialStock";
    public static final int MAX_ROWS = 1024;
    public static final int MAX_SOURCE_ROWS = 36;
    private static final HologramRequestGate pending = new HologramRequestGate(2, 32);
    private static final Map<HologramWorkspace.ActionEndpoint, Long> last = new WeakHashMap<>();
    private static volatile java.util.function.BiConsumer<NBTTagCompound, Object> receiver;

    private HologramMaterialStockWire() {}

    public static void listen(java.util.function.BiConsumer<NBTTagCompound, Object> callback) {
        receiver = callback;
    }

    public static boolean request(long id, String tool, int slot, int dimension, int sources, String operation,
        NBTTagList items, String order) {
        return request(id, tool, slot, dimension, sources, operation, items, order, null, null);
    }

    public static boolean request(long id, String tool, int slot, int dimension, int sources, String operation,
        NBTTagList items, String order, NBTTagCompound projection, NBTTagCompound snapshot) {
        if (id <= 0 || items.tagCount() > MAX_ROWS) return false;
        NBTTagCompound tag = new NBTTagCompound();
        tag.setString("action", "serverRules");
        tag.setInteger(MARKER, 1);
        tag.setLong("id", id);
        tag.setString("tool", tool);
        tag.setInteger("slot", slot);
        tag.setInteger("dimension", dimension);
        tag.setInteger("sources", sources);
        tag.setString("operation", operation);
        tag.setTag("items", items.copy());
        tag.setString("order", order);
        if (projection != null) tag.setTag("projection", projection);
        if (snapshot != null) tag.setTag("snapshot", snapshot);
        return HologramNetwork.sendStockNativeAction(tag);
    }

    static boolean valid(NBTTagCompound tag) {
        if (tag == null || tag.func_150296_c()
            .size() != 10 + (tag.hasKey("projection", 10) ? 1 : 0) + (tag.hasKey("snapshot", 10) ? 1 : 0)
            || !tag.hasKey(MARKER, 3)
            || tag.getInteger(MARKER) != 1
            || !tag.hasKey("order", 8)
            || !tag.hasKey("operation", 8)
            || !tag.hasKey("tool", 8)
            || !"serverRules".equals(tag.getString("action"))
            || !tag.hasKey("id", 4)
            || tag.getLong("id") <= 0
            || !tag.hasKey("items", 9)
            || ((NBTTagList) tag.getTag("items")).tagCount() != tag.getTagList("items", 10)
                .tagCount()
            || tag.getTagList("items", 10)
                .tagCount() > MAX_ROWS
            || !tag.hasKey("slot", 3)
            || tag.getInteger("slot") < 0
            || tag.getInteger("slot") > 8
            || !tag.hasKey("dimension", 3)
            || !tag.hasKey("sources", 3)
            || decode(tag.getInteger("sources")) == null) return false;
        try {
            if (!UUID.fromString(tag.getString("tool"))
                .toString()
                .equals(tag.getString("tool"))) return false;
        } catch (IllegalArgumentException invalid) {
            return false;
        }
        if (tag.hasKey("snapshot") && (!"order".equals(tag.getString("operation"))
            || !HologramOrderRecovery.valid(tag.getCompoundTag("snapshot")))) return false;
        if (tag.hasKey("projection")) return HologramProjectionRequests.valid(tag);
        if (tag.hasKey("snapshot") && (tag.getCompoundTag("snapshot")
            .getBoolean("previewOnly")
            || tag.getCompoundTag("snapshot")
                .getInteger("previewCopies") != 1))
            return false;
        if (("sources".equals(tag.getString("operation")) || "preferences".equals(tag.getString("operation"))
            || "cancelOrder".equals(tag.getString("operation")))
            && tag.getTagList("items", 10)
                .tagCount() != 0)
            return false;
        return "stock".equals(tag.getString("operation")) || "order".equals(tag.getString("operation"))
            || "cancelOrder".equals(tag.getString("operation"))
            || "sources".equals(tag.getString("operation"))
            || "preferences".equals(tag.getString("operation"));
    }

    public static HologramMaterials.Settings decode(int mask) {
        if (mask < 0 || mask >= 128 || (mask >>> 3 & 3) > 2 || (mask >>> 5 & 3) > 2) return null;
        var settings = new HologramMaterials.Settings();
        settings.main = (mask & 1) != 0;
        settings.containers = (mask & 2) != 0;
        settings.me = (mask & 4) != 0;
        settings.priority = mask >>> 3 & 3;
        settings.recoveryDestination = mask >>> 5 & 3;
        return settings;
    }

    static void enqueue(NBTTagCompound tag, HologramWorkspace.ActionEndpoint endpoint) {
        if (endpoint == null || !valid(tag)) return;
        var lease = pending.acquire(endpoint);
        if (lease == null) return;
        ServerTaskScheduler.scheduleServerTask(() -> HologramNetwork.runQueuedAction(endpoint, lease, () -> {
            synchronized (last) {
                if (tag.getLong("id") <= last.getOrDefault(endpoint, 0L)) return;
                last.put(endpoint, tag.getLong("id"));
            }
            NBTTagCompound reply = reply(tag);
            try {
                if (tag.hasKey("projection", 10)) {
                    HologramProjectionRequests.enqueue(endpoint, tag);
                    return;
                }
                inspect(endpoint, tag, reply);
            } catch (RuntimeException | LinkageError unavailable) {
                com.miaokatze.gtmb.main.GTMiaoBlueprint.LOG.warn("Carried material query failed", unavailable);
                reply.setString("statusKey", "stock.sources_unavailable");
            }
            HologramNetwork.sendPresetQuote(endpoint, reply);
        }));
    }

    static NBTTagCompound reply(NBTTagCompound tag) {
        NBTTagCompound reply = new NBTTagCompound();
        reply.setInteger(MARKER, 1);
        reply.setLong("id", tag.getLong("id"));
        return reply;
    }

    static boolean ownsTool(HologramWorkspace.ActionEndpoint endpoint, NBTTagCompound tag) {
        var player = endpoint.player;
        var tool = player.getHeldItem();
        return !player.isDead && player.dimension == tag.getInteger("dimension")
            && player.inventory.currentItem == tag.getInteger("slot")
            && ItemNekoHologramProjector.isProjector(tool)
            && tool.hasTagCompound()
            && tag.getString("tool")
                .equals(
                    tool.getTagCompound()
                        .getString(HologramSessionKeys.TOOL_ID));
    }

    private static void inspect(HologramWorkspace.ActionEndpoint endpoint, NBTTagCompound tag, NBTTagCompound reply) {
        var player = endpoint.player;
        var tool = player.getHeldItem();
        if (!ownsTool(endpoint, tag)) {
            reply.setString("statusKey", "stock.owner_changed");
            return;
        }
        boolean sourcesOnly = "sources".equals(tag.getString("operation"));
        if (sourcesOnly || "preferences".equals(tag.getString("operation"))) {
            if (HologramWorkspace.legacyConstructionRefusal(player) != null || HologramDemolition.active(player)) {
                reply.setString("statusKey", "stock.sources_busy");
                return;
            }
            var selected = decode(tag.getInteger("sources"));
            if (sourcesOnly) selected.recoveryDestination = HologramMaterials.read(tool).recoveryDestination;
            HologramMaterials.write(tool, selected);
            player.inventory.markDirty();
            if (player.inventoryContainer != null) player.inventoryContainer.detectAndSendChanges();
            reply.setBoolean("preferencesAccepted", true);
            return;
        }
        if ("cancelOrder".equals(tag.getString("operation"))) {
            if (HologramAeCraftingOrders.stopPending(player, tag.getString("order"))) {
                reply.setString("statusKey", "stock.ae_cancelled");
            }
            return; // Stopping an owned order never opens an unavailable material provider.
        }
        var settings = decode(tag.getInteger("sources"));
        var stock = new HologramMaterials.Context(player, settings, player.inventory.currentItem);
        NBTTagList items = requestedItems(tag.getTagList("items", 10));
        String operation = tag.getString("operation");
        reply.setTag("rows", quoteItems(items, stock, "stock".equals(operation)));
        if ("order".equals(operation)) {
            if (!settings.me) reply.setString("statusKey", "stock.enable_ae");
            else if (!tag.hasKey("snapshot", 10)) reply.setString("statusKey", "stock.snapshot_required");
            else orderResult(
                reply,
                HologramAeCraftingOrders.submitRequestedItems(
                    player,
                    settings,
                    items,
                    HologramOrderRecovery.context(player, tag.getCompoundTag("snapshot"))));
        }
        reply.setBoolean("stockKnown", true);
    }

    static void orderResult(NBTTagCompound reply, NBTTagCompound result) {
        reply.setBoolean("accepted", result.getBoolean("accepted"));
        reply.setString("orderId", result.getString("orderId"));
        if (result.getBoolean("accepted")) reply.setString("statusKey", "stock.ae_received");
        else if (!result.getString("statusKey")
            .isEmpty()) reply.setString("statusKey", result.getString("statusKey"));
        else if (!result.getString("status")
            .isEmpty()) reply.setString("status", result.getString("status"));
        else reply.setString("statusKey", "stock.ae_unavailable");
    }

    /** A manual AE request carries only item identities and desired quantities, never client missing/quote fields. */
    static NBTTagList requestedItems(NBTTagList supplied) {
        if (supplied.tagCount() > MAX_ROWS) throw new IllegalArgumentException("Too many requested items");
        NBTTagList result = new NBTTagList();
        java.util.Set<HologramBlueprintResources.ExactKey> seen = new java.util.HashSet<>();
        for (int i = 0; i < supplied.tagCount(); i++) {
            var input = supplied.getCompoundTagAt(i);
            long amount = input.getLong("required");
            var item = HologramMaterialQuote.readItem(input);
            if (!input.hasKey("required", 4) || amount <= 0 || item == null || !seen.add(HologramValues.stackKey(item)))
                throw new IllegalArgumentException("Invalid requested item");
            result.appendTag(HologramMaterialQuote.itemRow(item, amount, 0));
        }
        return result;
    }

    static NBTTagList quoteItems(NBTTagList items, HologramMaterials.Context stock) {
        return quoteItems(items, stock, false);
    }

    static NBTTagList quoteItems(NBTTagList items, HologramMaterials.Context stock, boolean includeSources) {
        // Larger ordinary bills retain their previous reply size; the marker bar can ask for at most 36 identities.
        includeSources &= items.tagCount() <= MAX_SOURCE_ROWS;
        NBTTagList result = new NBTTagList();
        for (int i = 0; i < items.tagCount(); i++) {
            var row = items.getCompoundTagAt(i);
            var item = HologramMaterialQuote.readItem(row);
            NBTTagCompound sources = includeSources ? new NBTTagCompound() : null;
            var fresh = HologramMaterialQuote.itemRow(item, row.getLong("required"), stock.stockCount(item, sources));
            if (sources != null) fresh.setTag("stockSources", sources);
            fresh.setBoolean("availableKnown", true);
            result.appendTag(fresh);
        }
        return result;
    }

    static void receive(NBTTagCompound tag, Object inbound) {
        var callback = receiver;
        if (callback != null && tag.getInteger(MARKER) == 1
            && tag.getLong("id") > 0
            && tag.getTagList("rows", 10)
                .tagCount() <= MAX_ROWS)
            callback.accept(tag, inbound);
    }

    static void reset() {
        HologramProjectionRequests.reset();
        pending.clear();
        synchronized (last) {
            last.clear();
        }
    }
}
