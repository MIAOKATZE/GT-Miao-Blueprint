// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.hologram;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import appeng.api.networking.crafting.ICraftingCPU;
import appeng.api.networking.crafting.ICraftingGrid;
import appeng.api.networking.crafting.ICraftingLink;
import appeng.api.networking.security.BaseActionSource;
import appeng.api.networking.storage.IBaseMonitor;
import appeng.api.storage.IMEMonitorHandlerReceiver;
import appeng.api.storage.data.IAEStack;
import appeng.api.util.CraftCancelListener;
import appeng.api.util.CraftCompleteListener;
import appeng.me.cluster.implementations.CraftingCPUCluster;

/** Native CPU callbacks outlive players and worlds. Only a detached row receipt is serialized by AE. */
final class HologramAeOrderMonitor {

    private HologramAeOrderMonitor() {}

    static final ConcurrentLinkedQueue<Receipt> receipts = new ConcurrentLinkedQueue<>();
    private static final Set<UUID> viewers = new HashSet<>();
    private static final Map<UUID, String> selected = new HashMap<>();
    private static final Map<String, Map<Integer, Watch>> watches = new HashMap<>();
    private static final Set<Watch> dirty = new HashSet<>();

    @com.github.bsideup.jabel.Desugar
    record Change(UUID owner, String network) {}

    static boolean idle() {
        return dirty.isEmpty() && receipts.isEmpty();
    }

    /** This name and serialized form are part of saved AE CPU data. Never capture a player, grid or session here. */
    static final class Receipt implements CraftCompleteListener, CraftCancelListener {

        private static final long serialVersionUID = 1L;
        final UUID owner, order;
        final int index;
        final String token;
        transient boolean completed;

        Receipt(UUID owner, UUID order, int index, String token) {
            this.owner = owner;
            this.order = order;
            this.index = index;
            this.token = token;
        }

        @Override
        public void apply(IAEStack<?> output, long amount, long elapsed) {
            // A merged CPU reports the combined amount. It is neither the row quantity nor proof of stock.
            Receipt event = new Receipt(owner, order, index, token);
            event.completed = true;
            receipts.add(event);
        }

        @Override
        public void run() {
            receipts.add(this);
        }

        boolean settle(NBTTagCompound record) {
            if (record == null || !owner.toString()
                .equals(record.getString("owner"))
                || !order.toString()
                    .equals(record.getString("orderId")))
                return false;
            NBTTagList rows = record.getTagList("rows", 10);
            return index >= 0 && index < rows.tagCount()
                && HologramAeOrderRows.settle(rows.getCompoundTagAt(index), token, completed);
        }
    }

    static ICraftingCPU locate(ICraftingGrid grid, BaseActionSource source) {
        for (ICraftingCPU cpu : grid.getCpus()) if (cpu.getCurrentJobSource() == source) return cpu;
        return null;
    }

    static String id(ICraftingCPU cpu) {
        if (!(cpu instanceof CraftingCPUCluster cluster) || cluster.isDestroyed()) return "";
        ICraftingLink link = cluster.getLastCraftingLink();
        return link != null ? link.getCraftingID() : "";
    }

    static Map<String, ICraftingCPU> index(ICraftingGrid grid) {
        Map<String, ICraftingCPU> result = new HashMap<>();
        for (ICraftingCPU cpu : grid.getCpus()) {
            String key = id(cpu);
            if (!key.isEmpty()) result.put(key, cpu);
        }
        return result;
    }

    static void open(UUID owner) {
        viewers.add(owner);
    }

    static void select(UUID viewer, String order) {
        if (!viewers.contains(viewer)) return;
        String previous = order == null ? selected.remove(viewer) : selected.put(viewer, order);
        if (previous != null) release(previous);
    }

    private static void release(String order) {
        var group = watches.get(order);
        if (group == null || selected.containsValue(order)) return;
        for (Watch watch : new ArrayList<>(group.values()))
            if (!viewers.contains(watch.owner)) remove(order, watch.index);
    }

    static void watch(UUID owner, String network, String order, int index, String key, ICraftingCPU cpu) {
        if ((!viewers.contains(owner) && !selected.containsValue(order)) || key.isEmpty() || !key.equals(id(cpu)))
            return;
        var group = watches.get(order);
        Watch previous = group == null ? null : group.get(index);
        if (previous != null && previous.cpu.get() == cpu && previous.key.equals(key)) return;
        remove(order, index);
        Watch watch = new Watch(owner, network, order, index, key, cpu);
        cpu.addListener(watch, key);
        watches.computeIfAbsent(order, ignored -> new HashMap<>())
            .put(index, watch);
    }

    static void remove(String order, int index) {
        Map<Integer, Watch> group = watches.get(order);
        if (group == null) return;
        Watch watch = group.remove(index);
        if (group.isEmpty()) watches.remove(order);
        if (watch != null) {
            dirty.remove(watch);
            ICraftingCPU cpu = watch.cpu.get();
            if (cpu != null) cpu.removeListener(watch);
        }
    }

    static void dismiss(UUID owner) {
        if (!viewers.remove(owner)) return;
        selected.remove(owner);
        for (String order : new ArrayList<>(watches.keySet())) release(order);
    }

    static void clear() {
        for (UUID viewer : new ArrayList<>(viewers)) dismiss(viewer);
        receipts.clear();
    }

    static void changes() {
        if (dirty.isEmpty()) return;
        for (Watch watch : dirty) {
            int value = percentage(watch.cpu.get(), watch.key);
            if (value != watch.percent) {
                watch.percent = value;
                HologramOrderCenter.progress(watch.owner, watch.order);
            }
        }
        dirty.clear();
    }

    static NBTTagCompound progress(NBTTagCompound source) {
        Map<Integer, Watch> group = watches.get(source.getString("orderId"));
        if (group == null || !source.getBoolean("active")) return source;
        NBTTagCompound result = (NBTTagCompound) source.copy();
        NBTTagList rows = result.getTagList("rows", 10);
        long done = result.getLong("done");
        for (Watch watch : group.values()) {
            if (watch.percent < 0) continue;
            done += watch.percent;
            if (watch.index < rows.tagCount()) rows.getCompoundTagAt(watch.index)
                .setInteger("progress", watch.percent);
        }
        result.setLong("done", Math.min(done, result.getLong("total") - 1));
        return result;
    }

    private static int percentage(ICraftingCPU cpu, String key) {
        if (!key.equals(id(cpu))) return -1;
        long total = cpu.getStartItemCount();
        long left = Math.max(0, cpu.getRemainingItemCount());
        return total <= 0 ? -1 : Math.max(0, Math.min(99, (int) (100.0 * (total - left) / total)));
    }

    /** Only open views pay for progress. Coalesce native inventory events before sampling CPU counters. */
    private static final class Watch implements IMEMonitorHandlerReceiver<IAEStack<?>> {

        final UUID owner;
        final String network, order, key;
        final int index;
        final WeakReference<ICraftingCPU> cpu;
        int percent;

        Watch(UUID owner, String network, String order, int index, String key, ICraftingCPU cpu) {
            this.owner = owner;
            this.network = network;
            this.order = order;
            this.index = index;
            this.key = key;
            this.cpu = new WeakReference<>(cpu);
            this.percent = percentage(cpu, key);
        }

        @Override
        public boolean isValid(Object token) {
            return key.equals(token) && key.equals(id(cpu.get()));
        }

        @Override
        public void postChange(IBaseMonitor<IAEStack<?>> monitor, Iterable<IAEStack<?>> changes, BaseActionSource src) {
            dirty.add(this);
        }

        @Override
        public void onListUpdate() {
            dirty.add(this);
        }
    }
}
