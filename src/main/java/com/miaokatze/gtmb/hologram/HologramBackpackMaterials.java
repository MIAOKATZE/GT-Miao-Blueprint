// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.
package com.miaokatze.gtmb.hologram;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Items;
import net.minecraft.inventory.IInventory;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraftforge.common.util.ForgeDirection;

import com.github.bsideup.jabel.Desugar;
import com.gtnewhorizon.gtnhlib.item.FastImmutableItemStack;
import com.gtnewhorizon.gtnhlib.item.InventoryItemSink;
import com.gtnewhorizon.structurelib.util.InventoryIterable;
import com.gtnewhorizon.structurelib.util.InventoryUtility;
import com.gtnewhorizon.structurelib.util.InventoryUtility.ItemStackExtractor;

/** Optional Backpack inventory access. Its disk save is shared by UUID, not embedded in the carried item. */
final class HologramBackpackMaterials implements ItemStackExtractor {

    private static final String ROOT = "de.eydamos.backpack.";
    private static final HologramBackpackMaterials INSTANCE = load();
    private final Class<?> item, saveType, container;
    private final Method ender, read, write, save, manual, opened, containerSave, uuid;
    private final Class<?> config;

    private HologramBackpackMaterials() throws ReflectiveOperationException {
        item = Class.forName(ROOT + "item.ItemBackpackBase");
        saveType = Class.forName(ROOT + "saves.BackpackSave");
        Class<?> inventory = Class.forName(ROOT + "inventory.InventoryBackpack");
        container = Class.forName(ROOT + "inventory.container.ContainerAdvanced");
        config = Class.forName(ROOT + "misc.ConfigurationBackpack");
        ender = Class.forName(ROOT + "util.BackpackUtil")
            .getMethod("isEnderBackpack", ItemStack.class);
        read = inventory.getMethod("readFromNBT", saveType);
        write = inventory.getMethod("writeToNBT", saveType);
        save = saveType.getMethod("save");
        manual = saveType.getMethod("setManualSaving");
        opened = Class.forName(ROOT + "helper.GuiHelper")
            .getMethod("isOpenedByOtherPlayer", String.class, net.minecraft.entity.player.EntityPlayer.class);
        containerSave = container.getMethod("getBackpackSave");
        uuid = saveType.getMethod("getUUID");
    }

    private static HologramBackpackMaterials load() {
        try {
            return new HologramBackpackMaterials();
        } catch (ClassNotFoundException absent) {
            return null;
        } catch (ReflectiveOperationException | LinkageError incompatible) {
            com.miaokatze.gtmb.main.GTMiaoBlueprint.LOG.warn("Backpack material integration unavailable", incompatible);
            return null;
        }
    }

    static ItemStackExtractor adapter() {
        return INSTANCE;
    }

    static String identity(ItemStack source) {
        return INSTANCE != null && source != null
            && INSTANCE.item.isInstance(source.getItem())
            && source.hasTagCompound()
                ? source.getTagCompound()
                    .getString("backpack-UID")
                : "";
    }

    @Override
    public boolean isAPIImplemented(APIType api) {
        return api == APIType.MAIN || api == APIType.IS_VALID_SOURCE;
    }

    @Override
    public boolean isValidSource(ItemStack source, EntityPlayerMP player) {
        String id = identity(source);
        if (player == null || id.isEmpty()) return false;
        try {
            if ((boolean) ender.invoke(null, source) || config.getField("OPEN_ONLY_PERSONAL_BACKPACK")
                .getBoolean(null)) return false;
            for (String dimension : (String[]) config.getField("FORBIDDEN_DIMENSIONS")
                .get(null)) if (dimension.equals(Integer.toString(player.dimension))) return false;
            if ((boolean) opened.invoke(null, id, player)) return false;
            if (container.isInstance(player.openContainer)) {
                Object current = containerSave.invoke(player.openContainer);
                if (current != null && id.equals(uuid.invoke(current))) return false;
            }
            return true;
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Cannot validate Backpack material source", failure);
        }
    }

    @Override
    public int takeFromStack(Predicate<ItemStack> predicate, boolean simulate, int count,
        InventoryUtility.ItemStackCounter counter, ItemStack source, ItemStack filter, EntityPlayerMP player) {
        if (count <= 0 || !isValidSource(source, player)) return 0;
        try {
            // Reload before every operation: another actor may have modified an alias since the previous tick.
            BackpackInventory bag = readInventory(identity(source));
            Map<ItemStack, Integer> extracted = InventoryUtility
                .takeFromInventory(new InventoryIterable<>(bag.inventory), predicate, simulate, count, false);
            int taken = extracted.values()
                .stream()
                .mapToInt(Integer::intValue)
                .sum();
            if (!simulate && taken > 0) flush(bag);
            for (Map.Entry<ItemStack, Integer> entry : extracted.entrySet())
                counter.add(entry.getKey(), entry.getValue());
            return taken;
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Cannot access Backpack material save", failure);
        }
    }

    @Desugar
    record BatchTake(Map<ItemStack, Integer> items, List<Integer> takenByRequest) {}

    /** Stage each request against the same detached inventory and report the exact debit before saving it. */
    static BatchTake takeBatch(ItemStack source, EntityPlayerMP player, List<HologramPrepaidMaterials.Request> requests,
        Consumer<List<ItemStack>> beforeSave) {
        if (requests.isEmpty() || INSTANCE == null || !INSTANCE.isValidSource(source, player))
            return new BatchTake(Collections.emptyMap(), Collections.nCopies(requests.size(), 0));
        try {
            BackpackInventory bag = INSTANCE.readInventory(identity(source));
            InventoryIterable<IInventory> slots = new InventoryIterable<>(bag.inventory);
            int slotCount = bag.inventory.getSizeInventory();
            ItemStack[] original = new ItemStack[slotCount];
            int[] originalCounts = new int[slotCount];
            Map<NativeMatch, List<Integer>> matchingSlots = new LinkedHashMap<>();
            for (int slot = 0; slot < slotCount; slot++) {
                ItemStack stack = bag.inventory.getStackInSlot(slot);
                original[slot] = stack;
                if (stack == null) continue;
                originalCounts[slot] = stack.stackSize;
                if (stack.getItem() != null && stack.stackSize > 0)
                    matchingSlots.computeIfAbsent(NativeMatch.of(stack), ignored -> new ArrayList<>())
                        .add(slot);
            }
            List<Integer> takenByRequest = new ArrayList<>(requests.size());
            int takenTotal = 0;
            for (HologramPrepaidMaterials.Request request : requests) {
                if (request.quantity() <= 0) {
                    takenByRequest.add(0);
                    continue;
                }
                ItemStack sample = request.sample();
                boolean fuzzy = request.fuzzy() && !HologramRecovery.hasSeal(sample);
                int amount = (int) Math.min(Integer.MAX_VALUE, request.quantity());
                int taken;
                NativeMatch match = NativeMatch.of(sample);
                if (!fuzzy && match.damage != -1
                    && !HologramCoordinatePolicies.reviewedCoordinateItem(sample)
                    && HologramGtswnPlacementMaterials.supplyKind(sample) < 0) {
                    taken = takeExact(bag.inventory, matchingSlots.get(match), amount);
                } else {
                    Predicate<ItemStack> predicate = fuzzy ? HologramMaterials.shellPredicate(sample)
                        : HologramMaterials.paymentPredicate(sample);
                    taken = InventoryUtility.takeFromInventory(slots, predicate, false, amount, false)
                        .values()
                        .stream()
                        .mapToInt(Integer::intValue)
                        .sum();
                }
                takenByRequest.add(taken);
                takenTotal += taken;
            }
            // StructureLib's quantity map normalizes wildcard keys. Evidence must keep the real stack's full NBT.
            List<ItemStack> debit = actualDebit(bag.inventory, original, originalCounts);
            if (debit.stream()
                .mapToInt(stack -> stack.stackSize)
                .sum() != takenTotal)
                throw new IllegalStateException("Native Backpack debit differs from the staged slot changes");
            Map<ItemStack, Integer> confirmed = new LinkedHashMap<>();
            for (ItemStack item : debit) confirmed.put(item.copy(), item.stackSize);
            if (!debit.isEmpty()) INSTANCE.publishBatch(source, player, bag, () -> beforeSave.accept(debit));
            return new BatchTake(Collections.unmodifiableMap(confirmed), Collections.unmodifiableList(takenByRequest));
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Cannot access Backpack material save", failure);
        }
    }

    // Match StructureLib's exact predicate. Empty and absent tags can pay the same request, but their
    // original tags still belong in the actual receipt.
    @Desugar
    private record NativeMatch(Item item, int damage, NBTTagCompound tag) {

        static NativeMatch of(ItemStack stack) {
            NBTTagCompound tag = stack.getTagCompound();
            return new NativeMatch(
                stack.getItem(),
                Items.feather.getDamage(stack),
                tag == null || tag.hasNoTags() ? null : tag);
        }
    }

    private static int takeExact(IInventory inventory, List<Integer> slots, int amount) {
        if (slots == null) return 0;
        int remaining = amount;
        for (int slot : slots) {
            ItemStack stored = inventory.getStackInSlot(slot);
            if (stored == null || stored.stackSize <= 0) continue;
            int offered = Math.min(stored.stackSize, remaining);
            ItemStack taken = inventory.decrStackSize(slot, offered);
            if (taken == null || taken.stackSize != offered || !HologramValues.same(stored, taken))
                throw new IllegalStateException("Unexpected exact debit from native Backpack");
            remaining -= offered;
            if (remaining == 0) break;
        }
        return amount - remaining;
    }

    private static List<ItemStack> actualDebit(IInventory inventory, ItemStack[] original, int[] originalCounts) {
        Map<HologramBlueprintResources.ExactKey, ItemStack> distinct = new LinkedHashMap<>();
        for (int slot = 0; slot < original.length; slot++) {
            ItemStack before = original[slot];
            ItemStack after = inventory.getStackInSlot(slot);
            int taken = originalCounts[slot] - (after == null ? 0 : after.stackSize);
            if (taken < 0 || after != null && after != before)
                throw new IllegalStateException("Unexpected native Backpack slot change during debit");
            if (taken == 0) continue;
            ItemStack accumulated = distinct.get(HologramValues.lookupKey(before));
            if (accumulated != null) {
                accumulated.stackSize += taken;
            } else {
                ItemStack actual = before.copy();
                actual.stackSize = taken;
                distinct.put(HologramValues.stackKey(actual), actual);
            }
        }
        return Collections.unmodifiableList(new ArrayList<>(distinct.values()));
    }

    /** Return the confirmed remainder for each offer. The callback records staged counts before the single save. */
    static List<Integer> insertBatch(ItemStack source, EntityPlayerMP player, List<ItemStack> offered,
        Consumer<List<Integer>> beforeSave) {
        if (offered.isEmpty() || INSTANCE == null || !INSTANCE.isValidSource(source, player)) return offered.stream()
            .map(stack -> stack.stackSize)
            .collect(Collectors.toList());
        try {
            BackpackInventory bag = INSTANCE.readInventory(identity(source));
            InventoryItemSink sink = new InventoryItemSink(bag.inventory, ForgeDirection.UNKNOWN);
            List<Integer> remaining = new ArrayList<>(offered.size());
            boolean changed = false;
            for (ItemStack stack : offered) {
                int left = store(sink, stack);
                remaining.add(left);
                changed |= left < stack.stackSize;
            }
            List<Integer> result = Collections.unmodifiableList(remaining);
            if (changed) INSTANCE.publishBatch(source, player, bag, () -> beforeSave.accept(result));
            return result;
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Cannot save Backpack recovery destination", failure);
        }
    }

    @Desugar
    private record BackpackInventory(String identity, IInventory inventory, Object data) {}

    private BackpackInventory readInventory(String identity) throws ReflectiveOperationException {
        Object data = saveType.getConstructor(String.class)
            .newInstance(identity);
        IInventory inventory = (IInventory) Class.forName(ROOT + "inventory.InventoryBackpack")
            .getConstructor(String.class, String.class)
            .newInstance("", "");
        read.invoke(inventory, data);
        return new BackpackInventory(identity, inventory, data);
    }

    private void publishBatch(ItemStack source, EntityPlayerMP player, BackpackInventory bag, Runnable beforeSave)
        throws ReflectiveOperationException {
        requireCurrentBag(source, player, bag.identity);
        beforeSave.run();
        requireCurrentBag(source, player, bag.identity);
        flush(bag);
    }

    private void requireCurrentBag(ItemStack source, EntityPlayerMP player, String expectedIdentity) {
        if (!expectedIdentity.equals(identity(source)) || !isValidSource(source, player))
            throw new IllegalStateException("Backpack source changed before save");
    }

    private void flush(BackpackInventory bag) throws ReflectiveOperationException {
        manual.invoke(bag.data);
        bag.inventory.markDirty();
        write.invoke(bag.inventory, bag.data);
        save.invoke(bag.data);
    }

    /** The native sink handles slot validity, exact NBT merging and stack limits on a detached bag inventory. */
    static int insert(ItemStack source, EntityPlayerMP player, ItemStack offered) {
        if (INSTANCE == null || !INSTANCE.isValidSource(source, player))
            throw new IllegalStateException("Selected Backpack recovery destination is unavailable");
        try {
            BackpackInventory bag = INSTANCE.readInventory(identity(source));
            int remaining = store(new InventoryItemSink(bag.inventory, ForgeDirection.UNKNOWN), offered);
            if (remaining < offered.stackSize) INSTANCE.flush(bag);
            return remaining;
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Cannot save Backpack recovery destination", failure);
        }
    }

    private static int store(InventoryItemSink sink, ItemStack offered) {
        int remaining = sink.store(new FastImmutableItemStack(offered.copy()));
        if (remaining < 0 || remaining > offered.stackSize)
            throw new IllegalStateException("Native Backpack returned invalid insertion remainder");
        return remaining;
    }

}
