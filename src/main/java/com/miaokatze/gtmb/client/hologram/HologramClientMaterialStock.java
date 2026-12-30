// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.
package com.miaokatze.gtmb.client.hologram;

import java.math.BigInteger;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import net.minecraft.client.Minecraft;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import com.miaokatze.gtmb.hologram.HologramMaterialQuote;
import com.miaokatze.gtmb.hologram.HologramMaterialStockWire;
import com.miaokatze.gtmb.hologram.HologramMaterials;
import com.miaokatze.gtmb.hologram.HologramProjectedMainPolicy;

/** A disposable stock observer. Replies are scoped to one pane, player, world and connection. */
final class HologramClientMaterialStock {

    private static final AtomicLong sequence = new AtomicLong();
    private static final ConcurrentHashMap<Long, HologramClientMaterialStock> pending = new ConcurrentHashMap<>();
    private static volatile SourceChange sourceChange;
    static {
        HologramMaterialStockWire.listen((reply, inbound) -> {
            var change = sourceChange;
            if (change != null && change.id == reply.getLong("id") && change.connection == inbound) {
                change.reply = reply;
                return;
            }
            var owner = pending.remove(reply.getLong("id"));
            if (owner != null && owner.connection == inbound) owner.inbox.set(reply);
        });
    }

    static void reset() {
        sourceChange = null;
        for (var owner : pending.values()) owner.close();
        pending.clear();
    }

    private static final class SourceChange {

        final long id = sequence.incrementAndGet(), deadline = System.nanoTime() + 5_000_000_000L;
        final Object world, connection, player;
        final String tool;
        final int slot, mask;
        volatile NBTTagCompound reply;

        SourceChange(Minecraft client, HologramMaterials.Settings settings) {
            world = client.theWorld;
            connection = client.getNetHandler();
            player = client.thePlayer;
            tool = HologramLibraryClient.projectorId(client.thePlayer.getHeldItem());
            slot = client.thePlayer.inventory.currentItem;
            mask = HologramProjectedMainPolicy.structurePlacementKey(settings, true);
        }
    }

    /** A source preference is a held-tool operation, not a blueprint edit or a stock-query side effect. */
    static boolean changePreferences(NBTTagCompound request) {
        return changePreferences(request, false);
    }

    static boolean changePreferences(NBTTagCompound request, boolean includeRecovery) {
        Minecraft client = Minecraft.getMinecraft();
        if (client == null || client.thePlayer == null || client.theWorld == null) return false;
        var settings = HologramMaterials.read(client.thePlayer.getHeldItem());
        int before = HologramProjectedMainPolicy.structurePlacementKey(settings, true);
        if (request.hasKey("materialMain")) settings.main = request.getBoolean("materialMain");
        if (request.hasKey("materialContainers")) settings.containers = request.getBoolean("materialContainers");
        if (request.hasKey("materialMe")) settings.me = request.getBoolean("materialMe");
        if (request.hasKey("materialPriority")) settings.priority = request.getInteger("materialPriority");
        if (includeRecovery && request.hasKey("recoveryDestination"))
            settings.recoveryDestination = request.getInteger("recoveryDestination");
        if (before == HologramProjectedMainPolicy.structurePlacementKey(settings, true)) return false;
        if (preferencesPending()) return true;
        var change = new SourceChange(client, settings);
        if (HologramClientStockNative.canonicalTool(change.tool) == null || change.mask < 0) return true;
        sourceChange = change;
        try {
            if (!HologramMaterialStockWire.request(
                change.id,
                change.tool,
                change.slot,
                client.thePlayer.dimension,
                change.mask,
                includeRecovery ? "preferences" : "sources",
                new NBTTagList(),
                "")) sourceChange = null;
        } catch (RuntimeException | LinkageError unavailable) {
            sourceChange = null;
        }
        return true;
    }

    static boolean preferencesPending() {
        var change = sourceChange;
        if (change == null) return false;
        var client = Minecraft.getMinecraft();
        if (client == null || client.thePlayer != change.player
            || client.theWorld != change.world
            || client.getNetHandler() != change.connection
            || client.thePlayer.inventory.currentItem != change.slot
            || !change.tool.equals(HologramLibraryClient.projectorId(client.thePlayer.getHeldItem()))) {
            sourceChange = null;
            return false;
        }
        if (change.reply != null && change.reply.getBoolean("preferencesAccepted")
            && change.mask == HologramProjectedMainPolicy
                .structurePlacementKey(HologramMaterials.read(client.thePlayer.getHeldItem()), true)) {
            sourceChange = null;
            return false;
        }
        if (change.reply != null && !change.reply.getBoolean("preferencesAccepted")
            || System.nanoTime() >= change.deadline) {
            sourceChange = null;
            HologramClient.selectionNotice(
                HologramUiText.projectorOr("stock.sources_unavailable", "Material sources unavailable"));
            return false;
        }
        return true;
    }

    private final AtomicReference<NBTTagCompound> inbox = new AtomicReference<>();
    private Object world, connection, player;
    private String tool;
    private int slot, dimension;
    private long request, sent;
    private NBTTagCompound observed, demand;
    private int sourceKey = -1;
    private boolean quoteNeeded = true;
    private boolean closed;
    private String message = "";

    void close() {
        closed = true;
        pending.remove(request, this);
        inbox.set(null);
        world = connection = player = null;
        observed = demand = null;
        tool = null;
    }

    void tick(NBTTagCompound theory, HologramMaterials.Settings settings) {
        tick(theory, settings, true);
    }

    // A passive observer never schedules further requests on account of somebody else's AE order.
    void tickReadOnly(NBTTagCompound theory, HologramMaterials.Settings settings) {
        tick(theory, settings, false);
    }

    private void tick(NBTTagCompound theory, HologramMaterials.Settings settings, boolean watchOrder) {
        if (closed) return;
        var client = Minecraft.getMinecraft();
        if (client == null || client.thePlayer == null || client.theWorld == null) return;
        if (world == null) {
            String identity = HologramLibraryClient.projectorId(client.thePlayer.getHeldItem());
            if (HologramClientStockNative.canonicalTool(identity) == null || client.getNetHandler() == null) return;
            world = client.theWorld;
            connection = client.getNetHandler();
            player = client.thePlayer;
            slot = client.thePlayer.inventory.currentItem;
            dimension = client.thePlayer.dimension;
            tool = identity;
        }
        if (!current(client)) {
            close();
            return;
        }
        int nextSourceKey = HologramProjectedMainPolicy.structurePlacementKey(settings, true);
        if (demand != theory || sourceKey != nextSourceKey) {
            demand = theory;
            sourceKey = nextSourceKey;
            invalidateDemand();
        }
        NBTTagCompound reply = inbox.getAndSet(null);
        if (reply != null && reply.getLong("id") == request) {
            request = 0;
            observed = reply.getBoolean("stockKnown") ? reply : null;
            if (reply.hasKey("statusKey"))
                message = HologramUiText.projectorOr(reply.getString("statusKey"), "Material sources unavailable");
            else if (reply.hasKey("status")) message = reply.getString("status");
            else message = "";
        }
        long now = System.nanoTime();
        if (request != 0 && now - sent > 5_000_000_000L) {
            pending.remove(request, this);
            request = 0;
            observed = null;
            message = HologramUiText.projectorOr("stock.sources_unavailable", "Material sources unavailable");
        }
        // The standalone stock pane still receives the existing active AE order's progress here.
        if (request == 0 && (quoteNeeded || watchOrder && ordering() && now - sent >= 1_000_000_000L)) {
            quoteNeeded = false;
            send(theory, settings, "stock");
        }
    }

    boolean validFor(Minecraft client) {
        return !closed && client != null
            && client.thePlayer != null
            && client.theWorld != null
            && (world == null || current(client));
    }

    /** Package-local read-only view. Never expose a reply after a world/player/connection/tool change. */
    NBTTagCompound observation(Minecraft client) {
        return ready() && validFor(client) ? observed : null;
    }

    private boolean current(Minecraft client) {
        return world == client.theWorld && connection == client.getNetHandler()
            && player == client.thePlayer
            && slot == client.thePlayer.inventory.currentItem
            && dimension == client.thePlayer.dimension
            && tool.equals(HologramLibraryClient.projectorId(client.thePlayer.getHeldItem()));
    }

    boolean ready() {
        return !closed && observed != null && request == 0;
    }

    String message() {
        if (observed != null && observed.getCompoundTag("materialOrder")
            .hasKey("state")) {
            var order = observed.getCompoundTag("materialOrder");
            return HologramUiText.projectorOr(
                "stock.ae_progress",
                "AE %1$s: %2$s / %3$s",
                HologramUiText.projectorOr("stock.ae_" + order.getString("state"), order.getString("state")),
                order.getLong("done"),
                order.getLong("total"));
        }
        return message;
    }

    boolean ordering() {
        return observed != null && observed.getCompoundTag("materialOrder")
            .getBoolean("active");
    }

    String orderLabel() {
        return HologramUiText.projectorOr(
            ordering() ? "stock.cancel_ae_order" : "stock.order_ae",
            ordering() ? "Cancel AE order" : "Order missing items from AE");
    }

    void refresh() {
        invalidateDemand();
    }

    void invalidateDemand() {
        pending.remove(request, this);
        request = 0;
        inbox.set(null);
        observed = null;
        quoteNeeded = true;
    }

    void order(NBTTagCompound theory, HologramMaterials.Settings settings) {
        if (!ready()) return;
        boolean cancel = ordering();
        if (cancel) quoteNeeded = true;
        send(theory, settings, cancel ? "cancelOrder" : "order");
    }

    private void send(NBTTagCompound theory, HologramMaterials.Settings settings, String operation) {
        var client = Minecraft.getMinecraft();
        if (closed || !current(client) || request != 0) return;
        NBTTagList requested = new NBTTagList();
        NBTTagList rows = theory.getTagList("rows", 10);
        java.util.Map<NBTTagCompound, NBTTagCompound> identities = new java.util.LinkedHashMap<>();
        for (int i = 0; !"cancelOrder".equals(operation) && i < rows.tagCount(); i++) {
            var row = rows.getCompoundTagAt(i);
            if (!"item".equals(row.getString("kind"))) continue;
            var item = HologramMaterialQuote.readItem(row);
            if (item == null) continue;
            BigInteger amount = new BigInteger(HologramMaterialReview.amount(row, "required"));
            if (amount.signum() <= 0) continue;
            amount = amount.min(BigInteger.valueOf(Long.MAX_VALUE));
            // Quantities belong only to the outgoing row, never to the structural NBT key.
            var identity = HologramMaterialQuote.itemIdentity(item);
            var prior = identities.get(identity);
            if (prior == null) {
                identities.put(identity, HologramMaterialQuote.itemRow(item, amount.longValueExact(), 0));
            } else {
                long total = amount.add(BigInteger.valueOf(prior.getLong("required")))
                    .min(BigInteger.valueOf(Long.MAX_VALUE))
                    .longValueExact();
                prior.setLong("required", total);
            }
        }
        if (identities.size() > HologramMaterialStockWire.MAX_ROWS) {
            message = HologramUiText.projectorOr("stock.sources_unavailable", "Material sources unavailable");
            return;
        }
        identities.values()
            .forEach(requested::appendTag);
        long id = sequence.incrementAndGet();
        request = id;
        sent = System.nanoTime();
        pending.put(id, this);
        int mask = HologramProjectedMainPolicy.structurePlacementKey(settings, true);
        String order = observed == null ? ""
            : observed.getCompoundTag("materialOrder")
                .getString("orderId");
        try {
            if (HologramMaterialStockWire
                .request(id, tool, slot, client.thePlayer.dimension, mask, operation, requested, order)) return;
        } catch (RuntimeException | LinkageError unavailable) {
            message = HologramUiText.projectorOr("stock.sources_unavailable", "Material sources unavailable");
        }
        pending.remove(id, this);
        request = 0;
    }

    NBTTagCompound overlay(NBTTagCompound local) {
        if (observed == null) return local;
        var output = (NBTTagCompound) local.copy();
        var rows = output.getTagList("rows", 10);
        var stock = observed.getTagList("rows", 10);
        for (int i = 0; i < rows.tagCount(); i++) {
            var row = rows.getCompoundTagAt(i);
            if (!"item".equals(row.getString("kind"))) continue;
            var identity = HologramMaterialQuote.readItem(row);
            for (int j = 0; j < stock.tagCount(); j++) {
                var counted = stock.getCompoundTagAt(j);
                if (!net.minecraft.item.ItemStack.areItemStacksEqual(identity, HologramMaterialQuote.readItem(counted)))
                    continue;
                long available = counted.getLong("available");
                row.setBoolean("availableKnown", true);
                row.setLong("available", available);
                row.setString(
                    "missingExact",
                    new BigInteger(HologramMaterialReview.amount(row, "required"))
                        .subtract(BigInteger.valueOf(available))
                        .max(BigInteger.ZERO)
                        .toString());
                break;
            }
        }
        output.setBoolean("serverStock", true);
        return output;
    }
}
