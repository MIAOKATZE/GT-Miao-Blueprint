// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.hologram;

import java.util.HashMap;
import java.util.Map;

import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;

import com.miaokatze.gtmb.hologram.HologramBlueprintResources.ExactKey;

/** Remaining payment budgets and cached native stock pools. No world/cell traversal is performed here. */
final class HologramMaterialReservations {

    private static final Map<Item, Boolean> COORDINATE_ITEMS = new java.util.IdentityHashMap<>();

    interface Stock {

        long count(ItemStack sample, boolean strict);
    }

    private final Map<ExactKey, Long> pending;
    private final Budget budget = new Budget();
    private final Map<ExactKey, Long> strictStock = new HashMap<>(), absoluteStock = new HashMap<>(),
        broadStock = new HashMap<>();
    private final Stock stock;

    HologramMaterialReservations(Map<ExactKey, Long> pending, Stock stock) {
        this.pending = pending;
        this.stock = stock;
        for (Map.Entry<ExactKey, Long> entry : pending.entrySet()) {
            long amount = requireNonNegative(entry.getValue(), "pending reservation amount");
            budget.addExact(entry.getKey(), sample(entry.getKey()), amount);
        }
    }

    boolean owns(Map<ExactKey, Long> other) {
        return pending == other;
    }

    Selection selection(Map<ExactKey, Long> current, ItemStack payment, boolean fuzzy) {
        return new Selection(current, payment, fuzzy);
    }

    void committed(Map<ExactKey, Long> paid) {
        if (paid == null || paid.isEmpty()) return;
        Budget staged = budget.copy();
        for (Map.Entry<ExactKey, Long> entry : paid.entrySet()) {
            long amount = requireNonNegative(entry.getValue(), "committed amount");
            staged.subtractExact(entry.getKey(), sample(entry.getKey()), amount);
        }
        budget.replaceWith(staged);
    }

    void invalidateStock() {
        strictStock.clear();
        absoluteStock.clear();
        broadStock.clear();
    }

    void extracted(ItemStack actual, long amount) {
        requireNonNegative(amount, "extracted amount");
        if (actual == null || amount == 0L) return;
        decrement(strictStock, HologramValues.lookupKey(actual), amount);
        if (coordinate(actual)) {
            decrement(absoluteStock, key(actual, 1), amount);
            decrement(broadStock, key(actual, 2), amount);
        }
    }

    private static void decrement(Map<ExactKey, Long> stocks, ExactKey key, long amount) {
        requireNonNegative(amount, "decrement amount");
        Long known = stocks.get(key);
        if (known != null) stocks.put(key, known > amount ? known - amount : 0L);
    }

    private long stock(ItemStack actual, int priority) {
        Map<ExactKey, Long> cache = priority == 0 ? strictStock : priority == 1 ? absoluteStock : broadStock;
        ExactKey key = priority == 0 ? HologramValues.stackKey(actual) : key(actual, priority);
        Long known = cache.get(key);
        if (known == null) {
            known = Math.max(0L, stock.count(priority == 0 ? actual : paymentSample(actual, priority), priority == 0));
            cache.put(key, known);
        }
        return known;
    }

    final class Selection {

        final boolean guarded;
        private final Map<ExactKey, Long> current;
        private final Budget currentBudget = new Budget();
        private final Budget used = new Budget();
        private final Map<ExactKey, Long> usedExact = new HashMap<>();
        private final boolean fuzzy;
        private final int priority;

        Selection(Map<ExactKey, Long> current, ItemStack payment, boolean fuzzy) {
            this.current = current;
            this.fuzzy = fuzzy;
            priority = priority(payment);
            guarded = fuzzy || priority > 0;
            if (priority > 0) for (Map.Entry<ExactKey, Long> entry : current.entrySet()) {
                long amount = requireNonNegative(entry.getValue(), "current reservation amount");
                currentBudget.addExact(entry.getKey(), sample(entry.getKey()), amount);
            }
        }

        long allowance(ItemStack actual, long limit) {
            requireNonNegative(limit, "allowance limit");
            if (limit == 0L || !guarded || actual == null) return limit;
            ExactKey raw = HologramValues.lookupKey(actual);
            long exactNeed = fuzzy ? positiveDiff(pending.getOrDefault(raw, 0L), current.getOrDefault(raw, 0L))
                : positiveDiff(budget.strict.getOrDefault(raw, 0L), currentBudget.strict.getOrDefault(raw, 0L));
            long result = limit;
            if (exactNeed > 0L)
                result = Math.min(result, surplus(stock(actual, 0), exactNeed, usedExact.getOrDefault(raw, 0L)));
            if (priority > 0) {
                ExactKey absolute = key(actual, 1);
                long need = positiveDiff(
                    budget.absolute.getOrDefault(absolute, 0L),
                    currentBudget.absolute.getOrDefault(absolute, 0L));
                if (need > 0L) result = Math
                    .min(result, surplus(stock(actual, 1), need, used.absolute.getOrDefault(absolute, 0L)));
                if (priority == 2) {
                    ExactKey broad = key(actual, 2);
                    need = positiveDiff(
                        budget.broad.getOrDefault(broad, 0L),
                        currentBudget.broad.getOrDefault(broad, 0L));
                    if (need > 0L)
                        result = Math.min(result, surplus(stock(actual, 2), need, used.broad.getOrDefault(broad, 0L)));
                }
            }
            return result;
        }

        void extracted(ItemStack actual, long amount) {
            requireNonNegative(amount, "selection extracted amount");
            if (actual == null || amount == 0L) return;
            ExactKey exactKey = HologramValues.stackKey(actual);
            long nextExact = Math.addExact(usedExact.getOrDefault(exactKey, 0L), amount);
            if (coordinate(actual)) {
                ExactKey k1 = key(actual, 1);
                ExactKey k2 = key(actual, 2);
                long nextAbs = Math.addExact(used.absolute.getOrDefault(k1, 0L), amount);
                long nextBroad = Math.addExact(used.broad.getOrDefault(k2, 0L), amount);
                usedExact.put(exactKey, nextExact);
                used.absolute.put(k1, nextAbs);
                used.broad.put(k2, nextBroad);
            } else {
                usedExact.put(exactKey, nextExact);
            }
        }
    }

    private static long requireNonNegative(Long value, String label) {
        if (value == null || value < 0L) throw new IllegalArgumentException("Negative or null " + label + ": " + value);
        return value;
    }

    private static long requireNonNegative(long value, String label) {
        if (value < 0L) throw new IllegalArgumentException("Negative " + label + ": " + value);
        return value;
    }

    private static long positiveDiff(long total, long part) {
        long clampedTotal = Math.max(0L, total);
        long clampedPart = Math.max(0L, part);
        return clampedTotal > clampedPart ? clampedTotal - clampedPart : 0L;
    }

    private static long surplus(long stock, long protectedAmount, long alreadySelected) {
        long remainder = stock - Math.min(stock, Math.max(0L, protectedAmount));
        return remainder - Math.min(remainder, Math.max(0L, alreadySelected));
    }

    private static final class Budget {

        final Map<ExactKey, Long> exact = new HashMap<>(), strict = new HashMap<>(), absolute = new HashMap<>(),
            broad = new HashMap<>();

        Budget copy() {
            Budget clone = new Budget();
            clone.exact.putAll(exact);
            clone.strict.putAll(strict);
            clone.absolute.putAll(absolute);
            clone.broad.putAll(broad);
            return clone;
        }

        void replaceWith(Budget other) {
            exact.clear();
            exact.putAll(other.exact);
            strict.clear();
            strict.putAll(other.strict);
            absolute.clear();
            absolute.putAll(other.absolute);
            broad.clear();
            broad.putAll(other.broad);
        }

        void addExact(ExactKey exactKey, ItemStack item, long amount) {
            requireNonNegative(amount, "budget add amount");
            if (amount == 0L) return;
            long nextExact = exactKey == null ? 0L : Math.addExact(exact.getOrDefault(exactKey, 0L), amount);
            if (item != null && coordinate(item)) {
                int priority = priority(item);
                ExactKey k0 = priority == 0 ? HologramValues.stackKey(item) : null;
                ExactKey k1 = priority <= 1 ? key(item, 1) : null;
                ExactKey k2 = key(item, 2);
                long v0 = k0 == null ? 0L : Math.addExact(strict.getOrDefault(k0, 0L), amount);
                long v1 = k1 == null ? 0L : Math.addExact(absolute.getOrDefault(k1, 0L), amount);
                long v2 = Math.addExact(broad.getOrDefault(k2, 0L), amount);
                if (k0 != null) strict.put(k0, v0);
                if (k1 != null) absolute.put(k1, v1);
                broad.put(k2, v2);
            }
            if (exactKey != null) exact.put(exactKey, nextExact);
        }

        void subtractExact(ExactKey exactKey, ItemStack item, long amount) {
            requireNonNegative(amount, "budget subtract amount");
            if (amount == 0L) return;
            long nextExact = exactKey == null ? 0L : Math.subtractExact(exact.getOrDefault(exactKey, 0L), amount);
            if (exactKey != null && nextExact < 0L)
                throw new IllegalStateException("Material reservation budget underflow");
            if (item != null && coordinate(item)) {
                int priority = priority(item);
                ExactKey k0 = priority == 0 ? HologramValues.stackKey(item) : null;
                ExactKey k1 = priority <= 1 ? key(item, 1) : null;
                ExactKey k2 = key(item, 2);
                long v0 = k0 == null ? 0L : Math.subtractExact(strict.getOrDefault(k0, 0L), amount);
                long v1 = k1 == null ? 0L : Math.subtractExact(absolute.getOrDefault(k1, 0L), amount);
                long v2 = Math.subtractExact(broad.getOrDefault(k2, 0L), amount);
                if (v0 < 0L || v1 < 0L || v2 < 0L)
                    throw new IllegalStateException("Material reservation budget underflow");
                if (k0 != null) strict.put(k0, v0);
                if (k1 != null) absolute.put(k1, v1);
                broad.put(k2, v2);
            }
            if (exactKey != null) exact.put(exactKey, nextExact);
        }
    }

    static int priority(ItemStack item) {
        if (!HologramCoordinatePolicies.reviewedCoordinateItem(item)) return 0;
        return "absolute".equals(
            item.getTagCompound()
                .getString(HologramCoordinatePolicies.PAYMENT)) ? 1 : 2;
    }

    /** Internal placement markers are not native AE outputs; only a proven payable projection may be requested. */
    static ItemStack craftingSample(ItemStack expected) {
        if (!HologramCoordinatePolicies.reviewedCoordinateItem(expected))
            return expected == null ? null : expected.copy();
        ItemStack nativeSample = HologramCoordinatePolicies.normalizePaymentItem(expected);
        return HologramCoordinatePolicies.paymentEquivalent(expected, nativeSample) ? nativeSample : null;
    }

    static boolean coordinate(ItemStack item) {
        if (item == null) return false;
        Boolean known = COORDINATE_ITEMS.get(item.getItem());
        if (known != null) return known;
        ItemStack probe = item.copy();
        NBTTagCompound tag = probe.hasTagCompound() ? probe.getTagCompound() : new NBTTagCompound();
        tag.setString(HologramCoordinatePolicies.PAYMENT, "relative");
        probe.setTagCompound(tag);
        boolean supported = HologramCoordinatePolicies.reviewedCoordinateItem(probe);
        COORDINATE_ITEMS.put(item.getItem(), supported);
        return supported;
    }

    static ExactKey key(ItemStack item, int priority) {
        ItemStack normalized = item.copy();
        if (normalized.hasTagCompound()) {
            NBTTagCompound tag = HologramCoordinatePolicies.normalizePaymentTag(
                item.getItem()
                    .getClass()
                    .getName(),
                normalized.getTagCompound(),
                priority == 2);
            normalized.setTagCompound(tag.hasNoTags() ? null : tag);
        }
        return HologramValues.stackKey(normalized);
    }

    private static ItemStack paymentSample(ItemStack actual, int priority) {
        ItemStack result = sample(key(actual, priority));
        if (!result.hasTagCompound()) result.setTagCompound(new NBTTagCompound());
        result.getTagCompound()
            .setString(HologramCoordinatePolicies.PAYMENT, priority == 1 ? "absolute" : "relative");
        return result;
    }

    private static ItemStack sample(ExactKey key) {
        if (!(key.type instanceof Item)) return null;
        ItemStack sample = new ItemStack((Item) key.type, 1, key.meta);
        if (key.tag != null) sample.setTagCompound((NBTTagCompound) key.tag.copy());
        return sample;
    }
}
