// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.client.hologram;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityClientPlayerMP;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.network.NetHandlerPlayClient;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import com.miaokatze.gtmb.common.items.hologram.ItemNekoHologramProjector;
import com.miaokatze.gtmb.hologram.HologramHatchPreferences;
import com.miaokatze.gtmb.hologram.HologramMaterialQuote;
import com.miaokatze.gtmb.hologram.HologramMaterialStockWire;
import com.miaokatze.gtmb.hologram.HologramMaterials;
import com.miaokatze.gtmb.hologram.HologramNetwork;
import com.miaokatze.gtmb.hologram.TestSupport;
import com.miaokatze.gtmb.testutil.MinecraftTestBootstrap;
import com.miaokatze.gtmb.testutil.SimpleAssert;

import cpw.mods.fml.common.network.simpleimpl.IMessage;
import cpw.mods.fml.common.network.simpleimpl.SimpleNetworkWrapper;

/** Two real account stores and the vanilla/Forge item registry; no game, remote inventory or UI required. */
public final class HologramHatchBarRegression {

    private static <T> T fixture(Class<T> type) throws ReflectiveOperationException {
        Class<?> allocator = Class.forName("sun.misc.Unsafe");
        Object instance = TestSupport.field(allocator, "theUnsafe")
            .get(null);
        return type.cast(
            allocator.getMethod("allocateInstance", Class.class)
                .invoke(instance, type));
    }

    private static final class Wire extends SimpleNetworkWrapper {

        NBTTagCompound latest;
        int sends;
        boolean expectOrder;

        private Wire() {
            super("gtmb_hatch_bar_fixture");
        }

        @Override
        public void sendToServer(IMessage message) {
            try {
                latest = (NBTTagCompound) TestSupport.get(message, "tag");
                SimpleAssert.eq(expectOrder ? "order" : "stock", latest.getString("operation"), "expected operation");
                sends++;
            } catch (ReflectiveOperationException failure) {
                throw new AssertionError(failure);
            }
        }

        void answer(NBTTagCompound request, Object connection, boolean details) throws ReflectiveOperationException {
            NBTTagList rows = (NBTTagList) request.getTagList("items", 10)
                .copy();
            for (int i = 0; i < rows.tagCount(); i++) {
                NBTTagCompound row = rows.getCompoundTagAt(i);
                boolean zero = row.getCompoundTag("item")
                    .getCompoundTag("tag")
                    .getString("variant")
                    .equals("b");
                row.setLong("available", zero ? 0 : 13);
                row.setBoolean("availableKnown", true);
                if (details) {
                    NBTTagCompound source = new NBTTagCompound();
                    source.setLong("main", zero ? 0 : 7);
                    source.setLong("containers", zero ? 0 : 2);
                    source.setBoolean("aeAccessible", !zero);
                    if (!zero) source.setLong("ae", 4);
                    row.setTag("stockSources", source);
                }
            }
            receive(request, connection, rows, true);
        }

        void receive(NBTTagCompound request, Object connection, NBTTagList rows, boolean activeOrder)
            throws ReflectiveOperationException {
            NBTTagCompound reply = new NBTTagCompound();
            reply.setInteger("carriedMaterialStock", 1);
            reply.setLong("id", request.getLong("id"));
            reply.setTag("rows", rows);
            reply.setBoolean("stockKnown", true);
            NBTTagCompound otherOrder = new NBTTagCompound();
            otherOrder.setBoolean("active", activeOrder);
            reply.setTag("materialOrder", otherOrder);
            TestSupport.method(HologramMaterialStockWire.class, "receive", NBTTagCompound.class, Object.class)
                .invoke(null, reply, connection);
        }
    }

    private static void binaryRequests(Path file, Wire wire, NetHandlerPlayClient connection) throws Exception {
        ItemStack a = new ItemStack(Blocks.wool, 17, 5), b = a.copy();
        a.setTagCompound(new NBTTagCompound());
        b.setTagCompound(new NBTTagCompound());
        a.getTagCompound()
            .setByteArray("palette", new byte[] { 4, 1 });
        b.getTagCompound()
            .setByteArray("palette", new byte[] { 4, 2 });
        var store = new HologramConfigurationPresets(file.toFile());
        try (var bar = new HologramHatchBar(() -> store)) {
            bar.put(0, a);
            bar.put(1, b);
            bar.put(2, a);
            int before = wire.sends;
            bar.tick();
            var rows = (NBTTagList) wire.latest.getTagList("items", 10)
                .copy();
            SimpleAssert.eq(2, rows.tagCount(), "same-length byte arrays with different contents stay separate");
            for (int i = 0; i < 2; i++) {
                var row = rows.getCompoundTagAt(i);
                SimpleAssert.eq(
                    (i == 0 ? a : b).getTagCompound(),
                    HologramMaterialQuote.readItem(row)
                        .getTagCompound(),
                    "wire identity retains array contents and first-seen order");
                SimpleAssert.eq(1L, row.getLong("required"), "duplicate markers observe rather than consume");
                row.setBoolean("availableKnown", true);
                row.setLong("available", 11L * (i + 1));
            }
            wire.receive(wire.latest, connection, rows, false);
            bar.tick();
            SimpleAssert.that(
                wire.sends == before + 1 && bar.available(0)
                    .getAsLong() == 11
                    && bar.available(1)
                        .getAsLong() == 22
                    && bar.available(2)
                        .getAsLong() == 11,
                "A/B/A: one request, 11/22/11");
        } finally {
            Files.deleteIfExists(file);
        }
        // A and B now have the same native hash but different bytes. The ordinary pane must sum only identical rows.
        b.getTagCompound()
            .setByteArray("palette", new byte[] { 3, 32 });
        SimpleAssert.eq(
            HologramMaterialQuote.itemIdentity(a)
                .hashCode(),
            HologramMaterialQuote.itemIdentity(b)
                .hashCode(),
            "deliberate NBT hash collision");
        var bill = new NBTTagCompound();
        var rows = new NBTTagList();
        for (int i = 1; i <= 4; i++) rows.appendTag(HologramMaterialQuote.itemRow(i == 2 ? b : a, i, 0));
        bill.setTag("rows", rows);
        var pane = new HologramClientMaterialStock();
        var settings = HologramMaterials.read(Minecraft.getMinecraft().thePlayer.getHeldItem());
        try {
            pane.tick(bill, settings);
            checkTotals(wire.latest, "stock");
            wire.receive(wire.latest, connection, new NBTTagList(), false);
            pane.tick(bill, settings);
            wire.expectOrder = true;
            pane.order(bill, settings, (ready, failed) -> ready.accept(new NBTTagCompound()), () -> true);
            checkTotals(wire.latest, "order");
        } finally {
            pane.close();
            wire.expectOrder = false;
        }
        System.out.println(
            "PASS byte-array A/B/A: one stock request, rows 1/1, values 11/22/11; "
                + "stock/order A/B/A/A on colliding NBT hashes: 8/2.");
    }

    private static void checkTotals(NBTTagCompound request, String operation) {
        var rows = request.getTagList("items", 10);
        SimpleAssert.eq(operation, request.getString("operation"), "actual operation");
        SimpleAssert.that(
            rows.tagCount() == 2 && rows.getCompoundTagAt(0)
                .getLong("required") == 8
                && rows.getCompoundTagAt(1)
                    .getLong("required") == 2,
            "sum duplicate amounts without mutating the key");
    }

    private static void liveObserver(HologramHatchBar bar, Path instance) throws Exception {
        Minecraft mc = fixture(Minecraft.class);
        EntityClientPlayerMP player = fixture(EntityClientPlayerMP.class);
        NetHandlerPlayClient connection = fixture(NetHandlerPlayClient.class);
        TestSupport.set(player, "sendQueue", connection);
        player.inventory = new InventoryPlayer(player);
        ItemStack projector = new ItemStack(new ItemNekoHologramProjector());
        projector.setTagCompound(
            TestSupport.nbtString(
                "gtitHologramToolId",
                UUID.randomUUID()
                    .toString()));
        player.inventory.mainInventory[0] = projector;
        mc.theWorld = fixture(WorldClient.class);
        mc.thePlayer = player;
        Wire wire = fixture(Wire.class);
        java.lang.reflect.Field game = TestSupport.field(Minecraft.class, "theMinecraft");
        java.lang.reflect.Field channel = TestSupport.field(HologramNetwork.class, "channel");
        Object oldGame = game.get(null), oldChannel = channel.get(null);
        try {
            game.set(null, mc);
            channel.set(null, wire);
            bar.tick();
            SimpleAssert.that(
                wire.sends == 1 && wire.latest.getTagList("items", 10)
                    .tagCount() == 2,
                "one outbound batch, no duplicate queries for repeated markers");
            wire.answer(wire.latest, connection, false);
            bar.tick();
            SimpleAssert.that(
                !bar.aeAccessible(1)
                    .isPresent()
                    && !bar.available(1, HologramHatchBar.Source.MAIN)
                        .isPresent(),
                "old server retains the total but supplies no invented per-source zero");
            SimpleAssert.that(
                bar.available(0)
                    .isPresent()
                    && bar.available(0)
                        .getAsLong() == 0
                    && bar.canSelect(0)
                    && bar.available(1)
                        .getAsLong() == 13
                    && !bar.available(35)
                        .isPresent(),
                "zero selectable, exact NBT totals, empty slot unknown");
            Thread.sleep(1050); // Cross the material pane's existing active-order refresh interval.
            for (int i = 0; i < 120; i++) bar.tick();
            SimpleAssert.eq(1, wire.sends, "steady ticks, including an unrelated active order, do not query");
            bar.refresh();
            SimpleAssert.that(
                !bar.available(1)
                    .isPresent(),
                "old quote is immediately invalid after refresh");
            bar.tick();
            NBTTagCompound previous = wire.latest;
            mc.theWorld = fixture(WorldClient.class);
            wire.answer(previous, connection, true);
            bar.tick();
            SimpleAssert.that(
                !bar.available(1)
                    .isPresent() && wire.sends == 3,
                "same connection, new world: old pending reply rejected, one new batch");
            wire.answer(wire.latest, connection, true);
            bar.tick();
            SimpleAssert.eq(
                13L,
                bar.available(1)
                    .getAsLong(),
                "fresh world accepts its own reply");
            SimpleAssert.that(
                bar.available(1, HologramHatchBar.Source.MAIN)
                    .getAsLong() == 7
                    && bar.available(1, HologramHatchBar.Source.CONTAINERS)
                        .getAsLong() == 2
                    && bar.available(1, HologramHatchBar.Source.AE)
                        .getAsLong() == 4
                    && bar.aeAccessible(1)
                        .get()
                    && !bar.aeAccessible(0)
                        .get()
                    && !bar.available(0, HologramHatchBar.Source.AE)
                        .isPresent()
                    && bar.available(0, HologramHatchBar.Source.MAIN)
                        .getAsLong() == 0,
                "known sources vs denied AE");
            NetHandlerPlayClient restored = fixture(NetHandlerPlayClient.class);
            TestSupport.set(player, "sendQueue", restored);
            SimpleAssert.that(
                !bar.available(1)
                    .isPresent(),
                "same player/world, different network retires the quote");
            bar.tick();
            wire.answer(wire.latest, restored, true);
            bar.tick();
            SimpleAssert.eq(
                13L,
                bar.available(1)
                    .getAsLong(),
                "new connection can read its own reply");
            player.dimension++;
            SimpleAssert.that(
                !bar.available(1)
                    .isPresent(),
                "dimension change retires the quote before the next tick");
            bar.tick();
            NBTTagCompound beforeDisconnect = wire.latest;
            mc.thePlayer = null;
            wire.answer(beforeDisconnect, restored, true);
            bar.tick();
            SimpleAssert.that(
                !bar.available(1)
                    .isPresent(),
                "disconnect discards in-flight reply");
            mc.thePlayer = player;
            binaryRequests(instance.resolve("binary.nbt"), wire, restored);
            System.out.println(
                "PASS client stock lifecycle: two exact rows, known zero selectable, 120 idle updates, "
                    + "invalidation, world/connection/dimension changes, disconnect and both reply formats.");
        } finally {
            bar.refresh();
            game.set(null, oldGame);
            channel.set(null, oldChannel);
        }
    }

    public static void main(String[] args) throws Exception {
        if (!MinecraftTestBootstrap.enter(HologramHatchBarRegression.class, args)) return;
        Path instance = Files.createTempDirectory(Paths.get("."), "hatch-bar-");
        UUID owner = UUID.randomUUID(), other = UUID.randomUUID();
        Path config = instance.resolve("config"), records = config.resolve("gtmb-hologram-presets");
        try {
            HologramConfigurationPresets first = HologramConfigurationPresets.forPlayer(instance.toFile(), owner);
            AtomicReference<HologramConfigurationPresets> account = new AtomicReference<>(first);
            HologramHatchBar bar = new HologramHatchBar(account::get);
            SimpleAssert.that(bar.enabled() && !bar.canSelect(0), "default enabled; empty markers not selectable");
            first.save("", "full-screen", HologramHatchPreferences.encode(Collections.emptyList()));
            ItemStack a = new ItemStack(Blocks.wool, 47, 5), b = a.copy();
            a.setTagCompound(new NBTTagCompound());
            a.getTagCompound()
                .setString("variant", "a");
            b.setTagCompound(new NBTTagCompound());
            b.getTagCompound()
                .setString("variant", "b");
            for (int i = 0; i < HologramHatchBar.SIZE; i++) {
                SimpleAssert.that(bar.put(i, i == 35 ? b : a), "record " + i);
            }
            SimpleAssert.that(!bar.put(36, a) && !bar.put(-1, b) && !bar.swap(36, 0), "hard limit");
            SimpleAssert.that(a.stackSize == 47 && b.stackSize == 47, "dragging has not spent either stack");
            SimpleAssert.that(
                bar.demand()
                    .getTagList("rows", 10)
                    .tagCount() == 2,
                "thirty-six markers become two exact identities: same item/meta, different NBT");
            SimpleAssert.that(
                !bar.available(0)
                    .isPresent() && bar.canSelect(0),
                "not queried is not zero");
            ItemStack copy = bar.sample(0);
            copy.stackSize = 27;
            copy.getTagCompound()
                .setString("variant", "modified");
            a.getTagCompound()
                .setString("variant", "caller changed");
            SimpleAssert.that(
                "a".equals(
                    bar.sample(0)
                        .getTagCompound()
                        .getString("variant"))
                    && bar.sample(0).stackSize == 1,
                "neither endpoint can mutate or enlarge the stored sample");
            SimpleAssert.that(bar.swap(0, 35), "swap two occupied markers atomically");
            SimpleAssert.that(bar.remove(8) && bar.swap(35, 8), "move into empty marker");
            SimpleAssert.that(!bar.canSelect(35) && bar.sample(35) == null && bar.canSelect(8), "move left a hole");
            bar.setEnabled(false);
            SimpleAssert.that(
                !bar.enabled() && !bar.put(0, a) && !bar.swap(0, 8) && !bar.remove(0) && bar.demand() == null,
                "disabled does not collect, request, or erase records");
            account.set(HologramConfigurationPresets.forPlayer(instance.toFile(), owner));
            SimpleAssert.that(!bar.enabled(), "disabled survives reopening under the same account");
            bar.setEnabled(true);
            for (int i = 0; i < 35; i++) {
                SimpleAssert.eq(
                    i == 0 ? "b" : "a",
                    bar.sample(i)
                        .getTagCompound()
                        .getString("variant"),
                    "reopened marker order " + i);
            }
            SimpleAssert.that(
                bar.sample(35) == null && bar.sample(0)
                    .getItemDamage() == 5
                    && bar.sample(0)
                        .getItem() == b.getItem(),
                "same game registry item, meta, and empty slot");
            SimpleAssert.eq(
                Collections.singletonList("full-screen"),
                account.get()
                    .names(),
                "bar and full-screen presets share persistence without overwriting each other");
            NBTTagCompound marker = account.get()
                .hatchBar()
                .getCompoundTag("0");
            SimpleAssert.that(
                marker.func_150296_c()
                    .size() == 2 && marker.hasKey("itemRegistry", 8)
                    && marker.getCompoundTag("item")
                        .getByte("Count") == 1,
                "only portable unit sample persisted");
            liveObserver(bar, instance);
            account.set(HologramConfigurationPresets.forPlayer(instance.toFile(), other));
            SimpleAssert.that(bar.enabled() && !bar.canSelect(0), "another account cannot see the former markers");
            bar.put(0, new ItemStack(Blocks.stone, 9));
            account.set(HologramConfigurationPresets.forPlayer(instance.toFile(), owner));
            SimpleAssert.eq(
                "b",
                bar.sample(0)
                    .getTagCompound()
                    .getString("variant"),
                "change back to previous player/world restores original marker");
            account.set(null);
            SimpleAssert.that(!bar.enabled() && !bar.canSelect(0), "unbound user does not expose last account");
            bar.close();
            System.out.println(
                "PASS registered wool/stone, 36 account-local ordered slots, exact NBT, "
                    + "batching, switch, swap/move, account reload/isolation, no stock or debit.");
        } finally {
            Files.deleteIfExists(records.resolve(owner + ".nbt"));
            Files.deleteIfExists(records.resolve(other + ".nbt"));
            Files.deleteIfExists(records);
            Files.deleteIfExists(config);
            Files.deleteIfExists(instance);
        }
    }
}
