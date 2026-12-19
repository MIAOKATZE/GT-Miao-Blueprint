// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

public final class HologramChannelShortcutRegression {

    private HologramChannelShortcutRegression() {}

    public static void run() {
        ItemStack target = new ItemStack(Blocks.wool, 1, 2);
        NBTTagList rows = new NBTTagList();
        rows.appendTag(material(new ItemStack(Blocks.wool, 1, 3), "other"));
        check(rows, target, -1);
        rows.appendTag(material(new ItemStack(Blocks.wool, 64, 2), "coil"));
        check(rows, target, 1);
        target.setStackDisplayName("different");
        check(rows, target, -1);
        target.setTagCompound(null);
        rows.getCompoundTagAt(1)
            .setBoolean("editable", false);
        check(rows, target, -1);
        rows.getCompoundTagAt(1)
            .setBoolean("editable", true);
        rows.appendTag(material(target, "another"));
        check(rows, target, -1);
        check(rows, null, -1);
    }

    private static void check(NBTTagList rows, ItemStack target, int index) {
        var before = rows.copy();
        if (HologramChannelShortcut.uniqueMaterial(rows, target) != index || !before.equals(rows))
            throw new AssertionError("Unexpected material shortcut or changed options, expected " + index);
    }

    private static NBTTagCompound material(ItemStack item, String id) {
        var row = new NBTTagCompound();
        row.setString("kind", "material");
        row.setString("id", id);
        row.setBoolean("editable", true);
        var options = new NBTTagList();
        var option = new NBTTagCompound();
        option.setBoolean("present", true);
        option.setTag("item", item.writeToNBT(new NBTTagCompound()));
        options.appendTag(option);
        row.setTag("options", options);
        return row;
    }
}
