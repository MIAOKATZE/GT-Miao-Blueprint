// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.hologram;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;

import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import com.github.bsideup.jabel.Desugar;
import com.miaokatze.gtmb.hologram.HologramBlueprintResources.ExactKey;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Operation;

/** Final target material groups and the display comparison already made with the site. */
public final class HologramNativeMaterialDelta {

    public static final String SNAPSHOT_KEY = "nativeTargetMaterials";

    @Desugar
    public record Row(ItemStack sample, long required, long recovered, long waivable) {}

    @Desugar
    public record Summary(List<Row> rows, int exchanges, int turns, int unchanged, int removals, int unknown,
        int conflicts) {

        public NBTTagCompound toTag() {
            var tag = new NBTTagCompound();
            var items = new NBTTagList();
            for (Row entry : rows) {
                var row = HologramMaterialQuote.itemRow(entry.sample(), entry.required(), 0);
                if (entry.recovered() > 0) row.setLong("recovered", entry.recovered());
                if (entry.waivable() > 0) row.setLong("voucherWaivable", entry.waivable());
                items.appendTag(row);
            }
            tag.setTag("rows", items);
            tag.setInteger("exchanges", exchanges);
            tag.setInteger("turns", turns);
            tag.setInteger("unchanged", unchanged);
            tag.setInteger("removals", removals);
            tag.setInteger("unaccounted", unknown);
            tag.setInteger("conflicts", conflicts);
            tag.setBoolean("nativeTargetDelta", true);
            return tag;
        }
    }

    private final LinkedHashMap<ExactKey, Group> groups;
    private final int missing, occupied, turns, unchanged, airRemovals, unknown, oldOnlyRemovals, oldOnlyUnknown;
    private final int executionRows;
    private final boolean executionMaterialsKnown;

    private HologramNativeMaterialDelta(Builder builder) {
        groups = builder.groups;
        missing = builder.missing;
        occupied = builder.occupied;
        turns = builder.turns;
        unchanged = builder.unchanged;
        airRemovals = builder.airRemovals;
        unknown = builder.unknown;
        oldOnlyRemovals = builder.oldOnlyRemovals;
        oldOnlyUnknown = builder.oldOnlyUnknown;
        executionRows = builder.executionRows;
        executionMaterialsKnown = builder.executionMaterialsKnown;
    }

    /** Whole-target limit for ordinary shell payment. A null result requires resolving the frozen descriptors. */
    List<ItemStack> maximumPayment(int targetRows) {
        if (targetRows == 0 || executionRows != targetRows || !executionMaterialsKnown) return null;
        List<ItemStack> demand = new ArrayList<>(groups.size());
        for (Group group : groups.values()) {
            if (group.potential == 0) continue;
            var sample = group.sample;
            var tag = sample.getTagCompound();
            // StructureLib treats an empty tag as absent, independently of the display grouping.
            if (tag != null && tag.hasNoTags() || HologramRecovery.hasSeal(sample)
                || HologramCoordinatePolicies.reviewedCoordinateItem(sample)
                || HologramGtswnPlacementMaterials.supplyKind(sample) >= 0
                || HologramEssentia.shellMaterial(sample) != sample) return null;
            var row = sample.copy();
            row.stackSize = group.potential;
            demand.add(row);
        }
        return demand;
    }

    public Summary forOperation(Operation operation) {
        boolean build = operation == Operation.BUILD, removal = operation == Operation.DEMOLISH;
        List<Row> rows = new ArrayList<>(groups.size());
        groups.forEach((key, group) -> {
            long required = removal ? 0 : build ? group.missing : group.missing + group.occupied;
            long recovered = build ? 0 : group.recovered;
            long waivable = build && group.covered > 0
                && HologramDecorationVoucher.covered(Block.getBlockFromItem(group.sample.getItem()), group.sample)
                    ? group.covered
                    : 0;
            if (required != 0 || recovered != 0) rows.add(new Row(group.sample.copy(), required, recovered, waivable));
        });
        return new Summary(
            Collections.unmodifiableList(rows),
            removal ? 0 : build ? missing : missing + occupied,
            removal || build ? 0 : turns,
            removal ? 0 : unchanged,
            build ? 0 : airRemovals + oldOnlyRemovals,
            unknown + (build ? 0 : oldOnlyUnknown),
            build ? occupied + turns + airRemovals : 0);
    }

    private static final class Group {

        final ExactKey identity;
        final ItemStack sample;
        long missing, occupied, recovered, covered;
        int potential;

        Group(ItemStack item) {
            sample = item.copy();
            sample.stackSize = 1;
            identity = new ExactKey(sample, null);
        }

        Group(Group source) {
            identity = source.identity;
            sample = source.sample;
            missing = source.missing;
            occupied = source.occupied;
            recovered = source.recovered;
            covered = source.covered;
        }
    }

    public static final class Builder {

        private LinkedHashMap<ExactKey, Group> groups = new LinkedHashMap<>();
        private Group last;
        private int missing, occupied, turns, unchanged, airRemovals, unknown, oldOnlyRemovals, oldOnlyUnknown;
        private int executionRows;
        private boolean executionMaterialsKnown = true;

        public Builder() {}

        public Builder(HologramNativeMaterialDelta source) {
            source.groups.forEach((key, group) -> groups.put(key, new Group(group)));
            missing = source.missing;
            occupied = source.occupied;
            turns = source.turns;
            unchanged = source.unchanged;
            airRemovals = source.airRemovals;
            unknown = source.unknown;
            oldOnlyRemovals = source.oldOnlyRemovals;
            oldOnlyUnknown = source.oldOnlyUnknown;
        }

        /** Only same-footprint replacements of finalized native rows may carry a revised payment bound. */
        static Builder revisePrepared(HologramNativeMaterialDelta source, List<HologramNativeTargetPlan.Cell> rows,
            java.util.Map<Integer, HologramNativeTargetPlan.Cell> changed) {
            Builder builder = new Builder(source);
            if (!source.executionMaterialsKnown || source.executionRows != rows.size()) return builder;
            builder.executionRows = source.executionRows;
            source.groups.forEach((key, group) -> builder.groups.get(key).potential = group.potential);
            changed.forEach((index, after) -> {
                if (index < 0 || index >= rows.size()) {
                    builder.executionMaterialsKnown = false;
                    return;
                }
                var before = rows.get(index);
                if (!before.executionDetached() || before.dx() != after.dx()
                    || before.dy() != after.dy()
                    || before.dz() != after.dz()
                    || before.requiredAir() != after.requiredAir()) {
                    builder.executionMaterialsKnown = false;
                } else if (!before.requiredAir()) builder.replaceExecutionMaterial(before.material(), after.material());
            });
            return builder;
        }

        public void add(HologramControllerTarget.Cell cell) {
            add(cell, 1);
        }

        /** Confirmed replacements quote the frozen action, independent of cosmetic stack equality. */
        void addReplacement(HologramControllerTarget.Cell cell, HologramNativeReplacementPlan.Action action) {
            if (cell.anchor()) return;
            switch (action) {
                case ADD -> {
                    missing++;
                    group(cell.targetStack()).missing++;
                }
                case REMOVE -> remove(false, cell.actualBlock(), cell.actualStack());
                case REPLACE -> {
                    occupied++;
                    group(cell.targetStack()).occupied++;
                    if (cell.actualStack() != null) group(cell.actualStack()).recovered++;
                    else unknown++;
                }
                case TURN -> turns++;
                case RETAIN -> unchanged++;
            }
        }

        void add(HologramControllerTarget.Cell cell, int amount) {
            if (cell.anchor() || cell.kind() == HologramControllerTarget.TargetKind.MACHINE_SOURCE_WATER) return;
            change(
                cell.localObservationMissing(),
                cell.actualBlock(),
                cell.actualStack(),
                cell.actualFacing(),
                cell.wantId(),
                cell.targetBlock(),
                cell.targetStack(),
                cell.targetFacing(),
                amount);
        }

        /** Collects the material budget from target rows with no world observation. */
        void addTarget(HologramControllerTarget.Cell cell, int amount) {
            if (cell.anchor() || cell.kind() == HologramControllerTarget.TargetKind.MACHINE_SOURCE_WATER) return;
            change(false, null, null, -1, cell.wantId(), cell.targetBlock(), cell.targetStack(), -1, amount);
        }

        void addExecutionMaterial(boolean requiredAir, ItemStack material) {
            executionRows++;
            if (requiredAir || !executionMaterialsKnown) return;
            if (material == null || material.getItem() == null) {
                executionMaterialsKnown = false;
                return;
            }
            // The native payment predicate reads raw damage and reserves -1 for wildcard payment.
            int rawDamage = Items.feather.getDamage(material);
            if (rawDamage < 0 || rawDamage != material.getItemDamage()) executionMaterialsKnown = false;
            else group(material).potential++;
        }

        private void replaceExecutionMaterial(ItemStack previous, ItemStack replacement) {
            if (!executionMaterialsKnown) return;
            var original = previous == null || previous.getItem() == null ? null
                : groups.get(ExactKey.borrowed(previous));
            if (original == null || replacement == null || replacement.getItem() == null || original.potential <= 0) {
                executionMaterialsKnown = false;
                return;
            }
            original.potential--;
            int rawDamage = Items.feather.getDamage(replacement);
            if (rawDamage < 0 || rawDamage != replacement.getItemDamage()) executionMaterialsKnown = false;
            else group(replacement).potential++;
        }

        public void change(boolean unobserved, Block actualBlock, ItemStack actual, int actualFacing, String targetId,
            Block targetBlock, ItemStack target, int targetFacing, int amount) {
            if (unobserved) {
                unknown += amount;
                return;
            }
            boolean hadBlock = actualBlock != null && actualBlock != Blocks.air;
            if (target == null) {
                if ("minecraft:air".equals(targetId)) {
                    if (hadBlock) {
                        airRemovals += amount;
                        if (actual != null) group(actual).recovered += amount;
                    }
                } else unknown += amount;
                return;
            }
            if (actual != null && actual.isItemEqual(target) && ItemStack.areItemStackTagsEqual(actual, target)) {
                if (targetFacing >= 0 && actualFacing >= 0 && targetFacing != actualFacing) turns += amount;
                else unchanged += amount;
                return;
            }
            Group demand = group(target);
            if (hadBlock) {
                occupied += amount;
                demand.occupied += amount;
                if (actual != null) group(actual).recovered += amount;
            } else {
                missing += amount;
                demand.missing += amount;
                if (Block.getBlockFromItem(target.getItem()) == targetBlock) demand.covered += amount;
            }
        }

        public void remove(boolean unobserved, Block block, ItemStack actual) {
            remove(unobserved, block, actual, 1);
        }

        public void remove(boolean unobserved, Block block, ItemStack actual, int amount) {
            if (unobserved) unknown += amount;
            else if (block != null && block != Blocks.air) {
                airRemovals += amount;
                if (actual != null) group(actual).recovered += amount;
                else unknown += amount;
            }
        }

        static Builder installedRecovery(NBTTagCompound snapshot) {
            var recovery = new Builder();
            recovery.airRemovals = snapshot.getInteger("siteOccupied");
            recovery.unknown = snapshot.getInteger("nativeSiteRecoveryUnknown");
            NBTTagList rows = snapshot.getTagList("nativeSiteRecoveryRows", 10);
            for (int i = 0; i < rows.tagCount(); i++) {
                var row = rows.getCompoundTagAt(i);
                var sample = ItemStack.loadItemStackFromNBT(row.getCompoundTag("item"));
                if (sample != null) recovery.group(sample).recovered = row.getLong("recovered");
            }
            return recovery;
        }

        void includeOldOnly(Builder prior) {
            oldOnlyRemovals += prior.airRemovals;
            oldOnlyUnknown += prior.unknown;
            for (var entry : prior.groups.values()) {
                if (entry.recovered > 0) group(entry.sample).recovered += entry.recovered;
            }
        }

        private Group group(ItemStack stack) {
            if (last != null && last.identity.matches(stack)) return last;
            Group found = groups.get(ExactKey.borrowed(stack));
            if (found == null) {
                found = new Group(stack);
                groups.put(found.identity, found);
            }
            return last = found;
        }

        public HologramNativeMaterialDelta seal() {
            HologramNativeMaterialDelta result = new HologramNativeMaterialDelta(this);
            groups = null;
            last = null;
            return result;
        }
    }
}
