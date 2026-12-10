// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.hologram;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.constraints.LongRange;
import net.jqwik.api.lifecycle.BeforeContainer;
import net.minecraft.block.Block;
import net.minecraft.block.BlockAir;
import net.minecraft.block.BlockColored;
import net.minecraft.block.BlockStone;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.util.RegistrySimple;

import com.miaokatze.gtmb.hologram.HologramBlueprintResources.ExactKey;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Operation;

/**
 * Property-based guardrails (Wave 1B, Suite 6) for HologramMaterialQuote (StockSnapshot memoization,
 * QuoteCounter conservation/non-overdraw and overflow sentinel safety, voucherRows subtraction bounds),
 * HologramMaterialReservations allowance/extraction conservation, and HologramNativeMaterialDelta
 * operation and execution-bound conservation.
 */
class BlueprintMaterialQuotePropertyTest {

    private static Item testItem;
    private static Item secondItem;
    private static Item sensorItem;
    private static Block stoneBlock;
    private static Block woolBlock;

    @BeforeContainer
    @SuppressWarnings("unchecked")
    static void initMinimalRegistries() throws Exception {
        Field unsafeField = TestSupport.field(sun.misc.Unsafe.class, "theUnsafe");
        sun.misc.Unsafe unsafe = (sun.misc.Unsafe) unsafeField.get(null);

        Field mapField = TestSupport.field(RegistrySimple.class, "registryObjects");
        Map<Object, Object> blockMap = (Map<Object, Object>) mapField.get(Block.blockRegistry);
        Object[][] blockStubs = { { "minecraft:air", BlockAir.class }, { "minecraft:stone", BlockStone.class },
            { "minecraft:wool", BlockColored.class } };
        for (Object[] entry : blockStubs) {
            if (!blockMap.containsKey(entry[0])) {
                blockMap.put(entry[0], unsafe.allocateInstance((Class<?>) entry[1]));
            }
        }
        stoneBlock = (Block) Block.blockRegistry.getObject("minecraft:stone");
        woolBlock = (Block) Block.blockRegistry.getObject("minecraft:wool");

        ensureItem(unsafe, "minecraft:feather", 288, Item.class);
        testItem = ensureItem(unsafe, "gtmb:prop_quote_item_a", 29100, Item.class);
        secondItem = ensureItem(unsafe, "gtmb:prop_quote_item_b", 29101, Item.class);
        sensorItem = ensureItem(unsafe, "gtmb:prop_quote_sensor_card", 29102, loadOrStubSensorCardClass());
    }

    private static Class<?> loadOrStubSensorCardClass() {
        String name = "shedar.mods.ic2.nuclearcontrol.items.ItemCardReactorSensorLocation";
        try {
            return Class.forName(name);
        } catch (Throwable unavailable) {
            org.objectweb.asm.ClassWriter cw = new org.objectweb.asm.ClassWriter(0);
            cw.visit(
                org.objectweb.asm.Opcodes.V1_8,
                org.objectweb.asm.Opcodes.ACC_PUBLIC,
                name.replace('.', '/'),
                null,
                "net/minecraft/item/Item",
                null);
            cw.visitEnd();
            byte[] bytecode = cw.toByteArray();
            return new ClassLoader(BlueprintMaterialQuotePropertyTest.class.getClassLoader()) {

                Class<?> define() {
                    return defineClass(name, bytecode, 0, bytecode.length);
                }
            }.define();
        }
    }

    @SuppressWarnings("unchecked")
    private static Item ensureItem(sun.misc.Unsafe unsafe, String registryName, int preferredId, Class<?> itemClass)
        throws Exception {
        Object existing = Item.itemRegistry.getObject(registryName);
        if (existing instanceof Item) return (Item) existing;
        Item instance = (Item) unsafe.allocateInstance(itemClass);
        Field delegateField = TestSupport.field(Item.class, "delegate");
        delegateField.set(instance, new cpw.mods.fml.common.registry.RegistryDelegate<Item>() {

            @Override
            public Item get() {
                return instance;
            }

            @Override
            public String name() {
                return registryName;
            }

            @Override
            public Class<Item> type() {
                return Item.class;
            }
        });
        Field mapField = TestSupport.field(RegistrySimple.class, "registryObjects");
        Map<Object, Object> itemMap = (Map<Object, Object>) mapField.get(Item.itemRegistry);
        Field intMapField = TestSupport.field(net.minecraft.util.RegistryNamespaced.class, "underlyingIntegerMap");
        net.minecraft.util.ObjectIntIdentityMap intMap = (net.minecraft.util.ObjectIntIdentityMap) intMapField
            .get(Item.itemRegistry);
        int id = preferredId;
        while (intMap.func_148745_a(id) != null) id++;
        itemMap.put(registryName, instance);
        intMap.func_148746_a(instance, id);
        return instance;
    }

    @Property(tries = 200)
    void stockSnapshotMemoizationIsMonotonicAndNeverDoubleCounts(
        @ForAll("largeNonNegativeLong") long trueStock,
        @ForAll("limitSequence") List<Long> limits) {
        ItemStack item = taggedStack(testItem, 5, 101);
        int[] sourceCalls = { 0 };
        HologramMaterialQuote.StockSnapshot snapshot = new HologramMaterialQuote.StockSnapshot(
            new HologramMaterialQuote.ItemStock() {

                @Override
                public long exact(ItemStack query, long limit) {
                    sourceCalls[0]++;
                    return Math.min(limit, trueStock);
                }

                @Override
                public long fuzzy(ItemStack query, long limit) {
                    sourceCalls[0]++;
                    return Math.min(limit, trueStock);
                }
            });

        long maxObservedLimit = 0;
        boolean observedUncapped = false;
        int expectedCalls = 0;

        for (long limit : limits) {
            long observed = snapshot.exact(item, limit);
            long expected = limit <= 0 ? 0L : Math.min(limit, trueStock);
            assertEquals(expected, observed);

            if (limit > 0 && (maxObservedLimit == 0 || (limit > maxObservedLimit && !observedUncapped))) {
                expectedCalls++;
                maxObservedLimit = limit;
                observedUncapped = trueStock < limit;
            }
            assertEquals(expectedCalls, sourceCalls[0]);

            // Cached view must agree on every already-covered limit without calling the underlying source.
            HologramMaterialQuote.ItemStock cached = snapshot.cachedItems();
            int beforeCached = sourceCalls[0];
            assertEquals(expected, cached.exact(item, limit));
            if (maxObservedLimit > 0) {
                long smaller = Math.max(1L, maxObservedLimit / 2);
                assertEquals(Math.min(smaller, trueStock), cached.exact(item, smaller));
            }
            assertEquals(0L, cached.exact(item, 0L));
            assertEquals(0L, cached.exact(item, -5L));
            assertEquals(beforeCached, sourceCalls[0]);
        }

        // Probing beyond the highest observed limit throws only if the prior observation was capped.
        if (maxObservedLimit > 0 && maxObservedLimit < Long.MAX_VALUE) {
            long higher = maxObservedLimit + 1;
            HologramMaterialQuote.ItemStock cached = snapshot.cachedItems();
            if (!observedUncapped) {
                assertThrows(IllegalStateException.class, () -> cached.exact(item, higher));
            } else {
                assertEquals(Math.min(higher, trueStock), cached.exact(item, higher));
            }
        }
    }

    @Property(tries = 200)
    void quoteCounterConservesStockAndNeverOverdrawsProtectedExact(
        @ForAll("fuzzyGroupSpecs") List<long[]> rowSpecs,
        @ForAll @LongRange(min = 0, max = 5_000_000_000L) long extraFuzzyStock) {
        List<NBTTagCompound> rows = new ArrayList<>();
        Map<Integer, Long> exactStockByMid = new HashMap<>();
        long exactStockSum = 0;
        long totalDemand = 0;
        boolean anyFuzzyShell = false;

        for (int i = 0; i < rowSpecs.size(); i++) {
            long[] spec = rowSpecs.get(i);
            long required = spec[0];
            long shellReq = Math.min(required, spec[1]);
            long exactStock = spec[2];
            boolean fuzzyAllowed = spec[3] == 1L;
            int mid = i + 1;
            ItemStack stack = taggedStack(testItem, 9, mid);
            NBTTagCompound row = legacyRow(stack, required, shellReq);
            rows.add(row);
            exactStockByMid.put(mid, exactStock);
            exactStockSum += exactStock;
            totalDemand += required;
            if (shellReq > 0 && fuzzyAllowed) anyFuzzyShell = true;
        }
        final long totalFuzzyStock = exactStockSum + extraFuzzyStock;
        final List<long[]> specsRef = rowSpecs;

        HologramMaterialQuote.QuoteCounter counter = new HologramMaterialQuote.QuoteCounter(
            rows,
            new HologramMaterialQuote.ItemStock() {

                @Override
                public long exact(ItemStack item, long limit) {
                    int mid = item.getTagCompound()
                        .getInteger("mID");
                    return Math.min(limit, exactStockByMid.getOrDefault(mid, 0L));
                }

                @Override
                public long fuzzy(ItemStack item, long limit) {
                    return Math.min(limit, totalFuzzyStock);
                }
            },
            item -> {
                int mid = item.getTagCompound()
                    .getInteger("mID");
                return specsRef.get(mid - 1)[3] == 1L;
            });

        long totalPaid = 0;
        long protectedExact = 0;
        long fuzzyDraw = 0;

        for (int i = 0; i < rows.size(); i++) {
            NBTTagCompound row = rows.get(i);
            long[] spec = rowSpecs.get(i);
            long required = spec[0];
            long shellReq = Math.min(required, spec[1]);
            long exactStock = spec[2];
            boolean fuzzyAllowed = spec[3] == 1L;

            long paid = counter.count(row);
            // Memoization stability on repeated reads.
            assertEquals(paid, counter.count(row));
            assertTrue(paid >= 0 && paid <= required);

            long exactDemand = anyFuzzyShell && fuzzyAllowed ? Math.max(0L, required - shellReq) : required;
            long expectedExactPaid = Math.min(exactDemand, exactStock);
            if (!anyFuzzyShell) {
                assertEquals(expectedExactPaid, paid);
            } else {
                assertTrue(paid >= expectedExactPaid);
                long rowFuzzyDraw = paid - expectedExactPaid;
                assertTrue(rowFuzzyDraw <= (fuzzyAllowed ? shellReq : 0L));
                protectedExact += expectedExactPaid;
                fuzzyDraw += rowFuzzyDraw;
            }
            totalPaid += paid;
        }

        if (anyFuzzyShell) {
            long availableFuzzyPool = Math.max(0L, Math.min(totalDemand, totalFuzzyStock) - protectedExact);
            assertTrue(fuzzyDraw <= availableFuzzyPool);
            assertTrue(totalPaid <= Math.min(totalDemand, totalFuzzyStock));
        }
    }

    @Property(tries = 200)
    void quoteCounterCoordinateOverflowSentinelProtectsUnusedKeysAndThrowsOnRequestedPool(
        @ForAll @LongRange(min = Long.MAX_VALUE / 2, max = Long.MAX_VALUE) long strictA,
        @ForAll @LongRange(min = Long.MAX_VALUE / 2, max = Long.MAX_VALUE) long strictB,
        @ForAll @LongRange(min = 1L, max = 1000L) long targetDemand) {
        NBTTagCompound rowA = legacyRow(sensorCard(10, "", "Shared"), strictA, 0);
        NBTTagCompound rowB = legacyRow(sensorCard(11, "", "Shared"), strictB, 0);
        NBTTagCompound matching = legacyRow(sensorCard(12, "relative", "Shared"), targetDemand, 0);
        NBTTagCompound unrelated = legacyRow(sensorCard(12, "relative", "Other"), targetDemand, 0);

        HologramMaterialQuote.ItemStock infinite = new HologramMaterialQuote.ItemStock() {

            @Override
            public long exact(ItemStack expected, long limit) {
                return limit;
            }

            @Override
            public long fuzzy(ItemStack expected, long limit) {
                throw new AssertionError("Coordinate payments must use exact stock");
            }
        };

        // Unused overflowing key must never reject an unrelated coordinate pool.
        HologramMaterialQuote.QuoteCounter safe = new HologramMaterialQuote.QuoteCounter(
            Arrays.asList(rowA, rowB, unrelated),
            infinite,
            ignored -> false);
        assertEquals(targetDemand, safe.count(unrelated));

        boolean overflowsSum = Long.MAX_VALUE - strictA < strictB
            || Long.MAX_VALUE - (strictA + strictB) < targetDemand;
        HologramMaterialQuote.QuoteCounter counter = new HologramMaterialQuote.QuoteCounter(
            Arrays.asList(rowA, rowB, matching),
            infinite,
            ignored -> false);
        if (overflowsSum) {
            ArithmeticException ex = assertThrows(ArithmeticException.class, () -> counter.count(matching));
            assertEquals("long overflow", ex.getMessage());
        } else {
            long paid = counter.count(matching);
            assertTrue(paid >= 0 && paid <= targetDemand);
            assertEquals(targetDemand, paid);
        }
    }

    @Property(tries = 200)
    void voucherRowsSubtractionEnforcesBoundsAndEliminatesZeroedRows(
        @ForAll("voucherRowSpecs") List<long[]> specs) {
        NBTTagList ordinary = new NBTTagList();
        List<long[]> originals = new ArrayList<>();
        for (int i = 0; i < specs.size(); i++) {
            long[] s = specs.get(i);
            long req = s[0];
            long shell = Math.min(req, s[1]);
            long voucherShell = s[2];
            NBTTagCompound row = legacyRow(taggedStack(testItem, 0, i + 1), req, shell);
            row.setLong("voucherShellRequired", voucherShell);
            ordinary.appendTag(row);
            originals.add(new long[] { req, shell, voucherShell });
        }

        NBTTagList reduced = HologramMaterialQuote.voucherRows(ordinary);

        // Input list must remain completely unmutated.
        for (int i = 0; i < originals.size(); i++) {
            NBTTagCompound origRow = ordinary.getCompoundTagAt(i);
            assertEquals(originals.get(i)[0], origRow.getLong("required"));
            assertEquals(originals.get(i)[1], origRow.getLong("shellRequired"));
            assertEquals(originals.get(i)[2], origRow.getLong("voucherShellRequired"));
        }

        int outIdx = 0;
        for (long[] orig : originals) {
            long origReq = orig[0];
            long origShell = orig[1];
            long voucherShell = orig[2];
            long waived = Math.min(origReq, voucherShell);
            long expectedReq = origReq - waived;
            long expectedShell = Math.max(0L, origShell - waived);
            if (expectedReq == 0) continue;

            assertTrue(outIdx < reduced.tagCount());
            NBTTagCompound out = reduced.getCompoundTagAt(outIdx++);
            long actualReq = out.getLong("required");
            long actualShell = out.getLong("shellRequired");
            assertTrue(actualReq > 0 && actualReq <= origReq);
            assertEquals(expectedReq, actualReq);
            assertTrue(actualShell >= 0 && actualShell <= actualReq);
            assertEquals(expectedShell, actualShell);
        }
        assertEquals(outIdx, reduced.tagCount());
    }

    @Property(tries = 200)
    void materialReservationsConserveAllowanceAcrossExtractionsAndCommits(
        @ForAll @LongRange(min = 0L, max = 10_000L) long stockAmount,
        @ForAll @LongRange(min = 0L, max = 10_000L) long pendingExact,
        @ForAll @LongRange(min = 0L, max = 10_000L) long currentExact,
        @ForAll("extractLimits") List<Long> extractLimits) {
        ItemStack target = taggedStack(testItem, 3, 7);
        ExactKey key = HologramValues.stackKey(target);
        long boundedCurrent = Math.min(pendingExact, currentExact);

        Map<ExactKey, Long> pending = new LinkedHashMap<>();
        if (pendingExact > 0) pending.put(key, pendingExact);
        Map<ExactKey, Long> current = new LinkedHashMap<>();
        if (boundedCurrent > 0) current.put(key, boundedCurrent);

        HologramMaterialReservations reservations = new HologramMaterialReservations(
            pending,
            (sample, strict) -> stockAmount);
        HologramMaterialReservations.Selection selection = reservations.selection(current, target, true);

        long protectedNeed = Math.max(0L, pendingExact - boundedCurrent);
        long expectedSurplus = Math.max(0L, stockAmount - protectedNeed);
        long totalExtracted = 0;

        for (long limit : extractLimits) {
            long allowed = selection.allowance(target, limit);
            long expectedAllowed = protectedNeed == 0L ? limit
                : Math.min(limit, Math.max(0L, expectedSurplus - totalExtracted));
            assertTrue(allowed >= 0 && allowed <= limit);
            assertEquals(expectedAllowed, allowed);

            if (allowed > 0) {
                long take = Math.max(1L, allowed / 2);
                selection.extracted(target, take);
                totalExtracted += take;
            }
        }
        if (protectedNeed > 0L) assertTrue(totalExtracted <= expectedSurplus);
    }

    @Property(tries = 200)
    void nativeMaterialDeltaConservesOperationCountsAndExecutionBounds(
        @ForAll("deltaTransitions") List<int[]> transitions) {
        HologramNativeMaterialDelta.Builder builder = new HologramNativeMaterialDelta.Builder();
        ItemStack stackA = new ItemStack(testItem, 1, 0);
        ItemStack stackB = new ItemStack(secondItem, 1, 1);

        int expectedMissing = 0;
        int expectedOccupied = 0;
        int expectedTurns = 0;
        int expectedUnchanged = 0;
        int expectedAirRemovals = 0;
        long expectedRecovered = 0;
        int execNonAir = 0;
        List<HologramNativeTargetPlan.Cell> prepared = new ArrayList<>();

        for (int i = 0; i < transitions.size(); i++) {
            int[] t = transitions.get(i);
            int kind = t[0];
            int amount = t[1];
            if (kind == 0) {
                // Missing (air -> A)
                builder.change(false, null, null, -1, "gtmb:prop_quote_item_a", stoneBlock, stackA, 2, amount);
                expectedMissing += amount;
            } else if (kind == 1) {
                // Occupied (B -> A)
                builder.change(false, woolBlock, stackB, 2, "gtmb:prop_quote_item_a", stoneBlock, stackA, 2, amount);
                expectedOccupied += amount;
                expectedRecovered += amount;
            } else if (kind == 2) {
                // Turn (A facing 2 -> A facing 3)
                builder.change(false, stoneBlock, stackA, 2, "gtmb:prop_quote_item_a", stoneBlock, stackA, 3, amount);
                expectedTurns += amount;
            } else if (kind == 3) {
                // Unchanged (A facing 2 -> A facing 2)
                builder.change(false, stoneBlock, stackA, 2, "gtmb:prop_quote_item_a", stoneBlock, stackA, 2, amount);
                expectedUnchanged += amount;
            } else {
                // Air removal (B -> air)
                builder.change(false, woolBlock, stackB, 2, "minecraft:air", null, null, -1, amount);
                expectedAirRemovals += amount;
                expectedRecovered += amount;
            }

            boolean reqAir = (kind == 4);
            ItemStack execMat = reqAir ? null : (i % 2 == 0 ? stackA : stackB);
            builder.addExecutionMaterial(reqAir, execMat);
            if (!reqAir) execNonAir++;
            prepared.add(
                new HologramNativeTargetPlan.Cell(
                    i,
                    0,
                    0,
                    stoneBlock,
                    0,
                    execMat,
                    -1,
                    null,
                    null,
                    null,
                    null,
                    reqAir,
                    true));
        }

        HologramNativeMaterialDelta delta = builder.seal();

        HologramNativeMaterialDelta.Summary build = delta.forOperation(Operation.BUILD);
        assertEquals(expectedMissing, build.exchanges());
        assertEquals(0, build.turns());
        assertEquals(expectedUnchanged, build.unchanged());
        assertEquals(0, build.removals());
        assertEquals(expectedOccupied + expectedTurns + expectedAirRemovals, build.conflicts());
        long buildReq = 0;
        for (HologramNativeMaterialDelta.Row row : build.rows()) {
            assertEquals(0L, row.recovered());
            buildReq += row.required();
        }
        assertEquals(expectedMissing, buildReq);

        HologramNativeMaterialDelta.Summary replace = delta.forOperation(Operation.REPLACE);
        assertEquals(expectedMissing + expectedOccupied, replace.exchanges());
        assertEquals(expectedTurns, replace.turns());
        assertEquals(expectedUnchanged, replace.unchanged());
        assertEquals(expectedAirRemovals, replace.removals());
        assertEquals(0, replace.conflicts());
        long repReq = 0, repRec = 0;
        for (HologramNativeMaterialDelta.Row row : replace.rows()) {
            repReq += row.required();
            repRec += row.recovered();
        }
        assertEquals(expectedMissing + expectedOccupied, repReq);
        assertEquals(expectedRecovered, repRec);

        HologramNativeMaterialDelta.Summary demolish = delta.forOperation(Operation.DEMOLISH);
        assertEquals(0, demolish.exchanges());
        assertEquals(0, demolish.turns());
        assertEquals(0, demolish.unchanged());
        assertEquals(expectedAirRemovals, demolish.removals());
        assertEquals(0, demolish.conflicts());
        long demRec = 0;
        for (HologramNativeMaterialDelta.Row row : demolish.rows()) {
            assertEquals(0L, row.required());
            assertTrue(row.recovered() > 0);
            demRec += row.recovered();
        }
        assertEquals(expectedRecovered, demRec);

        // Execution maximumPayment conservation & revisePrepared footprint fence.
        List<ItemStack> maxPay = delta.maximumPayment(transitions.size());
        assertNotNull(maxPay);
        int sumPotential = 0;
        for (ItemStack s : maxPay) sumPotential += s.stackSize;
        assertEquals(execNonAir, sumPotential);
        assertNull(delta.maximumPayment(transitions.size() + 1));

        // Find a non-air prepared cell and swap its material; total potential must remain conserved.
        for (int i = 0; i < prepared.size(); i++) {
            HologramNativeTargetPlan.Cell cell = prepared.get(i);
            if (!cell.requiredAir()) {
                ItemStack swapped = cell.material()
                    .getItem() == testItem ? stackB : stackA;
                HologramNativeTargetPlan.Cell replacement = new HologramNativeTargetPlan.Cell(
                    cell.dx(),
                    cell.dy(),
                    cell.dz(),
                    stoneBlock,
                    0,
                    swapped,
                    -1,
                    null,
                    null,
                    null,
                    null,
                    false,
                    true);
                List<ItemStack> revised = HologramNativeMaterialDelta.Builder
                    .revisePrepared(delta, prepared, Collections.singletonMap(i, replacement))
                    .seal()
                    .maximumPayment(prepared.size());
                assertNotNull(revised);
                int revisedSum = 0;
                for (ItemStack s : revised) revisedSum += s.stackSize;
                assertEquals(execNonAir, revisedSum);

                // Wrong coordinate must invalidate the execution payment proof.
                HologramNativeTargetPlan.Cell wrongCoord = new HologramNativeTargetPlan.Cell(
                    cell.dx() + 1,
                    cell.dy(),
                    cell.dz(),
                    stoneBlock,
                    0,
                    swapped,
                    -1,
                    null,
                    null,
                    null,
                    null,
                    false,
                    true);
                assertNull(
                    HologramNativeMaterialDelta.Builder
                        .revisePrepared(delta, prepared, Collections.singletonMap(i, wrongCoord))
                        .seal()
                        .maximumPayment(prepared.size()));
                break;
            }
        }
    }

    private static ItemStack taggedStack(Item item, int damage, int mid) {
        ItemStack stack = new ItemStack(item, 1, damage);
        NBTTagCompound tag = new NBTTagCompound();
        tag.setInteger("mID", mid);
        stack.setTagCompound(tag);
        return stack;
    }

    private static ItemStack sensorCard(int x, String mode, String title) {
        ItemStack stack = new ItemStack(sensorItem, 1, 7);
        NBTTagCompound tag = new NBTTagCompound();
        tag.setInteger("x", x);
        tag.setInteger("y", 64);
        tag.setInteger("z", 9);
        tag.setInteger("state", x);
        tag.setString("title", title);
        if (!mode.isEmpty()) tag.setString(HologramCoordinatePolicies.PAYMENT, mode);
        stack.setTagCompound(tag);
        return stack;
    }

    private static NBTTagCompound legacyRow(ItemStack item, long required, long shellRequired) {
        NBTTagCompound row = item.writeToNBT(new NBTTagCompound());
        row.setLong("required", required);
        row.setLong("available", 0L);
        row.setLong("shellRequired", shellRequired);
        return row;
    }

    @Provide
    Arbitrary<Long> largeNonNegativeLong() {
        return Arbitraries.oneOf(
            Arbitraries.longs()
                .between(0L, 1_000L),
            Arbitraries.longs()
                .between(1_000L, 5_000_000_000L),
            Arbitraries.of(0L, 1L, (long) Integer.MAX_VALUE, 5_000_000_000L, Long.MAX_VALUE - 1, Long.MAX_VALUE));
    }

    @Provide
    Arbitrary<List<Long>> limitSequence() {
        Arbitrary<Long> limit = Arbitraries.oneOf(
            Arbitraries.of(-10L, 0L, 1L, 64L, 1000L, (long) Integer.MAX_VALUE, 5_000_000_000L, Long.MAX_VALUE),
            Arbitraries.longs()
                .between(1L, 10_000_000_000L));
        return limit.list()
            .ofMinSize(1)
            .ofMaxSize(12);
    }

    @Provide
    Arbitrary<List<long[]>> fuzzyGroupSpecs() {
        Arbitrary<long[]> row = Combinators.combine(
            Arbitraries.longs()
                .between(1L, 100_000L),
            Arbitraries.longs()
                .between(0L, 100_000L),
            Arbitraries.longs()
                .between(0L, 100_000L),
            Arbitraries.of(0L, 1L))
            .as((req, shell, stock, fuzzy) -> new long[] { req, shell, stock, fuzzy });
        return row.list()
            .ofMinSize(1)
            .ofMaxSize(6);
    }

    @Provide
    Arbitrary<List<long[]>> voucherRowSpecs() {
        Arbitrary<long[]> row = Combinators.combine(
            Arbitraries.longs()
                .between(0L, 5_000_000_000L),
            Arbitraries.longs()
                .between(0L, 5_000_000_000L),
            Arbitraries.longs()
                .between(0L, 5_000_000_000L))
            .as((req, shell, voucher) -> new long[] { req, shell, voucher });
        return row.list()
            .ofMinSize(1)
            .ofMaxSize(10);
    }

    @Provide
    Arbitrary<List<Long>> extractLimits() {
        return Arbitraries.longs()
            .between(0L, 4_000L)
            .list()
            .ofMinSize(1)
            .ofMaxSize(10);
    }

    @Provide
    Arbitrary<List<int[]>> deltaTransitions() {
        Arbitrary<int[]> entry = Combinators.combine(
            Arbitraries.integers()
                .between(0, 4),
            Arbitraries.integers()
                .between(1, 20))
            .as((kind, amount) -> new int[] { kind, amount });
        return entry.list()
            .ofMinSize(1)
            .ofMaxSize(12);
    }
}
