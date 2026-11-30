// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.hologram;

import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.UUID;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.InventoryBasic;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.dedicated.DedicatedPlayerList;
import net.minecraft.server.dedicated.DedicatedServer;

import com.gtnewhorizon.structurelib.SortedRegistry;
import com.gtnewhorizon.structurelib.util.InventoryUtility;
import com.miaokatze.gtmb.testutil.MinecraftTestBootstrap;
import com.miaokatze.gtmb.testutil.SimpleAssert;

/** Actual 2.6.18 Backpack classes and save cache, isolated actor/world; not an FML/game acceptance claim. */
public final class HologramBackpackMaterialRegression {

    private static final String ROOT = "de.eydamos.backpack.";

    public static void main(String[] args) {
        int status = 0;
        try {
            if (MinecraftTestBootstrap.enter(HologramBackpackMaterialRegression.class, args)) {
                HologramNativeSavedWorldRegression.withConnectedWorld(0, world -> check(world));
                System.out.println(
                    "PASS real Backpack 2.6.18 save, large inventory, source aliases, debit, refund and no-op provider contracts");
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
            backpackWriteAhead(player, stock, bag, root);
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

    private static void backpackWriteAhead(EntityPlayerMP player, HologramMaterials.Context stock, ItemStack bag,
        Path root) throws Exception {
        Path previousRoot = HologramConstructionJournal.STORAGE_ROOT.get();
        HologramConstructionJournal.STORAGE_ROOT.set(Files.createDirectory(root.resolve("backpack-journal")));
        try {
            var initial = HologramConstructionJournal.publications;
            var journal = HologramConstructionJournal.beginAction(player, 1, 64, 1, Blocks.air, 0, null, 0);
            var payment = stock.begin();
            payment.scopedJournal(journal);
            SimpleAssert.that(!payment.takeOne(new ItemStack(Items.apple), false), "backpack lacks the requested item");
            SimpleAssert.eq(initial, HologramConstructionJournal.publications, "an empty bag debit never goes durable");
            SimpleAssert.that(payment.rollbackAction(), "the empty bag debit leaves no unresolved external operation");

            ItemStack stone = new ItemStack(Blocks.stone);
            long balance = stock.countLong(stone, Long.MAX_VALUE);
            int[] nativeSaveAttempts = { 0 };
            try {
                ((HologramBackpackMaterials) HologramBackpackMaterials.adapter()).takeFromStack(
                    candidate -> candidate.isItemEqual(stone) && ItemStack.areItemStackTagsEqual(stone, candidate),
                    false,
                    1,
                    (candidate, amount) -> {
                        throw new AssertionError("a denied write must not publish a real debit");
                    },
                    bag,
                    player,
                    () -> {
                        nativeSaveAttempts[0]++;
                        SimpleAssert.eq(balance, stock.countLong(stone, Long.MAX_VALUE), "bag save has not run yet");
                        throw new IllegalStateException("fixture write-ahead failure");
                    });
                throw new AssertionError("a denied write-ahead fence allowed the native bag save");
            } catch (IllegalStateException failure) {
                SimpleAssert.eq("fixture write-ahead failure", failure.getMessage(), "exact write-ahead failure");
            }
            SimpleAssert.eq(1, nativeSaveAttempts[0], "one pre-save callback for a real matching item");
            SimpleAssert
                .eq(balance, stock.countLong(stone, Long.MAX_VALUE), "failed publication changes no bag contents");

            journal = HologramConstructionJournal.beginAction(player, 1, 64, 1, Blocks.air, 0, null, 0);
            payment = stock.begin();
            payment.scopedJournal(journal);
            SimpleAssert.that(payment.takeOne(stone, false), "the matching item is actually debited");
            SimpleAssert
                .eq(initial + 1, HologramConstructionJournal.publications, "real bag debit has a write-ahead record");
            SimpleAssert
                .eq(balance - 1, stock.countLong(stone, Long.MAX_VALUE), "real bag debit updates the native balance");
            payment.commit();
        } finally {
            HologramConstructionJournal.STORAGE_ROOT.set(previousRoot);
        }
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
