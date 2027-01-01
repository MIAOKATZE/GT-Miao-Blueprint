// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityClientPlayerMP;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.network.NetHandlerPlayClient;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.entity.player.PlayerCapabilities;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.IChatComponent;

import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.ListenableFutureTask;
import com.miaokatze.gtmb.client.hologram.HologramMaterialConfirmationDialog.LocalAction;
import com.miaokatze.gtmb.common.items.hologram.ItemNekoHologramProjector;
import com.miaokatze.gtmb.hologram.HologramNativeSavedWorldRegression;
import com.miaokatze.gtmb.hologram.HologramNativeSavedWorldRegression.ConnectedWorld;
import com.miaokatze.gtmb.testutil.SimpleAssert;

/**
 * Actual saved-file loader, confirmed-submit entry, worker, registered reply decoder and client tick lifetime.
 * The inbound server receipts are controlled fixture inputs: this tests client wiring, not server payment/world work.
 */
public final class HologramClientSavedPlacementRegression {

    private HologramClientSavedPlacementRegression() {}

    public static void runNativeConnected() throws Exception {
        carriedRoute(false);
        HologramNativeSavedWorldRegression.withConnectedWorld(3, server -> {
            try (Fixture client = new Fixture()) {
                client.quickCancel(server);
            }
        });
        for (boolean satisfied : new boolean[] { false, true }) {
            HologramNativeSavedWorldRegression.withConnectedWorld(satisfied ? 0 : 2, server -> {
                try (Fixture client = new Fixture()) {
                    client.nativeConnected(server, satisfied);
                }
            });
        }
        for (int terminal : new int[] { 0, 1, 2 }) {
            HologramNativeSavedWorldRegression.withConnectedWorld(2, server -> {
                try (Fixture client = new Fixture()) {
                    client.nativeConnected(server, false, terminal != 2, terminal != 0);
                }
            });
        }
    }

    private static void carriedRoute(boolean remote) throws Exception {
        HologramNativeSavedWorldRegression.withConnectedWorld(0, server -> {
            try (Fixture client = new Fixture()) {
                client.carriedSettlement(server, remote);
            }
        });
    }

    public static void runNativeRemoteConnected() throws Exception {
        carriedRoute(true);
        HologramNativeSavedWorldRegression.withConnectedWorld(9, server -> {
            try (Fixture client = new Fixture()) {
                client.nativeRemote(server);
            }
        });
        HologramNativeSavedWorldRegression.withConnectedWorld(0, server -> {
            try (Fixture client = new Fixture()) {
                client.nativeVaried(server);
            }
        });
    }

    private static final class Fixture implements AutoCloseable {

        final sun.misc.Unsafe unsafe;
        final Field singleton;
        final Object previousMinecraft;
        final HeadlessClient client;
        final HeadlessPlayer player;
        final NetHandlerPlayClient connection;
        final HologramLibraryClient owner = new HologramLibraryClient();
        final HologramLocalPlacement placement = HologramLocalPlacement.INSTANCE;
        final List<SavedFields> restore = new ArrayList<>();
        long generation;

        Fixture() throws Exception {
            unsafe = (sun.misc.Unsafe) field(sun.misc.Unsafe.class, "theUnsafe").get(null);
            singleton = minecraftSingleton();
            previousMinecraft = singleton.get(null);
            SimpleAssert
                .that(!HologramBackgroundTasks.busy() && !placement.active(), "fixture never replaces an active owner");
            restore.add(new SavedFields(HologramBackgroundTasks.class, null));
            restore
                .add(new SavedFields(HologramTaskOwner.class, field(HologramBackgroundTasks.class, "OWNER").get(null)));
            restore.add(
                new SavedFields(
                    HologramOwnedPlacementProgress.class,
                    field(HologramBackgroundTasks.class, "placementProgress").get(null)));
            restore.add(new SavedFields(HologramLocalPlacement.class, placement));
            client = (HeadlessClient) unsafe.allocateInstance(HeadlessClient.class);
            client.tasks = new ConcurrentLinkedQueue<>();
            player = (HeadlessPlayer) unsafe.allocateInstance(HeadlessPlayer.class);
            connection = (NetHandlerPlayClient) unsafe.allocateInstance(NetHandlerPlayClient.class);
            field(EntityClientPlayerMP.class, "sendQueue").set(player, connection);
            player.inventory = new InventoryPlayer(player);
            player.capabilities = new PlayerCapabilities();
            player.capabilities.allowEdit = true;
            ItemStack projector = new ItemStack(new ItemNekoHologramProjector());
            projector.setTagCompound(new NBTTagCompound());
            projector.getTagCompound()
                .setString("gtitHologramToolId", new UUID(44, 55).toString());
            player.inventory.mainInventory[0] = projector;
            client.thePlayer = player;
            client.theWorld = (HeadlessWorld) unsafe.allocateInstance(HeadlessWorld.class);
            singleton.set(null, client);
            field(HologramLibraryClient.class, "libraryWorld").set(owner, client.theWorld);
            field(HologramLibraryClient.class, "libraryConnection").set(owner, connection);
            field(HologramLibraryClient.class, "libraryActor").set(owner, player.getUniqueID());
        }

        void quickCancel(ConnectedWorld server) throws Exception {
            Path root = Files.createTempDirectory("gtmb-quick-saved-");
            var store = new HologramClientLibrary(root);
            Files.createDirectories(store.directory());
            String id = "local_12345678-1234-1234-1234-123456789012";
            server.saveNative(store.directory(), id, 3);
            field(HologramLibraryClient.class, "store").set(owner, store);
            store.rememberLocal("", id);
            var worker = (ThreadPoolExecutor) field(HologramLibraryClient.class, "worker").get(owner);
            var gate = new java.util.concurrent.CountDownLatch(1);
            try {
                worker.execute(() -> {
                    try {
                        gate.await(4, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread()
                            .interrupt();
                    }
                });
                SimpleAssert.that(
                    owner.quickPlaceLast(new NBTTagCompound()) && owner.quickInProgress(),
                    "production recent shortcut acquired the real read task");
                SimpleAssert
                    .that(owner.cancelQuickPlacement() && !owner.quickInProgress(), "escape retires real quick read");
                gate.countDown();
                worker.submit(() -> {})
                    .get(5, TimeUnit.SECONDS);
                client.drain();
                SimpleAssert.that(
                    !placement.active() && !HologramBackgroundTasks.busy()
                        && !owner.cancelQuickPlacement()
                        && server.writes() == 0
                        && server.stock() == 3,
                    "late IO from cancelled shortcut did not open, place or charge");
                // After a cancellation, the legitimate next request is not inherited or suppressed.
                SimpleAssert.that(owner.quickPlaceLast(new NBTTagCompound()), "new shortcut accepted");
                worker.submit(() -> {})
                    .get(5, TimeUnit.SECONDS);
                client.drain();
                SimpleAssert.that(
                    placement.active() || owner.quickInProgress(),
                    "current saved preview progresses independently of cancelled generation");
                owner.cancelQuickPlacement();
                placement.clear();
                client.drain();
            } finally {
                gate.countDown();
                owner.cancelQuickPlacement();
                try (var paths = Files.walk(root)) {
                    for (Path path : (Iterable<Path>) paths.sorted(Comparator.reverseOrder())::iterator)
                        Files.deleteIfExists(path);
                }
            }
        }

        /** No GL wrapper: exercise the actual frozen-ticket button predicate and deferred voucher action. */
        void verifyOrdinaryStoneVoucherUnavailable(HologramLocalPlacement.Submission frozen) throws Exception {
            var screen = (HologramLibraryMaterialReviewScreen) unsafe
                .allocateInstance(HologramLibraryMaterialReviewScreen.class);
            var deferred = new HologramUiDeferredAction();
            field(HologramMuiScreen.class, "deferredAction").set(screen, deferred);
            field(HologramLibraryMaterialReviewScreen.class, "ticket")
                .set(screen, new HologramLibraryMaterialReviewScreen.Ticket(placement, frozen, client, screen));
            field(HologramLibraryMaterialReviewScreen.class, "description").set(
                screen,
                new HologramLibraryMaterialReviewScreen.CapturedDescription(frozen.display(), player.getHeldItem()));
            var config = HologramLibraryClient.INSTANCE.config();
            var before = config.getTag("nativeDecorationVoucher");
            var prev = client.currentScreen;
            try {
                client.currentScreen = screen;
                field(HologramLibraryMaterialReviewScreen.class, "availability")
                    .set(screen, HologramLibraryClient.PlainAvailability.BUSY);
                config.setBoolean("nativeDecorationVoucher", true);
                SimpleAssert.that(
                    !screen.localVoucherAvailable() && !screen.localSubmitAvailable(),
                    "a saved source containing only ordinary stone does not advertise a discount");
                config.setBoolean("nativeDecorationVoucher", false);
                SimpleAssert.that(
                    !screen.localVoucherAvailable() && screen.localVoucherBlocker()
                        .contains("停用"),
                    "server switch is authoritative");
                config.setBoolean("nativeDecorationVoucher", true);
                screen.localAction(LocalAction.VOUCHER);
                deferred.run(true);
                SimpleAssert.that(!screen.localVoucherSelected(), "an ineligible descriptor cannot select a voucher");
                player.capabilities.isCreativeMode = true;
                SimpleAssert.that(!screen.localVoucherSelected(), "creative never forwards a stale voucher selection");
            } finally {
                if (before == null) config.removeTag("nativeDecorationVoucher");
                else config.setTag("nativeDecorationVoucher", before);
                player.capabilities.isCreativeMode = false;
                client.currentScreen = prev;
            }
        }

        void nativeRemote(ConnectedWorld server) throws Exception {
            var worker = (ThreadPoolExecutor) field(HologramLibraryClient.class, "worker").get(owner);
            var actor = server.nativeActor();
            actor.getHeldItem()
                .getTagCompound()
                .setString("gtitHologramToolId", HologramLibraryClient.projectorId(player.getHeldItem()));
            com.miaokatze.gtmb.hologram.HologramMaterials
                .write(player.getHeldItem(), com.miaokatze.gtmb.hologram.HologramMaterials.read(actor.getHeldItem()));
            player.fixtureId = actor.getUniqueID();
            player.fixtureName = actor.getCommandSenderName();
            field(HologramLibraryClient.class, "libraryActor").set(owner, player.fixtureId);
            ((NBTTagCompound) field(HologramLibraryClient.class, "config").get(owner))
                .setInteger("nativeSavedProtocol", com.miaokatze.gtmb.hologram.HologramPrivateNativeWire.VERSION);
            var root = Files.createTempDirectory("gtmb-native-remote-full-");
            var lib = new HologramClientLibrary(root);
            var prior = field(HologramClientRemoteNativePlacement.class, "wire").get(null);
            String id = "local_12345678-1234-1234-1234-123456789012";
            Files.createDirectories(lib.directory());
            var remoteRoot = Files.createDirectory(root.resolve("dedicated-world"));
            try (var bridge = server
                .remote(remoteRoot, m -> HologramClientRemoteNativePlacement.receive(m, connection))) {
                server.saveMultiFrameNative(lib.directory(), id);
                var src = owner.readSavedDisplaySource(id, lib.savedDisplayPath(id), false, 0, 0);
                int expected = Math.toIntExact(Files.size(src.nativeReceipt.source));
                HologramClientRemoteNativePlacement.install(bridge::send);
                server.arm();
                long totalSource = expected;
                actor.posX = 160; // Remote BEGIN and continued world execution exceed positioning reach.
                for (int round = 0; round < 7; round++) {
                    if (round == 2) {
                        var old = src;
                        var def = old.state.nativeViewport.draft.revision()
                            .source();
                        placement.install(owner, old);
                        server.replaceNative(lib.directory(), id, 5);
                        src = owner.readSavedDisplaySource(id, lib.savedDisplayPath(id), false, 0, 0);
                        var pinned = def.spatial()
                            .atPosition(3, 1, 0);
                        SimpleAssert.that(pinned != null, "old projected source stays usable after gallery eviction");
                        placement.clear();
                        try {
                            def.retain();
                            throw new AssertionError(
                                "retired gallery source still open after last presentation released");
                        } catch (IllegalStateException released) {}
                        SimpleAssert.that(
                            !src.nativeReceipt.physicalHash.equals(old.nativeReceipt.physicalHash),
                            "same logical id edits have distinct source revisions");
                        totalSource += Files.size(src.nativeReceipt.source);
                    }
                    if (round == 6) {
                        server.replaceNative(lib.directory(), id, 7);
                        src = owner.readSavedDisplaySource(id, lib.savedDisplayPath(id), false, 0, 0);
                    }
                    int progressBefore = bridge.progress, needsBefore = bridge.needs;
                    int preparesBefore = bridge.prepares, cancelsBefore = bridge.cancels;
                    boolean superseded = false, newProjection = false;
                    HologramState newerDisplay = null;
                    Object newerLease = null;
                    if (round == 4) actor.capabilities.allowEdit = false;
                    if (round == 5) actor.capabilities.allowEdit = true;

                    placement.install(owner, src);
                    if (round == 0) {
                        long beforeConfirmation = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
                        while (bridge.ready == 0 && System.nanoTime() < beforeConfirmation) {
                            client.drain();
                            server.serverQueue();
                            bridge.tick();
                            HologramClientRemoteNativePlacement.tick(client);
                            Thread.sleep(1);
                        }
                        SimpleAssert.that(
                            bridge.prepares == 1 && bridge.ready == 1
                                && bridge.begins == 0
                                && bridge.bytes == expected
                                && server.writes() == 0
                                && server.stock() == 9,
                            "cold source, retained descriptors and server pin complete before confirm or world writes");
                    }
                    placement.lock(new int[] { 8, 64, 8 + round });
                    int[] requestedBindings = round == 0 ? new int[] { 2, 7 * 64 + 3 } : new int[0];
                    var frozen = placement.freeze(HologramLocalPlacement.reviewOptions());
                    if (round == 0) verifyOrdinaryStoneVoucherUnavailable(frozen);
                    var confirmed = HologramLibraryMaterialReviewScreen
                        .paymentChoice(frozen, round == 0, requestedBindings); // Explicit wire request tests server
                                                                               // rules.
                    SimpleAssert.that(
                        confirmed != null && !HologramLibraryMaterialReviewScreen
                            .dispatchRefused(LocalAction.SUBMIT, () -> confirmed, placement::submitFrozen),
                        "real remote saved-source material submit is enabled");
                    if (round == 5) {
                        // The retry PREPARE is still queued. Force the replacement CANCEL, PREPARE and
                        // BEGIN onto that same connection before the next server tick, regardless of I/O speed.
                        worker.submit(() -> {})
                            .get(5, TimeUnit.SECONDS);
                        client.drain();
                        SimpleAssert.that(
                            bridge.cancels == cancelsBefore + 1 && bridge.prepares == preparesBefore + 1
                                && bridge.begins == round + 1,
                            "all four requests precede the next server drain");
                    }
                    if (round == 0) {
                        var remote = field(HologramClientRemoteNativePlacement.class, "active").get(null);
                        SimpleAssert.that(
                            field(remote.getClass(), "beginSent").getBoolean(remote),
                            "the ready remote source submits BEGIN before waiting for the server result");
                        field(remote.getClass(), "last")
                            .setLong(remote, System.nanoTime() - TimeUnit.MINUTES.toNanos(4));
                        HologramClientRemoteNativePlacement.tick(client);
                        HologramClientRemoteNativePlacement.tick(client);
                        SimpleAssert.that(
                            !field(remote.getClass(), "cancelled").getBoolean(remote) && HologramBackgroundTasks.busy()
                                && HologramBackgroundTasks.ownedPlacementStatus()
                                    .equals(
                                        HologramUiText
                                            .projectorOr("stock.hud_waiting", "Waiting for the server result")),
                            "sent blueprint advances only on exact server results after a quiet period");
                    }
                    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
                    while (HologramBackgroundTasks.busy() && System.nanoTime() < deadline) {
                        client.drain();
                        server.serverQueue();
                        bridge.tick();
                        if (round == 6 && !superseded && bridge.needs > needsBefore) {
                            server.replaceNative(lib.directory(), id, 9);
                            superseded = true;
                        }
                        HologramClientRemoteNativePlacement.tick(client);
                        if (round == 3 && bridge.progress > progressBefore) HologramBackgroundTasks.cancel();
                        server.serverQueue();
                        server.nativeWorld();
                        bridge.tick();
                        if ((round == 1 && bridge.complete == 2 || round == 3 && bridge.cancelled == 1)
                            && !newProjection) {
                            placement.install(owner, src);
                            placement.lock(new int[] { 21, 64, 21 });
                            field(HologramLocalPlacement.class, "submitting").setBoolean(placement, true);
                            newerDisplay = placement.display();
                            newerLease = field(HologramLocalPlacement.class, "nativeLease").get(placement);
                            newProjection = true;
                        }
                        // The second server drain can also emit NEED. In the replacement round, let the
                        // next iteration replace the file before the client can read its first frame.
                        if (round != 6 || superseded) HologramClientRemoteNativePlacement.tick(client);
                        Thread.sleep(1);
                    }
                    if (round == 6) SimpleAssert.that(superseded, "source replaced on the first cache miss");
                    server.serverQueue();
                    bridge.tick();
                    if (round == 4) worker.submit(() -> {})
                        .get(5, TimeUnit.SECONDS);
                    client.drain();
                    if (round == 4) SimpleAssert.that(
                        bridge.prepares == preparesBefore + 2,
                        "permission refusal queues a fresh preparation for retry");
                    if (round == 5) SimpleAssert.that(
                        bridge.lastFailure != null && bridge.lastFailure.total == 3,
                        "the replacement BEGIN must reach the three-cell job before shortage refusal");
                    int jobs = Math.min(round + 1, 3);
                    SimpleAssert.that(
                        !HologramBackgroundTasks.busy()
                            && placement.active() == (round == 1 || round >= 3 && round <= 5)
                            && server.writes() == jobs * 3
                            && server.stock() == 9 - jobs * 3
                            && !server.pendingPayment(),
                        "remote button → cache → server transaction → HUD (round " + round
                            + "): "
                            + HologramBackgroundTasks.status());
                    if (round == 1 || round == 3) SimpleAssert.that(
                        newProjection && placement.display() == newerDisplay
                            && placement.locked()
                            && placement.submitting()
                            && !field(newerLease.getClass(), "released").getBoolean(newerLease),
                        "late remote " + (round == 1 ? "COMPLETE" : "CANCELLED")
                            + " cannot clear, unlock or retry the newly installed projection");
                    else if (round >= 3) SimpleAssert.that(
                        !placement.submitting(),
                        "current remote terminal either retires cancellation or keeps failure retryable");
                    if (round < 3) SimpleAssert.that(
                        server.at(7, 64, 8 + round, Blocks.stone) && server.at(9, 64, 8 + round, Blocks.stone)
                            && server.at(round == 2 ? 13 : 11, 65, 8 + round, Blocks.stone)
                            && (round != 2 || server.at(11, 65, 10, Blocks.air)),
                        "edited same-id same-count file builds B's exact coordinates, not A");
                    if (round >= 3) SimpleAssert.that(
                        server.at(7, 64, 8 + round, Blocks.air) && bridge.cancelled == (round == 6 ? 2 : 1)
                            && bridge.failed == Math.min(2, round - 3),
                        "round " + round
                            + " cancellation="
                            + bridge.cancelled
                            + " failures="
                            + bridge.failed
                            + "; refusals neither debit nor place");
                    SimpleAssert.that(
                        bridge.begins == round + 1 && bridge.bytes == totalSource
                            && bridge.needs >= 1
                            && bridge.complete == jobs,
                        "cold transfer exact native source only; same actor hot transfer zero, no PNG/old frame");
                    if (round == 0) {
                        SimpleAssert.that(
                            expected > 2 * 24576 && bridge.frames == (expected + 24575) / 24576,
                            "multi-frame saved source crosses actual FML handler");
                        bridge.checkVoucher(true); // Stone is not decorative: same exact stock debits without a
                                                   // voucher.
                        bridge.checkBindings(requestedBindings);
                        bridge.replayLast();
                    }
                }
                // Reopen the currently saved generation. This time the REAL material-page submit must be
                // admitted by both the client and the dedicated handler despite no stock and no selected providers.
                for (boolean serverCreative : new boolean[] { false, true }) {
                    player.capabilities.isCreativeMode = true;
                    actor.capabilities.isCreativeMode = serverCreative;
                    var noSources = com.miaokatze.gtmb.hologram.HologramMaterials.read(actor.getHeldItem());
                    noSources.main = noSources.containers = noSources.me = false;
                    com.miaokatze.gtmb.hologram.HologramMaterials.write(actor.getHeldItem(), noSources);
                    com.miaokatze.gtmb.hologram.HologramMaterials.write(player.getHeldItem(), noSources);
                    placement.install(owner, owner.readSavedDisplaySource(id, lib.savedDisplayPath(id), false, 0, 0));
                    placement.lock(new int[] { 9, 64, 8 });
                    var free = HologramLibraryMaterialReviewScreen
                        .paymentChoice(placement.freeze(HologramLocalPlacement.reviewOptions()), true);
                    SimpleAssert.that(
                        !HologramLibraryMaterialReviewScreen
                            .dispatchRefused(LocalAction.SUBMIT, () -> free, placement::submitFrozen),
                        "creative material-page submit uses the same dedicated protocol");
                    field(HologramLocalPlacement.class, "submitting").setBoolean(placement, true);
                    long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
                    while (HologramBackgroundTasks.busy() && System.nanoTime() < until) {
                        client.drain();
                        server.serverQueue();
                        bridge.tick();
                        HologramClientRemoteNativePlacement.tick(client);
                        server.serverQueue();
                        server.nativeWorld();
                        bridge.tick();
                        HologramClientRemoteNativePlacement.tick(client);
                        Thread.sleep(1);
                    }
                    server.serverQueue();
                    bridge.tick();
                    client.drain();
                    SimpleAssert.that(
                        !HologramBackgroundTasks.busy() && server.stock() == 0
                            && !server.pendingPayment()
                            && bridge.complete == (serverCreative ? 4 : 3)
                            && server.writes() == (serverCreative ? 12 : 9)
                            && server.at(8, 64, 8, serverCreative ? Blocks.stone : Blocks.air)
                            && server.at(10, 64, 8, serverCreative ? Blocks.stone : Blocks.air),
                        "only authentic server creative can build without providers or vouchers; world and balances verified: "
                            + serverCreative
                            + " "
                            + HologramBackgroundTasks.status());
                }
                bridge.checkSaturation();
                System.out.println(
                    "[GTMB-NATIVE-REMOTE] creative=3 real placements zero stock/zero voucher; server survival rejects mismatched client mode");
                System.out.println(
                    "[GTMB-NATIVE-REMOTE] coldSourceBytes=" + expected
                        + " hotSourceBytes=0 FML-server-handler terminal-sink-fault recovered editedSameIdLayoutVerified actualWrites=9 actualDebits=9 commits=3 cancels=1 authorizationRefusals=1 shortageRefusals=1 staleDuringMissNoBody=1");
            } finally {
                field(HologramClientRemoteNativePlacement.class, "wire").set(null, prior);
                try (var files = Files.walk(root)) {
                    for (Path path : (Iterable<Path>) files.sorted(Comparator.reverseOrder())::iterator)
                        Files.deleteIfExists(path);
                }
            }
        }

        void nativeVaried(ConnectedWorld server) throws Exception {
            var actor = server.nativeActor();
            var held = player.getHeldItem();
            actor.getHeldItem()
                .getTagCompound()
                .setString("gtitHologramToolId", HologramLibraryClient.projectorId(held));
            com.miaokatze.gtmb.hologram.HologramMaterials
                .write(held, com.miaokatze.gtmb.hologram.HologramMaterials.read(actor.getHeldItem()));
            player.fixtureId = actor.getUniqueID();
            player.fixtureName = actor.getCommandSenderName();
            field(HologramLibraryClient.class, "libraryActor").set(owner, player.fixtureId);
            ((NBTTagCompound) field(HologramLibraryClient.class, "config").get(owner))
                .setInteger("nativeSavedProtocol", com.miaokatze.gtmb.hologram.HologramPrivateNativeWire.VERSION);
            var root = Files.createTempDirectory("gtmb-native-varied-");
            var lib = new HologramClientLibrary(root);
            var prior = field(HologramClientRemoteNativePlacement.class, "wire").get(null);
            String id = "local_12345678-1234-1234-1234-123456789012";
            Files.createDirectories(lib.directory());
            var remoteRoot = Files.createDirectory(root.resolve("dedicated-world"));
            try (var bridge = server
                .remote(remoteRoot, m -> HologramClientRemoteNativePlacement.receive(m, connection))) {
                server.saveVariedLegacy(lib.directory(), id);
                var old = lib.directory()
                    .resolve(id + ".json");
                var oldBytes = Files.readAllBytes(old);
                HologramClientRemoteNativePlacement.install(bridge::send);
                server.arm();
                var legacy = owner.readSavedDisplaySource(id, lib.savedDisplayPath(id), false, 0, 0);
                // Legacy can still be opened. Even a manually staged projection cannot submit its old bytes.
                if (legacy.state == null) {
                    var parsed = new HologramState.Preparation(legacy.snapshot, true, legacy.compactCells);
                    while (!parsed.step(4096, Long.MAX_VALUE)) {}
                    legacy.state = parsed.result();
                }
                placement.install(owner, legacy);
                placement.lock(new int[] { 8, 64, 8 });
                var refused = placement.freeze(HologramLocalPlacement.reviewOptions());
                SimpleAssert.that(
                    refused != null && !owner.submitLocalPlacement(refused, true)
                        && bridge.begins == 0
                        && server.writes() == 0,
                    "old source cannot submit or emit a construction packet");
                placement.clear();
                SimpleAssert.that(
                    lib.commitSelectedNativeUpgrade(id, () -> true)
                        .contains("已转换") && java.util.Arrays.equals(oldBytes, Files.readAllBytes(old)),
                    "formal converter atomically saves native without touching old file");
                var src = owner.readSavedDisplaySource(id, lib.savedDisplayPath(id), false, 0, 0);
                placement.install(owner, src);
                placement.lock(new int[] { 8, 64, 8 });
                var confirmed = placement.freeze(HologramLocalPlacement.reviewOptions());
                var review = new HologramProjectionReview(confirmed, held, owner);
                try {
                    // Opening a survey after switching away must reacquire the preparation. Repeat with refresh.
                    for (int round = 0; round < 3; round++) {
                        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
                        while (HologramClientRemoteNativePlacement.previewId(src) == null
                            && System.nanoTime() < deadline) {
                            client.drain();
                            server.serverQueue();
                            bridge.tick();
                            HologramClientRemoteNativePlacement.tick(client);
                            Thread.sleep(1);
                        }
                        SimpleAssert.that(
                            HologramClientRemoteNativePlacement.previewId(src) != null && bridge.prepares == round + 1
                                && bridge.begins == 0
                                && server.writes() == 0,
                            "one PREPARE per source acquisition, no construction");
                        if (round == 2) break;
                        var actorSlot = actor.inventory.currentItem;
                        var clientSlot = player.inventory.currentItem;
                        try {
                            actor.inventory.currentItem = (actorSlot + 1) % 9;
                            player.inventory.currentItem = (clientSlot + 1) % 9;
                            bridge.tick();
                            HologramClientRemoteNativePlacement.tick(client);
                            placement.tick();
                        } finally {
                            actor.inventory.currentItem = actorSlot;
                            player.inventory.currentItem = clientSlot;
                        }
                        SimpleAssert.that(
                            placement.locked() && HologramClientRemoteNativePlacement.previewId(src) == null,
                            "hand switch retires the unconfirmed pin but preserves the locked ghost");
                        if (round == 1) {
                            review.tick(client, false, () -> new int[0]);
                            SimpleAssert.that(
                                !HologramClientRemoteNativePlacement.preparing(src),
                                "an idle review does not retry a lost pin");
                            review.refreshSource();
                        }
                        for (int i = 0; i < 4; i++) review.tick(client, false, () -> new int[0]);
                        SimpleAssert.that(
                            HologramClientRemoteNativePlacement.preparing(src),
                            "review entry and explicit refresh can acquire the locked source again");
                    }
                } finally {
                    review.close();
                }
                SimpleAssert.that(
                    confirmed != null && !HologramLibraryMaterialReviewScreen
                        .dispatchRefused(LocalAction.SUBMIT, () -> confirmed, placement::submitFrozen),
                    "formal material confirmation accepts non-whitelist native targets");
                field(HologramLocalPlacement.class, "submitting").setBoolean(placement, true);
                long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
                while (HologramBackgroundTasks.busy() && System.nanoTime() < end) {
                    client.drain();
                    server.serverQueue();
                    bridge.tick();
                    HologramClientRemoteNativePlacement.tick(client);
                    server.serverQueue();
                    server.nativeWorld();
                    bridge.tick();
                    HologramClientRemoteNativePlacement.tick(client);
                    Thread.sleep(1);
                }
                SimpleAssert.that(
                    bridge.complete == 1 && !HologramBackgroundTasks.busy()
                        && !placement.active()
                        && server.writes() == 2
                        && server.variedPlaced(8, 64, 8)
                        && server.variedExactlyPaid(),
                    "wool metadata and registry-backed fixture mod shell both wrote and paid exactly: "
                        + HologramBackgroundTasks.status());
                System.out.println(
                    "[GTMB-NATIVE-VARIED] formal explicit legacy migration; wool:14 and registered ItemBlock subclass fixture meta12 placed; meta11 stock unchanged");
            } finally {
                field(HologramClientRemoteNativePlacement.class, "wire").set(null, prior);
                try (var files = Files.walk(root)) {
                    for (Path path : (Iterable<Path>) files.sorted(Comparator.reverseOrder())::iterator)
                        Files.deleteIfExists(path);
                }
            }
        }

        private void setupIntegrated(ConnectedWorld server) throws Exception {
            var actor = server.nativeActor();
            String tool = HologramLibraryClient.projectorId(player.getHeldItem());
            actor.getHeldItem()
                .getTagCompound()
                .setString("gtitHologramToolId", tool);
            com.miaokatze.gtmb.hologram.HologramMaterials
                .write(player.getHeldItem(), com.miaokatze.gtmb.hologram.HologramMaterials.read(actor.getHeldItem()));
            player.fixtureId = actor.getUniqueID();
            player.fixtureName = actor.getCommandSenderName();
            field(HologramLibraryClient.class, "libraryActor").set(owner, player.fixtureId);
            var integrated = (net.minecraft.server.integrated.IntegratedServer) unsafe
                .allocateInstance(net.minecraft.server.integrated.IntegratedServer.class);
            var players = (net.minecraft.server.integrated.IntegratedPlayerList) unsafe
                .allocateInstance(net.minecraft.server.integrated.IntegratedPlayerList.class);
            field(net.minecraft.server.management.ServerConfigurationManager.class, "playerEntityList")
                .set(players, new ArrayList<>(java.util.Collections.singletonList(actor)));
            integrated.func_152361_a(players);
            integrated.setServerOwner(player.fixtureName);
            field(net.minecraft.server.MinecraftServer.class, "serverRunning").setBoolean(integrated, true);
            field(Minecraft.class, "theIntegratedServer").set(client, integrated);
            field(Minecraft.class, "integratedServerIsRunning").setBoolean(client, true);
        }

        /**
         * Real picker-produced temporary pair, grouped review, manual repeat and quick placement with real paid jobs.
         */
        void carriedSettlement(ConnectedWorld server, boolean remote) throws Exception {
            var actor = server.nativeActor();
            var settings = com.miaokatze.gtmb.hologram.HologramMaterials.read(actor.getHeldItem());
            settings.main = true;
            settings.containers = settings.me = false;
            com.miaokatze.gtmb.hologram.HologramMaterials.write(actor.getHeldItem(), settings);
            if (remote) {
                actor.getHeldItem()
                    .getTagCompound()
                    .setString("gtitHologramToolId", HologramLibraryClient.projectorId(player.getHeldItem()));
                player.fixtureId = actor.getUniqueID();
                player.fixtureName = actor.getCommandSenderName();
                field(HologramLibraryClient.class, "libraryActor").set(owner, player.fixtureId);
                owner.config()
                    .setInteger("nativeSavedProtocol", com.miaokatze.gtmb.hologram.HologramPrivateNativeWire.VERSION);
            } else setupIntegrated(server);
            com.miaokatze.gtmb.hologram.HologramMaterials.write(player.getHeldItem(), settings);
            ItemStack controller = new ItemStack(Blocks.iron_block);
            actor.inventory.mainInventory[4] = new ItemStack(Blocks.iron_block, 3);
            player.inventory.mainInventory[4] = actor.inventory.mainInventory[4].copy();
            Path dir = Files.createTempDirectory("gtmb-carried-owned-");
            var oldWire = field(HologramClientRemoteNativePlacement.class, "wire").get(null);
            field(Minecraft.class, "mcDataDir").set(client, dir.toFile());
            try (var bridge = remote ? server.remote(
                Files.createDirectory(dir.resolve("world")),
                m -> HologramClientRemoteNativePlacement.receive(m, connection)) : null) {
                if (remote) HologramClientRemoteNativePlacement.install(bridge::send);
                var row = new NBTTagCompound();
                row.setBoolean("anchor", true);
                row.setString("wantId", "minecraft:iron_block");
                row.setTag("targetStack", controller.writeToNBT(new NBTTagCompound()));
                var rows = new net.minecraft.nbt.NBTTagList();
                rows.appendTag(row);
                var model = new NBTTagCompound();
                model.setString("title", "Carried controller");
                model.setTag("cells", rows);
                final String[] failure = { null };
                owner.prepareCarriedPlacement(
                    new HologramState(model),
                    controller,
                    null,
                    null,
                    () -> {},
                    why -> failure[0] = why);
                // Closing or refreshing the catalogue before the editor's callback must not strand
                // the carried preview. Exercise both the local and the remote native paths.
                owner.cancel();
                long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
                while (!placement.active() && failure[0] == null && System.nanoTime() < until) {
                    client.drain();
                    Thread.sleep(1);
                }
                SimpleAssert.that(
                    placement.activeHeld() && placement.carried(),
                    "real temporary source installed: " + failure[0]);
                server.arm();
                HologramLocalPlacement.Submission previous = null;
                HologramOwnedPlacementProgress.Ticket previousTicket = null;
                HologramAssemblyApproach previousFlight = null;
                Object previousDock = null;
                for (int round = 0; round < 3; round++) {
                    int x = 20 + 10 * round;
                    if (round != 1) placement.lock(new int[] { x, 64, 20 });
                    if (round == 0) placement.queue()
                        .setOthers(
                            java.util.Collections.singletonList(
                                new HologramPlacementQueue.Spot(
                                    30,
                                    64,
                                    20,
                                    placement.previewPose()
                                        .turn(false))));
                    var frozen = placement.freeze(HologramLocalPlacement.reviewOptions());
                    SimpleAssert.that(
                        frozen != null && frozen.source().temporary
                            && frozen.current()
                            && frozen.intent()
                                .getInteger("x") == x,
                        "fresh carried-site review at its own coordinates");
                    if (round < 2) {
                        SimpleAssert.that(
                            !HologramLibraryMaterialReviewScreen
                                .dispatchRefused(LocalAction.SUBMIT, () -> frozen, placement::submitFrozen),
                            "ordinary controller review commits");
                    } else {
                        placement.submitQuick(
                            new HologramLocalPlacement.QuickIntent(
                                frozen.display(),
                                frozen.lockGeneration(),
                                x,
                                64,
                                20,
                                placement.previewPose()),
                            false);
                    }
                    if (round == 0) {
                        assertReviewCannotReopenDuringBuild();
                        previous = frozen;
                        previousTicket = placement.transport(frozen);
                        previousDock = placement.dockIdentity();
                        previousFlight = (HologramAssemblyApproach) unsafe
                            .allocateInstance(HologramAssemblyApproach.class);
                        field(HologramAssemblyApproach.class, "preview")
                            .set(previousFlight, new java.lang.ref.WeakReference<>(frozen.display()));
                        field(HologramAssemblyApproach.class, "operation")
                            .set(previousFlight, com.miaokatze.gtmb.hologram.HologramAssemblyWire.Operation.BLUEPRINT);
                        field(HologramAssemblyApproach.class, "placementToken")
                            .setLong(previousFlight, previousTicket.token);
                        SimpleAssert
                            .that(previousFlight.owns(frozen.display()), "only the admitted flight may mask its ghost");
                        placement.committed(
                            frozen,
                            previousTicket,
                            new HologramOwnedPlacementProgress.CommitReceipt(
                                previousTicket.request(),
                                5,
                                HologramOwnedPlacementProgress.Outcome.SUCCESS,
                                1,
                                0,
                                2),
                            true);
                    } else {
                        placement.committed(
                            previous,
                            previousTicket,
                            new HologramOwnedPlacementProgress.CommitReceipt(
                                previousTicket.request(),
                                100,
                                HologramOwnedPlacementProgress.Outcome.SUCCESS,
                                1,
                                0,
                                1),
                            false);
                        SimpleAssert.that(
                            frozen.display() == previous.display() && !previousFlight.owns(frozen.display())
                                && previousDock != placement.dockIdentity(),
                            "reusing the mesh never reuses an animation mask or dock click");
                    }
                    SimpleAssert
                        .that(placement.submitting(), "ordinary/quick placement waits for its own authoritative job");
                    until = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
                    while (HologramBackgroundTasks.busy() && System.nanoTime() < until) {
                        client.drain();
                        server.serverQueue();
                        server.nativeWorld();
                        if (remote) {
                            bridge.tick();
                            HologramClientRemoteNativePlacement.tick(client);
                        } else HologramClientNativePlacement.tick(client);
                        Thread.sleep(1);
                    }
                    var left = actor.inventory.mainInventory[4];
                    player.inventory.mainInventory[4] = left == null ? null : left.copy();
                    SimpleAssert.that(
                        server.at(x, 64, 20, Blocks.iron_block) && !server.pendingPayment()
                            && !frozen.current()
                            && server.writes() == round + 1,
                        "each site is paid once: " + HologramBackgroundTasks.status());
                    if (round == 0) {
                        SimpleAssert.that(
                            placement.locked() && placement.spot()
                                .x() == 30
                                && !placement.submitting()
                                && !previousFlight.owns(placement.display())
                                && !placement.canRepeat(),
                            "next queued position has its own lock; its review must be confirmed manually");
                    } else {
                        SimpleAssert.that(
                            !placement.active() && !placement.locked()
                                && placement.spot() == null
                                && placement.freeze(HologramLocalPlacement.reviewOptions()) == null
                                && HologramClient.worldStage()
                                    == com.miaokatze.gtmb.hologram.HologramWorldFlow.Stage.WORKSPACE,
                            "last success retires its site and old review");
                        SimpleAssert.that(placement.canRepeat() == (round == 1), "only remaining stock offers repeat");
                        placement.repeat();
                        SimpleAssert.that(
                            !placement.locked() && placement.active() == (round == 1),
                            "manual repeat re-arms aiming; exhausted stock leaves the workspace idle");
                    }
                }
                SimpleAssert.that(actor.inventory.mainInventory[4] == null, "three exact controllers consumed");
            } finally {
                placement.clear();
                field(HologramClientRemoteNativePlacement.class, "wire").set(null, oldWire);
                try (var files = Files.walk(dir)) {
                    for (Path item : (Iterable<Path>) files.sorted(Comparator.reverseOrder())::iterator)
                        Files.deleteIfExists(item);
                }
            }
        }

        void nativeConnected(ConnectedWorld server, boolean satisfied) throws Exception {
            nativeConnected(server, satisfied, false, false);
        }

        void nativeConnected(ConnectedWorld server, boolean satisfied, boolean cancel, boolean replaceProjection)
            throws Exception {
            setupIntegrated(server);
            Path dir = Files.createTempDirectory("gtmb-native-connected-");
            var oldWire = field(HologramClientRemoteNativePlacement.class, "wire").get(null);
            var sends = new java.util.concurrent.atomic.AtomicInteger();
            HologramClientRemoteNativePlacement.install(m -> sends.incrementAndGet());
            try {
                var library = new HologramClientLibrary(dir);
                String id = "local_12345678-1234-1234-1234-123456789012";
                Files.createDirectories(library.directory());
                server.saveNative(library.directory(), id, 257);
                var src = owner.readSavedDisplaySource(id, library.savedDisplayPath(id), false, 0, 0);
                placement.install(owner, src);
                Object originalLease = field(HologramLocalPlacement.class, "nativeLease").get(placement);
                placement.lock(new int[] { 8, 64, 8 });
                server.seedStone(7, 64, 8);
                if (satisfied) {
                    server.seedStone(9, 64, 8);
                    server.seedStone(265, 65, 8);
                }
                server.arm();
                var confirmed = placement.freeze(HologramLocalPlacement.reviewOptions());
                SimpleAssert.that(
                    confirmed != null && !HologramLibraryMaterialReviewScreen
                        .dispatchRefused(LocalAction.SUBMIT, () -> confirmed, placement::submitFrozen),
                    "positive native material submit");
                assertReviewCannotReopenDuringBuild();
                checkIsoLeaseDuringConstruction();
                boolean cancelled = false, replaced = false;
                HologramState newerDisplay = null;
                Object newerLease = null;
                long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
                while (HologramBackgroundTasks.busy() && System.nanoTime() < end) {
                    client.drain();
                    server.serverQueue();
                    Object active = field(HologramClientNativePlacement.class, "active").get(null);
                    if (active != null) {
                        Object attempt = field(active.getClass(), "attempt").get(active);
                        if (field(attempt.getClass(), "executionAccepted").getBoolean(attempt)) {
                            if (cancel && !cancelled) {
                                HologramBackgroundTasks.cancel();
                                cancelled = true;
                            }
                            if (replaceProjection && !replaced) {
                                placement.install(owner, src);
                                placement.lock(new int[] { 21, 64, 21 });
                                field(HologramLocalPlacement.class, "submitting").setBoolean(placement, true);
                                newerDisplay = placement.display();
                                newerLease = field(HologramLocalPlacement.class, "nativeLease").get(placement);
                                replaced = true;
                            }
                        }
                    }
                    server.nativeWorld();
                    HologramClientNativePlacement.tick(client);
                    Thread.sleep(1);
                }
                SimpleAssert.that(
                    !HologramBackgroundTasks.busy() && placement.active() == replaceProjection
                        && sends.get() == 0
                        && player.closedScreens == 0
                        && server.stock() == (cancel ? 2 : 0)
                        && server.writes() == (cancel || satisfied ? 0 : 2)
                        && server.at(265, 65, 8, cancel ? Blocks.air : Blocks.stone)
                        && server.at(9, 64, 8, cancel ? Blocks.air : Blocks.stone)
                        && !server.pendingPayment(),
                    "native submit→authoritative settlement→HUD, current cancellation and stale terminal ownership; "
                        + HologramBackgroundTasks.status());
                SimpleAssert.that(!cancel || cancelled, "cancellation came from the actual admitted task's HUD action");
                SimpleAssert.that(
                    field(originalLease.getClass(), "released").getBoolean(originalLease)
                        == (cancel || replaceProjection),
                    "only a validated completed source retains one pin for an explicit repeat");
                HologramClientNativePlacement.tick(client);
                placement.tick();
                if (replaceProjection) SimpleAssert.that(
                    replaced && placement.display() == newerDisplay
                        && placement.locked()
                        && placement.submitting()
                        && !field(newerLease.getClass(), "released").getBoolean(newerLease),
                    "late or repeated integrated terminal never clears, unlocks or retries the new projection");
                else SimpleAssert.that(
                    !placement.active() && !placement.submitting(),
                    "a repeated terminal and a held projector never revive a cancelled or completed projection");
                if (cancel) SimpleAssert.that(!placement.canRepeat(), "no repeat after cancellation or replacement");
                if (!cancel && !replaceProjection) {
                    SimpleAssert.that(placement.canRepeat(), "real completed source offers an explicit repeat");
                    SimpleAssert.that(
                        placement.worldDisplay(true) == null && placement.heldPreview(client) == null
                            && placement.display() == null
                            && placement.anchor() == null,
                        "all world and held render paths are hidden after the final item");
                    int writes = server.writes(), stock = server.stock();
                    placement.repeat();
                    SimpleAssert.that(
                        placement.activeHeld() && !placement.locked()
                            && !placement.canRepeat()
                            && placement.freeze(HologramLocalPlacement.reviewOptions()) == null,
                        "explicit repeat only re-arms aiming; no frozen review is reusable");
                    repeatGuardsAndGroup(src);
                    SimpleAssert.that(
                        server.writes() == writes && server.stock() == stock,
                        "none of the repeat or queue UI actions performs construction or consumes materials");
                    SimpleAssert.that(
                        field(originalLease.getClass(), "released").getBoolean(originalLease),
                        "discarding the retained source releases its pin");
                }
            } finally {
                field(HologramClientRemoteNativePlacement.class, "wire").set(null, oldWire);
                com.miaokatze.gtmb.hologram.HologramNativeLocalConstruction.stopServer();
                try (Stream<Path> files = Files.walk(dir)) {
                    for (Path path : (Iterable<Path>) files.sorted(Comparator.reverseOrder())::iterator)
                        Files.deleteIfExists(path);
                }
            }
        }

        /** No renderer is launched: verify the actual busy-context predicate and modal-retention policy. */
        private void assertReviewCannotReopenDuringBuild() {
            // Library cancellation is not a terminal from the separate native construction transport.
            owner.cancel();
            SimpleAssert.that(
                placement.submitting() && placement.locked(),
                "cancelling a library read must not release an admitted construction's lock");
            int[] original = placement.anchor();
            placement.lock(new int[] { 24, 64, 24 });
            SimpleAssert.that(
                java.util.Arrays.equals(original, placement.anchor())
                    && placement.freeze(HologramLocalPlacement.reviewOptions()) == null,
                "an in-flight anchor cannot be relocked or reviewed before its authoritative receipt");
        }

        void checkIsoLeaseDuringConstruction() throws Exception {
            var camera = HologramIsometricCamera.INSTANCE;
            var leaseField = field(HologramIsometricCamera.class, "lease");
            var old = leaseField.get(camera);
            var screen = client.currentScreen;
            try {
                client.currentScreen = null;
                leaseField.set(camera, null);
                SimpleAssert.that(
                    !HologramClient.cameraEligible() && !HologramClient.cameraContext(),
                    "busy construction does not make a new camera eligible");
                leaseField.set(camera, new com.miaokatze.miaokatzecore.client.camera.WorldCameras.Lease() {

                    public boolean active() {
                        return true;
                    }

                    public String ownerId() {
                        return HologramIsometricCamera.OWNER;
                    }

                    public void close() {
                        throw new AssertionError("should not close the existing camera");
                    }
                });
                SimpleAssert.that(
                    !HologramClient.cameraEligible() && HologramClient.cameraContext(),
                    "existing camera keeps its original view while the same projection is submitting");
                SimpleAssert.that(
                    camera.keepsGui((GuiScreen) unsafe.allocateInstance(HologramPlacementLoadingScreen.class))
                        && camera
                            .keepsGui((GuiScreen) unsafe.allocateInstance(HologramLibraryMaterialReviewScreen.class))
                        && camera.keepsGui((GuiScreen) unsafe.allocateInstance(HologramQuickControllerScreen.class)),
                    "decide/confirm, controller review and native progress keep the camera lease");
            } finally {
                client.currentScreen = screen;
                leaseField.set(camera, old);
            }
        }

        /** Real local source, original tool, actual queue and frozen review; no new server job is dispatched here. */
        void repeatGuardsAndGroup(HologramLibraryClient.DisplaySource src) throws Exception {
            ItemStack projector = player.getHeldItem();
            var controller = new ItemStack(Blocks.stone);
            var settings = com.miaokatze.gtmb.hologram.HologramMaterials.read(projector);
            settings.main = true;
            settings.containers = settings.me = false;
            com.miaokatze.gtmb.hologram.HologramMaterials.write(projector, settings);
            player.inventory.mainInventory[1] = controller.copy();
            var pose = new com.miaokatze.gtmb.hologram.HologramPreviewPose();
            for (boolean carried : new boolean[] { false, true }) {
                if (carried) placement.installCarriedBlueprint(owner, src, controller);
                else placement.install(owner, src);
                placement.lock(new int[] { 1, 64, 0 });
                var second = new HologramPlacementQueue.Spot(2, 64, 0, pose.turn(false));
                var third = new HologramPlacementQueue.Spot(3, 64, 0, pose);
                placement.queue()
                    .setOthers(java.util.Arrays.asList(second, third));
                var first = placement.freeze(HologramLocalPlacement.reviewOptions());
                placement.finish(first, false);
                placement.finish(first, true, carried);
                SimpleAssert.that(
                    !placement.canRepeat() && !first.current() && placement.completed() == 0,
                    "a late success cannot resurrect the failed ticket");
                first = placement.freeze(HologramLocalPlacement.reviewOptions());
                placement.finish(first, true, carried);
                placement.finish(first, true, carried);
                SimpleAssert.that(
                    second.equals(placement.spot()) && placement.locked()
                        && !placement.submitting()
                        && placement.completed() == 1
                        && !placement.canRepeat(),
                    "one terminal advances one review only");
                var next = placement.freeze(HologramLocalPlacement.reviewOptions());
                SimpleAssert.that(next.current() && !first.current(), "sibling gets its own frozen review");
                placement.finish(next, true, carried);
                SimpleAssert
                    .that(third.equals(placement.spot()) && !next.current(), "third orientation and own review");
                placement.finish(placement.freeze(HologramLocalPlacement.reviewOptions()), true, carried);
                SimpleAssert
                    .that(!placement.active() && placement.canRepeat(), "last sibling hides even for carried stock");
            }
            player.inventory.mainInventory[1] = null;
            placement.repeat();
            SimpleAssert.that(!placement.canRepeat() && !placement.active(), "last backpack controller was removed");
            player.inventory.mainInventory[1] = controller.copy();
            player.inventory.mainInventory[2] = projector.copy();
            player.inventory.currentItem = 2; // Even a duplicate projector UUID cannot cross the original slot.
            placement.tick();
            player.inventory.currentItem = 0;
            SimpleAssert.that(!placement.canRepeat(), "putting the old tool back cannot revive a completed ticket");
            for (int reason = 0; reason < 6; reason++) {
                if (reason == 5) placement.installCarriedBlueprint(owner, src, controller);
                else placement.install(owner, src);
                placement.lock(new int[] { 1, 64, 1 });
                var ticket = placement.freeze(HologramLocalPlacement.reviewOptions());
                if (reason == 4) placement.finish(ticket, true); // cancelled, never an accepted success
                else placement.finish(ticket, true, false); // exhausted if carried
                if (reason == 0) player.capabilities.allowEdit = false;
                if (reason == 1) player.dimension++;
                if (reason == 2) {
                    settings.main = false;
                    com.miaokatze.gtmb.hologram.HologramMaterials.write(projector, settings);
                }
                if (reason == 3) field(src.nativeVersion.getClass(), "current").setBoolean(src.nativeVersion, false);
                placement.tick();
                placement.repeat();
                SimpleAssert
                    .that(!placement.active() && !placement.canRepeat(), "repeat revoked for boundary " + reason);
                player.capabilities.allowEdit = true;
                if (reason == 1) player.dimension--;
                if (reason == 2) {
                    settings.main = true;
                    com.miaokatze.gtmb.hologram.HologramMaterials.write(projector, settings);
                }
                if (reason == 3) field(src.nativeVersion.getClass(), "current").setBoolean(src.nativeVersion, true);
                SimpleAssert.that(!placement.canRepeat(), "revocation is not undone by restoring the old context");
            }
            var sealed = controller.copy();
            sealed.setTagCompound(new NBTTagCompound());
            sealed.getTagCompound()
                .setTag(com.miaokatze.gtmb.hologram.HologramRecovery.TAG, new NBTTagCompound());
            placement.installCarriedBlueprint(owner, src, sealed);
            placement.lock(new int[] { 1, 64, 2 });
            placement.finish(placement.freeze(HologramLocalPlacement.reviewOptions()), true, true);
            SimpleAssert.that(!placement.active() && !placement.canRepeat(), "sealed carried source cannot repeat");
        }

        @Override
        public void close() throws Exception {
            ThreadPoolExecutor worker = (ThreadPoolExecutor) field(HologramLibraryClient.class, "worker").get(owner);
            field(HologramLibraryClient.class, "generation").setLong(owner, generation + 1);
            worker.shutdownNow();
            worker.awaitTermination(5, TimeUnit.SECONDS);
            client.drain();
            placement.clear();
            for (int i = restore.size() - 1; i >= 0; i--) restore.get(i)
                .restore();
            singleton.set(null, previousMinecraft);
        }
    }

    private static final class HeadlessClient extends Minecraft {

        Queue<ListenableFutureTask<?>> tasks;

        private HeadlessClient() {
            super(null, 1, 1, false, false, null, null, null, null, "fixture", null, "fixture");
            throw new AssertionError("Unsafe-only fixture; no client is launched");
        }

        @Override
        public ListenableFuture func_152344_a(Runnable action) {
            ListenableFutureTask<?> task = ListenableFutureTask.create(action, null);
            tasks.add(task);
            return task;
        }

        @Override
        public void displayGuiScreen(GuiScreen screen) {
            currentScreen = screen;
        }

        void drain() throws Exception {
            ListenableFutureTask<?> task;
            while ((task = tasks.poll()) != null) {
                task.run();
                task.get();
            }
        }
    }

    private static final class HeadlessPlayer extends EntityClientPlayerMP {

        int closedScreens;

        @Override
        public void closeScreen() {
            closedScreens++;
            Minecraft.getMinecraft()
                .displayGuiScreen(null);
        }

        int sounds;
        UUID fixtureId;
        String fixtureName;

        @Override
        public String getCommandSenderName() {
            return fixtureName == null ? "Fixture" : fixtureName;
        }

        private HeadlessPlayer() {
            super(null, null, null, null, null);
            throw new AssertionError("Unsafe-only fixture");
        }

        @Override
        public UUID getUniqueID() {
            return fixtureId == null ? new UUID(123, 456) : fixtureId;
        }

        @Override
        public void addChatMessage(IChatComponent component) {}

        @Override
        public void playSound(String name, float volume, float pitch) {
            sounds++;
        }
    }

    private static final class HeadlessWorld extends WorldClient {

        private HeadlessWorld() {
            super(null, null, 0, null, null);
            throw new AssertionError("Unsafe-only fixture");
        }

        @Override
        public int getHeight() {
            return 256;
        }
    }

    /** Restore existing global owner state after an offline fixture, including counters and references. */
    private static final class SavedFields {

        final Object target;
        final List<Field> fields = new ArrayList<>();
        final List<Object> values = new ArrayList<>();

        SavedFields(Class<?> type, Object target) throws Exception {
            this.target = target;
            for (Field field : type.getDeclaredFields()) {
                if (Modifier.isFinal(field.getModifiers())
                    || Modifier.isStatic(field.getModifiers()) != (target == null)) continue;
                field.setAccessible(true);
                fields.add(field);
                values.add(field.get(target));
            }
        }

        void restore() throws Exception {
            for (int i = 0; i < fields.size(); i++) fields.get(i)
                .set(target, values.get(i));
        }
    }

    private static Field field(Class<?> owner, String name) throws NoSuchFieldException {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static Field minecraftSingleton() throws NoSuchFieldException {
        for (Field field : Minecraft.class.getDeclaredFields())
            if (Modifier.isStatic(field.getModifiers()) && field.getType() == Minecraft.class) {
                field.setAccessible(true);
                return field;
            }
        throw new NoSuchFieldException("Minecraft singleton");
    }
}
