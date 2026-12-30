// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.
package com.miaokatze.gtmb.hologram;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.BiConsumer;

import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import com.miaokatze.gtmb.common.items.hologram.ItemNekoHologramProjector;
import com.miaokatze.gtmb.util.ServerTaskScheduler;

/** Read-only server inventory scan for buildable controllers. Structure authoring stays purely client-local. */
public final class HologramControllerSelection {

    static final String MARKER = "controllerSelection";
    private static final int PAGE = 32;
    private static final int MAX_WIRE_ITEM_NBT = 16384;
    private static final HologramRequestGate gate = new HologramRequestGate(4, 64);
    private static final Map<HologramWorkspace.ActionEndpoint, Long> last = new WeakHashMap<>();
    private static final Map<HologramWorkspace.ActionEndpoint, Catalog> catalogs = new LinkedHashMap<>();
    private static final java.util.ArrayDeque<Catalog> work = new java.util.ArrayDeque<>();
    private static volatile BiConsumer<NBTTagCompound, Object> receiver;

    private HologramControllerSelection() {}

    public static void listen(BiConsumer<NBTTagCompound, Object> callback) {
        receiver = callback;
    }

    public static boolean list(long id, String toolId, int slot, int dimension) {
        return send("list", id, toolId, slot, dimension, id);
    }

    public static boolean cancel(long id, String toolId, int slot, int dimension, long catalogId) {
        return send("cancel", id, toolId, slot, dimension, catalogId);
    }

    private static boolean send(String op, long id, String tool, int slot, int dimension, long catalog) {
        var tag = new NBTTagCompound();
        tag.setInteger(MARKER, 1);
        tag.setString("action", "serverRules");
        tag.setString("op", op);
        tag.setLong("id", id);
        tag.setString("tool", tool == null ? "" : tool);
        tag.setInteger("slot", slot);
        tag.setInteger("dimension", dimension);
        tag.setLong("catalogId", catalog);
        tag.setInteger("index", -1);
        return valid(tag) && HologramNetwork.sendStockNativeAction(tag);
    }

    static boolean valid(NBTTagCompound tag) {
        if (tag.func_150296_c()
            .size() != 9 || tag.getInteger(MARKER) != 1
            || !"serverRules".equals(tag.getString("action"))
            || !tag.hasKey("tool", 8)
            || tag.getString("tool")
                .length() > 36
            || !tag.hasKey("slot", 3)
            || tag.getInteger("slot") < 0
            || tag.getInteger("slot") > 8
            || !tag.hasKey("dimension", 3)
            || !tag.hasKey("catalogId", 4)
            || tag.getLong("catalogId") <= 0
            || !tag.hasKey("id", 4)
            || !tag.hasKey("index", 3)
            || tag.getInteger("index") != -1) return false;
        return switch (tag.getString("op")) {
            case "list" -> tag.getLong("id") == tag.getLong("catalogId");
            case "cancel" -> tag.getLong("id") > tag.getLong("catalogId");
            default -> false;
        };
    }

    static void receive(NBTTagCompound tag, Object inbound) {
        var callback = receiver;
        if (tag.getInteger(MARKER) == 1 && tag.getLong("id") > 0
            && tag.getTagList("rows", 10)
                .tagCount() <= PAGE
            && callback != null) callback.accept(tag, inbound);
    }

    static void enqueue(NBTTagCompound tag, HologramWorkspace.ActionEndpoint endpoint) {
        if (endpoint == null || !valid(tag)) return;
        var lease = gate.acquire(endpoint);
        if (lease != null) ServerTaskScheduler
            .scheduleServerTask(() -> HologramNetwork.runQueuedAction(endpoint, lease, () -> handle(endpoint, tag)));
    }

    private static void handle(HologramWorkspace.ActionEndpoint endpoint, NBTTagCompound tag) {
        long id = tag.getLong("id"), catalogId = tag.getLong("catalogId");
        long previous = last.getOrDefault(endpoint, 0L);
        if (id <= previous) return;
        last.put(endpoint, id);
        var player = endpoint.player;
        var held = player.getHeldItem();
        var catalog = catalogs.get(endpoint);
        String tool = tag.getString("tool");
        try {
            if ("cancel".equals(tag.getString("op"))) {
                if (catalog != null && catalog.id == catalogId) release(endpoint);
                return;
            }
            if (!ItemNekoHologramProjector.isProjector(held) || player.isDead
                || player.dimension != tag.getInteger("dimension")
                || player.inventory.currentItem != tag.getInteger("slot")
                || !tool.isEmpty() && (!held.hasTagCompound() || !tool.equals(
                    held.getTagCompound()
                        .getString(HologramSessionKeys.TOOL_ID)))) {
                reject(endpoint, id, catalogId, "owner_changed");
                return;
            }
            release(endpoint);
            var source = new Catalog(endpoint, id, held);
            catalogs.put(endpoint, source);
            work.addLast(source);
        } catch (RuntimeException | LinkageError unavailable) {
            com.miaokatze.gtmb.main.GTMiaoBlueprint.LOG.warn("Cannot list carried controllers", unavailable);
            release(endpoint);
            reject(endpoint, id, catalogId, "unavailable");
        }
    }

    static void release(HologramWorkspace.ActionEndpoint endpoint) {
        var catalog = catalogs.remove(endpoint);
        if (catalog != null) work.remove(catalog);
    }

    static void disconnected(HologramWorkspace.ActionEndpoint endpoint) {
        release(endpoint);
        last.remove(endpoint);
    }

    static void reset() {
        for (var endpoint : new ArrayList<>(catalogs.keySet())) release(endpoint);
        last.clear();
        HologramCarriedController.Registered.reset();
        gate.clear();
    }

    static void tick(long deadline) {
        int count = work.size();
        if (count == 0) return;
        deadline = Math.min(deadline, System.nanoTime() + 2_000_000L);
        while (count > 0 && !work.isEmpty() && System.nanoTime() < deadline) {
            var catalog = work.removeFirst();
            var endpoint = catalog.endpoint;
            try {
                if (!catalog.current()) {
                    reject(endpoint, catalog.id, catalog.id, "owner_changed");
                    release(endpoint);
                } else {
                    long start = System.nanoTime();
                    catalog.advance(start + Math.max(1L, (deadline - start) / count));
                    if (catalogs.get(endpoint) == catalog && !catalog.complete) work.addLast(catalog);
                    else if (catalog.complete) release(endpoint);
                }
            } catch (RuntimeException | LinkageError unavailable) {
                com.miaokatze.gtmb.main.GTMiaoBlueprint.LOG
                    .warn("Cannot finish carried controller catalog", unavailable);
                reject(endpoint, catalog.id, catalog.id, "unavailable");
                release(endpoint);
            }
            count--;
        }
    }

    private static NBTTagCompound reply(long request, long catalog) {
        var tag = new NBTTagCompound();
        tag.setInteger(MARKER, 1);
        tag.setLong("id", request);
        tag.setLong("catalogId", catalog);
        return tag;
    }

    private static void reject(HologramWorkspace.ActionEndpoint endpoint, long request, long catalog, String reason) {
        var tag = reply(request, catalog);
        tag.setString("statusKey", "controller_selection." + reason);
        HologramNetwork.sendPresetQuote(endpoint, tag);
    }

    private static final class Catalog {

        final HologramWorkspace.ActionEndpoint endpoint;
        final long id;
        final ItemStack tool;
        final int slot;
        final String toolId;
        final HologramMaterials.Settings sources;
        final HologramMaterials.Context stock;
        final appeng.api.storage.IMEMonitor<appeng.api.storage.data.IAEItemStack> monitor;
        HologramMaterials.Context.ControllerCatalog cursor;
        NBTTagList rows = new NBTTagList();
        int offset, count;
        boolean complete;

        Catalog(HologramWorkspace.ActionEndpoint endpoint, long id, ItemStack tool) {
            this.endpoint = endpoint;
            this.id = id;
            this.tool = tool;
            var player = endpoint.player;
            slot = player.inventory.currentItem;
            toolId = HologramSession.ensureToolId(player, tool);
            sources = HologramMaterials.read(tool);
            stock = new HologramMaterials.Context(player, sources, slot);
            monitor = stock.controllerMonitor();
            cursor = stock.new ControllerCatalog();
        }

        boolean current() {
            var player = endpoint.player;
            return HologramWorkspace.currentActionEndpoint(endpoint) && !player.isDead
                && player.inventory.currentItem == slot
                && player.getHeldItem() == tool
                && tool.hasTagCompound()
                && toolId.equals(
                    tool.getTagCompound()
                        .getString(HologramSessionKeys.TOOL_ID))
                && HologramMaterials.matchesSettings(
                    tool,
                    sources.main,
                    sources.containers,
                    sources.me,
                    sources.priority,
                    sources.recoveryDestination)
                && (complete || monitor == null || stock.controllerMonitor() == monitor);
        }

        void advance(long deadline) {
            do {
                complete = cursor.advance(this::quote);
                if (rows.tagCount() == PAGE || complete) {
                    var page = reply(id, id);
                    page.setString("tool", toolId);
                    page.setInteger("offset", offset);
                    page.setTag("rows", rows);
                    page.setBoolean("complete", complete);
                    HologramNetwork.sendPresetQuote(endpoint, page);
                    offset += rows.tagCount();
                    rows = new NBTTagList();
                }
            } while (!complete && System.nanoTime() < deadline);
            if (complete) cursor = null;
        }

        void quote(ItemStack sample) {
            long available = stock.availableControllers(sample);
            if (available <= 0) return;
            var tag = new NBTTagCompound();
            tag.setInteger("index", count++);
            tag.setLong("available", available);
            ItemStack wire = sample.copy();
            wire.stackSize = 1;
            if (wire.hasTagCompound() && wire.getTagCompound()
                .toString()
                .length() > MAX_WIRE_ITEM_NBT) {
                wire = new ItemStack(sample.getItem(), 1, sample.getItemDamage());
            }
            tag.setTag("item", wire.writeToNBT(new NBTTagCompound()));
            rows.appendTag(tag);
        }
    }
}
