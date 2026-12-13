// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.hologram;

import static com.miaokatze.gtmb.hologram.TestSupport.require;

import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.UUID;

import net.minecraft.entity.Entity;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import com.miaokatze.gtmb.testutil.MinecraftTestBootstrap;

/** Orderly interruption after an owned settlement checkpoint. Not a crash-atomic world save. */
public final class HologramPrepaidRestartRegression {

    private enum Stop {
        BEFORE,
        DEBIT,
        ROLLBACK,
        WRITE,
        FINAL,
        DELIVERED,
        UNCERTAIN
    }

    private static final int STOCK = 5;

    public static void main(String[] args) throws Exception {
        if (!MinecraftTestBootstrap.enter(HologramPrepaidRestartRegression.class, args)) return;
        String stage = args[0];
        var pointer = Paths.get("fixture-id");
        boolean write = stage.equals("Write");
        UUID fixture = write ? UUID.randomUUID()
            : UUID.fromString(new String(Files.readAllBytes(pointer), StandardCharsets.UTF_8));
        if (write) Files.write(
            pointer,
            fixture.toString()
                .getBytes(StandardCharsets.UTF_8));
        Path root = Paths.get(fixture.toString())
            .toAbsolutePath();
        if (write) Files.createDirectory(root);
        HologramNativeSavedWorldRegression.withOfflineRegistries(() -> {
            try {
                Field field = TestSupport.field(sun.misc.Unsafe.class, "theUnsafe");
                var unsafe = (sun.misc.Unsafe) field.get(null);
                for (var stop : Stop.values()) run(stage, unsafe, root, stop);
            } catch (Exception e) {
                throw new AssertionError(e);
            }
        });
        System.out.println(
            "GTMB_RESTART PASS stage=" + stage
                + " cases="
                + Stop.values().length
                + " fixture="
                + fixture
                + " pid="
                + java.lang.management.ManagementFactory.getRuntimeMXBean()
                    .getName());
        System.exit(0);
    }

    private static void run(String stage, sun.misc.Unsafe unsafe, Path root, Stop stop) throws Exception {
        boolean write = stage.equals("Write");
        var file = root.resolve(stop + ".nbt");
        int built = stop == Stop.FINAL ? STOCK : stop == Stop.WRITE || stop == Stop.DELIVERED ? 1 : 0;
        int unverified = stop == Stop.UNCERTAIN ? 1 : 0;
        var previous = HologramConstructionJournal.STORAGE_ROOT.get();
        HologramConstructionJournal.STORAGE_ROOT.set(root);
        try (var f = new HologramNativeSavedWorldRegression.Fixture(unsafe, STOCK)) {
            var player = f.player;
            var inventory = player.inventory;
            var stone = new ItemStack(Blocks.stone);
            TestSupport.field(Entity.class, "entityUniqueID")
                .set(player, new UUID(17, stop.ordinal() + 1));
            var state = new NBTTagCompound();
            f.login();
            if (write) {
                f.world.arm();
                if (stop != Stop.BEFORE) {
                    var demand = new HologramPrepaidMaterials.Demand();
                    demand.add(stone, STOCK, false);
                    var stock = new HologramMaterials.Context(
                        player,
                        HologramMaterials.read(player.getHeldItem()),
                        inventory.currentItem);
                    var order = new HologramPrepaidMaterials(
                        player,
                        new UUID(29, stop.ordinal() + 1),
                        () -> true,
                        stock,
                        demand);
                    require(
                        order.advance(Long.MAX_VALUE, demand, true) && f.stock() == 0 && order.reserved() == STOCK,
                        "exact debit " + stop);
                    for (int i = 0; i < built + unverified + (stop == Stop.ROLLBACK ? 1 : 0); i++) {
                        var cell = order.cell(Collections.emptyMap(), Collections.emptyMap(), i, 64, 1);
                        require(cell.take(stone, false, false), "funded cell");
                        if (stop == Stop.UNCERTAIN) cell.freeze();
                        else if (stop == Stop.ROLLBACK) cell.rollback();
                        else {
                            require(f.world.setBlock(i, 64, 1, Blocks.stone, 0, 3), "write accepted");
                            cell.commit();
                        }
                    }
                    order.settle(inventory.currentItem, stop == Stop.DELIVERED);
                }
                for (int i = 0; i < STOCK; i++)
                    if (f.world.getBlock(i, 64, 1) == Blocks.stone) state.setBoolean("cell" + i, true);
            } else {
                try (var stream = Files.newInputStream(file)) {
                    state = CompressedStreamTools.readCompressed(stream);
                }
                inventory.readFromNBT(state.getTagList("slots", 10));
                for (int i = 0; i < STOCK; i++)
                    if (state.getBoolean("cell" + i)) f.world.seed(i, 64, 1, Blocks.stone, 0);
                f.world.arm();
                var old = HologramPrepaidJournal.load(player);
                long revision = old == null ? 0
                    : old.receipt()
                        .getLong("revision");
                HologramPrepaidMaterials.resume(player);
                HologramPrepaidMaterials.resume(player);
                if (stage.equals("Replay") && old != null) require(
                    revision == HologramPrepaidJournal.load(player)
                        .receipt()
                        .getLong("revision"),
                    "second restart wrote receipt " + stop);
            }
            int actual = 0;
            for (int i = 0; i < STOCK; i++) if (f.world.getBlock(i, 64, 1) == Blocks.stone) actual++;
            int held = 0;
            for (var stack : inventory.mainInventory)
                if (stack != null && stack.isItemEqual(stone)) held += stack.stackSize;
            var receipt = HologramPrepaidJournal.load(player);
            long queued = 0, unknown = 0;
            if (receipt != null) {
                var tag = receipt.receipt();
                require(tag.getLong("spent") == built, "durable spent " + stop);
                var rows = tag.getTagList("balance", 10);
                for (int i = 0; i < rows.tagCount(); i++) {
                    var row = rows.getCompoundTagAt(i);
                    require(stone.isItemEqual(ItemStack.loadItemStackFromNBT(row.getCompoundTag("stack"))), "identity");
                    queued += row.getLong("amount");
                }
                unknown = tag.getCompoundTag("cellPending")
                    .getLong("amount");
            }
            System.out.println(
                "GTMB_RESTART " + stage
                    + " "
                    + stop
                    + " inventory="
                    + held
                    + " written="
                    + actual
                    + " queued="
                    + queued
                    + " unknown="
                    + unknown);
            require(
                actual == built && unknown == unverified && held + actual + queued + unknown == STOCK,
                "conservation " + stop);
            require(write || queued == 0, "committed refund " + stop);
            require(HologramPrepaidJournal.pending(player) == (queued + unknown > 0), "admission fence " + stop);
            state.setTag("slots", inventory.writeToNBT(new NBTTagList()));
            try (var stream = Files.newOutputStream(file)) {
                CompressedStreamTools.writeCompressed(state, stream);
            }
        } finally {
            HologramConstructionJournal.STORAGE_ROOT.set(previous);
        }
    }
}
