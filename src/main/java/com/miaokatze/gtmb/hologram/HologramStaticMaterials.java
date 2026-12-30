// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.hologram;

import java.io.IOException;
import java.math.BigInteger;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraftforge.fluids.FluidStack;

/** Detached theoretical demand. It never observes inventory, opens a session, or authorizes payment. */
public final class HologramStaticMaterials {

    /** Merely observes the exact same-name inventory item. No external provider callbacks or placement grant. */
    public static ItemStack exactRegistryShell(String registry, int metadata) throws IOException {
        Object b = Block.blockRegistry.getObject(registry), i = Item.itemRegistry.getObject(registry);
        if (!(b instanceof Block block) || !(i instanceof net.minecraft.item.ItemBlock item)
            || !registry.equals(Block.blockRegistry.getNameForObject(block))
            || !registry.equals(Item.itemRegistry.getNameForObject(item))
            || Block.getBlockFromItem(item) != block
            || Item.getItemFromBlock(block) != item
            || metadata < 0) throw new IOException("Unproven ordinary inventory identity");
        return new ItemStack(item, 1, metadata);
    }

    private HologramStaticMaterials() {}

    /** Invalidates capture-local resource facts when an explicit native provider registration changes. */
    public static long nativeGeneration() {
        return HologramNativePlacement.generation();
    }

    /** Immutable resolved rows. Payloads are private and never exposed or passed back to providers. */
    public static final class Contribution {

        private final Object[] identities;
        private final NBTTagCompound[] rows;
        private final int unaccounted;
        private final String detail;
        private final boolean cacheReviewRequired, alternatives;

        private Contribution(Builder source) {
            identities = source.rows.keySet()
                .toArray();
            rows = source.rows.values()
                .toArray(new NBTTagCompound[0]);
            unaccounted = source.unaccounted;
            detail = source.detail;
            cacheReviewRequired = source.cacheReviewRequired;
            alternatives = source.alternatives;
        }
    }

    /** Resolve native providers on their owning game thread; sealed contributions can then be reused. */
    public static final class Builder {

        private final Map<Object, NBTTagCompound> rows = new LinkedHashMap<>();
        private int unaccounted;
        private String detail = "";
        private boolean cacheReviewRequired, alternatives, voucherDemand;
        private Contribution sealed;

        /** Inputs are the retained source payload, not appearance-only NBT from a public preview. */
        public void add(Block block, int metadata, ItemStack target, NBTTagCompound tile, NBTTagCompound item)
            throws IOException {
            requireMutable();
            if (block == Blocks.air) return;
            if (block == null || target == null || target.getItem() == null) throw new IOException("材料身份无法解析");
            ItemStack shell = new ItemStack(target.getItem(), 1, target.getItemDamage());
            if (HologramRecovery.hasSeal(target)) {
                shell = target.copy();
                shell.stackSize = 1;
                addItems(Collections.singletonList(shell));
                addItems(HologramGtswnPlacementMaterials.extraMaterials(block, tile));
                return;
            }
            HologramEnergyPayload.Prepared cache = HologramEnergyPayload.prepare(block, metadata, tile, item);
            NBTTagCompound selectedTile = cache.tileEmpty, selectedItem = cache.itemEmpty;
            HologramEssentia.validatePlacement(block, metadata, selectedTile);
            HologramNativePlacement.Adapter adapter = HologramNativePlacement.adapter(block);
            if (!HologramNativePlacement.supported(block, selectedTile)) adapter = null;
            HologramBlueprintResources.Plan plan;
            List<ItemStack> nativeComponents = Collections.emptyList();
            boolean decoration = HologramDecorMaterials.supports(block, selectedTile);
            HologramDecorMaterials.Descriptor decorationCosts = null;
            if (HologramAeBlueprint.supports(block, selectedTile)) {
                plan = HologramAeBlueprint.resourcePlan(block, metadata, selectedTile, shell);
            } else {
                if (adapter != null)
                    nativeComponents = HologramNativePlacement.materials(block, metadata, selectedTile);
                plan = HologramBlueprintResources
                    .plan(selectedTile, nativeComponents, adapter != null && adapter.includesInventoryDrops(block))
                    .merge(HologramBlueprintResources.plan(selectedItem));
                if (adapter != null) {
                    if (adapter.includesInventoryDrops(block)) plan.removeItemsIncludedByNativeDrops(nativeComponents);
                    if (decoration) {
                        // The prebuilt bill is an exact theoretical option. Inventory-dependent raw substitution
                        // belongs to the final server review and must never be inferred from unknown stock.
                        plan.addNativeItems(nativeComponents);
                        alternatives = true;
                        if (HologramDecorationVoucher.hostAllowed(block))
                            decorationCosts = HologramDecorMaterials.describe(block, selectedTile, nativeComponents);
                    } else plan
                        .addNativeItems(HologramNativePlacement.additionalMaterials(block, nativeComponents, shell));
                }
            }
            boolean shellPayable = !decoration && !HologramGtswnPlacementMaterials.freeShell(block, shell);
            ItemStack shellCost = shellPayable ? HologramEssentia.shellMaterial(shell) : null;
            if (shellCost != null) plan.addItems(Collections.singletonList(shellCost));
            plan.addNativeItems(HologramGtswnPlacementMaterials.extraMaterials(block, selectedTile));
            plan.addItems(HologramBlueprintCovers.materials(HologramBlueprintNbt.encodeCanonical(selectedTile)));
            // Commit only after all schemas have been understood, so a failed cell cannot publish half a bill.
            addItems(plan.items);
            if (shellCost != null && HologramDecorationVoucher.covered(block, target)) addWaivable(shellCost);
            if (decorationCosts != null) for (var cost : decorationCosts.costs)
                if (HologramDecorationVoucher.covered(block, cost)) addWaivable(cost.prebuilt);
            for (HologramBlueprintResources.FluidCost cost : plan.fluids) addFluid(cost.stack, cost.amount);
            for (HologramEssentia.Cost cost : plan.essentia) addScalar(
                "essentia",
                cost.aspect,
                HologramEssentia.displayName(cost.aspect),
                "点",
                BigInteger.valueOf(cost.amount));
            addScalar("energy", "", "设备内部资源 EU", "EU", plan.energy);
            // RF/AE conversion rates and the selected cache payment policy are server configuration.
            // Keep these out of the accepted material budget; their final cost requires an explicit review.
            cacheReviewRequired |= !cache.demand.empty() || !cache.warnings.isEmpty();
        }

        /** Merge an already resolved exact contribution. No provider, world or inventory is consulted. */
        public void addResolved(Contribution contribution, int occurrences) {
            requireMutable();
            if (contribution == null || occurrences < 0) throw new IllegalArgumentException("material contribution");
            if (occurrences == 0) return;
            BigInteger multiplier = BigInteger.valueOf(occurrences);
            for (int index = 0; index < contribution.rows.length; index++) {
                Object identity = contribution.identities[index];
                NBTTagCompound unit = contribution.rows[index];
                BigInteger quantity = new BigInteger(unit.getString("requiredExact")).multiply(multiplier);
                long waivable = Math.multiplyExact(unit.getLong("voucherWaivable"), occurrences);
                voucherDemand |= waivable > 0;
                NBTTagCompound previous = rows.get(identity);
                if (previous == null) {
                    NBTTagCompound copy = (NBTTagCompound) unit.copy();
                    copy.setString("requiredExact", quantity.toString());
                    if (waivable > 0) copy.setLong("voucherWaivable", waivable);
                    rows.put(identity, copy);
                } else {
                    amount(previous, quantity);
                    if (waivable > 0) previous
                        .setLong("voucherWaivable", Math.addExact(previous.getLong("voucherWaivable"), waivable));
                }
            }
            unaccounted = Math.addExact(unaccounted, Math.multiplyExact(contribution.unaccounted, occurrences));
            if (detail.isEmpty()) detail = contribution.detail;
            cacheReviewRequired |= contribution.cacheReviewRequired;
            alternatives |= contribution.alternatives;
        }

        /** Transfer read-only row ownership without retaining one mutable hash-map builder per descriptor. */
        public Contribution freeze() {
            if (sealed == null) sealed = new Contribution(this);
            return sealed;
        }

        private void requireMutable() {
            if (sealed != null) throw new IllegalStateException("Material contribution is sealed");
        }

        public void unaccounted(String reason) {
            requireMutable();
            unaccounted++;
            if (detail.isEmpty()) detail = reason == null ? "材料未核算" : reason;
        }

        /** Incrementally copies only the finished exact summary rows, on the existing review owner. */
        public final class Snapshot {

            private final NBTTagCompound result = new NBTTagCompound();
            private final NBTTagList output = new NBTTagList();
            private java.util.Iterator<NBTTagCompound> cursor = rows.values()
                .iterator();

            private Snapshot() {
                result.setInteger("version", 1);
                result.setBoolean("complete", unaccounted == 0);
                result.setInteger("unaccounted", unaccounted);
                result.setString("detail", detail);
                result.setBoolean("cacheReviewRequired", cacheReviewRequired);
                result.setBoolean("alternatives", alternatives);
                result.setBoolean("voucherDemand", voucherDemand);
            }

            public boolean advance(long deadline, int maximumRows) {
                int done = 0;
                while (cursor != null && done++ < maximumRows && System.nanoTime() < deadline) {
                    if (cursor.hasNext()) output.appendTag(
                        cursor.next()
                            .copy());
                    else {
                        cursor = null;
                        result.setTag("rows", output);
                    }
                }
                return cursor == null;
            }

            public NBTTagCompound result() {
                if (cursor != null) throw new IllegalStateException("Material summary is pending");
                return result;
            }
        }

        public Snapshot beginSnapshot() {
            return new Snapshot();
        }

        public NBTTagCompound snapshot() {
            var cursor = beginSnapshot();
            cursor.advance(Long.MAX_VALUE, Integer.MAX_VALUE);
            return cursor.result();
        }

        /** Public appearance previews cannot disclose private inventories, recipes, owners, or device tags. */
        public NBTTagCompound publicSnapshot() {
            NBTTagCompound result = snapshot();
            NBTTagList visible = new NBTTagList();
            NBTTagList all = result.getTagList("rows", 10);
            int hidden = 0;
            boolean visibleVoucherDemand = false;
            for (int i = 0; i < all.tagCount(); i++) {
                NBTTagCompound row = all.getCompoundTagAt(i);
                if (row.getCompoundTag("item")
                    .hasKey("tag", 10)
                    || row.getCompoundTag("fluid")
                        .hasKey("Tag", 10))
                    hidden++;
                else {
                    visible.appendTag(row);
                    visibleVoucherDemand |= row.getLong("voucherWaivable") > 0;
                }
            }
            if (hidden > 0) {
                result.setBoolean("complete", false);
                result.setInteger("unaccounted", result.getInteger("unaccounted") + hidden);
            }
            // Provider failures may contain a device owner/frequency or a private NBT value.
            if (!result.getBoolean("complete")) result.setString("detail", "部分材料未公开或无法核算；开始建设后核对完整需求");
            result.setTag("rows", visible);
            result.setBoolean("voucherDemand", visibleVoucherDemand);
            return result;
        }

        private void addItems(List<ItemStack> items) throws IOException {
            for (ItemStack item : items) {
                if (item == null || item.getItem() == null || item.stackSize <= 0) continue;
                Object key = new HologramBlueprintResources.ExactKey(item, null);
                NBTTagCompound row = rows.get(key);
                if (row == null) {
                    row = row("item", "件");
                    ItemStack identity = item.copy();
                    identity.stackSize = 1;
                    row.setTag("item", identity.writeToNBT(new NBTTagCompound()));
                    String registry = (String) Item.itemRegistry.getNameForObject(identity.getItem());
                    if (registry == null || registry.isEmpty()) throw new IOException("物品未注册");
                    row.setString("itemRegistry", registry);
                    rows.put(key, row);
                }
                amount(row, BigInteger.valueOf(item.stackSize));
            }
        }

        private void addWaivable(ItemStack item) {
            NBTTagCompound row = rows.get(new HologramBlueprintResources.ExactKey(item, null));
            if (row != null) {
                row.setLong("voucherWaivable", Math.addExact(row.getLong("voucherWaivable"), item.stackSize));
                voucherDemand = true;
            }
        }

        private void addFluid(FluidStack fluid, long quantity) {
            Object key = new HologramBlueprintResources.ExactKey(null, fluid);
            NBTTagCompound row = rows.get(key);
            if (row == null) {
                row = row("fluid", "mB");
                FluidStack identity = fluid.copy();
                identity.amount = 1;
                row.setTag("fluid", identity.writeToNBT(new NBTTagCompound()));
                rows.put(key, row);
            }
            amount(row, BigInteger.valueOf(quantity));
        }

        private void addScalar(String kind, String identity, String label, String unit, BigInteger quantity) {
            if (quantity.signum() <= 0) return;
            String key = kind + ":" + identity;
            NBTTagCompound row = rows.get(key);
            if (row == null) {
                row = row(kind, unit);
                row.setString("aspect", identity);
                row.setString("label", label);
                rows.put(key, row);
            }
            amount(row, quantity);
        }

        private static NBTTagCompound row(String kind, String unit) {
            NBTTagCompound row = new NBTTagCompound();
            row.setString("kind", kind);
            row.setString("unit", unit);
            row.setBoolean("availableKnown", false);
            row.setString("requiredExact", "0");
            return row;
        }

        private static void amount(NBTTagCompound row, BigInteger quantity) {
            row.setString(
                "requiredExact",
                new BigInteger(row.getString("requiredExact")).add(quantity)
                    .toString());
        }
    }
}
