// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.hologram;

import java.io.IOException;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import com.miaokatze.gtmb.hologram.HologramBlueprintResources.ExactKey;
import com.miaokatze.gtmb.hologram.gtnb.NativeBlueprintSpatialView;

/** Server-thread dry run. A copy multiplier never multiplies a world scan, stock or an installed block. */
final class HologramProjectionQuote {

    private static final class Cell {

        final HologramNativeConstruction.Prepared target;
        final int total;
        int first;

        Cell(HologramNativeConstruction.Prepared target, int total) {
            this.target = target;
            first = this.total = total;
        }
    }

    private final HologramNativeLocalConstruction.Prepared prepared;
    private final HologramSession tx;
    private final int copies;
    private final int[] anchor, recipe, bindings, rotated = new int[3];
    private final int frameX, frameY, frameZ;
    private final HologramPreviewPose pose;
    private final long rules = DecorationVoucherConfig.revision();
    private final boolean enabled = HologramDecorationVoucher.enabled();
    private final HologramMaterialQuote.StockSnapshot stock;
    private final String orderNetwork;
    private final Iterator<Map.Entry<Long, HologramNativeBlueprintDraft.Execution>> descriptors;
    private final Map<Long, Cell> cells = new LinkedHashMap<>();
    private final NativeBlueprintSpatialView.Cursor cursor;
    private final Map<ExactKey, NBTTagCompound> items = new LinkedHashMap<>();
    private final Map<Object, NBTTagCompound> resources = new LinkedHashMap<>();
    private final List<Cell> decorations = new ArrayList<>();
    private Iterator<Cell> billing;
    private BigInteger energy = BigInteger.ZERO;
    private int voucherRequired, matched;
    private long unaccounted;
    private boolean cacheReviewRequired;
    private DecorationPass ordinary, waived;
    private HologramMaterialQuote.Preparation preparation;
    private NBTTagCompound result;

    HologramProjectionQuote(EntityPlayerMP player, HologramNativeLocalConstruction.Prepared prepared,
        HologramMaterials.Settings settings, int[] anchor, int[] recipe, int[] bindingSlots, int copies,
        boolean voucher) throws IOException {
        this(player, prepared, settings, anchor, recipe, bindingSlots, copies, voucher, false);
    }

    HologramProjectionQuote(EntityPlayerMP player, HologramNativeLocalConstruction.Prepared prepared,
        HologramMaterials.Settings settings, int[] anchor, int[] recipe, int[] bindingSlots, int copies,
        boolean voucher, boolean order) throws IOException {
        if (copies < 1 || anchor != null && anchor.length != 3
            || recipe.length > HologramPreviewPose.MAX_RECIPE_LENGTH
            || !HologramSavedBindingChoices.valid(bindingSlots)
            || voucher && !enabled) throw new IOException("Invalid projection quote");
        this.prepared = prepared;
        this.copies = copies;
        this.recipe = recipe.clone();
        bindings = bindingSlots.clone();
        this.anchor = anchor == null ? new int[3] : anchor.clone();
        var rotation = new HologramPreviewPose();
        for (int axis : recipe) {
            if (axis != 0 && axis != 1) throw new IOException("Invalid projection pose");
            rotation = rotation.turn(axis == 1);
        }
        pose = rotation;
        var frame = prepared.source.definition()
            .frame();
        frameX = frame.anchorX;
        frameY = frame.anchorY;
        frameZ = frame.anchorZ;
        descriptors = prepared.targets.entrySet()
            .iterator();
        cursor = anchor == null ? null : prepared.source.cursor();
        tx = new HologramSession(player, this.anchor[0], this.anchor[1], this.anchor[2], false, 1, false);
        tx.virtual = tx.virtualPlacement = true;
        tx.virtualLocked = anchor != null;
        tx.virtualPreset = prepared.draft.header();
        tx.placementDeidentificationChosen = tx.virtualPreset.deidentificationChosen;
        tx.jobVoucherRequested = voucher;
        tx.networkBindings.quoteOnly = true;
        tx.materialSettings = settings;
        // Supplying an isolated context also avoids the normal lazy initialization's recovery delivery.
        tx.materialContext = new HologramMaterials.Context(player, settings, tx.slot);
        orderNetwork = order && settings.me ? tx.materialContext.craftingTerminalIdentity() : "";
        stock = new HologramMaterialQuote.StockSnapshot(HologramMaterialQuote.stock(tx));
    }

    boolean orderSourceCurrent() {
        if (orderNetwork.isEmpty() || !orderNetwork.equals(tx.materialContext.craftingTerminalIdentity())) return false;
        var live = new HologramMaterials.Context(tx.player, tx.materialSettings, tx.slot);
        return orderNetwork.equals(live.craftingTerminalIdentity())
            && live.craftingGrid() == tx.materialContext.craftingGrid();
    }

    boolean advance(long deadlineNanos) throws IOException {
        if (!prepared.currentVersion.getAsBoolean() || tx.player.isDead
            || tx.player.worldObj != tx.libraryWorld
            || tx.player.dimension != tx.dimension
            || tx.player.inventory.currentItem != tx.slot
            || tx.player.getHeldItem() != tx.boundTool
            || rules != DecorationVoucherConfig.revision()
            || enabled != HologramDecorationVoucher.enabled()) throw new IOException("Stale projection quote");
        while (result == null && System.nanoTime() < deadlineNanos) {
            if (descriptors.hasNext()) resolve(descriptors.next());
            else if (cursor != null && cursor.hasNext()) scan();
            else if (billing == null) billing = cells.values()
                .iterator();
            else if (billing.hasNext()) charge(billing.next());
            else if (ordinary == null) {
                ordinary = new DecorationPass(false);
                waived = new DecorationPass(true);
            } else if (!ordinary.done()) ordinary.step();
            else if (!waived.done()) waived.step();
            else if (preparation == null) prepare();
            else if (preparation.step(Integer.MAX_VALUE, deadlineNanos)) finish();
        }
        return result != null;
    }

    NBTTagCompound result() {
        if (result == null) throw new IllegalStateException("Projection stock not observed yet");
        return result;
    }

    private void resolve(Map.Entry<Long, HologramNativeBlueprintDraft.Execution> descriptor) {
        int count = prepared.source.counts()
            .get(descriptor.getKey());
        try {
            var target = HologramNativeLocalConstruction.resolve(tx, descriptor.getValue(), recipe, bindings);
            cells.put(descriptor.getKey(), new Cell(target, count));
        } catch (IOException unsupported) {
            // Partial orders contain only costs that the server could independently validate.
            unaccounted = Math.addExact(unaccounted, (long) copies * count);
        }
    }

    private void scan() throws IOException {
        cursor.advance();
        Cell cell = cells.get(cursor.descriptor());
        if (cell == null) return;
        try {
            pose.apply(
                Math.subtractExact(cursor.x(), frameX),
                Math.subtractExact(cursor.y(), frameY),
                Math.subtractExact(cursor.z(), frameZ),
                rotated);
            int x = Math.addExact(anchor[0], rotated[0]);
            int y = Math.addExact(anchor[1], rotated[1]);
            int z = Math.addExact(anchor[2], rotated[2]);
            if (HologramWorldFlow.worldPosition(x, y, z, tx.libraryWorld.getHeight())
                && tx.libraryWorld.blockExists(x, y, z)) {
                if (reusesExisting(tx, cell.target, x, y, z)) {
                    cell.first--;
                    matched++;
                }
                return;
            }
        } catch (ArithmeticException | IOException unsupported) {
            // An unreadable first site is neither a confirmed match nor a known billable cell.
        }
        cell.first--;
        unaccounted++;
    }

    /** A paid machine that only needs in-place alignment or casing synchronization needs no spare. */
    static boolean reusesExisting(HologramSession session, HologramNativeConstruction.Prepared target, int x, int y,
        int z) throws IOException {
        return HologramNativeConstruction.matches(session, target, x, y, z)
            || HologramNativeConstruction.synchronizable(session, target, x, y, z);
    }

    static long quantity(int copies, int total, int first) {
        if (copies < 1 || first < 0 || first > total) throw new IllegalArgumentException("Invalid copy count");
        return (long) (copies - 1) * total + first;
    }

    private void charge(Cell cell) throws IOException {
        long count = quantity(copies, cell.total, cell.first);
        if (count == 0) return;
        var target = cell.target;
        boolean eligible = HologramDecorationVoucher
            .waivesPlacementCost(target.block, target.sample, target.decoration, target.freeShell);
        if (eligible) voucherRequired = Math.max(voucherRequired, cell.first > 0 ? copies : copies - 1);
        if (target.decoration != null) decorations.add(cell);
        else if (!target.freeShell) {
            var row = add(items, HologramEssentia.shellMaterial(target.sample), count);
            increase(row, "shellRequired", count);
            if (eligible) increase(row, "voucherShellRequired", count);
        }
        for (var cover : target.covers) add(items, cover, count);
        for (var item : target.resources.items) add(items, item, Math.multiplyExact(count, item.stackSize));
        for (var fluid : target.resources.fluids) {
            var row = resources.computeIfAbsent(new ExactKey(null, fluid.stack), key -> {
                var resource = resource("fluid", fluid.stack.getLocalizedName());
                resource.setTag("fluid", fluid.stack.writeToNBT(new NBTTagCompound()));
                return resource;
            });
            increase(row, "required", Math.multiplyExact(count, fluid.amount));
        }
        for (var cost : target.resources.essentia) {
            var row = resources.computeIfAbsent(cost.aspect, key -> {
                var resource = resource("essentia", HologramEssentia.displayName(cost.aspect));
                resource.setString("aspect", cost.aspect);
                return resource;
            });
            increase(row, "required", Math.multiplyExact(count, cost.amount));
        }
        energy = energy.add(target.resources.energy.multiply(BigInteger.valueOf(count)));
        cacheReviewRequired |= !target.buffers.demand.empty();
        if (items.size() + resources.size() > HologramMaterialStockWire.MAX_ROWS)
            throw new IOException("Too many projection materials");
    }

    private static NBTTagCompound resource(String type, String name) {
        var row = new NBTTagCompound();
        row.setString("type", type);
        row.setString("name", name);
        return row;
    }

    private static NBTTagCompound add(Map<ExactKey, NBTTagCompound> rows, ItemStack item, long count) {
        var row = rows.get(HologramValues.lookupKey(item));
        if (row == null) {
            ItemStack sample = item.copy();
            sample.stackSize = 1;
            row = sample.writeToNBT(new NBTTagCompound());
            rows.put(HologramValues.stackKey(sample), row);
        }
        increase(row, "required", count);
        return row;
    }

    private static void increase(NBTTagCompound row, String key, long count) {
        row.setLong(key, Math.addExact(row.getLong(key), count));
    }

    /**
     * Each construction starts its own fractional ledger. Repeat a complete copy in bulk until a prebuilt
     * choice would exhaust stock, then re-evaluate its alternatives. Across copies the stock is shared.
     */
    private final class DecorationPass {

        final boolean voucher;
        final Map<ExactKey, NBTTagCompound> charged = new LinkedHashMap<>(), batch = new LinkedHashMap<>();
        private HologramDecorMaterials.ProjectionLedger ledger = new HologramDecorMaterials.ProjectionLedger();
        private int remaining = decorations.isEmpty() ? 0 : copies;
        private int index;

        DecorationPass(boolean voucher) {
            this.voucher = voucher;
        }

        boolean done() {
            return remaining == 0;
        }

        long available(ItemStack sample) {
            var key = HologramValues.lookupKey(sample);
            var fixed = items.get(key);
            long reserved = fixed == null ? 0 : fixed.getLong("required");
            if (voucher && fixed != null) reserved -= fixed.getLong("voucherShellRequired");
            var used = charged.get(key);
            long balance = Math.max(0L, stock.exact(sample, Long.MAX_VALUE) - reserved);
            return used == null ? balance : Math.max(0L, balance - used.getLong("required"));
        }

        void step() throws IOException {
            if (index < decorations.size()) {
                Cell cell = decorations.get(index++);
                int count = remaining == copies ? cell.first : cell.total;
                if (count == 0) return;
                var target = cell.target;
                var costs = target.decoration;
                if (voucher && HologramDecorationVoucher
                    .waivesPlacementCost(target.block, target.sample, costs, target.freeShell))
                    costs = HologramDecorationVoucher.payable(target.block, costs);
                for (var cost : costs.costs) {
                    if (cost.numerator == 0) continue;
                    long need = (long) cost.prebuilt.stackSize * count;
                    for (var option : cost.alternatives) {
                        var inBatch = batch.get(HologramValues.lookupKey(option));
                        long used = inBatch == null ? 0 : inBatch.getLong("required");
                        long take = Math.min(need, available(option) - used);
                        if (take > 0) {
                            add(batch, option, take);
                            need -= take;
                        }
                        if (need == 0) break;
                    }
                    if (need > 0) {
                        long raw = ledger.charge(cost, need);
                        if (raw > 0) add(batch, cost.raw, raw);
                    }
                }
                return;
            }
            int repeats = remaining == copies && cursor != null ? 1 : remaining;
            for (var row : batch.values()) {
                long available = available(ItemStack.loadItemStackFromNBT(row));
                if (available > 0) repeats = (int) Math.min(repeats, Math.max(1, available / row.getLong("required")));
            }
            for (var row : batch.values())
                add(charged, ItemStack.loadItemStackFromNBT(row), Math.multiplyExact(row.getLong("required"), repeats));
            if (charged.size() > HologramMaterialStockWire.MAX_ROWS)
                throw new IOException("Too many projection decorations");
            remaining -= repeats;
            batch.clear();
            ledger = new HologramDecorMaterials.ProjectionLedger();
            index = 0;
        }
    }

    private void prepare() throws IOException {
        var normal = new NBTTagList();
        items.values()
            .forEach(normal::appendTag);
        var discounted = HologramMaterialQuote.voucherRows(normal);
        HologramMaterialQuote.mergeRows(normal, ordinary.charged.values());
        HologramMaterialQuote.mergeRows(discounted, waived.charged.values());
        var other = new NBTTagList();
        resources.values()
            .forEach(other::appendTag);
        if (energy.signum() > 0) {
            var row = resource("energy", "EU");
            var available = stock.energy(tx);
            row.setString("required", energy.toString());
            row.setString("available", available.toString());
            row.setString(
                "missing",
                energy.subtract(available)
                    .max(BigInteger.ZERO)
                    .toString());
            other.appendTag(row);
        }
        if (Math.max(normal.tagCount(), discounted.tagCount()) + other.tagCount() > HologramMaterialStockWire.MAX_ROWS)
            throw new IOException("Too many projection materials");
        preparation = new HologramMaterialQuote.Preparation(tx, normal, discounted, other, stock);
    }

    private void finish() {
        long available = HologramDecorationVoucher.available(tx.player);
        var normal = tx.materialQuoteCache.ordinary.getTagList("rows", 10);
        var discounted = tx.materialQuoteCache.voucher.getTagList("rows", 10);
        boolean voucher = tx.jobVoucherRequested;
        var selected = voucher ? discounted : normal;
        for (int i = 0; i < selected.tagCount(); i++) selected.getCompoundTagAt(i)
            .setBoolean("availableKnown", true);
        result = new NBTTagCompound();
        result.setTag("rows", selected);
        result.setBoolean("complete", true);
        result.setBoolean("voucherEnabled", enabled);
        result.setBoolean("voucherRequested", voucher);
        result.setBoolean("voucherEligible", voucherRequired > 0);
        result.setLong("voucherAvailable", available);
        result.setInteger("voucherRequired", voucherRequired);
        result.setInteger("matched", matched);
        result.setInteger("copies", copies);
        result.setLong("unaccounted", unaccounted);
        result.setBoolean("cacheReviewRequired", cacheReviewRequired);
        boolean normalMissing = missing(normal);
        boolean discountedMissing = !enabled ? normalMissing : missing(discounted) || available < voucherRequired;
        result.setString("color", color(voucher, normalMissing, discountedMissing, unaccounted));
    }

    static boolean missing(NBTTagList rows) {
        for (int i = 0; i < rows.tagCount(); i++) {
            var row = rows.getCompoundTagAt(i);
            if (HologramMaterialQuote.quantity(row, row.hasKey("missingExact", 8) ? "missingExact" : "missing") > 0)
                return true;
        }
        return false;
    }

    static String color(boolean voucher, boolean normalMissing, boolean discountedMissing, long unaccounted) {
        if ((voucher || normalMissing) && discountedMissing) return "red";
        if (unaccounted > 0) return "unknown";
        return !voucher && normalMissing ? "orange" : "green";
    }
}
