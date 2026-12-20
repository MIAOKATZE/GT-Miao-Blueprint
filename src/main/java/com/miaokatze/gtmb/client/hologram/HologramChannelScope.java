// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.client.hologram.HologramUiText.projectorOr;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashSet;

import net.minecraft.client.Minecraft;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;

/** Target-only decoration. Neither the selection nor the material quote is changed. */
final class HologramChannelScope {

    private static final int EBF_COILS = 16;
    private HologramState state;
    private NBTTagCompound capability;
    private final BitSet matches = new BitSet();
    private final BitSet shown = new BitSet();
    private boolean exact;
    private int layer, view, filter;

    BitSet visible(HologramUiModules ui) {
        String channel = ui.config.optionChannel;
        if (channel.isEmpty() || "_hatch_candidate".equals(channel)
            || ui.hatchPlacement.active()
            || ui.preview.view() == 1
            || ui.session.nativeStructureUnverified()) {
            state = null;
            capability = null;
            return null;
        }
        var cap = ui.config.capability(channel);
        var snapshot = ui.session.state();
        if (cap == null || !"material".equals(cap.getString("kind")) || snapshot.data.getInteger("mode") == 2)
            return null;
        return update(snapshot, cap, ui.preview.allLayers() ? Integer.MAX_VALUE : ui.preview.layer, ui.preview.view());
    }

    BitSet update(HologramState snapshot, NBTTagCompound cap, int slice, int display) {
        boolean changed = snapshot != state || capability != cap;
        if (changed) {
            state = snapshot;
            capability = cap;
            collect();
        }
        if (matches.isEmpty()) return null;
        int difference = HologramNativeDifference.filter(snapshot);
        if (changed || layer != slice || view != display || filter != difference) {
            layer = slice;
            view = display;
            filter = difference;
            shown.clear();
            for (int i = matches.nextSetBit(0); i >= 0; i = matches.nextSetBit(i + 1)) {
                var cell = snapshot.cells.get(i);
                if (HologramNativeDifference.visible(filter, cell, false)
                    && MiaoVisonLiteRenderer.previewVisible(cell, layer, view, false, false)) shown.set(i);
            }
        }
        return shown;
    }

    @com.github.bsideup.jabel.Desugar
    private record Offset(int x, int y, int z) {}

    private void collect() {
        matches.clear();
        exact = false;
        // Never materialize an unbounded lazy viewport just to decorate a picker.
        if (state.cells.size() > 4096) return;
        String active = state.data.getString("activeStructure");
        if (state.data.getBoolean("virtual") && active.isEmpty()) return;
        var options = capability.getTagList("options", 10);
        if (options.tagCount() > 128) return;
        var materials = new ArrayList<ItemStack>();
        for (int i = 0; i < options.tagCount(); i++) {
            ItemStack item = material(options.getCompoundTagAt(i));
            if (item != null) materials.add(item);
        }
        if (materials.isEmpty()) return;
        int[] offsets = capability.getIntArray("coilOffsets");
        var declared = new HashSet<Offset>();
        if (state.data.getBoolean("localStandardController") && !state.data.getBoolean("virtual")
            && offsets.length == EBF_COILS * 3) {
            for (int i = 0; i < offsets.length; i += 3)
                declared.add(new Offset(offsets[i], offsets[i + 1], offsets[i + 2]));
        }
        BitSet proven = new BitSet();
        for (int i = 0; i < state.cells.size(); i++) {
            var cell = state.cells.get(i);
            if (cell.anchor || cell.excluded
                || cell.targetStack == null
                || "removed".equals(cell.status)
                || HologramNativeDifference.removedFromTarget(cell)
                || !active.isEmpty() && !cell.belongsToStructure(active)) continue;
            for (ItemStack item : materials) {
                if (!same(item, cell.targetStack)) continue;
                matches.set(i);
                if (!declared.isEmpty() && declared.remove(new Offset(cell.dx, cell.dy, cell.dz))) proven.set(i);
                break;
            }
        }
        if (proven.cardinality() == EBF_COILS) {
            exact = true;
            matches.and(proven);
        }
    }

    String summary(HologramUiModules ui) {
        if (visible(ui) == null) return "";
        int total = matches.cardinality();
        int hidden = total - shown.cardinality();
        return exact ? projectorOr("native.channel.impact", "影响 %1$s 格 · 隐藏 %2$s 格", total, hidden)
            : projectorOr("native.channel.reference", "材质匹配 %1$s 格 · 隐藏 %2$s 格（仅供参考）", total, hidden);
    }

    String inventory(HologramUiModules ui, NBTTagCompound option) {
        if (visible(ui) == null) return "";
        ItemStack item = material(option);
        if (item == null) return "";
        var player = Minecraft.getMinecraft().thePlayer;
        if (player == null) return "";
        return projectorOr(
            "native.channel.backpack",
            "主背包 %1$s 件（未计入其他来源）",
            count(player.inventory.mainInventory, item));
    }

    static int count(ItemStack[] inventory, ItemStack item) {
        int total = 0;
        for (ItemStack stack : inventory)
            if (stack != null && stack.stackSize > 0 && same(item, stack)) total += stack.stackSize;
        return total;
    }

    private static boolean same(ItemStack item, ItemStack stack) {
        return item.isItemEqual(stack) && ItemStack.areItemStackTagsEqual(item, stack);
    }

    private static ItemStack material(NBTTagCompound option) {
        return option != null && option.getBoolean("present") && option.hasKey("item", 10)
            ? ItemStack.loadItemStackFromNBT(option.getCompoundTag("item"))
            : null;
    }
}
