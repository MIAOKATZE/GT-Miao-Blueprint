// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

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
        scope(target);
        HologramChannelIndexRegression.run();
    }

    private static void scope(ItemStack target) {
        var data = new NBTTagCompound();
        data.setBoolean("localStandardController", true);
        var cells = new NBTTagList();
        var cap = material(target, gregtech.common.misc.GTStructureChannels.HEATING_COIL.get());
        int[] offsets = new int[48];
        for (int i = 0; i < 17; i++) {
            var row = new NBTTagCompound();
            int x = i % 8;
            int y = i / 8 + 1;
            row.setInteger("x", x);
            row.setInteger("dx", x);
            row.setInteger("y", y);
            row.setInteger("dy", y);
            row.setString("wantId", "minecraft:wool");
            row.setTag("targetStack", target.writeToNBT(new NBTTagCompound()));
            cells.appendTag(row);
            if (i < 16) {
                offsets[i * 3] = x;
                offsets[i * 3 + 1] = y;
            }
        }
        data.setTag("cells", cells);
        var rows = new NBTTagList();
        rows.appendTag(cap);
        var declared = (NBTTagCompound) cap.copy();
        declared.setIntArray("coilOffsets", offsets.clone());
        rows.appendTag(declared);
        var duplicate = (NBTTagCompound) cap.copy();
        offsets[0] = 1;
        duplicate.setIntArray("coilOffsets", offsets);
        rows.appendTag(duplicate);
        data.setTag("capabilities", rows);
        var state = new HologramState(data);
        var current = state.data.getTagList("capabilities", 10);
        cap = current.getCompoundTagAt(0);
        declared = current.getCompoundTagAt(1);
        duplicate = current.getCompoundTagAt(2);
        var scope = new HologramChannelScope();
        if (scope.update(state, cap, Integer.MAX_VALUE, 0)
            .cardinality() != 17) throw new AssertionError("Unproven material reference omitted a matching target");
        var all = scope.update(state, declared, Integer.MAX_VALUE, 0);
        if (all.cardinality() != 16 || all.get(16))
            throw new AssertionError("A matching material outside the declaration leaked into the channel");
        for (int layer = 1; layer <= 3; layer++) {
            var shown = scope.update(state, declared, layer, 0);
            for (int i = 0; i < 17; i++) if (shown.get(i) != (i < 16 && i / 8 + 1 == layer))
                throw new AssertionError("Channel slice retained a hidden cell or lost a visible one");
        }
        if (scope.update(state, duplicate, Integer.MAX_VALUE, 0)
            .cardinality() != 17) throw new AssertionError("Incomplete declaration accepted as proof");
        ItemStack named = target.copy();
        named.setStackDisplayName("other");
        ItemStack[] inventory = { null, target, named, new ItemStack(Blocks.wool, 11, 2),
            new ItemStack(Blocks.wool, 4, 1) };
        if (HologramChannelScope.count(inventory, target) != 12)
            throw new AssertionError("Stock must match item, damage and tags");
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
