// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.hologram;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import com.miaokatze.gtmb.main.GTMiaoBlueprint;

import appeng.api.config.SecurityPermissions;
import appeng.api.networking.IGrid;
import appeng.api.networking.crafting.ICraftingCPU;
import appeng.api.networking.crafting.ICraftingGrid;
import appeng.api.networking.crafting.ICraftingJob;
import appeng.api.networking.crafting.ICraftingLink;
import appeng.api.networking.security.ISecurityGrid;
import appeng.api.networking.security.PlayerSource;

/** Player jobs are owned by AE. Only online, not-yet-submitted rows need a live GTMB planner. */
public final class HologramAeCraftingOrders {

    private static final int MAX_ORDERS = 64, CPU_WAIT_POLLS = 12;
    private static final long CPU_RETRY_TICKS = 100;
    private static final Map<UUID, Order> ORDERS = new LinkedHashMap<>();
    private static final AtomicBoolean callbacksPending = new AtomicBoolean();
    private static final Set<HologramAeOrderMonitor.Change> changed = new HashSet<>();
    private static long nextRetry = Long.MAX_VALUE;

    private HologramAeCraftingOrders() {}

    private static HologramMaterials.Context context(EntityPlayerMP player) {
        HologramMaterials.Settings settings = new HologramMaterials.Settings();
        settings.main = false;
        settings.containers = false;
        settings.me = true;
        return new HologramMaterials.Context(player, settings);
    }

    public static boolean available(EntityPlayerMP player, HologramMaterials.Settings settings) {
        try {
            if (settings == null || !settings.me) return false;
            HologramMaterials.Context access = context(player);
            return canDeliver(access.craftingGrid(), player) && !access.craftingTerminalIdentity()
                .isEmpty();
        } catch (RuntimeException | LinkageError unavailable) {
            return false;
        }
    }

    private static boolean canDeliver(IGrid grid, EntityPlayerMP player) {
        if (grid == null) return false;
        ISecurityGrid security = grid.getCache(ISecurityGrid.class);
        return security != null && security.hasPermission(player, SecurityPermissions.INJECT);
    }

    /** A private wireless binding is never enough to share a record with the network. */
    static boolean sameNetwork(NBTTagCompound record, String network, String terminal) {
        String original = record.getString("network");
        if (!original.isEmpty()) return original.equals(network);
        return !terminal.isEmpty() && terminal.equals(record.getString("terminal"));
    }

    static boolean repeated(NBTTagCompound record, String request, String network, String terminal) {
        return !request.isEmpty() && request.equals(record.getString("request"))
            && sameNetwork(record, network, terminal);
    }

    /** A submitted player job never holds the construction lock. */
    static boolean active(EntityPlayerMP player) {
        for (Order order : ORDERS.values()) if (order.owner.equals(player.getUniqueID())) return true;
        return false;
    }

    static boolean matchesReview(HologramSession s, NBTTagCompound action, NBTTagCompound record) {
        return record != null && record.getBoolean("active")
            && s.player.getUniqueID()
                .toString()
                .equals(record.getString("owner"))
            && !record.getString("orderId")
                .isEmpty()
            && record.getString("orderId")
                .equals(action.getString("orderId"))
            && s.id.equals(record.getString("session"))
            && s.id.equals(action.getString("session"))
            && action.hasKey("planRevision", 4)
            && record.hasKey("planRevision", 4)
            && s.planRevision == record.getLong("planRevision")
            && action.getLong("planRevision") == s.planRevision
            && action.hasKey("placementReviewNonce", 4)
            && record.hasKey("placementReviewNonce", 4)
            && s.placementReviewNonce == record.getLong("placementReviewNonce")
            && action.getLong("placementReviewNonce") == s.placementReviewNonce;
    }

    static boolean stopPending(HologramSession session, NBTTagCompound action) throws IOException {
        String id = action.getString("orderId");
        return !id.isEmpty() && matchesReview(session, action, HologramOrderBook.find(session.player.getUniqueID(), id))
            && stopPending(session.player, id);
    }

    /** An AE player job can merge with another player's craft. Never cancel the shared CPU or its link. */
    static boolean stopPending(EntityPlayerMP player, String orderId) {
        UUID owner = player.getUniqueID();
        try {
            UUID id = UUID.fromString(orderId);
            NBTTagCompound record = HologramOrderBook.find(owner, orderId);
            if (record == null) return false;
            NBTTagList rows = record.getTagList("rows", 10);
            if (HologramAeOrderRows.next(rows) < 0) return false;
            for (int i = 0; i < rows.tagCount(); i++) {
                NBTTagCompound row = rows.getCompoundTagAt(i);
                if (HologramAeOrderRows.pending(row.getString("state"))) row.setString("state", "cancelled");
            }
            save(owner, record);
            Order order = ORDERS.remove(id);
            if (order != null) order.detach();
            return true;
        } catch (IOException | RuntimeException failure) {
            GTMiaoBlueprint.LOG.warn("Unable to stop pending AE rows", failure);
            return false;
        }
    }

    /** Explicit manual requests carry desired totals only. Count current stock again on the server. */
    static NBTTagCompound submitRequestedItems(EntityPlayerMP player, HologramMaterials.Settings settings,
        NBTTagList items, NBTTagCompound context) {
        var validated = HologramMaterialStockWire.requestedItems(items);
        var stock = new HologramMaterials.Context(player, settings, player.inventory.currentItem);
        NBTTagCompound quote = new NBTTagCompound();
        quote.setTag("rows", HologramMaterialStockWire.quoteItems(validated, stock));
        quote.setBoolean("complete", true);
        return submit(player, settings, quote, context);
    }

    /** Only a server-computed quote can cross this boundary. A retry of one action reopens its existing order. */
    static NBTTagCompound submit(EntityPlayerMP player, HologramMaterials.Settings settings, NBTTagCompound quote,
        NBTTagCompound context) {
        String refusal = HologramWorkspace.legacyConstructionRefusal(player);
        if (refusal != null) return rejected("", refusal);
        if (!quote.getBoolean("complete")) return rejected("incomplete", "材料核验尚未完成，请刷新材料后再下单");
        UUID owner = player.getUniqueID();
        try {
            HologramMaterials.Context access = context(player);
            IGrid grid = access.craftingGrid();
            String network = HologramOrderBook.network(access);
            String terminal = access.craftingTerminalIdentity();
            if (settings == null || !settings.me || !canDeliver(grid, player) || terminal.isEmpty())
                return rejected("offline", "请检查无线终端绑定、范围、供电及 AE 合成、提取和存入权限");
            String request = context.getCompoundTag("snapshot")
                .getString("id");
            if (request.isEmpty() && !quote.getString("session")
                .isEmpty() && quote.getLong("uiSequence") > 0)
                request = quote.getString("session") + "/" + quote.getLong("uiSequence");
            var existing = HologramOrderBook.active(owner);
            for (NBTTagCompound previous : existing)
                if (repeated(previous, request, network, terminal)) return accepted(player, previous);
            if (ORDERS.size() >= MAX_ORDERS || existing.size() >= MAX_ORDERS)
                return rejected("full", "订单队列已满，请先确认已完成的订单或稍后再试");
            NBTTagList rows = HologramAeOrderRows.requests(quote.getTagList("rows", 10));
            if (rows.tagCount() == 0) return rejected("empty", "没有需要 AE 合成的物品或流体");
            UUID id = UUID.randomUUID();
            NBTTagCompound record = new NBTTagCompound();
            record.setString("orderId", id.toString());
            record.setString("owner", owner.toString());
            record.setString("ownerName", player.getCommandSenderName());
            record.setString("network", network);
            if (network.isEmpty()) record.setString("terminal", terminal);
            record.setString("request", request);
            record.setTag("context", context.copy());
            record.setTag("rows", rows);
            record.setLong("created", System.currentTimeMillis());
            record.setString("session", quote.getString("session"));
            record.setLong("planRevision", quote.getLong("planRevision"));
            record.setLong("placementReviewNonce", quote.getLong("placementReviewNonce"));
            save(owner, record);
            schedule(owner, id, record, grid);
            return accepted(player, record);
        } catch (IllegalArgumentException | ArithmeticException invalid) {
            return rejected("invalid", "材料订单无效，检查材料种类和数量后重试");
        } catch (IOException | RuntimeException | LinkageError failure) {
            GTMiaoBlueprint.LOG.warn("Could not persist or validate AE order", failure);
            return rejected("save", "AE 订单未能保存，请检查网络和存档");
        }
    }

    private static NBTTagCompound rejected(String key, String reason) {
        NBTTagCompound result = new NBTTagCompound();
        if (!key.isEmpty()) result.setString("statusKey", "stock.order." + key);
        result.setString("status", reason);
        return result;
    }

    private static NBTTagCompound accepted(EntityPlayerMP player, NBTTagCompound record) {
        NBTTagCompound result = new NBTTagCompound();
        result.setString("orderId", record.getString("orderId"));
        result.setLong("orderSequence", record.getLong("sequence"));
        result.setBoolean("accepted", true);
        result.setString("status", "AE 订单已记录，可在下单管理中心查看进度");
        try {
            HologramOrderCenter.open(player, UUID.fromString(record.getString("orderId")));
        } catch (RuntimeException | LinkageError failure) {
            GTMiaoBlueprint.LOG.warn("Order recorded but the management screen could not open", failure);
        }
        return result;
    }

    static NBTTagCompound progress(NBTTagCompound record) {
        return HologramAeOrderMonitor.progress(record);
    }

    private static void save(UUID owner, NBTTagCompound record) throws IOException {
        HologramAeOrderRows.summarize(record);
        record.setLong("sequence", Math.addExact(record.getLong("sequence"), 1));
        record.setLong("updated", System.currentTimeMillis());
        HologramOrderBook.save(owner, record);
        changed.add(new HologramAeOrderMonitor.Change(owner, record.getString("network")));
    }

    private static void schedule(UUID owner, UUID id, NBTTagCompound record, IGrid grid) {
        if (ORDERS.containsKey(id) || HologramAeOrderRows.next(record.getTagList("rows", 10)) < 0) return;
        Order order = new Order(owner, id, record, grid);
        ORDERS.put(id, order);
        order.wake();
    }

    static void inspect(EntityPlayerMP player) {
        dismiss(player);
        HologramAeOrderMonitor.open(player.getUniqueID());
        resume(player, true);
    }

    static void dismiss(EntityPlayerMP player) {
        HologramAeOrderMonitor.dismiss(player.getUniqueID());
    }

    /** Only the currently expanded foreign order may subscribe. Re-authorize against the viewer's live network. */
    static void watch(EntityPlayerMP viewer, String orderId) {
        UUID player = viewer.getUniqueID();
        HologramAeOrderMonitor.select(player, null);
        if (orderId == null || orderId.isEmpty()) return;
        try {
            NBTTagCompound record = HologramOrderBook.watched(viewer, orderId);
            if (record == null) return;
            HologramMaterials.Context access = context(viewer);
            IGrid grid = access.craftingGrid();
            String network = HologramOrderBook.network(access);
            if (grid == null || network.isEmpty() || !network.equals(record.getString("network"))) return;
            UUID owner = UUID.fromString(record.getString("owner"));
            HologramAeOrderMonitor.select(player, orderId);
            Map<String, ICraftingCPU> cpus = HologramAeOrderMonitor.index(grid.getCache(ICraftingGrid.class));
            NBTTagList rows = record.getTagList("rows", 10);
            for (int i = 0; i < rows.tagCount(); i++) {
                NBTTagCompound row = rows.getCompoundTagAt(i);
                if (!"crafting".equals(row.getString("state"))) continue;
                String key = row.getString("craftingId");
                HologramAeOrderMonitor.watch(owner, network, orderId, i, key, cpus.get(key));
            }
        } catch (IOException | RuntimeException | LinkageError failure) {
            HologramAeOrderMonitor.select(player, null);
            GTMiaoBlueprint.LOG.warn("AE detail progress unavailable", failure);
        }
    }

    static void resume(EntityPlayerMP player) {
        resume(player, false);
    }

    /** Rebind only to the exact wireless network. No item, CPU name or inventory count proves completion. */
    private static void resume(EntityPlayerMP player, boolean inspect) {
        UUID owner = player.getUniqueID();
        try {
            var records = HologramOrderBook.active(owner);
            if (records.isEmpty()) return;
            HologramMaterials.Context access = context(player);
            IGrid grid = access.craftingGrid();
            if (!canDeliver(grid, player)) return;
            String network = HologramOrderBook.network(access);
            String terminal = access.craftingTerminalIdentity();
            Map<String, ICraftingCPU> cpus = null;
            for (NBTTagCompound record : records) {
                if (!sameNetwork(record, network, terminal)) continue;
                String key = record.getString("orderId");
                UUID id = UUID.fromString(key);
                if (inspect) {
                    NBTTagList rows = record.getTagList("rows", 10);
                    boolean lost = false;
                    for (int i = 0; i < rows.tagCount(); i++) {
                        NBTTagCompound row = rows.getCompoundTagAt(i);
                        boolean crafting = "crafting".equals(row.getString("state"));
                        if (!crafting && !"unverified".equals(row.getString("state"))) continue;
                        if (cpus == null) cpus = HologramAeOrderMonitor.index(grid.getCache(ICraftingGrid.class));
                        String cpuId = row.getString("craftingId");
                        ICraftingCPU cpu = cpus.get(cpuId);
                        if (cpu != null)
                            HologramAeOrderMonitor.watch(owner, record.getString("network"), key, i, cpuId, cpu);
                        if (crafting != (cpu != null)) {
                            row.setString("state", cpu == null ? "unverified" : "crafting");
                            lost = true;
                        }
                    }
                    if (lost) {
                        save(owner, record);
                        Order planning = ORDERS.get(id);
                        if (planning != null) planning.record = record;
                    }
                }
                if (ORDERS.size() < MAX_ORDERS) schedule(owner, id, record, grid);
            }
        } catch (IOException | RuntimeException | LinkageError failure) {
            GTMiaoBlueprint.LOG.warn("AE orders retained for later review", failure);
        }
    }

    static void disconnected(EntityPlayerMP player) {
        for (Order order : new ArrayList<>(ORDERS.values())) {
            if (!order.owner.equals(player.getUniqueID())) continue;
            ORDERS.remove(order.id);
            order.waitForPlayer();
        }
    }

    public static void clearAll(String reason) {
        for (Order order : ORDERS.values()) order.detach();
        ORDERS.clear();
        drainReceipts(Long.MAX_VALUE);
        HologramAeOrderMonitor.clear();
        HologramOrderBook.clear();
        changed.clear();
        callbacksPending.set(false);
        nextRetry = Long.MAX_VALUE;
    }

    private static void drainReceipts(long deadline) {
        HologramAeOrderMonitor.Receipt receipt;
        while ((receipt = HologramAeOrderMonitor.receipts.poll()) != null) {
            try {
                Order order = ORDERS.get(receipt.order);
                String id = receipt.order.toString();
                NBTTagCompound record = order == null ? HologramOrderBook.find(receipt.owner, id) : order.record;
                if (receipt.settle(record)) {
                    save(receipt.owner, record);
                    HologramAeOrderMonitor.remove(id, receipt.index);
                }
            } catch (IOException | RuntimeException | LinkageError failure) {
                GTMiaoBlueprint.LOG.warn("AE receipt needs reconciliation", failure);
            }
            if (System.nanoTime() >= deadline) break;
        }
    }

    public static void tick() {
        if (ORDERS.isEmpty() && changed.isEmpty() && HologramAeOrderMonitor.idle()) return;
        long deadline = HologramWorkBudget.deadline(HologramWorkBudget.SLICE_NANOS);
        drainReceipts(deadline);
        long now = HologramWorkBudget.serverTickSerial();
        if (!ORDERS.isEmpty() && (callbacksPending.getAndSet(false) || now >= nextRetry)) {
            nextRetry = Long.MAX_VALUE;
            // Rotate the live map after each slice. One expensive native planner must not starve other players.
            for (Order order : new ArrayList<>(ORDERS.values())) {
                if (System.nanoTime() >= deadline) {
                    callbacksPending.set(true);
                    break;
                }
                if (ORDERS.get(order.id) != order) continue;
                if (!order.woken.getAndSet(false) && now < order.retryAt) {
                    nextRetry = Math.min(nextRetry, order.retryAt);
                    continue;
                }
                order.retryAt = Long.MAX_VALUE;
                try {
                    order.step(now);
                } catch (IOException | RuntimeException | LinkageError failure) {
                    GTMiaoBlueprint.LOG.warn("AE order paused at its last durable row", failure);
                    order.detach();
                }
                if (ORDERS.remove(order.id, order) && order.active) {
                    ORDERS.put(order.id, order);
                    nextRetry = Math.min(nextRetry, order.retryAt);
                }
            }
        }
        HologramAeOrderMonitor.changes();
        if (!changed.isEmpty()) {
            var notify = new HashSet<>(changed);
            changed.clear();
            for (var entry : notify) HologramOrderCenter.changed(entry.owner(), entry.network());
        }
    }

    static final class Order {

        final UUID owner, id;
        final IGrid grid;
        NBTTagCompound record;
        int index, waits;
        long retryAt = Long.MAX_VALUE;
        boolean active = true, calculationFinished;
        final AtomicBoolean woken = new AtomicBoolean();
        Future<ICraftingJob> future;
        ICraftingJob job;

        Order(UUID owner, UUID id, NBTTagCompound record, IGrid grid) {
            this.owner = owner;
            this.id = id;
            this.record = record;
            this.grid = grid;
            index = HologramAeOrderRows.next(record.getTagList("rows", 10));
        }

        private void wake() {
            woken.set(true);
            callbacksPending.set(true);
        }

        void calculationComplete(int request, ICraftingJob result) {
            if (!active || index != request || calculationFinished) return;
            job = result;
            calculationFinished = true;
            wake();
        }

        void detach() {
            active = false;
            if (future != null && !future.isDone()) future.cancel(true);
            future = null;
            job = null;
        }

        void waitForPlayer() {
            detach();
            if (index < 0) return;
            NBTTagCompound row = record.getTagList("rows", 10)
                .getCompoundTagAt(index);
            if (!HologramAeOrderRows.pending(row.getString("state")) || "waiting_player".equals(row.getString("state")))
                return;
            row.setString("state", "waiting_player");
            try {
                save(owner, record);
            } catch (IOException | RuntimeException failure) {
                GTMiaoBlueprint.LOG.warn("AE order retained at previous pending checkpoint", failure);
            }
        }

        private void advance(NBTTagCompound row, String state) throws IOException {
            row.setString("state", state);
            save(owner, record);
            calculationFinished = false;
            job = null;
            future = null;
            waits = 0;
            index = HologramAeOrderRows.next(record.getTagList("rows", 10));
            if (index < 0) active = false;
            else wake();
        }

        void step(long now) throws IOException {
            EntityPlayerMP player = HologramWorkspace.actionPlayer(owner);
            if (player == null || player.isDead) {
                waitForPlayer();
                return;
            }
            HologramMaterials.Context access = context(player);
            PlayerSource source = access.craftingSource();
            if (source == null || access.craftingGrid() != grid
                || !canDeliver(grid, player)
                || !sameNetwork(record, HologramOrderBook.network(access), access.craftingTerminalIdentity())) {
                waitForPlayer();
                return;
            }
            NBTTagCompound row = record.getTagList("rows", 10)
                .getCompoundTagAt(index);
            ICraftingGrid crafting = grid.getCache(ICraftingGrid.class);
            if (crafting == null) {
                waitForPlayer();
                return;
            }
            if (future == null) {
                int request = index;
                if (!"planning".equals(row.getString("state"))) {
                    row.setString("state", "planning");
                    save(owner, record);
                }
                try {
                    future = crafting.beginCraftingJob(
                        player.worldObj,
                        grid,
                        source,
                        HologramAeOrderRows.output(row),
                        result -> calculationComplete(request, result));
                } catch (RuntimeException | LinkageError failure) {
                    GTMiaoBlueprint.LOG.warn("AE planning failed", failure);
                }
                if (future == null) advance(row, "failed");
                else retryAt = now + CPU_RETRY_TICKS;
                return;
            }
            if (!calculationFinished) {
                // A normal world callback wakes us. A cancelled or exceptional future may have no callback.
                if (future.isDone()) advance(row, "failed");
                else retryAt = now + CPU_RETRY_TICKS;
                return;
            }
            if (job == null || job.isSimulation()) {
                advance(row, "failed");
                return;
            }
            String token = HologramAeOrderRows.arm(row);
            save(owner, record);
            ICraftingLink link;
            try {
                link = crafting.submitJob(job, null, null, false, source);
            } catch (RuntimeException | LinkageError uncertain) {
                GTMiaoBlueprint.LOG.warn("AE submission outcome unknown, requiring manual review", uncertain);
                advance(row, "unverified");
                return;
            }
            if (link == null) {
                row.removeTag("token");
                if (++waits >= CPU_WAIT_POLLS) advance(row, "failed");
                else {
                    row.setString("state", "waiting_cpu");
                    save(owner, record);
                    retryAt = now + CPU_RETRY_TICKS;
                }
                return;
            }

            // AE returns a different link for merged jobs. It cannot be retained or cancelled as a private link.
            ICraftingCPU cpu = HologramAeOrderMonitor.locate(crafting, source);
            if (cpu == null) {
                advance(row, "unverified");
                return;
            }
            var receipt = new HologramAeOrderMonitor.Receipt(owner, id, index, token);
            cpu.addOnCompleteListener(receipt);
            cpu.addOnCancelListener(receipt);
            String cpuId = HologramAeOrderMonitor.id(cpu);
            row.setString("craftingId", cpuId);
            HologramAeOrderMonitor.watch(owner, record.getString("network"), id.toString(), index, cpuId, cpu);
            advance(row, cpuId.isEmpty() ? "unverified" : "crafting");
        }
    }

    public static void recoverOrphans(EntityPlayerMP player) {
        recoverLegacy(player);
        resume(player);
    }

    /** Before 1.0.62 GTMB took custody of outputs. Migrate only unpaid real receipts once, never quarantined ones. */
    static void recoverLegacy(EntityPlayerMP player) {
        NBTTagCompound owner = HologramConstructionJournal.owner(player);
        String delivery = "gtmbHologramCraftingDelivery";
        if (!owner.hasKey(delivery, 9)) return;
        NBTTagList queued = owner.getTagList(delivery, 10);
        for (int i = 0; i < queued.tagCount(); i++) {
            NBTTagCompound receipt = queued.getCompoundTagAt(i);
            boolean fluid = receipt.getBoolean("fluidDelivery");
            long amount = fluid ? receipt.getLong("gtmbRecoveryAmount") : receipt.getInteger("gtmbRecoveryCount");
            if (amount <= 0) continue;
            String key = fluid ? "gtmbHologramFluidRecovery" : "gtmbHologramMaterialRecovery";
            NBTTagList recovery = owner.getTagList(key, 10);
            receipt.removeTag("gtmbCraftingDeliveryOrder");
            receipt.removeTag("gtmbCraftingDeliveryIndex");
            receipt.removeTag("fluidDelivery");
            receipt.setBoolean("gtmbRecoveryMeFirst", true);
            recovery.appendTag(receipt);
            owner.setTag(key, recovery);
        }
        owner.removeTag(delivery);
    }
}
