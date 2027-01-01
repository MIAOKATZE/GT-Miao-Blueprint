// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.hologram;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.ChatComponentTranslation;
import net.minecraft.util.MathHelper;

import com.github.bsideup.jabel.Desugar;
import com.miaokatze.gtmb.hologram.HologramBlueprintResources.ExactKey;
import com.miaokatze.gtmb.main.GTMiaoBlueprint;

final class HologramPrepaidMaterials {

    private static final String UNVERIFIED_PLACEMENT = "unverified-placement";

    /** One settlement owns the live balance until its remaining items are durably recorded. */
    private static final Map<Path, HologramPrepaidMaterials> OWNED_SETTLEMENTS = new LinkedHashMap<>();
    /** Recovery without a construction job only joins the tick after a successful partial drop. */
    private static final Set<HologramPrepaidMaterials> RECOVERING_DROPS = new LinkedHashSet<>();
    private static MinecraftServer runtimeServer;
    private static boolean stopping;
    private static String runtime = UUID.randomUUID()
        .toString();

    private static String runtime() {
        MinecraftServer server = MinecraftServer.getServer();
        if (runtimeServer != server) {
            OWNED_SETTLEMENTS.clear();
            RECOVERING_DROPS.clear();
            runtimeServer = server;
            stopping = false;
            runtime = UUID.randomUUID()
                .toString();
        }
        return runtime;
    }

    @Desugar
    record Request(ItemStack sample, long quantity, boolean fuzzy) {}

    interface ExternalDebits {

        void before(String kind, String source, List<ItemStack> requested);

        void confirmed(Map<ItemStack, Integer> actual);
    }

    static final class Demand {

        private final Map<ExactKey, Request> exact = new LinkedHashMap<>();
        private final Map<ExactKey, Request> fuzzy = new LinkedHashMap<>();
        private final Map<ExactKey, Request> options = new LinkedHashMap<>();
        private final Map<HologramDecorMaterials.Descriptor, Long> checkedDecorations = new LinkedHashMap<>();

        void add(ItemStack sample, long quantity, boolean broad) {
            if (quantity < 0L) throw new IllegalArgumentException("Negative demand quantity: " + quantity);
            add(broad ? fuzzy : exact, sample, quantity, broad);
        }

        private static void add(Map<ExactKey, Request> target, ItemStack sample, long quantity, boolean broad) {
            if (quantity < 0L) throw new IllegalArgumentException("Negative demand quantity: " + quantity);
            if (sample == null || quantity == 0L || HologramGtswnPlacementMaterials.supplyKind(sample) >= 0) return;
            var key = HologramValues.stackKey(sample);
            var previous = target.get(key);
            target.put(
                key,
                new Request(
                    copy(sample, 1),
                    previous == null ? quantity : Math.addExact(previous.quantity, quantity),
                    broad));
        }

        void add(HologramSession session, HologramNativeConstruction.Prepared target, long cells) {
            add(session, target, cells, false);
        }

        void add(HologramSession session, HologramNativeConstruction.Prepared target, long cells,
            boolean checkAlternatives) {
            if (cells < 0L) throw new IllegalArgumentException("Negative demand cells: " + cells);
            if (target == null || cells == 0L || target.block == net.minecraft.init.Blocks.air) return;
            boolean voucher = HologramNativeConstruction.usesVoucher(session, target);
            if (target.decoration != null) {
                var decoration = voucher ? HologramDecorationVoucher.payable(target.block, target.decoration)
                    : target.decoration;
                if (checkAlternatives) checkedDecorations.merge(decoration, cells, Math::addExact);
                for (var cost : decoration.costs) {
                    if (cost.numerator == 0) continue;
                    for (var alternative : cost.alternatives)
                        add(options, alternative, Math.multiplyExact(cells, alternative.stackSize), false);
                    long total = Math.multiplyExact(cells, cost.numerator);
                    long rounded = total / cost.denominator + (total % cost.denominator == 0 ? 0 : 1);
                    add(options, cost.raw, rounded, false);
                }
            } else if (!target.freeShell && !voucher) {
                add(HologramEssentia.shellMaterial(target.sample), cells, target.fuzzy);
            }
            for (var cover : target.covers) add(cover, cells, false);
            for (var asset : target.resources.items) add(asset, Math.multiplyExact(cells, asset.stackSize), false);
        }

        boolean empty() {
            return exact.isEmpty() && fuzzy.isEmpty() && options.isEmpty();
        }

        private List<Request> requests() {
            Map<ExactKey, Request> combined = new LinkedHashMap<>(exact);
            for (var option : options.values()) add(combined, option.sample, option.quantity, false);
            var result = new ArrayList<>(combined.values());
            result.addAll(fuzzy.values());
            return result;
        }

        private void requireDecorations(Map<ExactKey, Quantity> remaining) throws IOException {
            if (checkedDecorations.isEmpty()) return;
            var ledger = new HologramDecorMaterials.ProjectionLedger();
            for (var group : checkedDecorations.entrySet()) for (var cost : group.getKey().costs) {
                if (cost.numerator == 0) continue;
                long left = Math.multiplyExact(group.getValue(), cost.prebuilt.stackSize);
                for (var option : cost.alternatives) {
                    left -= allocate(remaining, HologramMaterials.paymentPredicate(option), left, null, null, null);
                    if (left == 0) break;
                }
                if (left == 0) continue;
                long raw = ledger.charge(cost, left);
                if (allocate(remaining, HologramMaterials.paymentPredicate(cost.raw), raw, null, null, null) != raw)
                    throw new IOException("装饰材料不足，未开始拆除。");
            }
        }

        private List<Request> required() {
            var result = new ArrayList<>(exact.values());
            result.addAll(fuzzy.values());
            return result;
        }
    }

    @Desugar
    private record Quantity(ItemStack sample, long amount) {}

    private final EntityPlayerMP player;
    private final HologramPrepaidJournal journal;
    private final NBTTagCompound receipt;
    private final Map<ExactKey, Quantity> balance = new LinkedHashMap<>();
    private final BooleanSupplier allowed;
    private HologramMaterials.Context.Prepayment prepayment;
    private NBTTagCompound lastSaved;
    private EntityPlayerMP settlementPlayer;
    private HologramMaterials.Context dropContext;
    private boolean frozen, settling, complete, saveFailed;
    private int debits;

    HologramPrepaidMaterials(EntityPlayerMP player, UUID id, BooleanSupplier allowed, HologramMaterials.Context context,
        Demand demand) {
        this(player, HologramPrepaidJournal.deferred(player, id), allowed);
        prepayment = context.beginPrepay(demand.requests(), new ExternalDebits() {

            @Override
            public void before(String kind, String source, List<ItemStack> requested) {
                if (!HologramPrepaidMaterials.this.allowed.getAsBoolean()) throw new IllegalStateException("施工上下文已变化。");
                if ("me".equals(kind) && !source.isEmpty()) receipt.setString("meSource", source);
                recordOperation("debitPending", kind, source, requested);
            }

            @Override
            public void confirmed(Map<ItemStack, Integer> actual) {
                var updated = new LinkedHashMap<>(balance);
                for (var entry : actual.entrySet()) change(updated, entry.getKey(), entry.getValue());
                balance.clear();
                balance.putAll(updated);
                if (!actual.isEmpty()) debits++;
                receipt.removeTag("debitPending");
            }
        });
    }

    private HologramPrepaidMaterials(EntityPlayerMP player, HologramPrepaidJournal journal, BooleanSupplier allowed) {
        this.player = player;
        this.journal = journal;
        this.allowed = allowed;
        receipt = journal.receipt();
        if (!journal.legacy() && journal.published()) lastSaved = (NBTTagCompound) receipt.copy();
        var entries = receipt.getTagList("balance", 10);
        for (int index = 0; index < entries.tagCount(); index++) {
            var row = entries.getCompoundTagAt(index);
            var sample = ItemStack.loadItemStackFromNBT(row.getCompoundTag("stack"));
            if (sample == null || row.getLong("amount") <= 0)
                throw new IllegalStateException("Invalid prepaid balance");
            change(balance, sample, row.getLong("amount"));
        }
    }

    boolean advance(long deadline, Demand demand, boolean requireFull) throws IOException {
        if (prepayment == null) return true;
        if (!allowed.getAsBoolean()) throw new IOException("施工上下文已变化。");
        if (!prepayment.advance(deadline)) return false;
        if (requireFull) {
            var check = new LinkedHashMap<>(balance);
            for (var request : demand.required())
                if (allocate(check, predicate(request), request.quantity, null, null, null) != request.quantity)
                    throw new IOException("所选材料来源不足，未开始修改结构。");
            demand.requireDecorations(check);
        }
        prepayment = null;
        return true;
    }

    int debitCount() {
        return debits;
    }

    long exactBalance(ExactKey key) {
        var row = balance.get(key);
        return row == null ? 0 : row.amount;
    }

    long reserved() {
        return total(balance);
    }

    Cell cell(Map<ExactKey, Long> protectedAssets, Map<ExactKey, Long> currentAssets, int x, int y, int z) {
        if (frozen) throw new IllegalStateException("施工结果待核定。");
        return new Cell(protectedAssets, currentAssets, x, y, z);
    }

    final class Cell {

        // Most cells spend exactly one shell. Materialize a ledger only for multi-debits or suspension.
        private Quantity first;
        private Map<ExactKey, Quantity> held;
        private final Map<ExactKey, Long> protectedAssets;
        private final Map<ExactKey, Long> currentAssets;
        private final int x, y, z;

        Cell(Map<ExactKey, Long> protectedAssets, Map<ExactKey, Long> currentAssets, int x, int y, int z) {
            this.protectedAssets = protectedAssets;
            this.currentAssets = currentAssets;
            this.x = x;
            this.y = y;
            this.z = z;
        }

        boolean take(ItemStack stack, boolean fuzzy, boolean simulate) {
            if (stack == null) return false;
            int count = stack.stackSize;
            if (count < 0) throw new IllegalArgumentException("Negative take count: " + count);
            if (count == 0) return true;
            if (!fuzzy && !HologramMaterialReservations.coordinate(stack)
                && net.minecraft.init.Items.feather.getDamage(stack) != -1) {
                var key = HologramValues.lookupKey(stack);
                var row = balance.get(key);
                long protectedCount = protectedQuantity(key, protectedAssets, currentAssets);
                long available = row != null && row.amount > protectedCount ? row.amount - protectedCount : 0L;
                if (available >= count) {
                    if (!simulate) {
                        if (row.amount == count) balance.remove(key);
                        else balance.replace(key, new Quantity(row.sample, row.amount - count));
                        recordDebit(row.sample, count);
                    }
                    return true;
                }
            }
            var predicate = fuzzy ? HologramMaterials.shellPredicate(stack) : HologramMaterials.paymentPredicate(stack);
            return take(predicate, count, simulate, true, true).values()
                .stream()
                .mapToLong(Integer::longValue)
                .sum() == count;
        }

        Map<ItemStack, Integer> take(Predicate<ItemStack> predicate, int count, boolean simulate, boolean whole,
            boolean protect) {
            if (count < 0) throw new IllegalArgumentException("Negative take count: " + count);
            if (count == 0) return Collections.emptyMap();
            var selected = new LinkedHashMap<ItemStack, Integer>();
            var pending = protect ? protectedAssets : null;
            long found = allocate(balance, predicate, count, pending, currentAssets, selected);
            if (whole && found != count) return Collections.emptyMap();
            if (!simulate) selected.forEach(this::hold);
            return selected;
        }

        private void hold(ItemStack item, int count) {
            if (count < 0) throw new IllegalArgumentException("Negative hold count: " + count);
            if (count == 0) return;
            change(balance, item, -(long) count);
            recordDebit(item, count);
        }

        private void recordDebit(ItemStack item, int count) {
            if (first == null && held == null) first = new Quantity(copy(item, 1), count);
            else change(payments(), item, count);
        }

        private Map<ExactKey, Quantity> payments() {
            if (held == null) {
                held = new LinkedHashMap<>();
                if (first != null) {
                    held.put(HologramValues.stackKey(first.sample), first);
                    first = null;
                }
            }
            return held;
        }

        long count(ItemStack sample, long limit) {
            if (limit < 0L) throw new IllegalArgumentException("Negative count limit: " + limit);
            if (limit == 0L || sample == null) return 0L;
            var predicate = HologramMaterials.paymentPredicate(sample);
            long remaining = limit;
            for (var row : balance.values()) {
                if (predicate.test(row.sample)) remaining -= Math.min(remaining, row.amount);
                if (remaining == 0L) break;
            }
            return limit - remaining;
        }

        void commit() {
            long amount = first != null ? first.amount : held == null ? 0 : total(held);
            receipt.setLong("spent", Math.addExact(receipt.getLong("spent"), amount));
            first = null;
            held = null;
        }

        void rollback() {
            if (first != null) change(balance, first.sample, first.amount);
            if (held != null) for (var row : held.values()) change(balance, row.sample, row.amount);
            first = null;
            held = null;
        }

        void freeze() {
            frozen = true;
            var pending = new NBTTagCompound();
            pending.setString("state", UNVERIFIED_PLACEMENT);
            pending.setIntArray("cell", new int[] { x, y, z });
            pending.setTag("items", encode(payments()));
            pending.setLong("amount", total(held));
            receipt.setTag("cellPending", pending);
        }
    }

    private static Predicate<ItemStack> predicate(Request request) {
        return request.fuzzy ? HologramMaterials.shellPredicate(request.sample)
            : HologramMaterials.paymentPredicate(request.sample);
    }

    /** If selection is omitted, allocate from the supplied scratch balance directly. */
    private static long allocate(Map<ExactKey, Quantity> from, Predicate<ItemStack> predicate, long count,
        Map<ExactKey, Long> protectedAssets, Map<ExactKey, Long> currentAssets, Map<ItemStack, Integer> selection) {
        if (count < 0L) throw new IllegalArgumentException("Negative allocation count: " + count);
        if (count == 0L) return 0L;
        long remaining = count;
        var items = from.entrySet()
            .iterator();
        while (remaining > 0L && items.hasNext()) {
            var entry = items.next();
            var row = entry.getValue();
            if (!predicate.test(row.sample)) continue;
            long protectedCount = protectedQuantity(entry.getKey(), protectedAssets, currentAssets);
            long available = row.amount > protectedCount ? row.amount - protectedCount : 0L;
            long take = Math.min(remaining, available);
            if (selection != null && take > Integer.MAX_VALUE) take = Integer.MAX_VALUE;
            if (take == 0L) continue;
            if (selection != null) selection.put(row.sample, (int) take);
            else if (take == row.amount) items.remove();
            else entry.setValue(new Quantity(row.sample, row.amount - take));
            remaining -= take;
        }
        return count - remaining;
    }

    private static long protectedQuantity(ExactKey key, Map<ExactKey, Long> pending, Map<ExactKey, Long> current) {
        if (pending == null || pending.isEmpty()) return 0L;
        long p = Math.max(0L, pending.getOrDefault(key, 0L));
        long c = Math.max(0L, current == null ? 0L : current.getOrDefault(key, 0L));
        return p > c ? p - c : 0L;
    }

    private static void change(Map<ExactKey, Quantity> target, ItemStack item, long delta) {
        if (delta == 0) return;
        var key = HologramValues.stackKey(item);
        var existing = target.get(key);
        long amount = Math.addExact(existing == null ? 0 : existing.amount, delta);
        if (amount < 0) throw new IllegalStateException("Prepaid balance underflow");
        if (amount == 0) target.remove(key);
        else target.put(key, new Quantity(existing == null ? copy(item, 1) : existing.sample, amount));
    }

    private static long total(Map<ExactKey, Quantity> items) {
        long total = 0;
        for (var item : items.values()) total = Math.addExact(total, item.amount);
        return total;
    }

    private static ItemStack copy(ItemStack sample, int count) {
        var stack = sample.copy();
        stack.stackSize = count;
        return stack;
    }

    private static NBTTagList encode(Map<ExactKey, Quantity> items) {
        var result = new NBTTagList();
        for (var item : items.values()) {
            var row = new NBTTagCompound();
            row.setTag("stack", item.sample.writeToNBT(new NBTTagCompound()));
            row.setLong("amount", item.amount);
            result.appendTag(row);
        }
        return result;
    }

    private void recordOperation(String key, String kind, String source, List<ItemStack> items) {
        if (receipt.hasKey(key)) throw new IllegalStateException("施工材料操作待核定。");
        var operation = new NBTTagCompound();
        var rows = new NBTTagList();
        for (var item : items) {
            var row = new NBTTagCompound();
            row.setTag("stack", copy(item, 1).writeToNBT(new NBTTagCompound()));
            row.setLong("amount", item.stackSize);
            rows.appendTag(row);
        }
        operation.setString("kind", kind);
        operation.setString("source", source);
        operation.setTag("items", rows);
        receipt.setTag(key, operation);
        persistLegacy();
    }

    private void persist() {
        receipt.setTag("balance", encode(balance));
        journal.persist();
    }

    private void persistLegacy() {
        if (journal.legacy()) persist();
    }

    void settle(int protectedSlot, boolean deliver) {
        settle(protectedSlot, deliver, () -> false, System.nanoTime());
    }

    /** Returns false only when the same live balance can continue dropping on the next tick. */
    boolean settle(int protectedSlot, boolean deliver, BooleanSupplier canDrop, long deadline) {
        return settle(player, protectedSlot, deliver, canDrop, deadline);
    }

    private boolean settle(EntityPlayerMP actor, int protectedSlot, boolean deliver, BooleanSupplier canDrop,
        long deadline) {
        runtime();
        if (settled() || settling) return true;
        var current = OWNED_SETTLEMENTS.putIfAbsent(journal.file(), this);
        if (current != null && current != this) return true;
        settlementPlayer = actor;
        prepayment = null;
        settling = true;
        boolean continued = false;
        try {
            if (journal.legacy()) {
                requireSave(actor);
                settleLegacy(actor, protectedSlot, deliver);
            } else {
                try {
                    requireSave(actor);
                    if (lastSaved != null || saveFailed) journal.requireCurrent();
                    if (deliver && dropContext == null) {
                        var context = deliver(actor, protectedSlot);
                        if (!balance.isEmpty() && !unresolved() && canDrop.getAsBoolean()) dropContext = context;
                    }
                    if (deliver && dropContext != null && !dropSome(actor, canDrop, deadline)) {
                        continued = true;
                        return false;
                    }
                } catch (RuntimeException | LinkageError failure) {
                    GTMiaoBlueprint.LOG.warn("Prepaid construction delivery retained", failure);
                }
                publishDeferred(actor);
            }
            return true;
        } finally {
            settling = false;
            if (!continued) {
                dropContext = null;
                if (!saveFailed) OWNED_SETTLEMENTS.remove(journal.file(), this);
            }
        }
    }

    private void settleLegacy(EntityPlayerMP actor, int protectedSlot, boolean deliver) {
        receipt.setString("phase", "settling");
        persist();
        if (deliver) deliver(actor, protectedSlot);
        if (balance.isEmpty() && !unresolved()) journal.settle();
    }

    private void publishDeferred(EntityPlayerMP actor) {
        try {
            requireSave(actor);
            boolean published = journal.published();
            receipt.setTag("balance", encode(balance));
            if (balance.isEmpty() && !unresolved()) {
                if (published) journal.settle();
                complete = true;
            } else if (!receipt.equals(lastSaved)) {
                journal.ensureDirectory(actor);
                journal.persist();
                lastSaved = (NBTTagCompound) receipt.copy();
            }
            saveFailed = false;
        } catch (RuntimeException | LinkageError failure) {
            saveFailed = true;
            GTMiaoBlueprint.LOG.warn("Cannot save prepaid construction balance for " + journal.request(), failure);
        }
    }

    private void requireSave(EntityPlayerMP actor) {
        if (!journal.file()
            .equals(HologramPrepaidJournal.path(actor)))
            throw new IllegalStateException("Construction settlement save changed");
    }

    boolean settled() {
        return complete || journal.settled();
    }

    private boolean unresolved() {
        return receipt.hasKey("debitPending") || receipt.hasKey("refundPending")
            || receipt.hasKey("cellPending")
            || externalSaveUnverified();
    }

    private boolean externalSaveUnverified() {
        String recorded = receipt.getString("externalDebitRuntime");
        return !recorded.isEmpty() && !recorded.equals(runtime());
    }

    private HologramMaterials.Context deliver(EntityPlayerMP actor, int protectedSlot) {
        if (receipt.hasKey("refundPending") || externalSaveUnverified()
            || !journal.legacy() && receipt.hasKey("debitPending")
            || receipt.getCompoundTag("cellPending")
                .getString("state")
                .equals("writing"))
            return null;
        if (balance.isEmpty()) return null;
        var settings = new HologramMaterials.Settings();
        var context = new HologramMaterials.Context(actor, settings, protectedSlot);
        String me = context.prepaidMeDestination(receipt.getString("meSource"));
        if (me != null && !me.isEmpty()) for (var item : available()) returnMe(context, me, item);
        if (!balance.isEmpty()) for (var bag : context.prepaidBackpackDestinations()) {
            var items = available();
            if (items.isEmpty()) break;
            var after = HologramBackpackMaterials.insertBatch(bag, actor, items, remainders -> {
                var offered = new ArrayList<ItemStack>();
                for (int index = 0; index < items.size(); index++) {
                    var item = items.get(index);
                    int accepted = item.stackSize - remainders.get(index);
                    if (accepted > 0) offered.add(copy(item, accepted));
                }
                recordOperation("refundPending", "backpack", HologramBackpackMaterials.identity(bag), offered);
            });
            for (int index = 0; index < items.size(); index++) {
                var item = items.get(index);
                recordReturn("returnedBackpack", item, item.stackSize - after.get(index));
            }
            receipt.removeTag("refundPending");
            persistLegacy();
        }
        for (var item : available()) {
            int amount = item.stackSize;
            recordOperation("refundPending", "main", "", Collections.singletonList(item));
            context.returnPrepaidMain(item, new NBTTagCompound(), journal.legacy());
            confirmedReturn("returnedMain", amount, item);
        }
        return context;
    }

    private boolean dropSome(EntityPlayerMP actor, BooleanSupplier canDrop, long deadline) {
        do {
            if (stopping || balance.isEmpty() || !canDrop.getAsBoolean()) return true;
            var row = balance.values()
                .iterator()
                .next();
            var item = copy(row.sample, (int) Math.min(Integer.MAX_VALUE, row.amount));
            int dropped = dropContext.dropPrepaidStackAtPlayer(
                item,
                offered -> recordOperation(
                    "refundPending",
                    "ground",
                    dropPosition(actor),
                    Collections.singletonList(copy(item, offered))),
                accepted -> {
                    recordReturn("returnedGround", item, accepted);
                    receipt.removeTag("refundPending");
                });
            if (dropped == 0) return true;
        } while (System.nanoTime() < deadline);
        return balance.isEmpty() || stopping || !canDrop.getAsBoolean();
    }

    private static String dropPosition(EntityPlayerMP actor) {
        return actor.dimension + ":"
            + MathHelper.floor_double(actor.posX)
            + ","
            + MathHelper.floor_double(actor.posY)
            + ","
            + MathHelper.floor_double(actor.posZ);
    }

    private void returnMe(HologramMaterials.Context context, String source, ItemStack item) {
        boolean[] acknowledged = { false };
        try {
            context.returnPrepaidMe(
                source,
                item,
                new NBTTagCompound(),
                offered -> recordOperation(
                    "refundPending",
                    "me",
                    source,
                    Collections.singletonList(copy(item, offered))),
                accepted -> {
                    recordReturn("returnedMe", item, accepted);
                    receipt.removeTag("refundPending");
                    persistLegacy();
                    acknowledged[0] = true;
                });
        } catch (RuntimeException | LinkageError failure) {
            if (journal.legacy() || !acknowledged[0]) throw failure;
            // The remaining balance already excludes a successful native injection, even if charging failed.
            GTMiaoBlueprint.LOG.warn("AE transfer failed after confirming the prepaid return", failure);
        }
    }

    private List<ItemStack> available() {
        var result = new ArrayList<ItemStack>(balance.size());
        for (var row : balance.values()) result.add(copy(row.sample, (int) Math.min(Integer.MAX_VALUE, row.amount)));
        return result;
    }

    private void confirmedReturn(String counter, int amount, ItemStack remaining) {
        recordReturn(counter, remaining, amount - remaining.stackSize);
        receipt.removeTag("refundPending");
        persistLegacy();
    }

    private void recordReturn(String counter, ItemStack item, int accepted) {
        if (accepted < 0) throw new IllegalStateException("Invalid prepaid return quantity");
        if (accepted == 0) return;
        change(balance, item, -accepted);
        receipt.setLong(counter, Math.addExact(receipt.getLong(counter), accepted));
    }

    void report() {
        report(player);
    }

    private void report(EntityPlayerMP actor) {
        actor.addChatMessage(
            new ChatComponentTranslation(
                "gtmb.hologram.result.prepaid",
                receipt.getLong("spent"),
                receipt.getLong("returnedMe"),
                receipt.getLong("returnedBackpack"),
                receipt.getLong("returnedMain"),
                receipt.getLong("returnedGround"),
                knownRemaining(),
                unknownAmount()));
        if (saveFailed) actor.addChatMessage(new ChatComponentTranslation("gtmb.hologram.result.prepaid_unsaved"));
    }

    private long knownRemaining() {
        long total = total(balance);
        if (externalSaveUnverified() || receipt.getCompoundTag("cellPending")
            .getString("state")
            .equals("writing")) return 0;
        return total - Math.min(total, operationAmount("refundPending"));
    }

    private long unknownAmount() {
        var cell = receipt.getCompoundTag("cellPending");
        long disputed = externalSaveUnverified() || cell.getString("state")
            .equals("writing") ? total(balance) : operationAmount("refundPending");
        return Math.addExact(Math.addExact(disputed, cell.getLong("amount")), operationAmount("debitPending"));
    }

    private long operationAmount(String key) {
        var operation = receipt.getCompoundTag(key)
            .getTagList("items", 10);
        long count = 0;
        for (int index = 0; index < operation.tagCount(); index++) count = Math.addExact(
            count,
            operation.getCompoundTagAt(index)
                .getLong("amount"));
        return count;
    }

    static boolean pending(EntityPlayerMP player) {
        runtime();
        try {
            return OWNED_SETTLEMENTS.containsKey(HologramPrepaidJournal.path(player))
                || HologramPrepaidJournal.pending(player);
        } catch (IllegalStateException unreadable) {
            return true;
        }
    }

    private static HologramPrepaidMaterials recoverable(EntityPlayerMP player) {
        runtime();
        var owned = OWNED_SETTLEMENTS.get(HologramPrepaidJournal.path(player));
        if (owned != null) return owned;
        var journal = HologramPrepaidJournal.load(player);
        return journal == null || journal.settled() ? null : new HologramPrepaidMaterials(player, journal, () -> false);
    }

    static String status(EntityPlayerMP player) {
        var pending = recoverable(player);
        if (pending == null) return "";
        var cell = pending.receipt.getCompoundTag("cellPending");
        String status = "整单施工凭据 " + pending.journal.request()
            + "，已耗 "
            + pending.receipt.getLong("spent")
            + " 件，待交付 "
            + pending.knownRemaining()
            + " 件，待核定 "
            + pending.unknownAmount()
            + " 件。"
            + (pending.saveFailed ? "待退材料未能保存。" : "");
        if (UNVERIFIED_PLACEMENT.equals(cell.getString("state")) && cell.getIntArray("cell").length == 3)
            status += "\n维度 " + pending.receipt.getInteger("dimension")
                + " "
                + Arrays.toString(cell.getIntArray("cell"))
                + "，核实该格材料已消耗后用 prepaid-accept-cell <整单凭据编号>。";
        return status;
    }

    private static HologramPrepaidMaterials forConfirmation(EntityPlayerMP player, String request) {
        if (HologramConstructionJobs.active(player)) throw new IllegalStateException("施工尚未结束。");
        var pending = recoverable(player);
        if (pending == null || !pending.journal.request()
            .toString()
            .equals(request)) throw new IllegalStateException("整单施工凭据编号不匹配。");
        return pending;
    }

    static void acceptCell(EntityPlayerMP player, String request) {
        var pending = forConfirmation(player, request);
        if (HologramConstructionJournal.pending(player)) throw new IllegalStateException("请先核定现场，用 accept 确认施工凭据。");
        var receipt = pending.receipt;
        var cell = receipt.getCompoundTag("cellPending");
        if (pending.journal.legacy() || pending.settling
            || pending.saveFailed
            || stopping
            || pending.externalSaveUnverified()
            || receipt.hasKey("debitPending")
            || receipt.hasKey("refundPending")
            || !UNVERIFIED_PLACEMENT.equals(cell.getString("state")))
            throw new IllegalStateException("该整单凭据没有可核定的单格，或另有未确认操作。");
        if (!validCellPayment(cell)) throw new IllegalStateException("该格的材料明细与数量无法核对，已保留原凭据。");
        // Cell.take already removed these items from balance. Publish the decision before any remaining delivery.
        receipt.setLong("spent", Math.addExact(receipt.getLong("spent"), cell.getLong("amount")));
        receipt.removeTag("cellPending");
        pending.journal.persist();
        resume(player);
    }

    private static boolean validCellPayment(NBTTagCompound cell) {
        if (cell.getIntArray("cell").length != 3 || !cell.hasKey("amount", 4)
            || !(cell.getTag("items") instanceof NBTTagList items)
            || items.tagCount() > 0 && items.func_150303_d() != 10) return false;
        long amount = 0;
        for (int index = 0; index < items.tagCount(); index++) {
            var row = items.getCompoundTagAt(index);
            if (!row.hasKey("amount", 4) || row.getLong("amount") <= 0
                || ItemStack.loadItemStackFromNBT(row.getCompoundTag("stack")) == null) return false;
            amount = Math.addExact(amount, row.getLong("amount"));
        }
        return amount == cell.getLong("amount");
    }

    static void confirmNativeSave(EntityPlayerMP player, String request) {
        var pending = forConfirmation(player, request);
        if (!pending.journal.legacy() || pending.settling
            || !pending.externalSaveUnverified()
            || pending.receipt.hasKey("debitPending")
            || pending.receipt.hasKey("refundPending")
            || pending.receipt.hasKey("cellPending")) throw new IllegalStateException("该凭据不是只待核对外部存档，或另有未确认操作。");
        pending.receipt.removeTag("externalDebitRuntime");
        pending.persist();
        pending.settle(player, player.inventory.currentItem, player.isEntityAlive(), () -> false, System.nanoTime());
        pending.report(player);
    }

    static void resume(EntityPlayerMP player) {
        runtime();
        if (stopping || HologramConstructionJobs.active(player)) return;
        var pending = recoverable(player);
        if (pending == null || pending.settling || !online(player)) return;
        if (RECOVERING_DROPS.contains(pending)) {
            if (pending.settlementPlayer == player) return;
            pending.deferDrops();
            pending = recoverable(player);
            if (pending == null) return;
        }
        pending.resumeOnline(player, HologramWorkBudget.deadline(HologramWorkBudget.SLICE_NANOS));
    }

    private static boolean online(EntityPlayerMP player) {
        return HologramWorkspace.actionPlayer(player.getUniqueID()) == player && player.isEntityAlive();
    }

    private void resumeOnline(EntityPlayerMP actor, long deadline) {
        RECOVERING_DROPS.remove(this);
        if (settle(actor, actor.inventory.currentItem, true, () -> !stopping && online(actor), deadline)) {
            if (online(actor)) report(actor);
        } else RECOVERING_DROPS.add(this);
    }

    private void deferDrops() {
        RECOVERING_DROPS.remove(this);
        settle(settlementPlayer, settlementPlayer.inventory.currentItem, false, () -> false, System.nanoTime());
    }

    static void tickDeferred(long deadline) {
        if (RECOVERING_DROPS.isEmpty() || stopping || System.nanoTime() >= deadline) return;
        var pending = new ArrayList<>(RECOVERING_DROPS);
        for (int index = 0; index < pending.size(); index++) {
            long now = System.nanoTime();
            if (now >= deadline) break;
            var recovery = pending.get(index);
            if (!RECOVERING_DROPS.contains(recovery)) continue;
            var actor = recovery.settlementPlayer;
            if (!online(actor)) {
                recovery.deferDrops();
                var successor = HologramWorkspace.actionPlayer(actor.getUniqueID());
                if (successor != null && successor != actor) resume(successor);
            } else recovery.resumeOnline(actor, now + (deadline - now) / (pending.size() - index));
        }
    }

    /** Close shared recovery before jobs finish and before the server saves and unloads its worlds. */
    static void stopDeferred() {
        runtime();
        stopping = true;
        for (var pending : new ArrayList<>(RECOVERING_DROPS)) pending.deferDrops();
    }

    /** Called after jobs retire and before orderly shutdown discards the live balances. */
    static void retryUnsaved() {
        for (var pending : new ArrayList<>(OWNED_SETTLEMENTS.values())) {
            if (!pending.saveFailed || pending.settling) continue;
            pending.publishDeferred(pending.settlementPlayer);
            if (!pending.saveFailed) OWNED_SETTLEMENTS.remove(pending.journal.file(), pending);
        }
    }
}
