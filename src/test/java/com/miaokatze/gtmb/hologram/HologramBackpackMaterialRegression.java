// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.
package com.miaokatze.gtmb.hologram;

import java.io.File;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.IInventory;
import net.minecraft.inventory.InventoryBasic;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.dedicated.DedicatedPlayerList;
import net.minecraft.server.dedicated.DedicatedServer;
import net.minecraft.tileentity.TileEntityChest;
import net.minecraft.world.storage.ThreadedFileIOBase;

import com.gtnewhorizon.structurelib.SortedRegistry;
import com.gtnewhorizon.structurelib.alignment.constructable.IMultiblockInfoContainer;
import com.gtnewhorizon.structurelib.util.InventoryUtility;
import com.miaokatze.gtmb.testutil.MinecraftTestBootstrap;
import com.miaokatze.gtmb.testutil.SimpleAssert;

/** Actual 2.6.18 Backpack classes and native file IO in an isolated actor/world fixture. */
public final class HologramBackpackMaterialRegression {

    private static final String ROOT = "de.eydamos.backpack.";

    public static void main(String[] args) {
        int status = 0;
        try {
            if (MinecraftTestBootstrap.enter(HologramBackpackMaterialRegression.class, args)) {
                HologramNativeSavedWorldRegression.withConnectedWorld(0, world -> check(world));
                System.out.println(
                    "PASS real Backpack 2.6.18 cache and disk readback, large inventory, source aliases, debit and refund");
            }
        } catch (Throwable failure) {
            failure.printStackTrace();
            status = 1;
        }
        System.exit(status);
    }

    private static void check(HologramNativeSavedWorldRegression.ConnectedWorld world) throws Exception {
        var unsafe = (sun.misc.Unsafe) field(sun.misc.Unsafe.class, "theUnsafe").get(null);
        var global = field(MinecraftServer.class, "mcServer");
        var previous = global.get(null);
        var server = unsafe.allocateInstance(DedicatedServer.class);
        var manager = unsafe.allocateInstance(DedicatedPlayerList.class);
        field(MinecraftServer.class, "serverConfigManager").set(server, manager);
        field(net.minecraft.server.management.ServerConfigurationManager.class, "playerEntityList")
            .set(manager, new java.util.ArrayList<>(java.util.Collections.singletonList(world.nativeActor())));
        var root = Files.createTempDirectory("gtmb-backpack-material-");
        String previousName = Thread.currentThread()
            .getName();
        global.set(null, server);
        Thread.currentThread()
            .setName("Server thread");
        Class<?> mod = Class.forName(ROOT + "Backpack");
        var saveField = mod.getField("saveFileHandler");
        Object oldSave = saveField.get(null);
        var handler = Class.forName(ROOT + "handler.SaveFileHandler")
            .getConstructor()
            .newInstance();
        field(handler.getClass(), "backpackDir").set(handler, root.toFile());
        saveField.set(null, handler);
        var config = Class.forName(ROOT + "misc.ConfigurationBackpack");
        Object oldDimensions = config.getField("FORBIDDEN_DIMENSIONS")
            .get(null);
        boolean oldPersonal = config.getField("OPEN_ONLY_PERSONAL_BACKPACK")
            .getBoolean(null);
        config.getField("FORBIDDEN_DIMENSIONS")
            .set(null, new String[0]);
        config.getField("OPEN_ONLY_PERSONAL_BACKPACK")
            .setBoolean(null, false);
        try {
            var item = (Item) Class.forName(ROOT + "item.ItemBackpackBase")
                .getConstructor()
                .newInstance();
            Item.itemRegistry.addObject(31990, "gtmb_backpack_api_fixture", item);
            var save = Class.forName(ROOT + "saves.BackpackSave");
            String id = UUID.randomUUID()
                .toString();
            NBTTagCompound data = new NBTTagCompound();
            data.setString("backpack-UID", id);
            data.setInteger("size", 133);
            data.setByte("type", (byte) 1);
            NBTTagCompound inventories = new NBTTagCompound();
            NBTTagList slots = new NBTTagList();
            var row = new ItemStack(Blocks.stone, 7).writeToNBT(new NBTTagCompound());
            row.setByte("slot", (byte) 132);
            slots.appendTag(row);
            var controller = new ItemStack(Blocks.chest, 2).writeToNBT(new NBTTagCompound());
            controller.setByte("slot", (byte) 131);
            slots.appendTag(controller);
            inventories.setTag("backpack", slots);
            data.setTag("backpackInventories", inventories);
            save.getMethod("save")
                .invoke(
                    save.getConstructor(NBTTagCompound.class)
                        .newInstance(data));
            var bag = new ItemStack(item, 1, 200);
            bag.setTagCompound(new NBTTagCompound());
            bag.getTagCompound()
                .setString("backpack-UID", id);
            var player = world.nativeActor();
            player.inventory.mainInventory[1] = null;
            player.inventory.mainInventory[2] = bag;
            player.inventory.mainInventory[3] = bag.copy();
            var settings = new HologramMaterials.Settings();
            settings.main = settings.me = false;
            var stock = new HologramMaterials.Context(player, settings, 0);
            var stone = new ItemStack(Blocks.stone);
            SimpleAssert.that(
                HologramBackpackMaterials.adapter() != null && stock.countLong(stone, Long.MAX_VALUE) == 7,
                "large backpack last slot is read through real save API and UUID aliases are counted once");
            checkControllerCatalog(player);
            SimpleAssert.that(
                stock.takeOne(stone, false) && stock.countLong(stone, Long.MAX_VALUE) == 6,
                "partial stack debit is persisted even when the native inventory did not mark a split dirty");
            var payment = stock.begin();
            SimpleAssert
                .that(payment.takeOne(stone, false), "construction transaction debits the actual backpack source");
            payment.rollbackExternal();
            stock.flushRecovery();
            int refunded = 0;
            for (ItemStack carried : player.inventory.mainInventory)
                if (carried != null && carried.isItemEqual(stone)) refunded += carried.stackSize;
            SimpleAssert.that(
                stock.countLong(stone, Long.MAX_VALUE) == 5 && refunded == 1,
                "rollback keeps the real saved deduction and refunds exactly one actual item through existing recovery");
            batchStock(handler, root, id, bag, player, stock);
            settings.recoveryDestination = 2;
            stock.recoverWorld(java.util.Collections.singletonList(new ItemStack(Blocks.stone, 4)));
            stock.flushRecovery();
            SimpleAssert.that(
                stock.countLong(stone, Long.MAX_VALUE) == 9,
                "explicit backpack recovery inserts and saves through the native sink instead of the player inventory");
            ItemStack tagged = new ItemStack(Blocks.stone, 3);
            tagged.setTagCompound(new NBTTagCompound());
            tagged.getTagCompound()
                .setString("fixture", "exact native merge");
            stock.recoverWorld(java.util.Collections.singletonList(tagged));
            stock.flushRecovery();
            SimpleAssert.that(
                stock.countLong(tagged, Long.MAX_VALUE) == 3 && stock.countLong(stone, Long.MAX_VALUE) == 9,
                "native backpack insertion preserves exact component NBT and does not merge with the plain variant");
            int remainder = HologramBackpackMaterials.insert(bag, player, new ItemStack(Blocks.stone, 10000));
            SimpleAssert.that(
                remainder > 0 && remainder < 10000 && stock.countLong(stone, Long.MAX_VALUE) == 10009 - remainder,
                "native capacity returns only the actual unaccepted remainder and persists every accepted item");
            Container previousContainer = player.openContainer;
            var open = (Container) Class.forName(ROOT + "inventory.container.ContainerAdvanced")
                .getConstructor()
                .newInstance();
            field(open.getClass(), "backpackSave").set(
                open,
                save.getConstructor(String.class)
                    .newInstance(id));
            player.openContainer = open;
            try {
                SimpleAssert.that(
                    stock.countLong(stone, Long.MAX_VALUE) == 0,
                    "an open copy cannot race its own saved backpack");
            } finally {
                player.openContainer = previousContainer;
            }
            providerShortCircuit(player, root);
        } finally {
            config.getField("FORBIDDEN_DIMENSIONS")
                .set(null, oldDimensions);
            config.getField("OPEN_ONLY_PERSONAL_BACKPACK")
                .setBoolean(null, oldPersonal);
            saveField.set(null, oldSave);
            global.set(null, previous);
            Thread.currentThread()
                .setName(previousName);
            try (var files = Files.walk(root)) {
                for (var file : files.sorted(java.util.Comparator.reverseOrder())
                    .collect(java.util.stream.Collectors.toList())) Files.delete(file);
            }
        }
    }

    private static void checkControllerCatalog(EntityPlayerMP player) {
        String type = TileEntityChest.class.getCanonicalName();
        var previous = IMultiblockInfoContainer.MULTIBLOCK_MAP.get(type);
        var sample = new ItemStack(Blocks.chest);
        var carried = player.inventory.mainInventory[1];
        try {
            IMultiblockInfoContainer
                .registerTileClass(TileEntityChest.class, new HologramLocalBlueprintStructureRegression.Source(false));
            player.inventory.mainInventory[1] = sample;
            var settings = new HologramMaterials.Settings();
            settings.main = settings.me = false;
            var stock = new HologramMaterials.Context(player, settings);
            var cursor = stock.new ControllerCatalog();
            var rows = new ArrayList<ItemStack>();
            boolean complete = false;
            for (int step = 0; step < 128 && !complete; step++) complete = cursor.advance(rows::add);
            SimpleAssert.that(
                complete && rows.size() == 1
                    && rows.get(0)
                        .isItemEqual(sample)
                    && stock.countLong(sample, Long.MAX_VALUE) == 2,
                "the directory finds a late backpack slot; a UUID alias and disabled main inventory do not multiply stock");
            settings.main = true;
            var combined = new HologramMaterials.Context(player, settings);
            SimpleAssert.eq(3L, combined.countLong(sample, Long.MAX_VALUE), "main and backpack sources aggregate");
            var details = new NBTTagCompound();
            SimpleAssert.that(
                combined.stockCount(sample, details) == 3 && details.getLong("main") == 1
                    && details.getLong("containers") == 2
                    && !details.hasKey("ae"),
                "same real backpack UUID contributes once, separately from the carried unit");
            settings.containers = false;
            var mainOnly = new HologramMaterials.Context(player, settings);
            SimpleAssert
                .eq(1L, mainOnly.countLong(sample, Long.MAX_VALUE), "disabled backpack contents are unavailable");
        } finally {
            player.inventory.mainInventory[1] = carried;
            if (previous == null) IMultiblockInfoContainer.MULTIBLOCK_MAP.remove(type);
            else IMultiblockInfoContainer.MULTIBLOCK_MAP.put(type, previous);
        }
    }

    private static void batchStock(Object saveHandler, Path root, String id, ItemStack bag, EntityPlayerMP player,
        HologramMaterials.Context stock) throws Exception {
        ItemStack taggedStone = new ItemStack(Blocks.stone, 3);
        taggedStone.setTagCompound(new NBTTagCompound());
        taggedStone.getTagCompound()
            .setString("fixture", "batch stone");
        ItemStack taggedDirt = new ItemStack(Blocks.dirt, 2);
        taggedDirt.setTagCompound(new NBTTagCompound());
        taggedDirt.getTagCompound()
            .setString("fixture", "batch dirt");
        taggedDirt.getTagCompound()
            .setBoolean("*", true);
        var saveVersion = field(saveHandler.getClass(), "nextVersion");
        long beforeInsert = saveVersion.getLong(saveHandler);
        List<Integer> remainder = HologramBackpackMaterials
            .insertBatch(bag, player, Arrays.asList(taggedStone, taggedDirt), staged -> {
                SimpleAssert.that(staged.equals(Arrays.asList(0, 0)), "batch insert reports each staged remainder");
                SimpleAssert.that(
                    stock.countLong(taggedStone, Long.MAX_VALUE) == 0
                        && stock.countLong(taggedDirt, Long.MAX_VALUE) == 0,
                    "batch insert callback precedes the native write");
            });
        SimpleAssert.that(
            remainder.equals(Arrays.asList(0, 0)) && saveVersion.getLong(saveHandler) == beforeInsert + 1,
            "multiple returned stacks update the native save once");
        IInventory afterReturn = savedBag(saveHandler, root, id);
        SimpleAssert.that(
            exactCount(afterReturn, taggedStone) == 3 && exactCount(afterReturn, taggedDirt) == 2
                && exactCount(afterReturn, new ItemStack(Blocks.stone)) == 5,
            "native save and fresh UID load retain exact batched return counts and NBT");

        long beforeTake = saveVersion.getLong(saveHandler);
        var batch = HologramBackpackMaterials.takeBatch(
            bag,
            player,
            Arrays.asList(
                new HologramPrepaidMaterials.Request(taggedStone, 1, false),
                new HologramPrepaidMaterials.Request(new ItemStack(Blocks.dirt), 4, true),
                new HologramPrepaidMaterials.Request(taggedStone, 3, false)),
            staged -> {
                SimpleAssert.that(staged.size() == 2, "batch take records only the two actual exact variants");
                SimpleAssert.that(
                    stock.countLong(taggedStone, Long.MAX_VALUE) == 3,
                    "batch take callback precedes the native write");
            });
        SimpleAssert.that(
            batch.takenByRequest()
                .equals(Arrays.asList(1, 2, 2))
                && batch.items()
                    .entrySet()
                    .stream()
                    .anyMatch(entry -> HologramValues.same(entry.getKey(), taggedDirt) && entry.getValue() == 2),
            "batched requests share one detached inventory and fuzzy matches retain actual NBT");
        SimpleAssert.that(
            saveVersion.getLong(saveHandler) == beforeTake + 1 && stock.countLong(taggedStone, Long.MAX_VALUE) == 0
                && stock.countLong(taggedDirt, Long.MAX_VALUE) == 0
                && stock.countLong(new ItemStack(Blocks.stone), Long.MAX_VALUE) == 5,
            "batched debit writes once and leaves nonmatching plain materials");
        IInventory afterDebit = savedBag(saveHandler, root, id);
        SimpleAssert.that(
            exactCount(afterDebit, taggedStone) == 0 && exactCount(afterDebit, taggedDirt) == 0
                && exactCount(afterDebit, new ItemStack(Blocks.stone)) == 5,
            "fresh native UID reload after the next save observes the batched debit");
    }

    private static IInventory savedBag(Object saveHandler, Path root, String id) throws Exception {
        // Backpack's WorldEvent.Save handler uses this queue. Read through an empty native cache after it drains.
        Class<?> handlerType = saveHandler.getClass();
        handlerType.getMethod("queueDirtyFiles")
            .invoke(saveHandler);
        ThreadedFileIOBase.threadedIOInstance.waitForFinish();
        SimpleAssert
            .that(Files.isRegularFile(root.resolve(id + ".dat")), "native Backpack writes the primary UID file");
        NBTTagCompound data = (NBTTagCompound) handlerType.getMethod("load", File.class, String.class)
            .invoke(
                handlerType.getConstructor()
                    .newInstance(),
                root.toFile(),
                id);
        Class<?> saveType = Class.forName(ROOT + "saves.BackpackSave");
        Object save = saveType.getConstructor(NBTTagCompound.class)
            .newInstance(data);
        Class<?> inventoryType = Class.forName(ROOT + "inventory.InventoryBackpack");
        IInventory inventory = (IInventory) inventoryType.getConstructor(String.class, String.class)
            .newInstance("", "");
        inventoryType.getMethod("readFromNBT", saveType)
            .invoke(inventory, save);
        return inventory;
    }

    private static int exactCount(IInventory inventory, ItemStack expected) {
        int count = 0;
        for (int slot = 0; slot < inventory.getSizeInventory(); slot++) {
            ItemStack item = inventory.getStackInSlot(slot);
            if (HologramValues.same(item, expected)) count += item.stackSize;
        }
        return count;
    }

    private static void providerShortCircuit(EntityPlayerMP player, Path root) throws Exception {
        var first = new InventoryBasic("first", false, 1);
        var second = new InventoryBasic("second", false, 1);
        int[] discoveries = { 0 };
        String provider = "gtmb-short-circuit-" + player.getUniqueID();
        InventoryUtility.registerInventoryProvider(provider + "-first", InventoryUtility.newInventoryProvider(p -> {
            if (p != player) return null;
            discoveries[0]++;
            return first;
        }));
        InventoryUtility.registerInventoryProvider(provider + "-second", InventoryUtility.newInventoryProvider(p -> {
            if (p != player) return null;
            discoveries[0]++;
            return second;
        }));
        var registry = SortedRegistry.getRegistry("inventoryProviders");
        registry.registerOrdering(
            player,
            Arrays.asList("5000-main-inventory", provider + "-first", provider + "-second"),
            Collections.singletonList("7000-ender-inventory"));
        ItemStack[] slots = player.inventory.mainInventory;
        ItemStack previousMain = slots[1], previousBag = slots[2], previousAlias = slots[3];
        Path previousRoot = HologramConstructionJournal.STORAGE_ROOT.get();
        HologramConstructionJournal.STORAGE_ROOT.set(Files.createDirectory(root.resolve("journal")));
        try {
            slots[2] = slots[3] = null;
            slots[1] = new ItemStack(Items.apple, 5);
            var apple = new ItemStack(Items.apple);
            var settings = new HologramMaterials.Settings();
            settings.me = false;
            var stock = new HologramMaterials.Context(player, settings, 0);
            SimpleAssert.that(stock.takeOne(apple, true), "single-item simulation finds main stock");
            SimpleAssert.eq(0, discoveries[0], "a satisfied small simulation does not discover equipped inventories");

            slots[1].stackSize = Integer.MAX_VALUE;
            SimpleAssert.eq(
                (long) Integer.MAX_VALUE,
                stock.countLong(apple, Integer.MAX_VALUE + 1L),
                "a large native simulation respects the combined int limit");
            SimpleAssert.eq(0, discoveries[0], "an exhausted native int budget skips later native providers");

            slots[1].stackSize = 5;
            first.setInventorySlotContents(0, new ItemStack(Items.apple, 7));
            SimpleAssert.eq(7, stock.count(apple, 7), "a remaining deficit reaches the equipped provider");
            SimpleAssert.eq(7, first.getStackInSlot(0).stackSize, "provider simulation preserves the live stock");

            settings.main = false;
            first.setInventorySlotContents(0, null);
            long publications = HologramConstructionJournal.publications;
            var journal = HologramConstructionJournal.beginAction(player, 1, 64, 1, Blocks.air, 0, null, 0);
            var payment = stock.begin();
            payment.scopedJournal(journal);
            SimpleAssert.that(!payment.takeOne(apple, false), "an empty equipped inventory cannot supply a material");
            SimpleAssert
                .eq(publications, HologramConstructionJournal.publications, "empty providers publish no journal");
            SimpleAssert.that(payment.rollbackAction(), "an empty withdrawal closes without recovery evidence");

            first.setInventorySlotContents(0, new ItemStack(Items.apple, 1));
            second.setInventorySlotContents(0, new ItemStack(Items.apple, 7));
            journal = HologramConstructionJournal.beginAction(player, 1, 64, 1, Blocks.air, 0, null, 0);
            payment = stock.begin();
            payment.scopedJournal(journal);
            SimpleAssert.that(payment.takeOne(apple, false), "the first equipped provider pays the exact amount");
            SimpleAssert.eq(
                publications + 1,
                HologramConstructionJournal.publications,
                "only the provider that could actually withdraw needs a write-ahead publication");
            SimpleAssert.eq(null, first.getStackInSlot(0), "the first provider lost exactly one item");
            SimpleAssert.eq(7, second.getStackInSlot(0).stackSize, "later providers stay untouched after full payment");
            payment.commit();
        } finally {
            HologramConstructionJournal.STORAGE_ROOT.set(previousRoot);
            slots[1] = previousMain;
            slots[2] = previousBag;
            slots[3] = previousAlias;
        }
    }

    private static Field field(Class<?> type, String name) throws Exception {
        while (type != null) {
            try {
                var field = type.getDeclaredField(name);
                field.setAccessible(true);
                return field;
            } catch (NoSuchFieldException missing) {
                type = type.getSuperclass();
            }
        }
        throw new NoSuchFieldException(name);
    }
}
