// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.client.hologram.HologramUiText.projectorOr;

import java.util.BitSet;

import net.minecraft.client.Minecraft;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;

/** Blueprint adapter: formatting, inventory and the legacy renderer's bit mask stay here. */
final class HologramChannelScope {

    private final HologramChannelIndex index = new HologramChannelIndex();
    private HologramChannelIndex.Result displayed;
    private BitSet mask;

    BitSet visible(HologramUiModules ui) {
        // The preview observes every source, also when no picker or channel is open.
        index.prepare(ui.session.state(), 128);
        return current(ui);
    }

    private BitSet current(HologramUiModules ui) {
        var snapshot = ui.session.state();
        String channel = ui.config.optionChannel;
        if (channel.isEmpty() || "_hatch_candidate".equals(channel)
            || ui.hatchPlacement.active()
            || ui.preview.view() == 1
            || ui.session.nativeStructureUnverified()) return null;
        return update(
            snapshot,
            ui.config.capability(channel),
            ui.preview.allLayers() ? Integer.MAX_VALUE : ui.preview.layer,
            ui.preview.view());
    }

    BitSet update(HologramState snapshot, NBTTagCompound cap, int slice, int display) {
        var next = index.query(snapshot, cap, snapshot.data.getString("activeStructure"), slice, display);
        if (next != displayed) {
            displayed = next;
            mask = next.total() == 0 ? null : next.copyVisible();
        }
        return mask;
    }

    String summary(HologramUiModules ui) {
        if (current(ui) == null) return "";
        int total = displayed.total(), hidden = total - displayed.visibleCount();
        return displayed.exact() ? projectorOr("native.channel.impact", "影响 %1$s 格 · 隐藏 %2$s 格", total, hidden)
            : projectorOr("native.channel.reference", "材质匹配 %1$s 格 · 隐藏 %2$s 格", total, hidden);
    }

    String inventory(HologramUiModules ui, NBTTagCompound option) {
        if (current(ui) == null) return "";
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
        for (ItemStack stack : inventory) if (stack != null && stack.stackSize > 0
            && item.isItemEqual(stack)
            && ItemStack.areItemStackTagsEqual(item, stack)) total += stack.stackSize;
        return total;
    }

    static ItemStack material(NBTTagCompound option) {
        return HologramChannelIndex.material(option);
    }
}
