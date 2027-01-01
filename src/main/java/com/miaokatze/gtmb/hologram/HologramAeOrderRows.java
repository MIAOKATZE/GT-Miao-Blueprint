// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.hologram;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraftforge.fluids.FluidStack;

import appeng.api.storage.data.IAEStack;
import appeng.util.item.AEFluidStack;
import appeng.util.item.AEItemStack;

/** Durable order rows contain a single exact sample and a separate long quantity. No live AE objects. */
final class HologramAeOrderRows {

    static final int MAX_ROWS = 1024;

    private HologramAeOrderRows() {}

    static NBTTagList requests(NBTTagList rows) {
        if (rows.tagCount() > MAX_ROWS) throw new IllegalArgumentException("材料种类超过 " + MAX_ROWS);
        Map<HologramBlueprintResources.ExactKey, NBTTagCompound> unique = new LinkedHashMap<>();
        for (int i = 0; i < rows.tagCount(); i++) {
            NBTTagCompound source = rows.getCompoundTagAt(i);
            long missing = source.getLong("missing");
            if (missing <= 0) continue;
            String kind = source.getString("kind");
            HologramBlueprintResources.ExactKey key;
            NBTTagCompound stack;
            if ("item".equals(kind)) {
                ItemStack item = HologramMaterialQuote.readItem(source);
                if (item == null) throw new IllegalArgumentException("物品身份无法解析");
                item = HologramMaterialReservations.craftingSample(item);
                if (item == null) throw new IllegalArgumentException("该材料没有可证明等价的原生合成产物");
                item.stackSize = 1;
                key = new HologramBlueprintResources.ExactKey(item, null);
                stack = HologramMaterials.itemReceipt(item);
                stack.setString("itemRegistry", String.valueOf(Item.itemRegistry.getNameForObject(item.getItem())));
            } else if ("fluid".equals(kind)) {
                FluidStack fluid = HologramMaterialQuote.readFluid(source);
                if (!HologramMaterials.supportsFluidNbt(fluid))
                    throw new IllegalArgumentException("AE 无法保留该流体的精确 NBT 身份");
                fluid.amount = 1;
                key = new HologramBlueprintResources.ExactKey(null, fluid);
                stack = fluid.writeToNBT(new NBTTagCompound());
            } else continue;
            NBTTagCompound row = unique.get(key);
            if (row == null) {
                row = new NBTTagCompound();
                row.setTag("stack", stack);
                row.setString("kind", kind);
                row.setString("label", source.getString("label"));
                row.setString("state", "planning");
                row.setInteger("progress", -1);
                unique.put(key, row);
            }
            row.setLong("amount", Math.addExact(missing, row.getLong("amount")));
        }
        NBTTagList requests = new NBTTagList();
        for (NBTTagCompound row : unique.values()) requests.appendTag(row);
        return requests;
    }

    static IAEStack<?> output(NBTTagCompound row) {
        NBTTagCompound sample = row.getCompoundTag("stack");
        IAEStack<?> stack = null;
        if ("item".equals(row.getString("kind"))) {
            var identity = new NBTTagCompound();
            identity.setString("itemRegistry", sample.getString("itemRegistry"));
            identity.setTag("item", sample);
            ItemStack item = HologramMaterialQuote.readItem(identity);
            if (item != null) stack = AEItemStack.create(item);
        } else if ("fluid".equals(row.getString("kind"))) {
            FluidStack fluid = FluidStack.loadFluidStackFromNBT(sample);
            if (HologramMaterials.supportsFluidNbt(fluid)) stack = AEFluidStack.create(fluid);
        }
        if (stack == null || row.getLong("amount") <= 0) throw new IllegalArgumentException("Invalid order sample");
        return stack.setStackSize(row.getLong("amount"));
    }

    static boolean pending(String state) {
        return "planning".equals(state) || "waiting_cpu".equals(state) || "waiting_player".equals(state);
    }

    static int next(NBTTagList rows) {
        for (int i = 0; i < rows.tagCount(); i++) if (pending(
            rows.getCompoundTagAt(i)
                .getString("state")))
            return i;
        return -1;
    }

    /** Fence a native submission before calling AE. A crash between stores must never resubmit blindly. */
    static String arm(NBTTagCompound row) {
        if (!pending(row.getString("state"))) throw new IllegalStateException("Already submitted");
        String token = UUID.randomUUID()
            .toString();
        row.setString("token", token);
        row.setString("state", "unverified");
        return token;
    }

    static boolean settle(NBTTagCompound row, String token, boolean completed) {
        String state = row.getString("state");
        if (token.isEmpty() || !token.equals(row.getString("token"))
            || !("crafting".equals(state) || "unverified".equals(state))) return false;
        row.setString("state", completed ? "complete" : "cancelled");
        row.setInteger("progress", completed ? 100 : -1);
        row.removeTag("token");
        return true;
    }

    /** Equal weight per material kind, since summing item counts and fluid millibuckets is meaningless. */
    static void summarize(NBTTagCompound record) {
        NBTTagList rows = record.getTagList("rows", 10);
        int completed = 0;
        boolean crafting = false, uncertain = false, failed = false;
        String pending = null;
        for (int i = 0; i < rows.tagCount(); i++) {
            String state = rows.getCompoundTagAt(i)
                .getString("state");
            if (pending(state) && pending == null) pending = state;
            if ("complete".equals(state)) completed++;
            if ("crafting".equals(state)) crafting = true;
            if ("unverified".equals(state)) uncertain = true;
            if ("failed".equals(state)) failed = true;
        }
        String state = pending != null ? pending
            : crafting ? "crafting"
                : uncertain ? "unverified"
                    : failed || rows.tagCount() == 0 ? "failed"
                        : completed == rows.tagCount() ? "complete" : "cancelled";
        record.setString("state", state);
        record.setBoolean("active", pending != null || crafting);
        record.setInteger("completedRows", completed);
        record.setInteger("totalRows", rows.tagCount());
        record.setLong("done", 100L * completed);
        record.setLong("total", 100L * rows.tagCount());
    }
}
