// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.client.hologram.HologramUiText.projectorOr;

import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagList;

/** A shortcut may choose a page, never a value. No inferred signal is sent to a controller. */
final class HologramChannelShortcut {

    private HologramChannelShortcut() {}

    static boolean available(HologramUiModules ui) {
        var state = ui.session.state().data;
        return ui.session.configurationEditable() && ui.config.targetEditingMode()
            && (!state.getBoolean("virtual") || !state.getString("activeStructure")
                .isEmpty())
            && !ui.hatchPlacement.active()
            && !HologramBackgroundTasks.busy();
    }

    static String label(HologramUiModules ui) {
        return projectorOr("native.ui.structure_tier_channels", "结构等级 / 信道");
    }

    static String tip(HologramUiModules ui) {
        return projectorOr("native.channel.shortcut", "调整整组部件用「信道」；单独改一格用「更换目标」。");
    }

    static void open(HologramUiModules ui) {
        if (!available(ui)) return;
        var cell = ui.session.selectedCell();
        int index = cell == null || cell.anchor
            || ui.preview.selection()
                .size() != 1 ? -1 : uniqueMaterial(ui.config.capabilities(), cell.targetStack);
        if (ui.config.hatchDrawer()) ui.router.activate(96);
        ui.router.activate(60);
        if (ui.config.drawer && index >= 0) ui.config.openOptionControl(2000 + index);
    }

    static int uniqueMaterial(NBTTagList rows, ItemStack target) {
        if (target == null || target.getItem() == null) return -1;
        int result = -1;
        for (int i = 0; i < rows.tagCount(); i++) {
            var row = rows.getCompoundTagAt(i);
            if (!"material".equals(row.getString("kind"))) continue;
            var options = row.getTagList("options", 10);
            for (int j = 0; j < options.tagCount(); j++) {
                var option = options.getCompoundTagAt(j);
                if (!option.getBoolean("present") || !option.hasKey("item", 10)) continue;
                ItemStack item = ItemStack.loadItemStackFromNBT(option.getCompoundTag("item"));
                if (item == null || !target.isItemEqual(item) || !ItemStack.areItemStackTagsEqual(item, target))
                    continue;
                if (result >= 0 || !row.getBoolean("editable")) return -1;
                result = i;
                break;
            }
        }
        return result;
    }
}
