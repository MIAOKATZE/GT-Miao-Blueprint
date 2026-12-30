// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.
package com.miaokatze.gtmb.client.hologram;

import java.io.IOException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.function.Supplier;

import net.minecraft.client.Minecraft;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import com.miaokatze.gtmb.hologram.HologramMaterialQuote;
import com.miaokatze.gtmb.hologram.HologramMaterialStockWire;
import com.miaokatze.gtmb.hologram.HologramMaterials;

/** Client-thread facade for one pane. Only the ordered marker identities and switch are persisted per account. */
final class HologramHatchBar implements AutoCloseable {

    static final int SIZE = HologramMaterialStockWire.MAX_SOURCE_ROWS;

    enum Source {

        MAIN("main"),
        CONTAINERS("containers"),
        AE("ae"),
        PREPAID("prepaid");

        final String key;

        Source(String key) {
            this.key = key;
        }
    }

    private final Supplier<HologramConfigurationPresets> account;
    private HologramConfigurationPresets store;
    private long revision = -1;
    private NBTTagCompound record = new NBTTagCompound();
    private final ItemStack[] samples = new ItemStack[SIZE];
    private final NBTTagCompound[] keys = new NBTTagCompound[SIZE];
    private NBTTagCompound demand, observed;
    private final NBTTagCompound[] counts = new NBTTagCompound[SIZE];
    private HologramClientMaterialStock stock;
    private boolean closed;

    HologramHatchBar() {
        this(() -> HologramConfigurationPresets.forClient(Minecraft.getMinecraft()));
    }

    HologramHatchBar(Supplier<HologramConfigurationPresets> account) {
        this.account = account;
    }

    boolean enabled() {
        sync();
        return store != null && !record.getBoolean("disabled");
    }

    void setEnabled(boolean value) throws IOException {
        if (enabled() == value || store == null) return;
        NBTTagCompound next = store.hatchBar();
        next.setBoolean("disabled", !value);
        store.saveHatchBar(next);
    }

    ItemStack sample(int slot) {
        return canSelect(slot) ? samples[slot].copy() : null;
    }

    /** A saved model remains selectable when not queried, out of stock, or its source is unavailable. */
    boolean canSelect(int slot) {
        return valid(slot) && enabled() && samples[slot] != null;
    }

    /** Drops from an inventory are markers, never a transfer or consumption. */
    boolean put(int slot, ItemStack carried) throws IOException {
        if (!valid(slot) || !enabled() || carried == null || carried.getItem() == null) return false;
        Object registry = Item.itemRegistry.getNameForObject(carried.getItem());
        if (registry == null || Item.itemRegistry.getObject(registry) != carried.getItem()) return false;
        NBTTagCompound marker = HologramMaterialQuote.itemIdentity(carried);
        if (marker.equals(keys[slot])) return true;
        NBTTagCompound next = store.hatchBar();
        next.setTag(Integer.toString(slot), marker);
        store.saveHatchBar(next);
        return true;
    }

    boolean remove(int slot) throws IOException {
        if (!valid(slot) || !enabled() || !record.hasKey(Integer.toString(slot), 10)) return false;
        NBTTagCompound next = store.hatchBar();
        next.removeTag(Integer.toString(slot));
        store.saveHatchBar(next);
        return true;
    }

    /** Moving to an empty marker and exchanging two markers share the same atomic save. */
    boolean swap(int from, int to) throws IOException {
        if (!valid(from) || !valid(to) || !enabled() || !record.hasKey(Integer.toString(from), 10)) return false;
        if (from == to) return true;
        String a = Integer.toString(from), b = Integer.toString(to);
        NBTTagCompound next = store.hatchBar();
        NBTTagCompound first = next.getCompoundTag(a);
        if (next.hasKey(b, 10)) next.setTag(a, next.getCompoundTag(b));
        else next.removeTag(a);
        next.setTag(b, first);
        store.saveHatchBar(next);
        return true;
    }

    // Copy/decode the 36 small records on a successful mutation or account change, never on steady-state ticks.
    private void sync() {
        HologramConfigurationPresets current = account.get();
        long version = current == null ? -1 : current.hatchBarRevision();
        if (current == store && revision == version) return;
        store = current;
        revision = version;
        record = store == null ? new NBTTagCompound() : store.hatchBar();
        stopStock();
        demand = null;
        for (int i = 0; i < SIZE; i++) {
            String key = Integer.toString(i);
            NBTTagCompound row = record.getCompoundTag(key);
            String registry = row.getString("itemRegistry");
            samples[i] = !registry.isEmpty() && Item.itemRegistry.containsKey(registry)
                ? HologramMaterialQuote.readItem(row)
                : null;
            keys[i] = samples[i] == null ? null : HologramMaterialQuote.itemIdentity(samples[i]);
        }
    }

    /** One set of exact identities, independent of any blueprint. Duplicate markers share one stock row. */
    NBTTagCompound demand() {
        if (!enabled()) return null;
        if (demand != null) return demand;
        NBTTagList rows = new NBTTagList();
        java.util.Set<NBTTagCompound> seen = new java.util.HashSet<>();
        for (NBTTagCompound key : keys) {
            if (key == null || !seen.add(key)) continue;
            NBTTagCompound row = (NBTTagCompound) key.copy();
            row.setString("kind", "item");
            row.setLong("required", 1L);
            rows.appendTag(row);
        }
        demand = new NBTTagCompound();
        demand.setTag("rows", rows);
        return demand;
    }

    /** Call on the existing client update lifecycle, not while rendering individual slots. */
    void tick() {
        if (closed || !enabled()) return;
        Minecraft client = Minecraft.getMinecraft();
        if (stock != null && !stock.validFor(client)) stopStock();
        if (client == null || client.thePlayer == null || client.theWorld == null) return;
        NBTTagCompound items = demand();
        if (items.getTagList("rows", 10)
            .tagCount() == 0) return;
        if (stock == null) stock = new HologramClientMaterialStock();
        stock.tickReadOnly(items, HologramMaterials.read(client.thePlayer.getHeldItem()));
        NBTTagCompound reply = stock.observation(client);
        if (reply != observed) index(reply);
    }

    private void index(NBTTagCompound reply) {
        observed = reply;
        Arrays.fill(counts, null);
        if (reply == null) return;
        Map<NBTTagCompound, NBTTagCompound> byIdentity = new HashMap<>();
        NBTTagList rows = reply.getTagList("rows", 10);
        for (int i = 0; i < rows.tagCount(); i++) {
            NBTTagCompound row = rows.getCompoundTagAt(i);
            ItemStack item = HologramMaterialQuote.readItem(row);
            if (item != null && row.getBoolean("availableKnown"))
                byIdentity.put(HologramMaterialQuote.itemIdentity(item), row);
        }
        for (int i = 0; i < SIZE; i++) counts[i] = byIdentity.get(keys[i]);
    }

    /** Empty is not a known zero; no fallback to a local stack count or an earlier world's reply. */
    OptionalLong available(int slot) {
        NBTTagCompound row = currentRow(slot);
        return row == null ? OptionalLong.empty() : OptionalLong.of(row.getLong("available"));
    }

    /** Absent on older servers, for unqueried sources, or when the bound terminal is inaccessible. */
    OptionalLong available(int slot, Source source) {
        NBTTagCompound detail = sourceRow(slot);
        return detail != null && detail.hasKey(source.key, 4) ? OptionalLong.of(detail.getLong(source.key))
            : OptionalLong.empty();
    }

    /** Empty: not checked; false: unavailable/denied; true: this actor could query the bound terminal. */
    Optional<Boolean> aeAccessible(int slot) {
        NBTTagCompound detail = sourceRow(slot);
        return detail != null && detail.hasKey("aeAccessible", 1) ? Optional.of(detail.getBoolean("aeAccessible"))
            : Optional.empty();
    }

    private NBTTagCompound currentRow(int slot) {
        return canSelect(slot) && observed != null
            && stock != null
            && stock.observation(Minecraft.getMinecraft()) == observed ? counts[slot] : null;
    }

    private NBTTagCompound sourceRow(int slot) {
        NBTTagCompound row = currentRow(slot);
        return row != null && row.hasKey("stockSources", 10) ? row.getCompoundTag("stockSources") : null;
    }

    /** Invalidate once on a known inventory/provider change or explicit refresh. */
    void refresh() {
        if (stock != null) stock.refresh();
        index(null);
    }

    private void stopStock() {
        if (stock != null) stock.close();
        stock = null;
        index(null);
    }

    @Override
    public void close() {
        closed = true;
        stopStock();
    }

    private static boolean valid(int slot) {
        return slot >= 0 && slot < SIZE;
    }
}
