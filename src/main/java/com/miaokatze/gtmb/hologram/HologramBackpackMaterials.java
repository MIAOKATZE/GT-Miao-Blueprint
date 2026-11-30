// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.hologram;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.function.Predicate;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.IInventory;
import net.minecraft.item.ItemStack;
import net.minecraftforge.common.util.ForgeDirection;

import com.gtnewhorizon.gtnhlib.item.FastImmutableItemStack;
import com.gtnewhorizon.gtnhlib.item.InventoryItemSink;
import com.gtnewhorizon.structurelib.util.InventoryIterable;
import com.gtnewhorizon.structurelib.util.InventoryUtility;
import com.gtnewhorizon.structurelib.util.InventoryUtility.ItemStackExtractor;

/** Optional Backpack inventory access. Its disk save is shared by UUID, not embedded in the carried item. */
final class HologramBackpackMaterials implements ItemStackExtractor {

    private static final String ROOT = "de.eydamos.backpack.";
    private static final HologramBackpackMaterials INSTANCE = load();
    private final Class<?> item, container;
    private final Constructor<?> backpackSave;
    private final Constructor<? extends IInventory> backpackInventory;
    private final Method ender, read, write, save, manual, opened, containerSave, uuid;
    private final Field personalOnly, forbiddenDimensions;

    private HologramBackpackMaterials() throws ReflectiveOperationException {
        item = Class.forName(ROOT + "item.ItemBackpackBase");
        Class<?> saveType = Class.forName(ROOT + "saves.BackpackSave");
        Class<? extends IInventory> inventory = Class.forName(ROOT + "inventory.InventoryBackpack")
            .asSubclass(IInventory.class);
        backpackSave = saveType.getConstructor(String.class);
        backpackInventory = inventory.getConstructor(String.class, String.class);
        container = Class.forName(ROOT + "inventory.container.ContainerAdvanced");
        Class<?> config = Class.forName(ROOT + "misc.ConfigurationBackpack");
        personalOnly = config.getField("OPEN_ONLY_PERSONAL_BACKPACK");
        forbiddenDimensions = config.getField("FORBIDDEN_DIMENSIONS");
        ender = Class.forName(ROOT + "util.BackpackUtil")
            .getMethod("isEnderBackpack", ItemStack.class);
        read = inventory.getMethod("readFromNBT", saveType);
        write = inventory.getMethod("writeToNBT", saveType);
        save = saveType.getMethod("save");
        manual = saveType.getMethod("setManualSaving");
        opened = Class.forName(ROOT + "helper.GuiHelper")
            .getMethod("isOpenedByOtherPlayer", String.class, net.minecraft.entity.player.EntityPlayer.class);
        containerSave = container.getMethod("getBackpackSave");
        uuid = saveType.getMethod("getUUID");
    }

    private static HologramBackpackMaterials load() {
        try {
            return new HologramBackpackMaterials();
        } catch (ClassNotFoundException absent) {
            return null;
        } catch (ReflectiveOperationException | LinkageError | ClassCastException incompatible) {
            com.miaokatze.gtmb.main.GTMiaoBlueprint.LOG.warn("Backpack material integration unavailable", incompatible);
            return null;
        }
    }

    static ItemStackExtractor adapter() {
        return INSTANCE;
    }

    static String identity(ItemStack source) {
        return INSTANCE != null && source != null
            && INSTANCE.item.isInstance(source.getItem())
            && source.hasTagCompound()
                ? source.getTagCompound()
                    .getString("backpack-UID")
                : "";
    }

    @Override
    public boolean isAPIImplemented(APIType api) {
        return api == APIType.MAIN || api == APIType.IS_VALID_SOURCE;
    }

    @Override
    public boolean isValidSource(ItemStack source, EntityPlayerMP player) {
        return isValidSource(source, player, identity(source));
    }

    private boolean isValidSource(ItemStack source, EntityPlayerMP player, String id) {
        if (player == null || id.isEmpty()) return false;
        try {
            if ((boolean) ender.invoke(null, source) || personalOnly.getBoolean(null)) return false;
            String currentDimension = Integer.toString(player.dimension);
            for (String dimension : (String[]) forbiddenDimensions.get(null))
                if (dimension.equals(currentDimension)) return false;
            if ((boolean) opened.invoke(null, id, player)) return false;
            if (container.isInstance(player.openContainer)) {
                Object current = containerSave.invoke(player.openContainer);
                if (current != null && id.equals(uuid.invoke(current))) return false;
            }
            return true;
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Cannot validate Backpack material source", failure);
        }
    }

    @Override
    public int takeFromStack(Predicate<ItemStack> predicate, boolean simulate, int count,
        InventoryUtility.ItemStackCounter counter, ItemStack source, ItemStack filter, EntityPlayerMP player) {
        return takeFromStack(predicate, simulate, count, counter, source, player, null);
    }

    int takeFromStack(Predicate<ItemStack> predicate, boolean simulate, int count,
        InventoryUtility.ItemStackCounter counter, ItemStack source, EntityPlayerMP player, Runnable beforeSave) {
        if (count <= 0) return 0;
        String id = identity(source);
        if (!isValidSource(source, player, id)) return 0;
        try {
            // Reload before every operation: another actor may have modified an alias since the previous tick.
            Object data = backpackSave.newInstance(id);
            IInventory inventory = backpackInventory.newInstance("", "");
            read.invoke(inventory, data);
            java.util.Map<ItemStack, Integer> extracted = InventoryUtility
                .takeFromInventory(new InventoryIterable<>(inventory), predicate, simulate, count, false);
            if (!simulate && !extracted.isEmpty()) {
                // The detached inventory can prove an empty debit without publishing an external mutation.
                if (beforeSave != null) beforeSave.run();
                flush(inventory, data);
            }
            int taken = 0;
            for (java.util.Map.Entry<ItemStack, Integer> entry : extracted.entrySet()) {
                counter.add(entry.getKey(), entry.getValue());
                taken += entry.getValue();
            }
            return taken;
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Cannot access Backpack material save", failure);
        }
    }

    private void flush(IInventory inventory, Object data) throws ReflectiveOperationException {
        manual.invoke(data);
        inventory.markDirty();
        write.invoke(inventory, data);
        save.invoke(data);
    }

    /** The native sink handles slot validity, exact NBT merging and stack limits on a detached bag inventory. */
    static int insert(ItemStack source, EntityPlayerMP player, ItemStack offered) {
        String id = identity(source);
        if (INSTANCE == null || !INSTANCE.isValidSource(source, player, id))
            throw new IllegalStateException("Selected Backpack recovery destination is unavailable");
        try {
            Object data = INSTANCE.backpackSave.newInstance(id);
            IInventory inventory = INSTANCE.backpackInventory.newInstance("", "");
            INSTANCE.read.invoke(inventory, data);
            int remaining = new InventoryItemSink(inventory, ForgeDirection.UNKNOWN)
                .store(new FastImmutableItemStack(offered.copy()));
            if (remaining < 0 || remaining > offered.stackSize)
                throw new IllegalStateException("Native Backpack returned invalid insertion remainder");
            if (remaining < offered.stackSize) INSTANCE.flush(inventory, data);
            return remaining;
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Cannot save Backpack recovery destination", failure);
        }
    }

}
