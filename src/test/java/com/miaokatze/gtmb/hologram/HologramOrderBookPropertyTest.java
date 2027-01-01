// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.hologram;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.miaokatze.gtmb.hologram.HologramOrderBook.Store;

class HologramOrderBookPropertyTest {

    private static final UUID OWNER = new UUID(1, 1), VIEWER = new UUID(2, 2);
    private static final String NETWORK = "31_-123456";

    @Property(tries = 16)
    void onlyMatchingNetworksCanReadAndOnlyTheOwnerCanConfirm(@ForAll long key, @ForAll boolean locked)
        throws IOException {
        Path root = Files.createTempDirectory("gtmb-order-");
        Path directory = root.resolve("gtmb-ae-orders");
        try {
            String scope = "17_" + key;
            Store store = new Store(root);
            NBTTagCompound order = order(OWNER, scope, 1, locked);
            String id = order.getString("orderId");
            store.save(OWNER, order);
            assertFalse(store.confirm(VIEWER, id));
            assertNull(store.find(VIEWER, id));
            for (boolean history : new boolean[] { false, true }) {
                assertNull(store.detail(VIEWER, history, null, id));
                assertNull(store.detail(VIEWER, history, "", id));
                assertNull(store.detail(VIEWER, history, "18_" + key, id));
                NBTTagCompound other = store.detail(VIEWER, history, scope, id);
                assertFalse(other.getBoolean("mine"));
                assertEquals("Builder", other.getString("ownerName"));
                assertSafe(other);
                NBTTagCompound context = other.getCompoundTag("context");
                for (String field : new String[] { "dimension", "x", "y", "z", "px", "py", "pz", "yaw", "pitch",
                    "snapshot", "resumeToken" }) assertFalse(context.hasKey(field), field);
                NBTTagCompound mine = store.list(OWNER, history, null)
                    .get(0);
                assertTrue(mine.getBoolean("mine"));
                assertFalse(mine.hasKey("rows"));
                NBTTagCompound ownContext = mine.getCompoundTag("context");
                assertEquals(locked, ownContext.getBoolean("locked"));
                assertEquals(!history || locked, ownContext.hasKey("x"));
                if (!history || locked) assertEquals(42, ownContext.getInteger("x"));
                assertEquals(-7, ownContext.getInteger("dimension"));
                assertEquals(!history, HologramOrderRecovery.valid(ownContext.getCompoundTag("snapshot")));
                if (!history) {
                    assertTrue(store.confirm(OWNER, id));
                    assertTrue(
                        store.list(VIEWER, false, scope)
                            .isEmpty());
                    store = new Store(root);
                }
            }
            assertFalse(store.confirm(OWNER, id));
            assertNull(store.find(OWNER, id));
            try (var files = Files.newDirectoryStream(directory)) {
                Path file = files.iterator()
                    .next();
                var archived = HologramSnapshotCodec.decode(Files.readAllBytes(file))
                    .getCompoundTag("record");
                var context = archived.getCompoundTag("context");
                assertFalse(context.hasKey("snapshot") || context.hasKey("resumeToken") || context.hasKey("px"));
                assertFalse(
                    archived.toString()
                        .contains("private"));
                assertEquals(locked, context.hasKey("x"));
                if (locked) assertEquals(42, context.getInteger("x"));
            }
        } finally {
            if (Files.isDirectory(directory)) {
                try (var files = Files.newDirectoryStream(directory)) {
                    for (Path file : files) Files.delete(file);
                }
                Files.delete(directory);
            }
            Files.delete(root);
        }
    }

    private static void assertSafe(NBTTagCompound value) {
        assertFalse(value.hasKey("owner") || value.hasKey("network"));
        assertFalse(
            value.toString()
                .contains("private"));
        NBTTagList rows = value.getTagList("rows", 10);
        assertEquals(2, rows.tagCount());
        NBTTagCompound item = rows.getCompoundTagAt(0), fluid = rows.getCompoundTagAt(1);
        assertEquals(
            42,
            item.getCompoundTag("item")
                .getShort("id"));
        assertEquals(
            7,
            item.getCompoundTag("item")
                .getShort("Damage"));
        assertEquals(
            1,
            item.getCompoundTag("item")
                .getByte("Count"));
        assertEquals(
            128,
            item.getString("label")
                .length());
        assertEquals(
            "water",
            fluid.getCompoundTag("fluid")
                .getString("FluidName"));
        assertEquals(Long.MAX_VALUE, fluid.getLong("amount"));
    }

    @Test
    void atomicRecordsAreDetachedAndNeverCrossSaveBoundaries(@TempDir Path root) throws IOException {
        Store store = new Store(root);
        NBTTagCompound order = order(OWNER, NETWORK, 100, true);
        String id = order.getString("orderId");
        order.setBoolean("active", true);
        order.setString("state", "crafting");
        store.save(OWNER, order);
        assertEquals(order, store.watched(VIEWER, NETWORK, id));
        assertNull(store.watched(OWNER, NETWORK, id));
        assertNull(store.watched(VIEWER, "", id));
        assertNull(store.watched(VIEWER, "13_-123456", id));
        order.setString("state", "complete");
        order.setBoolean("active", false);
        assertFalse(store.confirm(OWNER, id));
        assertTrue(
            store.active(OWNER)
                .get(0)
                .getBoolean("active"));
        assertNull(new Store(root.resolve("other")).find(OWNER, id));
        assertThrows(IOException.class, () -> store.save(VIEWER, order));
        order.setString("network", "32_-123456");
        assertThrows(IOException.class, () -> store.save(OWNER, order));
        order.setString("network", NETWORK);
        order.setLong("sequence", 0);
        assertThrows(IOException.class, () -> store.save(OWNER, order));
        order.setLong("sequence", 2);
        store.save(OWNER, order);
        assertNull(store.watched(VIEWER, NETWORK, id));
        store.find(OWNER, id)
            .removeTag("context");
        assertEquals(order, new Store(root).find(OWNER, id));
        assertTrue(store.confirm(OWNER, id));
        assertThrows(IOException.class, () -> store.save(OWNER, order));
        assertTrue(
            new Store(root).active(OWNER)
                .isEmpty());
    }

    @Test
    void onlyTheNewest99SurviveAndUnconfirmedOrdersNeverExpire(@TempDir Path root) throws IOException {
        Store store = new Store(root);
        var waiting = order(OWNER, NETWORK, 0, false);
        store.save(OWNER, waiting);
        assertTrue(
            store.list(VIEWER, true, NETWORK)
                .isEmpty());
        for (int i = 101; i >= 1; i--) {
            var order = order(OWNER, NETWORK, i, true);
            store.save(OWNER, order);
            assertTrue(store.confirm(OWNER, order.getString("orderId")));
        }
        var teammate = order(VIEWER, NETWORK, 102, true);
        store.save(VIEWER, teammate);
        assertTrue(store.confirm(VIEWER, teammate.getString("orderId")));
        for (var source : new Store[] { store, new Store(root) }) {
            var mine = source.list(OWNER, true, null);
            var shared = source.list(OWNER, true, NETWORK);
            assertEquals(99, mine.size());
            assertEquals(99, shared.size());
            for (int i = 0; i < 99; i++) {
                assertEquals(
                    101 - i,
                    mine.get(i)
                        .getLong("created"));
                assertEquals(
                    102 - i,
                    shared.get(i)
                        .getLong("created"));
            }
            assertEquals(waiting, source.find(OWNER, waiting.getString("orderId")));
        }
        try (var files = Files.list(root.resolve("gtmb-ae-orders"))) {
            assertEquals(101L, files.count());
        }
    }

    private static NBTTagCompound order(UUID owner, String scope, int created, boolean locked) {
        NBTTagCompound record = new NBTTagCompound();
        record.setString("orderId", new UUID(1, created).toString());
        record.setString("owner", owner.toString());
        record.setString("ownerName", "Builder");
        record.setString("network", scope);
        record.setLong("created", created);
        record.setLong("updated", created);
        record.setLong("sequence", 1L);
        NBTTagList rows = new NBTTagList();
        for (String kind : new String[] { "item", "fluid" }) {
            NBTTagCompound row = new NBTTagCompound(), stack = new NBTTagCompound();
            row.setString("kind", kind);
            row.setString("label", new String(new char[160]).replace('\0', 'a'));
            row.setString("state", "complete");
            row.setString("token", "private");
            row.setString("craftingId", "private");
            row.setLong("amount", Long.MAX_VALUE);
            stack.setShort("id", (short) 42);
            stack.setShort("Damage", (short) 7);
            stack.setString("FluidName", "water");
            stack.setString("tag", "private");
            row.setTag("stack", stack);
            rows.appendTag(row);
        }
        record.setTag("rows", rows);
        HologramAeOrderRows.summarize(record);
        var context = new NBTTagCompound();
        context.setInteger("dimension", -7);
        context.setDouble("px", 99.5d);
        context.setString("resumeToken", "private");
        context.setString("kind", "blueprint");
        context.setString("name", "Factory");
        context.setInteger("count", 3);
        var snapshot = new NBTTagCompound();
        snapshot.setString("id", new UUID(2, created).toString());
        snapshot.setString("sha", new String(new char[64]).replace('\0', 'a'));
        snapshot.setString("kind", "blueprint");
        snapshot.setString("name", "Factory");
        snapshot.setBoolean("locked", locked);
        snapshot.setBoolean("voucher", true);
        snapshot.setBoolean("previewOnly", true);
        snapshot.setInteger("previewCopies", 3);
        snapshot.setInteger("x", 42);
        snapshot.setInteger("y", 67);
        snapshot.setInteger("z", 13);
        snapshot.setTag("icon", new NBTTagCompound());
        context.setTag("snapshot", snapshot);
        record.setTag("context", context);
        return record;
    }
}
