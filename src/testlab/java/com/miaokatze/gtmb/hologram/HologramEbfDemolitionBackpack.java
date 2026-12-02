// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.hologram;

import java.util.LinkedHashMap;

import net.minecraft.init.Items;
import net.minecraft.inventory.IInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import cpw.mods.fml.common.registry.GameRegistry;

/** Seeds a real Backpack save in the run-owned world and reads it independently of GTMB delivery. */
final class HologramEbfDemolitionBackpack {

    private final Class<?> saveType = Class.forName("de.eydamos.backpack.saves.BackpackSave");
    private final Class<?> bagType = Class.forName("de.eydamos.backpack.inventory.InventoryBackpack");
    private final ItemStack stack;
    private final String id;

    HologramEbfDemolitionBackpack(boolean full) throws Exception {
        var item = GameRegistry.findItem("Backpack", "backpack");
        if (item == null) throw new IllegalStateException("Missing native Backpack registration");
        stack = new ItemStack(item, 1, 0);
        var save = saveType.getConstructor(ItemStack.class, boolean.class)
            .newInstance(stack, true);
        id = (String) saveType.getMethod("getUUID")
            .invoke(save);
        if (id == null || id.isEmpty()) throw new IllegalStateException("Native Backpack save did not initialize");
        var slots = read(save);
        if (slots.getSizeInventory() == 0) throw new IllegalStateException("Native Backpack has no slots");
        if (full) {
            // Leave one native slot available so one part of the refund fits and the rest must overflow.
            for (int i = 1; i < slots.getSizeInventory(); i++)
                slots.setInventorySlotContents(i, new ItemStack(Items.stick, 64));
            saveType.getMethod("setManualSaving")
                .invoke(save);
            bagType.getMethod("writeToNBT", saveType)
                .invoke(slots, save);
            saveType.getMethod("save")
                .invoke(save);
        }
    }

    ItemStack stack() {
        return stack;
    }

    NBTTagList items() throws Exception {
        var counts = new LinkedHashMap<NBTTagCompound, Long>();
        var inventory = read(
            saveType.getConstructor(String.class)
                .newInstance(id));
        for (int slot = 0; slot < inventory.getSizeInventory(); slot++)
            HologramFourMachineWorldAudit.add(counts, inventory.getStackInSlot(slot));
        return HologramFourMachineWorldAudit.counts(counts);
    }

    private IInventory read(Object save) throws Exception {
        var inventory = (IInventory) bagType.getConstructor(String.class, String.class)
            .newInstance("", "");
        bagType.getMethod("readFromNBT", saveType)
            .invoke(inventory, save);
        return inventory;
    }
}
