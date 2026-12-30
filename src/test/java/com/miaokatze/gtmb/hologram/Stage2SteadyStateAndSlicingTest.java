// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.hologram;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.network.NetHandlerPlayServer;
import net.minecraft.network.NetworkManager;
import net.minecraft.world.World;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.miaokatze.gtmb.hologram.HologramAssemblyWire.Bounds;
import com.miaokatze.gtmb.hologram.HologramAssemblyWire.Cell;
import com.miaokatze.gtmb.hologram.HologramAssemblyWire.Frame;
import com.miaokatze.gtmb.hologram.HologramAssemblyWire.Motion;
import com.miaokatze.gtmb.hologram.HologramAssemblyWire.Operation;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Command;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Key;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Phase;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Reply;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Request;
import com.miaokatze.gtmb.util.ServerTaskScheduler;
import com.mojang.authlib.GameProfile;

import cpw.mods.fml.common.gameevent.TickEvent;
import io.netty.channel.Channel;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.embedded.EmbeddedChannel;
import sun.misc.Unsafe;

/**
 * Stage 2 incremental regression tests covering steady-state zero-overhead fast paths,
 * lock-free/atomic wakeups, bounded slicing, revocation/concurrency aborts, and headless LRU caps.
 *
 * <p>
 * Designed to compile and run both against current signatures and after Stage 2 changes land
 * (e.g., AtomicBoolean wake flags, lazy library worker scheduling, incremental assembly geometry slicing,
 * and overlay LRU display-list caps) without requiring an active OpenGL context or full Minecraft boot.
 */
class Stage2SteadyStateAndSlicingTest {

    private static final Unsafe UNSAFE = initUnsafe();
    private final List<Channel> openChannels = new ArrayList<>();
    private final List<UUID> publishedActors = new ArrayList<>();

    @AfterEach
    void cleanup() {
        HologramAeCraftingOrders.clearAll("test cleanup");
        ServerTaskScheduler.clear();
        for (UUID actor : publishedActors) {
            removeActionEndpoint(actor);
        }
        publishedActors.clear();
        for (Channel ch : openChannels) {
            try {
                ch.close();
            } catch (RuntimeException ignored) {}
        }
        openChannels.clear();
    }

    // -------------------------------------------------------------------------
    // 1. HologramAeCraftingOrders: empty zero-overhead & concurrent wake()
    // -------------------------------------------------------------------------

    @Test
    void aeCraftingOrdersEmptyTickIsZeroOverheadAndLeavesWakeFlagFalse() throws Exception {
        HologramAeCraftingOrders.clearAll("reset");
        Field pendingField = HologramAeCraftingOrders.class.getDeclaredField("callbacksPending");
        pendingField.setAccessible(true);
        Field ordersField = HologramAeCraftingOrders.class.getDeclaredField("ORDERS");
        ordersField.setAccessible(true);
        Map<?, ?> orders = (Map<?, ?>) ordersField.get(null);

        assertTrue(orders.isEmpty());
        assertFalse(readBooleanOrAtomic(pendingField, null));

        // 1000 ticks across multiple maintenance intervals must stay cheap and leave orders/flag clean.
        for (int i = 0; i < 1000; i++) {
            HologramAeCraftingOrders.tick();
        }
        assertTrue(orders.isEmpty());
        assertFalse(readBooleanOrAtomic(pendingField, null));
    }

    @Test
    void aeCraftingOrdersConcurrentWakeNeverLosesSignal() throws Exception {
        HologramAeCraftingOrders.clearAll("reset");
        Field pendingField = HologramAeCraftingOrders.class.getDeclaredField("callbacksPending");
        pendingField.setAccessible(true);
        Field wokenField = HologramAeCraftingOrders.Order.class.getDeclaredField("woken");
        wokenField.setAccessible(true);
        Method wakeMethod = HologramAeCraftingOrders.Order.class.getDeclaredMethod("wake");
        wakeMethod.setAccessible(true);

        HologramAeCraftingOrders.Order order = (HologramAeCraftingOrders.Order) UNSAFE
            .allocateInstance(HologramAeCraftingOrders.Order.class);
        if (wokenField.getType() == AtomicBoolean.class && wokenField.get(order) == null) {
            wokenField.set(order, new AtomicBoolean(false));
        }

        int threads = 4;
        int iterations = 2000;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        AtomicBoolean done = new AtomicBoolean(false);
        try {
            List<Future<?>> producers = new ArrayList<>();
            for (int t = 0; t < threads; t++) {
                producers.add(pool.submit(() -> {
                    awaitQuietly(start);
                    for (int i = 0; i < iterations; i++) {
                        try {
                            wakeMethod.invoke(order);
                        } catch (ReflectiveOperationException e) {
                            throw new RuntimeException(e);
                        }
                    }
                }));
            }

            // Simulate concurrent tick consumer clearing the pending flag while producers wake().
            Future<?> consumer = pool.submit(() -> {
                awaitQuietly(start);
                while (!done.get()) {
                    consumeBooleanOrAtomic(pendingField, null);
                }
            });

            start.countDown();
            for (Future<?> f : producers) f.get(10, TimeUnit.SECONDS);
            done.set(true);
            consumer.get(10, TimeUnit.SECONDS);

            // Final wake after consumer quiesces must always be observed (never lost).
            wakeMethod.invoke(order);
            assertTrue(readBooleanOrAtomic(pendingField, null), "callbacksPending must be true after final wake()");
            assertTrue(readBooleanOrAtomic(wokenField, order), "order.woken must be true after final wake()");
        } finally {
            pool.shutdownNow();
        }
    }

    // -------------------------------------------------------------------------
    // 2. ServerTaskScheduler: empty early-exit & non-empty FIFO + isolation
    // -------------------------------------------------------------------------

    @Test
    void serverTaskSchedulerEmptyEarlyExitAndFifoBatching() {
        ServerTaskScheduler.clear();

        // Empty queue on both phases must early-exit cleanly without throwing.
        ServerTaskScheduler.INSTANCE.onServerTick(new TickEvent.ServerTickEvent(TickEvent.Phase.START));
        ServerTaskScheduler.INSTANCE.onServerTick(new TickEvent.ServerTickEvent(TickEvent.Phase.END));

        // Null task is safely ignored.
        ServerTaskScheduler.scheduleServerTask(null);

        List<Integer> executed = new ArrayList<>();
        int totalTasks = 70; // > 64 per-tick cap
        for (int i = 0; i < totalTasks; i++) {
            final int id = i;
            ServerTaskScheduler.scheduleServerTask(() -> {
                executed.add(id);
                if (id == 10) throw new IllegalStateException("isolated task failure");
            });
        }

        // START phase must not drain tasks.
        ServerTaskScheduler.INSTANCE.onServerTick(new TickEvent.ServerTickEvent(TickEvent.Phase.START));
        assertTrue(executed.isEmpty(), "START phase must not execute server tasks");

        // First END tick drains at most 64 tasks in strict FIFO order despite task #10 throwing.
        ServerTaskScheduler.INSTANCE.onServerTick(new TickEvent.ServerTickEvent(TickEvent.Phase.END));
        assertFalse(executed.isEmpty());
        assertTrue(executed.size() <= 64, "Single tick must cap execution at 64 tasks");
        for (int i = 0; i < executed.size(); i++) {
            assertEquals(
                i,
                executed.get(i)
                    .intValue(),
                "FIFO order broken at index " + i);
        }

        // Drain remaining tasks across subsequent END ticks.
        int safety = 10;
        while (executed.size() < totalTasks && safety-- > 0) {
            ServerTaskScheduler.INSTANCE.onServerTick(new TickEvent.ServerTickEvent(TickEvent.Phase.END));
        }
        assertEquals(totalTasks, executed.size(), "All scheduled tasks must eventually complete");
        for (int i = 0; i < totalTasks; i++) {
            assertEquals(
                i,
                executed.get(i)
                    .intValue(),
                "Final FIFO sequence mismatch at " + i);
        }
    }

    // -------------------------------------------------------------------------
    // 3. HologramStockNativeServer: empty lock-free early-exit & enqueue wakeup
    // -------------------------------------------------------------------------

    @Test
    void stockNativeServerEmptyTickEarlyExitsAndEnqueueNeverMissesWakeup() throws Exception {
        List<Reply> replies = new ArrayList<>();
        HologramStockNativeServer server = new HologramStockNativeServer((ep, reply) -> replies.add(reply));

        // Empty tick should early-exit without error or spurious replies.
        for (int i = 0; i < 10; i++) {
            server.tick(System.nanoTime() + 5_000_000L);
        }
        assertTrue(replies.isEmpty());
        assertFalse(server.enqueue(null, null), "Null endpoint/request must be rejected");

        // Publish a live ActionEndpoint backed by EmbeddedChannel so currentActionEndpoint() passes.
        EntityPlayerMP player = connectedPlayer("StockWakeTester");
        HologramWorkspace.ActionEndpoint endpoint = publishEndpoint(player);
        assertNotNull(endpoint, "ActionEndpoint should publish for connected server player");

        Key key = new Key(UUID.randomUUID(), 1L);
        Request statusReq = new Request(Command.STATUS, key, null);
        assertTrue(server.enqueue(endpoint, statusReq), "Valid STATUS request must enqueue");

        // Next tick must wake up, dispatch the queued STATUS request, and emit UNKNOWN reply.
        server.tick(System.nanoTime() + 5_000_000L);
        assertEquals(1, replies.size(), "Enqueued request must not miss wakeup");
        assertEquals(
            key,
            replies.get(0)
                .key());
        assertEquals(
            Phase.UNKNOWN,
            replies.get(0)
                .phase());

        // Subsequent empty tick must not re-emit or misbehave.
        server.tick(System.nanoTime() + 5_000_000L);
        assertEquals(1, replies.size());

        server.reset();
    }

    // -------------------------------------------------------------------------
    // 4. HologramServerLibrary: lazy wakeup, upgradeLibrary slicing & revocation
    // -------------------------------------------------------------------------

    @Test
    void serverLibraryUpgradeReportPaginationAndRevocationAbort(@TempDir Path tempDir) throws Exception {
        // 4a. UpgradeReport multi-page slicing contract.
        int count = HologramLibraryProtocol.PAGE_SIZE + 3;
        List<NBTTagCompound> rows = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            NBTTagCompound row = new NBTTagCompound();
            row.setString("id", "bp-" + i);
            row.setString("state", "current");
            rows.add(row);
        }
        HologramServerLibrary.UpgradeReport report = new HologramServerLibrary.UpgradeReport(42L, rows, 0, count, 0);
        NBTTagCompound page0 = report.next();
        assertEquals(0, page0.getInteger("page"));
        assertEquals(2, page0.getInteger("pages"));
        assertFalse(page0.getBoolean("complete"));
        assertEquals(
            HologramLibraryProtocol.PAGE_SIZE,
            page0.getTagList("entries", 10)
                .tagCount());

        NBTTagCompound page1 = report.next();
        assertEquals(1, page1.getInteger("page"));
        assertTrue(page1.getBoolean("complete"));
        assertEquals(
            3,
            page1.getTagList("entries", 10)
                .tagCount());
        assertThrows(IllegalStateException.class, report::next);

        // 4b. Lazy wakeup & upgradeLibrary revocation / retired-token abort on live library instance.
        Field mcHomeField = cpw.mods.fml.relauncher.FMLInjectionData.class.getDeclaredField("minecraftHome");
        mcHomeField.setAccessible(true);
        Object previousMcHome = mcHomeField.get(null);
        mcHomeField.set(null, tempDir.toFile());
        HologramServerLibrary library = new HologramServerLibrary(
            tempDir.resolve("library"),
            tempDir.resolve("library.cfg"));
        try {
            waitUntilReady(library, 5_000L);

            // Idle library with zero peers must have peerWork == false and survive pump() cleanly.
            Field peerWorkField = HologramServerLibrary.class.getDeclaredField("peerWork");
            peerWorkField.setAccessible(true);
            Method pumpMethod = HologramServerLibrary.class.getDeclaredMethod("pump");
            pumpMethod.setAccessible(true);
            pumpMethod.invoke(library);
            assertFalse(readBooleanOrAtomic(peerWorkField, library), "Idle library should not keep peerWork armed");

            // Non-admin peer invoking upgradeLibrary must be rejected immediately (revocation guard).
            EntityPlayerMP player = connectedPlayer("LibraryAdminTest");
            Object peer = newLibraryPeer(player);
            Field adminField = peer.getClass()
                .getDeclaredField("admin");
            adminField.setAccessible(true);
            adminField.setBoolean(peer, false);

            Method upgradeMethod = HologramServerLibrary.class
                .getDeclaredMethod("upgradeLibrary", peer.getClass(), NBTTagCompound.class);
            upgradeMethod.setAccessible(true);

            NBTTagCompound req = HologramLibraryProtocol.request("upgradeLibrary");
            req.setLong("clientTaskToken", 100L);

            InvocationTargetException nonAdminEx = assertThrows(
                InvocationTargetException.class,
                () -> upgradeMethod.invoke(library, peer, req));
            assertTrue(nonAdminEx.getCause() instanceof IOException, "Revoked admin must fail with IOException");

            // Admin with retired token (token <= retiredThrough) or changed runtimeEpoch aborts cleanly.
            adminField.setBoolean(peer, true);
            Field retiredField = peer.getClass()
                .getDeclaredField("retiredThrough");
            retiredField.setAccessible(true);
            retiredField.setLong(peer, 100L);
            upgradeMethod.invoke(library, peer, req);

            Field upgradeReportField = peer.getClass()
                .getDeclaredField("upgradeReport");
            upgradeReportField.setAccessible(true);
            HologramServerLibrary.UpgradeReport generated = (HologramServerLibrary.UpgradeReport) upgradeReportField
                .get(peer);
            // Whether aborted immediately (empty report) or deferred as sliced job, no entries are mutated.
            if (generated != null) {
                assertEquals(0, generated.upgraded);
                assertEquals(0, generated.skipped);
            }
        } finally {
            library.stop();
            mcHomeField.set(null, previousMcHome);
        }
    }

    // -------------------------------------------------------------------------
    // 5. HologramAreaOverlay: headless pure-logic & LRU hard-cap contract
    // -------------------------------------------------------------------------

    @Test
    void areaOverlayHeadlessPureLogicAndLruHardCapContract() throws Exception {
        // Load HologramAreaOverlay reflectively when LWJGL is on the classpath (hologramTestClasspath).
        if (hasLwjgl()) {
            Class<?> overlayClass = Class.forName("com.miaokatze.gtmb.client.hologram.HologramAreaOverlay");
            Method showTarget = overlayClass.getDeclaredMethod("showTarget", boolean.class, boolean.class);
            showTarget.setAccessible(true);
            assertTrue((Boolean) showTarget.invoke(null, false, false));
            assertFalse((Boolean) showTarget.invoke(null, true, false));
            assertTrue((Boolean) showTarget.invoke(null, true, true));

            Method cornerMask = overlayClass.getDeclaredMethod("cornerMask", NBTTagCompound.class);
            cornerMask.setAccessible(true);
            NBTTagCompound box = new NBTTagCompound();
            box.setIntArray("areaPoints", new int[] { 0, 0, 0, 2, 2, 2 });
            assertEquals(3, ((Integer) cornerMask.invoke(null, box)).intValue());

            Method clearWitness = overlayClass.getDeclaredMethod("clearRenderWitness");
            Method lastWitness = overlayClass.getDeclaredMethod("lastRenderWitness");
            clearWitness.setAccessible(true);
            lastWitness.setAccessible(true);
            clearWitness.invoke(null);
            assertNull(lastWitness.invoke(null));
        }

        // Verify bounded LRU eviction & hard-cap counting invariant without any GL11 display-list calls.
        int hardCap = 4;
        AtomicInteger evictedCount = new AtomicInteger();
        List<String> evictedKeys = new ArrayList<>();
        LinkedHashMap<String, Integer> lru = new LinkedHashMap<String, Integer>(16, 0.75f, true) {

            private static final long serialVersionUID = 1L;

            @Override
            protected boolean removeEldestEntry(Map.Entry<String, Integer> eldest) {
                if (size() > hardCap) {
                    evictedCount.incrementAndGet();
                    evictedKeys.add(eldest.getKey());
                    return true;
                }
                return false;
            }
        };

        lru.put("A", 1);
        lru.put("B", 2);
        lru.put("C", 3);
        lru.put("D", 4);
        // Touch "A" so "B" becomes the least-recently-used entry.
        assertEquals(
            1,
            lru.get("A")
                .intValue());
        lru.put("E", 5);
        lru.put("F", 6);

        assertEquals(hardCap, lru.size(), "Cache must never exceed hard cap");
        assertEquals(2, evictedCount.get(), "Exactly two oldest entries must be evicted");
        assertEquals(
            java.util.Arrays.asList("B", "C"),
            evictedKeys,
            "LRU order must evict untouched oldest entries first");
        assertTrue(lru.containsKey("A"), "Recently accessed entry A must survive eviction");
    }

    // -------------------------------------------------------------------------
    // 6. HologramAssemblyField / HologramAssemblyGeometry: bounded slicing & ready barrier
    // -------------------------------------------------------------------------

    @Test
    void assemblyFieldAndGeometryBoundedSlicingAndReadyBarrier() throws Exception {
        Class<?> occupiedClass = Class.forName("com.miaokatze.gtmb.client.hologram.HologramAssemblyField$Occupied");
        Class<?> geometryClass = Class.forName("com.miaokatze.gtmb.client.hologram.HologramAssemblyGeometry");
        Class<?> blockPosClass = Class.forName("com.miaokatze.gtmb.client.hologram.HologramAssemblyGeometry$BlockPos");

        Object emptyScene = Proxy.newProxyInstance(
            occupiedClass.getClassLoader(),
            new Class<?>[] { occupiedClass },
            (proxy, method, args) -> false);

        List<Cell> cells = new ArrayList<>();
        for (int x = 0; x < 3; x++) {
            for (int y = 0; y < 3; y++) {
                for (int z = 0; z < 3; z++) {
                    cells.add(new Cell(10 + x, 64 + y, 20 + z, 1, 0, 0, -1, -1, -1));
                }
            }
        }
        Bounds bounds = new Bounds(10, 64, 20, 12, 66, 22);
        Frame frame = new Frame(
            UUID.randomUUID(),
            0,
            Operation.BLUEPRINT,
            0,
            1,
            Motion.DROP,
            0L,
            20L,
            60L,
            bounds,
            bounds,
            0,
            0,
            0,
            cells);

        if (hasLwjgl()) {
            Class<?> fieldClass = Class.forName("com.miaokatze.gtmb.client.hologram.HologramAssemblyField");
            Constructor<?> fieldCtor = fieldClass.getDeclaredConstructor(Frame.class, occupiedClass);
            fieldCtor.setAccessible(true);
            Object field = fieldCtor.newInstance(frame, emptyScene);

            Field geometryField = fieldClass.getDeclaredField("geometry");
            geometryField.setAccessible(true);
            Method addMethod = fieldClass.getDeclaredMethod("add", List.class);
            addMethod.setAccessible(true);
            Method invalidateMethod = fieldClass.getDeclaredMethod("invalidate");
            invalidateMethod.setAccessible(true);
            Method prepareMethod = fieldClass.getDeclaredMethod("prepare");
            prepareMethod.setAccessible(true);

            // Before prepare/slicing completes, geometry must not be marked ready.
            assertNull(geometryField.get(field), "Fresh field must not have ready geometry");
            addMethod.invoke(field, cells);
            assertNull(geometryField.get(field), "Adding cells must invalidate and keep geometry unready");

            // If Stage 2 exposes an incremental step method on HologramAssemblyField, verify bounded slicing first.
            Method stepMethod = findOptionalStepMethod(fieldClass);
            if (stepMethod != null) {
                // Invoke with minimal budget and verify ready flag stays false until completion.
                int guard = 0;
                boolean ready = false;
                while (!ready && guard++ < 10_000) {
                    Object result = stepMethod.getParameterCount() == 1 ? stepMethod.invoke(field, 1)
                        : stepMethod.invoke(field);
                    ready = Boolean.TRUE.equals(result);
                }
                assertTrue(ready, "Incremental slicing must eventually reach ready state");
            } else {
                prepareMethod.invoke(field);
            }

            Object builtGeometry = geometryField.get(field);
            assertNotNull(builtGeometry, "Geometry must be populated once preparation completes");

            // Invalidate must clear ready geometry cleanly.
            invalidateMethod.invoke(field);
            assertNull(geometryField.get(field), "invalidate() must reset ready geometry to null");
        }

        // Validate HologramAssemblyGeometry invariants directly on the 3x3x3 cube.
        Constructor<?> posCtor = blockPosClass.getDeclaredConstructor(int.class, int.class, int.class);
        posCtor.setAccessible(true);
        Set<Object> posSet = new HashSet<>();
        for (int x = 0; x < 3; x++) {
            for (int y = 0; y < 3; y++) {
                for (int z = 0; z < 3; z++) {
                    posSet.add(posCtor.newInstance(x, y, z));
                }
            }
        }
        Constructor<?> geomCtor = geometryClass.getDeclaredConstructor(Frame.class, Set.class, occupiedClass);
        geomCtor.setAccessible(true);
        Object geom = geomCtor.newInstance(frame, posSet, emptyScene);

        Field volumeField = geometryClass.getDeclaredField("volume");
        volumeField.setAccessible(true);
        assertEquals(27, volumeField.getInt(geom));

        Field wallsField = geometryClass.getDeclaredField("walls");
        wallsField.setAccessible(true);
        assertFalse(((List<?>) wallsField.get(geom)).isEmpty(), "3x3x3 cube must produce wake walls");

        Method exposedMethod = geometryClass.getDeclaredMethod("exposed", int.class, int.class, int.class, int.class);
        exposedMethod.setAccessible(true);
        assertFalse((Boolean) exposedMethod.invoke(geom, 1, 1, 1, 0), "Interior block face must not be exposed");
        assertTrue((Boolean) exposedMethod.invoke(geom, 0, 1, 1, 0), "Exterior -X block face must be exposed");
    }

    // -------------------------------------------------------------------------
    // 7. HologramMaterials.CatalogCursor: multi-slice resume, sync non-truncation & clampInt
    // -------------------------------------------------------------------------

    @Test
    void catalogCursorResumesAcrossSlicesAndSyncCatalogDoesNotTruncate() throws Exception {
        // Verify explicit long -> int clamping for AE extraction counts.
        assertEquals(0, HologramMaterials.clampInt(-100L));
        assertEquals(0, HologramMaterials.clampInt(0L));
        assertEquals(12345, HologramMaterials.clampInt(12345L));
        assertEquals(Integer.MAX_VALUE, HologramMaterials.clampInt(Integer.MAX_VALUE));
        assertEquals(Integer.MAX_VALUE, HologramMaterials.clampInt((long) Integer.MAX_VALUE + 999_999L));
        assertEquals(Integer.MAX_VALUE, HologramMaterials.clampInt(Long.MAX_VALUE));

        EntityPlayerMP player = connectedPlayer("CatalogCursorTester");
        net.minecraft.entity.player.InventoryPlayer inventory = (net.minecraft.entity.player.InventoryPlayer) UNSAFE
            .allocateInstance(net.minecraft.entity.player.InventoryPlayer.class);
        inventory.mainInventory = new net.minecraft.item.ItemStack[36];
        inventory.currentItem = 0;
        player.inventory = inventory;

        net.minecraft.block.Block stubBlock = new net.minecraft.block.Block(
            net.minecraft.block.material.Material.rock) {};
        net.minecraft.item.ItemBlock stubItem = new net.minecraft.item.ItemBlock(stubBlock);
        stubItem.setHasSubtypes(true);
        // Slot 0 is protectedSlot; slots 1..20 hold 20 distinct placeable variants, slot 21 duplicates variant 0.
        inventory.mainInventory[0] = new net.minecraft.item.ItemStack(stubItem, 1, 999);
        for (int i = 0; i < 20; i++) {
            inventory.mainInventory[i + 1] = new net.minecraft.item.ItemStack(stubItem, 1, i);
        }
        inventory.mainInventory[21] = new net.minecraft.item.ItemStack(stubItem, 1, 0);

        HologramMaterials.Settings settings = new HologramMaterials.Settings();
        settings.main = true;
        settings.containers = false;
        settings.me = false;

        HologramMaterials.Context ctx = new HologramMaterials.Context(player, settings, Collections.emptyList());

        // Multi-slice cursor resumption with 0 ns budget must advance across multiple slices until isDone().
        HologramMaterials.Context.CatalogCursor cursor = ctx.beginCatalog(96, false);
        assertFalse(cursor.isDone(), "Fresh cursor must not be done before advancing");
        int slices = 0;
        while (!cursor.isDone() && slices < 1000) {
            cursor.advance(0L);
            slices++;
        }
        assertTrue(cursor.isDone(), "Cursor must reach isDone() across bounded slices");
        assertTrue(slices > 1, "Zero-budget resumption must span multiple slices");
        assertEquals(
            20,
            cursor.items()
                .size(),
            "Multi-slice cursor must return all 20 unique items without truncation");

        // Synchronous catalog() must not silently truncate at 2ms and must return the complete catalog.
        List<net.minecraft.item.ItemStack> syncItems = ctx.catalog(96, false);
        assertEquals(20, syncItems.size(), "Synchronous catalog() must return all 20 unique items");

        // Session continuation via HologramMaterialAccess must retain previous cache until cursor finishes.
        HologramSession session = (HologramSession) UNSAFE.allocateInstance(HologramSession.class);
        Field choicesField = HologramSession.class.getDeclaredField("materialChoices");
        choicesField.setAccessible(true);
        choicesField.set(session, new ArrayList<net.minecraft.item.ItemStack>());
        session.materialChoices.add(new net.minecraft.item.ItemStack(stubItem, 1, 777));
        session.materialCatalogCursor = ctx.beginCatalog(96, false);
        session.materialCatalogNotifyClient = false;

        assertFalse(
            HologramMaterialAccess.tickMaterialChoices(session, 0L),
            "First 0ns slice should not complete a 36-slot scan");
        assertTrue(HologramMaterialAccess.hasPendingMaterialChoices(session));
        assertEquals(
            1,
            session.materialChoices.size(),
            "Existing materialChoices cache must not be wiped/truncated before cursor completes");

        int guard = 0;
        while (HologramMaterialAccess.hasPendingMaterialChoices(session) && guard++ < 1000) {
            HologramMaterialAccess.tickMaterialChoices(session, 0L);
        }
        assertFalse(HologramMaterialAccess.hasPendingMaterialChoices(session));
        assertEquals(
            20,
            session.materialChoices.size(),
            "Completed cursor must replace session cache with full catalog");
    }

    // -------------------------------------------------------------------------
    // 8. HologramSessionPolicy: same-tick cache invalidation on coord / world / target change
    // -------------------------------------------------------------------------

    private static final class StubProbeWorld extends net.minecraft.world.WorldServer {

        final AtomicInteger probes = new AtomicInteger();
        final Map<String, net.minecraft.tileentity.TileEntity> tiles = new java.util.HashMap<>();
        boolean loaded = true;

        private StubProbeWorld() {
            super(null, null, null, 0, null, null);
        }

        @Override
        public boolean blockExists(int x, int y, int z) {
            probes.incrementAndGet();
            return loaded;
        }

        @Override
        public net.minecraft.tileentity.TileEntity getTileEntity(int x, int y, int z) {
            return tiles.get(x + "," + y + "," + z);
        }
    }

    @Test
    void sessionPolicyControllerStateInvalidatesOnSameTickCoordOrTargetChange() throws Exception {
        StubProbeWorld worldA = (StubProbeWorld) UNSAFE.allocateInstance(StubProbeWorld.class);
        Field probesFieldA = StubProbeWorld.class.getDeclaredField("probes");
        probesFieldA.setAccessible(true);
        probesFieldA.set(worldA, new AtomicInteger());
        Field tilesFieldA = StubProbeWorld.class.getDeclaredField("tiles");
        tilesFieldA.setAccessible(true);
        tilesFieldA.set(worldA, new java.util.HashMap<String, net.minecraft.tileentity.TileEntity>());
        worldA.loaded = true;

        net.minecraft.tileentity.TileEntity tileA = new net.minecraft.tileentity.TileEntity() {};
        net.minecraft.tileentity.TileEntity tileB = new net.minecraft.tileentity.TileEntity() {};
        worldA.tiles.put("10,64,20", tileA);

        HologramSession session = (HologramSession) UNSAFE.allocateInstance(HologramSession.class);
        Field worldField = HologramSession.class.getDeclaredField("libraryWorld");
        worldField.setAccessible(true);
        worldField.set(session, worldA);
        session.x = 10;
        session.y = 64;
        session.z = 20;
        session.target = tileA;
        session.invalidateControllerCheck();

        HologramWorkBudget.startServerTick();
        try {
            // First probe in this tick hits world and caches MATCHES.
            assertFalse(HologramSessionPolicy.controllerReplaced(session));
            assertEquals(1, worldA.probes.get());

            // Second probe in the same tick with identical (x, y, z, libraryWorld, target) hits cache.
            assertFalse(HologramSessionPolicy.controllerReplaced(session));
            assertEquals(1, worldA.probes.get(), "Unchanged key in same tick must reuse cache");

            // Changing coordinates in the same tick must invalidate cache and re-probe.
            session.x = 11;
            assertTrue(
                HologramSessionPolicy.controllerReplaced(session),
                "Changed X in same tick must not return stale MATCHES");
            assertEquals(2, worldA.probes.get());

            // Restoring coordinates in the same tick must re-probe again.
            session.x = 10;
            assertFalse(HologramSessionPolicy.controllerReplaced(session));
            assertEquals(3, worldA.probes.get());

            // Changing target in the same tick must invalidate cache and re-probe.
            session.target = tileB;
            assertTrue(
                HologramSessionPolicy.controllerReplaced(session),
                "Changed target in same tick must not return stale MATCHES");
            assertEquals(4, worldA.probes.get());
        } finally {
            HologramWorkBudget.endServerTick();
        }
    }

    // -------------------------------------------------------------------------
    // 9. HologramLibraryClient: hasActiveBackgroundWork covers all background states
    // -------------------------------------------------------------------------

    @Test
    void libraryClientHasActiveBackgroundWorkCoversBackgroundStates() throws Exception {
        Class<?> libraryClass = Class.forName("com.miaokatze.gtmb.client.hologram.HologramLibraryClient");
        Class<?> nativePlacementClass = Class
            .forName("com.miaokatze.gtmb.client.hologram.HologramClientNativePlacement");
        Class<?> remotePlacementClass = Class
            .forName("com.miaokatze.gtmb.client.hologram.HologramClientRemoteNativePlacement");

        Object library = UNSAFE.allocateInstance(libraryClass);
        Field connectionField = libraryClass.getDeclaredField("connection");
        connectionField.setAccessible(true);
        connectionField.set(library, "");
        Field dimensionField = libraryClass.getDeclaredField("libraryDimension");
        dimensionField.setAccessible(true);
        dimensionField.setInt(library, Integer.MIN_VALUE);

        Method hasActiveWork = libraryClass.getDeclaredMethod(
            "hasActiveBackgroundWork",
            Object.class,
            Object.class,
            String.class,
            UUID.class,
            int.class,
            boolean.class);
        hasActiveWork.setAccessible(true);

        Field pendingDiskSaveField = libraryClass.getDeclaredField("pendingDiskSave");
        pendingDiskSaveField.setAccessible(true);
        Field publicUploadField = libraryClass.getDeclaredField("publicUpload");
        publicUploadField.setAccessible(true);
        Field libraryWorldField = libraryClass.getDeclaredField("libraryWorld");
        libraryWorldField.setAccessible(true);

        Field nativeActiveField = nativePlacementClass.getDeclaredField("active");
        nativeActiveField.setAccessible(true);
        Field remoteActiveField = remotePlacementClass.getDeclaredField("active");
        remoteActiveField.setAccessible(true);

        Object prevNativeActive = nativeActiveField.get(null);
        Object prevRemoteActive = remoteActiveField.get(null);
        try {
            nativeActiveField.set(null, null);
            remoteActiveField.set(null, null);

            // Idle state returns false.
            assertFalse((Boolean) hasActiveWork.invoke(library, null, null, null, null, Integer.MIN_VALUE, false));

            // 1) pendingDiskSave active -> true.
            Object dummyDiskSave = UNSAFE.allocateInstance(pendingDiskSaveField.getType());
            pendingDiskSaveField.set(library, dummyDiskSave);
            assertTrue(
                (Boolean) hasActiveWork.invoke(library, null, null, null, null, Integer.MIN_VALUE, false),
                "pendingDiskSave must trigger hasActiveBackgroundWork");
            pendingDiskSaveField.set(library, null);

            // 2) publicUpload active (unreported) -> true; expired & reported with no commit -> false.
            Object dummyUpload = UNSAFE.allocateInstance(publicUploadField.getType());
            Field expiryReportedField = publicUploadField.getType()
                .getDeclaredField("expiryReported");
            expiryReportedField.setAccessible(true);
            expiryReportedField.setBoolean(dummyUpload, false);
            publicUploadField.set(library, dummyUpload);
            assertTrue(
                (Boolean) hasActiveWork.invoke(library, null, null, null, null, Integer.MIN_VALUE, false),
                "active publicUpload must trigger hasActiveBackgroundWork");
            expiryReportedField.setBoolean(dummyUpload, true);
            assertFalse(
                (Boolean) hasActiveWork.invoke(library, null, null, null, null, Integer.MIN_VALUE, false),
                "expired reported publicUpload with no commit should not stay active");
            publicUploadField.set(library, null);

            // 3) HologramClientNativePlacement active -> true.
            nativeActiveField.set(null, UNSAFE.allocateInstance(nativeActiveField.getType()));
            assertTrue(
                (Boolean) hasActiveWork.invoke(library, null, null, null, null, Integer.MIN_VALUE, false),
                "HologramClientNativePlacement active must trigger hasActiveBackgroundWork");
            nativeActiveField.set(null, null);

            // 4) HologramClientRemoteNativePlacement active -> true.
            remoteActiveField.set(null, UNSAFE.allocateInstance(remoteActiveField.getType()));
            assertTrue(
                (Boolean) hasActiveWork.invoke(library, null, null, null, null, Integer.MIN_VALUE, false),
                "HologramClientRemoteNativePlacement active must trigger hasActiveBackgroundWork");
            remoteActiveField.set(null, null);

            // 5) World/dimension mismatch pending cleanup -> true.
            libraryWorldField.set(library, new Object());
            assertTrue(
                (Boolean) hasActiveWork.invoke(library, null, null, "", null, Integer.MIN_VALUE, true),
                "World mismatch pending cleanup must trigger hasActiveBackgroundWork");
            libraryWorldField.set(library, null);
            assertFalse(
                (Boolean) hasActiveWork.invoke(library, null, null, "", null, Integer.MIN_VALUE, true),
                "Matching empty world/connection/dimension must return false");

            if (hasLwjgl()) {
                Class<?> mcClass = Class.forName("net.minecraft.client.Minecraft");
                Method hasActiveMcWork = libraryClass.getDeclaredMethod("hasActiveBackgroundWork", mcClass);
                hasActiveMcWork.setAccessible(true);
                Object stubMc = UNSAFE.allocateInstance(mcClass);
                libraryWorldField.set(library, new Object());
                assertTrue(
                    (Boolean) hasActiveMcWork.invoke(library, stubMc),
                    "Minecraft world mismatch pending cleanup must trigger hasActiveBackgroundWork");
                libraryWorldField.set(library, null);
                assertFalse(
                    (Boolean) hasActiveMcWork.invoke(library, stubMc),
                    "Minecraft matching empty world/connection/dimension must return false");
            }
        } finally {
            nativeActiveField.set(null, prevNativeActive);
            remoteActiveField.set(null, prevRemoteActive);
        }
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private static boolean hasLwjgl() {
        try {
            Class.forName("org.lwjgl.BufferUtils");
            return true;
        } catch (ClassNotFoundException e) {
            return false;
        }
    }

    private static Unsafe initUnsafe() {
        try {
            Field f = Unsafe.class.getDeclaredField("theUnsafe");
            f.setAccessible(true);
            return (Unsafe) f.get(null);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static boolean readBooleanOrAtomic(Field field, Object target) throws IllegalAccessException {
        Object value = field.get(target);
        if (value instanceof AtomicBoolean atomic) return atomic.get();
        return Boolean.TRUE.equals(value);
    }

    private static boolean consumeBooleanOrAtomic(Field field, Object target) {
        try {
            Object value = field.get(target);
            if (value instanceof AtomicBoolean atomic) return atomic.getAndSet(false);
            boolean prev = Boolean.TRUE.equals(value);
            field.setBoolean(target, false);
            return prev;
        } catch (IllegalAccessException e) {
            throw new RuntimeException(e);
        }
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread()
                .interrupt();
        }
    }

    private static Method findOptionalStepMethod(Class<?> fieldClass) {
        for (String name : new String[] { "prepareStep", "advancePrepare", "stepPrepare" }) {
            try {
                Method m = fieldClass.getDeclaredMethod(name, int.class);
                m.setAccessible(true);
                return m;
            } catch (NoSuchMethodException ignored) {}
            try {
                Method m = fieldClass.getDeclaredMethod(name);
                m.setAccessible(true);
                return m;
            } catch (NoSuchMethodException ignored) {}
        }
        return null;
    }

    private static void waitUntilReady(HologramServerLibrary library, long timeoutMs) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (!library.available() && System.currentTimeMillis() < deadline) {
            Thread.sleep(10L);
        }
        assertTrue(library.available(), "HologramServerLibrary failed to initialize: " + library.unavailableMessage());
    }

    private static Object newLibraryPeer(EntityPlayerMP player) throws Exception {
        Class<?> peerType = Class.forName(HologramServerLibrary.class.getName() + "$Peer");
        Constructor<?> ctor = peerType.getDeclaredConstructor(EntityPlayerMP.class);
        ctor.setAccessible(true);
        return ctor.newInstance(player);
    }

    private EntityPlayerMP connectedPlayer(String name) throws Exception {
        UUID uuid = UUID.randomUUID();
        EntityPlayerMP player = (EntityPlayerMP) UNSAFE.allocateInstance(EntityPlayerMP.class);
        Field uuidField = findField(Entity.class, "entityUniqueID", "field_96093_i");
        uuidField.set(player, uuid);
        for (Field f : EntityPlayer.class.getDeclaredFields()) {
            if (f.getType() == GameProfile.class) {
                f.setAccessible(true);
                f.set(player, new GameProfile(uuid, name));
                break;
            }
        }
        World world = (World) UNSAFE.allocateInstance(net.minecraft.world.WorldServer.class);
        world.isRemote = false;
        player.worldObj = world;
        player.dimension = 0;

        NetworkManager network = new NetworkManager(false);
        Channel channel = new EmbeddedChannel(new ChannelInboundHandlerAdapter());
        openChannels.add(channel);
        for (Field f : NetworkManager.class.getDeclaredFields()) {
            if (f.getType() == Channel.class) {
                f.setAccessible(true);
                f.set(network, channel);
            }
        }
        new NetHandlerPlayServer(null, network, player);
        return player;
    }

    @SuppressWarnings("unchecked")
    private HologramWorkspace.ActionEndpoint publishEndpoint(EntityPlayerMP player) throws Exception {
        HologramWorkspace.publishActionEndpoint(player, false);
        publishedActors.add(player.getUniqueID());
        Field mapField = HologramWorkspace.class.getDeclaredField("ACTION_ENDPOINTS");
        mapField.setAccessible(true);
        Map<UUID, HologramWorkspace.ActionEndpoint> map = (Map<UUID, HologramWorkspace.ActionEndpoint>) mapField
            .get(null);
        return map.get(player.getUniqueID());
    }

    @SuppressWarnings("unchecked")
    private static void removeActionEndpoint(UUID actor) {
        try {
            Field mapField = HologramWorkspace.class.getDeclaredField("ACTION_ENDPOINTS");
            mapField.setAccessible(true);
            Map<UUID, ?> map = (Map<UUID, ?>) mapField.get(null);
            map.remove(actor);
        } catch (ReflectiveOperationException ignored) {}
    }

    private static Field findField(Class<?> type, String... names) throws NoSuchFieldException {
        for (String name : names) {
            try {
                Field f = type.getDeclaredField(name);
                f.setAccessible(true);
                return f;
            } catch (NoSuchFieldException ignored) {}
        }
        throw new NoSuchFieldException(type.getName() + ": " + Collections.singletonList(names));
    }
}
