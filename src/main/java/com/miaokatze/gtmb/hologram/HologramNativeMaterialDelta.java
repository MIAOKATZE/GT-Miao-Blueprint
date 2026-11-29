// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.hologram;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;

import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;

import com.github.bsideup.jabel.Desugar;
import com.miaokatze.gtmb.hologram.HologramBlueprintResources.ExactKey;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Operation;

/** Display-only summaries of final target cells and comparisons already made with the site. */
public final class HologramNativeMaterialDelta {

    @Desugar
    public record Row(ItemStack sample, long required, long recovered, long waivable) {}

    @Desugar
    public record Summary(List<Row> rows, int exchanges, int turns, int unchanged, int removals, int unknown,
        int conflicts) {}

    private final LinkedHashMap<ExactKey, Group> groups;
    private final int missing, occupied, turns, unchanged, airRemovals, unknown;

    private HologramNativeMaterialDelta(Builder builder) {
        groups = builder.groups;
        missing = builder.missing;
        occupied = builder.occupied;
        turns = builder.turns;
        unchanged = builder.unchanged;
        airRemovals = builder.airRemovals;
        unknown = builder.unknown;
    }

    public Summary forOperation(Operation operation) {
        boolean build = operation == Operation.BUILD, removal = operation == Operation.DEMOLISH;
        List<Row> rows = new ArrayList<>(groups.size());
        groups.forEach((key, group) -> {
            long required = removal ? 0 : build ? group.missing : group.missing + group.occupied;
            long recovered = build ? 0 : group.recovered;
            long waivable = build && group.covered > 0
                && HologramDecorationVoucher.covered(Block.getBlockFromItem(group.sample.getItem()), group.sample)
                    ? group.covered : 0;
            if (required != 0 || recovered != 0)
                rows.add(new Row(group.sample.copy(), required, recovered, waivable));
        });
        return new Summary(
            Collections.unmodifiableList(rows),
            removal ? 0 : build ? missing : missing + occupied,
            removal || build ? 0 : turns,
            removal ? 0 : unchanged,
            build ? 0 : airRemovals,
            unknown,
            build ? occupied + turns + airRemovals : 0);
    }

    private static final class Group {

        final ExactKey identity;
        final ItemStack sample;
        long missing, occupied, recovered, covered;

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
        private int missing, occupied, turns, unchanged, airRemovals, unknown;

        public Builder() {}

        public Builder(HologramNativeMaterialDelta source) {
            source.groups.forEach((key, group) -> groups.put(key, new Group(group)));
            missing = source.missing;
            occupied = source.occupied;
            turns = source.turns;
            unchanged = source.unchanged;
            airRemovals = source.airRemovals;
            unknown = source.unknown;
        }

        public void add(HologramControllerTarget.Cell cell) {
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
                1);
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
            if (unobserved) unknown++;
            else if (block != null && block != Blocks.air) {
                airRemovals++;
                if (actual != null) group(actual).recovered++;
                else unknown++;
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
