// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.hologram;

import static com.miaokatze.gtmb.hologram.TestSupport.require;

import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.UUID;

import net.minecraft.command.CommandException;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.dedicated.DedicatedPlayerList;
import net.minecraft.server.dedicated.DedicatedServer;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.world.BlockEvent;

import com.miaokatze.gtmb.testutil.MinecraftTestBootstrap;

import cpw.mods.fml.common.eventhandler.Event;
import cpw.mods.fml.common.eventhandler.EventBus;

/** Orderly interruption after an owned settlement checkpoint. Not a crash-atomic world save. */
public final class HologramPrepaidRestartRegression {

    private enum Stop {
        BEFORE,
        DEBIT,
        ROLLBACK,
        WRITE,
        FINAL,
        DELIVERED,
        UNCERTAIN,
        ADJUDICATE,
        ADJUDICATE_AFTER_RETURN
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
        boolean changed = stop == Stop.ADJUDICATE || stop == Stop.ADJUDICATE_AFTER_RETURN;
        int committed = stop == Stop.FINAL ? STOCK : stop == Stop.WRITE || stop == Stop.DELIVERED || changed ? 1 : 0;
        int spent = committed + (changed && !write ? 1 : 0);
        int unverified = stop == Stop.UNCERTAIN || changed && write ? 1 : 0;
        var previous = HologramConstructionJournal.STORAGE_ROOT.get();
        HologramConstructionJournal.STORAGE_ROOT.set(root);
        try (var f = new HologramNativeSavedWorldRegression.Fixture(unsafe, STOCK)) {
            var player = f.player;
            var inventory = player.inventory;
            var stone = new ItemStack(Blocks.stone);
            // Unsafe skips Entity's id allocator. Distinct actors must not share the journal's loaded-player set.
            player.setEntityId(stop.ordinal() + 1);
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
                    for (int i = 0; i < committed + (stop == Stop.UNCERTAIN || stop == Stop.ROLLBACK ? 1 : 0); i++) {
                        var cell = order.cell(Collections.emptyMap(), Collections.emptyMap(), i, 64, 1);
                        require(cell.take(stone, false, false), "funded cell");
                        if (stop == Stop.UNCERTAIN) cell.freeze();
                        else if (stop == Stop.ROLLBACK) cell.rollback();
                        else {
                            require(f.world.setBlock(i, 64, 1, Blocks.stone, 0, 3), "write accepted");
                            cell.commit();
                        }
                    }
                    if (changed) changeDuringPlacement(unsafe, f, stock, order, stone);
                    order.settle(inventory.currentItem, stop == Stop.DELIVERED || stop == Stop.ADJUDICATE_AFTER_RETURN);
                }
                for (int i = 0; i < STOCK; i++)
                    if (f.world.getBlock(i, 64, 1) == Blocks.stone) state.setBoolean("cell" + i, true);
                state.setInteger("meta", f.world.getBlockMetadata(1, 64, 1));
            } else {
                try (var stream = Files.newInputStream(file)) {
                    state = CompressedStreamTools.readCompressed(stream);
                }
                inventory.readFromNBT(state.getTagList("slots", 10));
                for (int i = 0; i < STOCK; i++) if (state.getBoolean("cell" + i))
                    f.world.seed(i, 64, 1, Blocks.stone, i == 1 ? state.getInteger("meta") : 0);
                f.world.arm();
                var old = HologramPrepaidJournal.load(player);
                long revision = old == null ? 0
                    : old.receipt()
                        .getLong("revision");
                if (changed) adjudicate(unsafe, player, old, stage.equals("Resume"));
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
                require(tag.getLong("spent") == spent, "durable spent " + stop);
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
                actual == committed + (changed ? 1 : 0) && unknown == unverified
                    && held + spent + queued + unknown == STOCK,
                "conservation " + stop);
            if (changed) {
                require(f.world.getBlockMetadata(1, 64, 1) == 1, "Forge change retained");
                require(HologramConstructionJournal.pending(player) == write, "scoped admission fence");
                require(held == (write && stop == Stop.ADJUDICATE ? 0 : STOCK - 2), "only the unused balance returns");
                if (!write) {
                    require(!HologramConstructionAuthority.hasKnownRecovery(player), "construction unblocked");
                    HologramPrepaidJournal.deferred(player, UUID.randomUUID());
                }
            }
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

    private static void changeDuringPlacement(sun.misc.Unsafe unsafe, HologramNativeSavedWorldRegression.Fixture f,
        HologramMaterials.Context stock, HologramPrepaidMaterials order, ItemStack stone) throws Exception {
        var session = new HologramSession(f.player, 0, 64, 1, false, 2);
        session.materialContext = stock;
        var target = HologramNativeConstruction.projection(
            new HologramNativeTargetPlan.Cell(0, 0, 0, Blocks.stone, 0, stone, -1, null, null, null, null, false));
        var bus = MinecraftForge.class.getDeclaredField("EVENT_BUS");
        var base = unsafe.staticFieldBase(bus);
        long offset = unsafe.staticFieldOffset(bus);
        var previous = MinecraftForge.EVENT_BUS;
        unsafe.putObjectVolatile(base, offset, new EventBus() {

            @Override
            public boolean post(Event event) {
                if (event instanceof BlockEvent.PlaceEvent place && place.player == f.player)
                    require(f.world.setBlockMetadataWithNotify(place.x, place.y, place.z, 1, 3), "Forge rewrite");
                return false;
            }
        });
        try {
            var outcome = HologramNativeConstruction.place(
                session,
                target,
                1,
                64,
                1,
                () -> true,
                false,
                new HologramNativeConstruction.PlacementScratch(),
                order);
            require(
                outcome == HologramNativeConstruction.Outcome.FAILED && session.stopTick,
                "suspended " + session.status);
        } finally {
            unsafe.putObjectVolatile(base, offset, previous);
        }
    }

    private static void adjudicate(sun.misc.Unsafe unsafe, EntityPlayerMP player, HologramPrepaidJournal order,
        boolean first) throws Exception {
        var global = TestSupport.field(MinecraftServer.class, "mcServer");
        var previous = global.get(null);
        var server = (DedicatedServer) unsafe.allocateInstance(DedicatedServer.class);
        var manager = unsafe.allocateInstance(DedicatedPlayerList.class);
        TestSupport.set(server, "serverConfigManager", manager);
        TestSupport.set(manager, "playerEntityList", Collections.singletonList(player));
        global.set(null, server);
        try {
            var command = new HologramCommand();
            String name = player.getCommandSenderName();
            String request = order.request()
                .toString();
            String[] accept = { "recovery", name, "prepaid-accept-cell", request };
            if (first) {
                require(HologramConstructionJournal.pending(player), "scoped receipt survived restart");
                String scoped = HologramConstructionJournal.owner(player)
                    .getCompoundTag(HologramConstructionJournal.KEY)
                    .getString("id");
                reject(command, server, accept);
                command.processCommand(server, new String[] { "recovery", name, "accept", scoped });
                require(
                    !HologramConstructionJournal.pending(player) && HologramPrepaidMaterials.pending(player),
                    "accepting the world does not adjudicate the order");
                reject(command, server, "recovery", name, "prepaid-confirm-saved", request);
                reject(command, server, "recovery", name, "prepaid-accept-cell", scoped);
                reject(command, server, "recovery", name, "prepaid-accept-cell", request.substring(0, 8));
                var receipt = order.receipt();
                for (String key : new String[] { "debitPending", "refundPending" }) {
                    receipt.setTag(key, new NBTTagCompound());
                    order.persist();
                    reject(command, server, accept);
                    receipt.removeTag(key);
                }
                var cell = receipt.getCompoundTag("cellPending");
                cell.setLong("amount", 2);
                order.persist();
                reject(command, server, accept);
                cell.setLong("amount", 1);
                cell.setString("state", "writing");
                order.persist();
                reject(command, server, accept);
                cell.setString("state", "unverified-placement");
                order.persist();
                var status = HologramPrepaidMaterials.status(player);
                command.processCommand(server, accept);
                require(
                    status.contains(request) && status.contains("[1, 64, 1]") && status.contains(accept[2]),
                    status);
                require(
                    HologramPrepaidJournal.load(player)
                        .settled(),
                    "confirmed balance settled");
            }
            reject(command, server, accept);
        } finally {
            global.set(null, previous);
        }
    }

    private static void reject(HologramCommand command, DedicatedServer server, String... args) {
        try {
            command.processCommand(server, args);
        } catch (CommandException expected) {
            return;
        }
        throw new AssertionError("unexpected recovery " + args[2]);
    }
}
